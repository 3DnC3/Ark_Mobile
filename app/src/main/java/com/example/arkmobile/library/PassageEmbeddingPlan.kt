package com.example.arkmobile.library

import com.example.arkmobile.pack.EmbedderContract
import com.example.arkmobile.pack.VectorMath
import kotlin.random.Random

/**
 * Offline embedding rules for passages already stored in the document index.
 *
 * Vectors use the installed bge-small-en-v1.5 model. A vector from any other
 * model is ignored. Keyword completion and embedding completion are separate:
 * a source stays pending until each of its passages has a vector or has used
 * up its attempts. Search scans every vector while the collection is small,
 * and probes a fixed hyperplane bucket once it is larger.
 */
internal object PassageEmbeddingPlan {

    const val CHARGING_PASSAGES = 24
    const val BATTERY_PASSAGES = 6
    const val EXACT_SCAN_LIMIT = 8_000
    const val MAX_ATTEMPTS = 3
    const val BUCKETS = 256

    const val MODEL_NAME = EmbedderContract.MODEL_NAME
    const val MODEL_VERSION = EmbedderContract.MODEL_VERSION
    const val DIMENSION = EmbedderContract.DIMENSION

    fun batchLimit(charging: Boolean): Int =
        if (charging) CHARGING_PASSAGES else BATTERY_PASSAGES

    /** True when [scope] is an archive prefix rather than one document path. */
    fun isPrefix(scope: String): Boolean = scope.endsWith("/")

    fun inScope(scope: String, relativePath: String): Boolean =
        if (isPrefix(scope)) relativePath.startsWith(scope) else relativePath == scope

    fun passageText(sectionTitle: String?, body: String): String {
        val heading = sectionTitle?.trim().orEmpty()
        val text = body.trim()
        if (heading.isEmpty()) return text
        if (text.isEmpty()) return heading
        return heading + "\n" + text
    }

    /**
     * Unit-length vector for the installed model. Null when the model output
     * is missing, the wrong length, or not a finite unit vector.
     */
    fun accept(values: FloatArray?): FloatArray? {
        if (values == null || values.size != DIMENSION) return null
        if (values.any { !it.isFinite() }) return null
        val normal = VectorMath.l2Normalize(values)
        if (normal.any { !it.isFinite() }) return null
        var energy = 0.0
        for (value in normal) energy += value.toDouble() * value.toDouble()
        if (energy < 0.5) return null
        return normal
    }

    fun compatible(modelName: String, modelVersion: String, dimension: Int): Boolean =
        modelName == MODEL_NAME && modelVersion == MODEL_VERSION && dimension == DIMENSION

    /** Little-endian float32, the same layout as a manual-pack vector. */
    fun pack(values: FloatArray): ByteArray {
        val bytes = ByteArray(values.size * 4)
        for (index in values.indices) {
            val bits = values[index].toRawBits()
            bytes[index * 4] = bits.toByte()
            bytes[index * 4 + 1] = (bits shr 8).toByte()
            bytes[index * 4 + 2] = (bits shr 16).toByte()
            bytes[index * 4 + 3] = (bits shr 24).toByte()
        }
        return bytes
    }

    fun unpack(bytes: ByteArray): FloatArray? {
        if (bytes.size != DIMENSION * 4) return null
        val values = FloatArray(DIMENSION)
        for (index in values.indices) {
            val bits = (bytes[index * 4].toInt() and 0xFF) or
                ((bytes[index * 4 + 1].toInt() and 0xFF) shl 8) or
                ((bytes[index * 4 + 2].toInt() and 0xFF) shl 16) or
                ((bytes[index * 4 + 3].toInt() and 0xFF) shl 24)
            values[index] = Float.fromBits(bits)
        }
        return accept(values)
    }

    /** 8-bit hyperplane bucket. The planes are fixed so a stored bucket stays valid. */
    fun bucket(values: FloatArray): Int {
        var bits = 0
        for (plane in PLANES.indices) {
            val row = PLANES[plane]
            val width = minOf(values.size, row.size)
            var sum = 0.0
            for (index in 0 until width) sum += values[index].toDouble() * row[index]
            if (sum >= 0.0) bits = bits or (1 shl plane)
        }
        return bits
    }

    /** The vector's bucket and the eight buckets one bit away. */
    fun probe(bucket: Int): IntArray {
        val near = IntArray(9)
        near[0] = bucket and (BUCKETS - 1)
        for (bit in 0 until 8) near[bit + 1] = near[0] xor (1 shl bit)
        return near
    }

    /**
     * Highest cosine first. Vectors from another model are left out.
     * At or below [exactCeiling] every compatible vector is scored. Above that,
     * only the probed buckets are scored.
     */
    fun rank(
        query: FloatArray,
        rows: List<StoredVector>,
        limit: Int,
        exactCeiling: Int = EXACT_SCAN_LIMIT,
    ): List<VectorHit> {
        if (limit <= 0 || query.size != DIMENSION) return emptyList()
        val compatible = rows.filter {
            compatible(it.modelName, it.modelVersion, it.values.size) && accept(it.values) != null
        }
        val pool = if (compatible.size <= exactCeiling) {
            compatible
        } else {
            val wanted = probe(bucket(query)).toSet()
            compatible.filter { it.bucket in wanted }
        }
        return pool
            .map { row -> VectorHit(row.passageId, row.relativePath, VectorMath.dot(query, row.values)) }
            .sortedWith(compareByDescending<VectorHit> { it.score }.thenBy { it.passageId })
            .take(limit)
    }

    private val PLANES: Array<DoubleArray> = Array(8) { plane ->
        val random = Random(0xB6E15L + plane)
        DoubleArray(DIMENSION) { random.nextDouble() - 0.5 }
    }
}

internal data class EmbeddingPassage(
    val passageId: Long,
    val relativePath: String,
    val text: String,
    val attempts: Int,
)

internal data class StoredVector(
    val passageId: Long,
    val relativePath: String,
    val modelName: String,
    val modelVersion: String,
    val values: FloatArray,
    val bucket: Int,
)

internal data class VectorHit(
    val passageId: Long,
    val relativePath: String,
    val score: Double,
)

internal data class EmbeddingBatch(
    val job: IndexJob,
    val embedded: Int,
    val failed: Int,
    val remaining: Int,
)
