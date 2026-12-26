package com.example.arkmobile.shared.identify

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.example.arkmobile.shared.model.TransferResult
import com.example.arkmobile.shared.model.sha256Matches
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.concurrent.Volatile
import kotlin.math.sqrt

internal class AndroidPlantPlatform(private val appContext: Context) : PlantPlatform {
    private val dir = File(appContext.filesDir, "models/bioclip").apply { mkdirs() }

    @Volatile private var stopDownload = false
    @Volatile private var connection: HttpURLConnection? = null
    private val lock = Any()
    private var session: OrtSession? = null
    private var sessionKey: String? = null

    override fun freeBytes(): Long = android.os.StatFs(dir.absolutePath).availableBytes

    override fun readyBytes(fileName: String): Long {
        val file = File(dir, fileName)
        return if (file.isFile) file.length() else 0L
    }

    override fun cancelDownload() {
        stopDownload = true
        connection?.disconnect()
    }

    override fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    override fun release() {
        synchronized(lock) {
            runCatching { session?.close() }
            session = null
            sessionKey = null
        }
    }

    override fun download(file: PlantFile, onProgress: (Long) -> Unit): TransferResult {
        stopDownload = false
        val partial = File(dir, file.fileName + ".partial")
        val ready = File(dir, file.fileName)
        if (ready.isFile && ready.length() == file.bytes) return TransferResult.Finished
        return try {
            val offset = if (partial.isFile) partial.length() else 0L
            val conn = open(file.url, offset)
            connection = conn
            val code = conn.responseCode
            if (stopDownload) {
                conn.disconnect()
                return TransferResult.Cancelled
            }
            if (code == 416 && offset > 0L) {
                conn.disconnect()
                return accept(partial, ready, file)
            }
            if (code != 200 && code != 206) {
                conn.disconnect()
                return TransferResult.Interrupted
            }
            val append = code == 206
            var got = if (append) offset else 0L
            FileOutputStream(partial, append).use { output ->
                conn.inputStream.use { input ->
                    val buffer = ByteArray(256 * 1024)
                    while (!stopDownload) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        got += count
                        onProgress(got)
                    }
                    output.flush()
                }
            }
            conn.disconnect()
            if (stopDownload) TransferResult.Cancelled else accept(partial, ready, file)
        } catch (_: Exception) {
            if (stopDownload) TransferResult.Cancelled else TransferResult.Interrupted
        } finally {
            connection = null
        }
    }

    override fun identify(photoPath: String, missing: String, couldNot: String): String {
        return try {
            score(photoPath, missing, couldNot)
        } catch (_: Exception) {
            couldNot
        } catch (_: LinkageError) {
            missing
        }
    }

    private fun score(photoPath: String, missing: String, couldNot: String): String {
        val model = PlantCatalog.files.first { it.fileName.endsWith(".onnx") }
        val labelsFile = PlantCatalog.files.first { it.fileName.endsWith(".json") }
        val taxaFile = PlantCatalog.files.first { it.fileName.endsWith(".npy") }
        if (readyBytes(model.fileName) != model.bytes ||
            readyBytes(labelsFile.fileName) != labelsFile.bytes ||
            readyBytes(taxaFile.fileName) != taxaFile.bytes
        ) {
            return missing
        }
        val bitmap = decodeUpright(photoPath) ?: return couldNot
        try {
            val labels = photoLabels(bitmap)
            val embedding = embed(bitmap, File(dir, model.fileName)) ?: return couldNot
            val names = scientificNames(File(dir, labelsFile.fileName).readText())
            val loaded = loadTaxa(File(dir, taxaFile.fileName)) ?: return couldNot
            if (names.size != PlantCatalog.TAXA || loaded.first.size != names.size * PlantCatalog.DIM) return couldNot
            val candidates = rankPlants(
                embedding = embedding,
                taxaFlat = loaded.first,
                taxaNorms = loaded.second,
                labels = names,
                dim = PlantCatalog.DIM,
                topK = PlantCatalog.TOP_K,
            )
            val accepted = plantAccepted(
                candidates,
                visualTitles = emptyList(),
                mlPlantLike = plantLike(labels),
                mlNonPlantVeto = nonPlantVeto(labels),
            )
            return plantReply(candidates, accepted).ifBlank { couldNot }
        } finally {
            bitmap.recycle()
        }
    }

    private fun embed(source: Bitmap, modelFile: File): FloatArray? {
        val size = PlantCatalog.INPUT
        val scaled = if (source.width == size && source.height == size) source else Bitmap.createScaledBitmap(source, size, size, true)
        try {
            val pixels = IntArray(size * size)
            scaled.getPixels(pixels, 0, size, 0, 0, size, size)
            val input = FloatArray(3 * size * size)
            val plane = size * size
            for (index in pixels.indices) {
                val pixel = pixels[index]
                input[index] = ((pixel shr 16) and 0xFF) / 255f
                input[plane + index] = ((pixel shr 8) and 0xFF) / 255f
                input[2 * plane + index] = (pixel and 0xFF) / 255f
            }
            val current = sessionFor(modelFile) ?: return null
            val env = OrtEnvironment.getEnvironment()
            OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(input),
                longArrayOf(1, 3, size.toLong(), size.toLong()),
            ).use { tensor ->
                current.run(mapOf("image" to tensor)).use { result ->
                    val output = (result[0] as OnnxTensor).floatBuffer
                    val embedding = FloatArray(PlantCatalog.DIM)
                    if (output.remaining() < embedding.size) return null
                    output.get(embedding)
                    return normalize(embedding)
                }
            }
        } finally {
            if (scaled !== source) scaled.recycle()
        }
    }

    private fun sessionFor(modelFile: File): OrtSession? {
        synchronized(lock) {
            val key = modelFile.absolutePath + ":" + modelFile.length()
            if (session != null && sessionKey == key) return session
            runCatching { session?.close() }
            session = null
            sessionKey = null
            return runCatching {
                val env = OrtEnvironment.getEnvironment()
                val created = OrtSession.SessionOptions().use { options ->
                    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    env.createSession(modelFile.absolutePath, options)
                }
                session = created
                sessionKey = key
                created
            }.getOrNull()
        }
    }

    private fun photoLabels(bitmap: Bitmap): List<PhotoLabel> {
        return runCatching {
            val image = InputImage.fromBitmap(bitmap, 0)
            val labels = Tasks.await(sharedLabeler.process(image), 8, TimeUnit.SECONDS)
            labels.map { PhotoLabel(it.text, it.confidence) }
        }.getOrDefault(emptyList())
    }

    private fun loadTaxa(file: File): Pair<FloatArray, FloatArray>? {
        val all = file.readBytes()
        val layout = npyLayout(all.copyOf(minOf(all.size, 512))) ?: return null
        if (!layout.float32 || layout.rows != PlantCatalog.TAXA || layout.cols != PlantCatalog.DIM) return null
        val count = layout.rows * layout.cols
        if (all.size < layout.offset + count * 4) return null
        val buffer = ByteBuffer.wrap(all, layout.offset, count * 4).order(ByteOrder.LITTLE_ENDIAN)
        val flat = FloatArray(count)
        buffer.asFloatBuffer().get(flat)
        val norms = FloatArray(layout.rows)
        for (row in 0 until layout.rows) {
            var sum = 0.0
            val base = row * layout.cols
            for (index in 0 until layout.cols) {
                val value = flat[base + index].toDouble()
                sum += value * value
            }
            norms[row] = sqrt(sum).toFloat()
        }
        return flat to norms
    }

    private fun normalize(vector: FloatArray): FloatArray {
        var sum = 0.0
        for (value in vector) sum += value.toDouble() * value
        val norm = sqrt(sum)
        if (norm <= 0.0) return vector
        return FloatArray(vector.size) { (vector[it] / norm).toFloat() }
    }

    private fun decodeUpright(path: String): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
        val sampled = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val orientation = runCatching {
            ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
        }
        if (matrix.isIdentity) return sampled
        val turned = Bitmap.createBitmap(sampled, 0, 0, sampled.width, sampled.height, matrix, true)
        if (turned != sampled) sampled.recycle()
        return turned
    }

    private fun accept(partial: File, ready: File, file: PlantFile): TransferResult {
        val hash = sha256Hex(partial) ?: return TransferResult.Cancelled
        if (!sha256Matches(hash, file.sha256)) {
            partial.delete()
            return TransferResult.Mismatch
        }
        if (ready.exists() && !ready.delete()) return TransferResult.Interrupted
        if (!partial.renameTo(ready)) {
            partial.copyTo(ready, overwrite = true)
            partial.delete()
        }
        return TransferResult.Finished
    }

    private fun sha256Hex(file: File): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (!stopDownload) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        if (stopDownload) return null
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun open(url: String, offset: Long): HttpURLConnection {
        var current = url
        repeat(5) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 30_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "ArkMobile")
                if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
            }
            conn.connect()
            val code = conn.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val next = conn.getHeaderField("Location")
                conn.disconnect()
                if (next.isNullOrBlank()) return conn
                current = if (next.startsWith("http")) next else URL(URL(current), next).toString()
            } else {
                return conn
            }
        }
        return URL(current).openConnection() as HttpURLConnection
    }

    private companion object {
        val sharedLabeler by lazy {
            ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.4f).build())
        }
    }
}
