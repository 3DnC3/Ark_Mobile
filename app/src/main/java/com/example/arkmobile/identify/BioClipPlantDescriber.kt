package com.example.arkmobile.identify

import android.content.Context
import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.example.arkmobile.PhotoBitmaps
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import timber.log.Timber
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Primary plant identifier: BioCLIP 2.5 Mobile (FastViT student distilled
 * from BioCLIP 2.5 Huge, MIT) running fully on-device via ONNX Runtime.
 *
 * The bundled fp32 ONNX embeds a photo into the teacher's 1024-d joint
 * image/text space (input `[1,3,224,224]` RGB floats in 0..1 with
 * normalization folded into the graph; output is a unit embedding).
 * The fp16 export is deliberately not shipped: on ARM ONNX Runtime its
 * embeddings diverge from desktop (measured on-device; see
 * [IdentifyConfig]).
 * Species candidates come from a single cosine scan over the bundled
 * taxa table — precomputed BioCLIP text embeddings for 4,271 plant
 * species — so no text encoder ships or runs on the phone.
 *
 * Returns an empty list when anything is unavailable (model asset
 * missing, ONNX Runtime/native load failure, undecodable photo): the
 * caller then falls back to the legacy describers. Results are only
 * *candidates* — acceptance and confidence are decided by
 * [BioClipScoring.accepted] and the existing IdentifyScoring tiers, and
 * the names feed the normal hybrid library search.
 */
class BioClipPlantDescriber(context: Context) {

    private val appContext = context.applicationContext

    // The ONNX session and the dequantized taxa table are rebuilt per photo
    // in the old code (seconds of setup per tap). Both are immutable for the
    // process lifetime, so they are loaded once and shared.
    private val cacheLock = Any()
    private var cachedSession: Pair<File, OrtSession>? = null
    private var cachedTaxa: TaxaTable? = null
    private var taxaUnavailable = false

    suspend fun classify(photoPath: String): List<BioClipCandidate> =
        withContext(Dispatchers.IO) {
            try {
                classifyCatching(photoPath)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            } catch (_: LinkageError) {
                emptyList()
            }
        }

    private fun classifyCatching(photoPath: String): List<BioClipCandidate> {
        val bitmap = PhotoBitmaps.decodeUpright(photoPath, 512) ?: run {
            IdentifyLog.write(appContext, "bioclip: undecodable photo $photoPath")
            return emptyList()
        }
        try {
            val embedding = embed(bitmap) ?: return emptyList()
            if (embedding.size >= 4) {
                IdentifyLog.write(
                    appContext,
                    "bioclip embedding0=${embedding[0]} ${embedding[1]} ${embedding[2]} ${embedding[3]}",
                )
            }
            val taxa = taxaTable() ?: return emptyList()
            val candidates = BioClipScoring.rank(
                embedding = embedding,
                taxaFlat = taxa.flat,
                taxaNorms = taxa.norms,
                labels = taxa.labels,
                dim = IdentifyConfig.BIOCLIP_EMBEDDING_DIM,
                topK = IdentifyConfig.BIOCLIP_TOP_K,
            )
            IdentifyLog.write(
                appContext,
                "bioclip candidates=" + candidates.joinToString {
                    "${it.label}@${"%.3f".format(it.similarity)}"
                },
            )
            return candidates
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            IdentifyLog.write(appContext, "bioclip failed: ${e.message}")
            Timber.tag(TAG).w(e, "BioCLIP classify failed")
            return emptyList()
        } finally {
            bitmap.recycle()
        }
    }

    /** One ONNX inference. The session is created once per model file and
     *  reused; it is never closed, matching the process-wide embedder in
     *  PlantVisualSearch (OrtSession is thread-safe). */
    private fun embed(source: Bitmap): FloatArray? {
        val size = IdentifyConfig.BIOCLIP_INPUT_SIZE
        val scaled = if (source.width == size && source.height == size) {
            source
        } else {
            source.scale(size, size, true)
        }
        try {
            val pixels = IntArray(size * size)
            scaled.getPixels(pixels, 0, size, 0, 0, size, size)
            val input = FloatArray(3 * size * size)
            val plane = size * size
            for (i in pixels.indices) {
                val px = pixels[i]
                input[i] = ((px shr 16) and 0xFF) / 255f
                input[plane + i] = ((px shr 8) and 0xFF) / 255f
                input[2 * plane + i] = (px and 0xFF) / 255f
            }
            val modelFile = ensureModelFile() ?: run {
                IdentifyLog.write(appContext, "bioclip: model asset copy failed")
                return null
            }
            val session = sessionFor(modelFile) ?: return null
            val env = OrtEnvironment.getEnvironment()
            OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(input),
                longArrayOf(1, 3, size.toLong(), size.toLong()),
            ).use { tensor ->
                session.run(mapOf(INPUT_NAME to tensor)).use { result ->
                    val output = (result[0] as OnnxTensor).floatBuffer
                    val embedding = FloatArray(IdentifyConfig.BIOCLIP_EMBEDDING_DIM)
                    output.rewind()
                    output.get(embedding)
                    return normalize(embedding)
                }
            }
        } finally {
            if (scaled !== source) scaled.recycle()
        }
    }

    /** Embeds one bitmap with the shared session; used by the visual index. */
    internal fun embedBitmap(source: Bitmap): FloatArray? = embed(source)

    /**
     * Test-time augmentation for the query photo: averages the embeddings of
     * centered views at 100%, 75% and 50% of the short side, then
     * renormalizes. More robust to framing than a single center view.
     */
    internal fun embedMultiCrop(source: Bitmap): FloatArray? {
        val shortest = minOf(source.width, source.height)
        val sides = listOf(1.0f, 0.75f, 0.5f)
            .map { (shortest * it).toInt().coerceAtLeast(1) }
            .distinct()
        val sum = FloatArray(IdentifyConfig.BIOCLIP_EMBEDDING_DIM)
        var count = 0
        for (side in sides) {
            val x = (source.width - side) / 2
            val y = (source.height - side) / 2
            val crop = if (side == source.width && side == source.height) {
                source
            } else {
                Bitmap.createBitmap(source, x, y, side, side)
            }
            val vector = try {
                embed(crop)
            } finally {
                if (crop !== source) crop.recycle()
            } ?: continue
            if (vector.size != sum.size) continue
            for (i in sum.indices) sum[i] += vector[i]
            count++
        }
        if (count == 0) return null
        return normalize(sum)
    }

    private fun sessionFor(modelFile: File): OrtSession? {
        synchronized(cacheLock) {
            val cached = cachedSession
            if (cached != null && cached.first == modelFile) return cached.second
            return runCatching {
                val env = OrtEnvironment.getEnvironment()
                val session = OrtSession.SessionOptions().use { options ->
                    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    env.createSession(modelFile.absolutePath, options)
                }
                cachedSession = modelFile to session
                session
            }.onFailure {
                IdentifyLog.write(appContext, "bioclip: session failed ${it.message}")
            }.getOrNull()
        }
    }

    /** Releases the cached ONNX session to reclaim RAM under memory pressure.
     *  Safe to call repeatedly; the next inference reloads lazily if needed. */
    fun releaseSession() {
        synchronized(cacheLock) {
            runCatching { cachedSession?.second?.close() }
            cachedSession = null
        }
    }

    /** The taxa table is ~17 MB of floats; it was re-read and dequantized
     *  from the asset on every photo. Bundled assets cannot change at
     *  runtime, so a load failure is remembered too. */
    private fun taxaTable(): TaxaTable? {
        synchronized(cacheLock) {
            cachedTaxa?.let { return it }
            if (taxaUnavailable) return null
            val loaded = loadTaxa()
            if (loaded == null) {
                taxaUnavailable = true
            } else {
                cachedTaxa = loaded
            }
            return loaded
        }
    }

    private fun normalize(vector: FloatArray): FloatArray {
        var sum = 0.0
        for (value in vector) sum += value.toDouble() * value
        val norm = sqrt(sum)
        if (norm <= 0.0) return vector
        return FloatArray(vector.size) { (vector[it] / norm).toFloat() }
    }

    /** Copies the bundled ONNX model into the models dir once (returns
     *  null when the asset is missing or the copy is the wrong size). */
    private fun ensureModelFile(): File? {
        val target = IdentifyConfig.bioClipModelFile(appContext)
        if (target.isFile && target.length() == IdentifyConfig.BIOCLIP_MODEL_SIZE_BYTES) {
            return target
        }
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        val copied = runCatching {
            appContext.assets.open(IdentifyConfig.BIOCLIP_MODEL_ASSET).use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
        }.isSuccess
        if (!copied || tmp.length() != IdentifyConfig.BIOCLIP_MODEL_SIZE_BYTES) {
            tmp.delete()
            return null
        }
        if (target.exists()) target.delete()
        return if (tmp.renameTo(target)) target else null
    }

    private class TaxaTable(val flat: FloatArray, val norms: FloatArray, val labels: List<String>)

    /** Loads and dequantizes the fp16 taxa table plus its labels.
     *  Returns null on any shape/label mismatch (assets are bundled, so
     *  a mismatch means a broken build, and candidates must not be
     *  invented from misaligned rows). */
    private fun loadTaxa(): TaxaTable? {
        val dim = IdentifyConfig.BIOCLIP_EMBEDDING_DIM
        val count = IdentifyConfig.BIOCLIP_TAXA_COUNT
        val bytes = appContext.assets.open(IdentifyConfig.BIOCLIP_TAXA_ASSET).use { it.readBytes() }
        if (bytes.size != count * dim * 2) {
            IdentifyLog.write(appContext, "bioclip: taxa table size ${bytes.size} != ${count * dim * 2}")
            return null
        }
        val shorts = ShortArray(count * dim)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
        val flat = FloatArray(count * dim)
        for (i in shorts.indices) flat[i] = halfToFloat(shorts[i])
        val labels = loadLabels() ?: return null
        if (labels.size != count) {
            IdentifyLog.write(appContext, "bioclip: ${labels.size} labels != $count taxa rows")
            return null
        }
        val norms = FloatArray(count)
        for (row in 0 until count) {
            var sum = 0.0
            val base = row * dim
            for (i in 0 until dim) {
                val v = flat[base + i].toDouble()
                sum += v * v
            }
            norms[row] = sqrt(sum).toFloat()
        }
        return TaxaTable(flat, norms, labels)
    }

    private fun loadLabels(): List<String>? = runCatching {
        val raw = appContext.assets.open(IdentifyConfig.BIOCLIP_LABELS_ASSET)
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        val array = JSONArray(raw)
        List(array.length()) { index -> array.optJSONObject(index)?.optString("scientific").orEmpty() }
    }.getOrNull()

    /** IEEE-754 half-precision to float (table values are normal-range
     *  embeddings; subnormals handled for completeness). */
    private fun halfToFloat(half: Short): Float {
        val bits = half.toInt() and 0xFFFF
        val sign = (bits shr 15) and 1
        val exp = (bits shr 10) and 0x1F
        val frac = bits and 0x3FF
        val magnitude = when (exp) {
            0 -> frac * 2.0.pow(-24)
            31 -> if (frac == 0) Double.POSITIVE_INFINITY else Double.NaN
            else -> (1.0 + frac / 1024.0) * 2.0.pow(exp - 15)
        }
        return (if (sign == 1) -magnitude else magnitude).toFloat()
    }

    private companion object {
        const val TAG = "ArkIdentify"
        const val INPUT_NAME = "image"
    }
}
