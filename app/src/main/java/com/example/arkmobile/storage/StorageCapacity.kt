package com.example.arkmobile.storage

import android.os.StatFs
import java.io.File

/**
 * Storage capacity of one volume, in exact bytes (never display-rounded values).
 *
 * Mandatory 5% reserve: usable = available - (total * 0.05), floored at zero.
 * When the volume already holds less than the reserve, nothing more may be
 * downloaded to it.
 */
data class VolumeCapacity(
    val totalBytes: Long,
    val availableBytes: Long,
) {
    val reserveBytes: Long get() = StorageCapacity.reserveFor(totalBytes)
    val usableBytes: Long get() = (availableBytes - reserveBytes).coerceAtLeast(0L)
    val usedBytes: Long get() = (totalBytes - availableBytes).coerceAtLeast(0L)
    val belowReserve: Boolean get() = availableBytes < reserveBytes

    fun canFit(requiredBytes: Long): Boolean =
        requiredBytes >= 0L && requiredBytes <= usableBytes
}

object StorageCapacity {

    /** 5% of [totalBytes], computed without overflow for any realistic volume. */
    fun reserveFor(totalBytes: Long): Long {
        val total = totalBytes.coerceAtLeast(0L)
        return (total / 100L) * 5L + ((total % 100L) * 5L) / 100L
    }

    fun of(totalBytes: Long, availableBytes: Long): VolumeCapacity =
        VolumeCapacity(totalBytes.coerceAtLeast(0L), availableBytes.coerceAtLeast(0L))

    /**
     * Bytes still needed to finish a file of [fileSizeBytes] when
     * [partialBytes] are already on disk (and already counted in the volume's
     * available space). An unknown file size (<= 0) needs its HEAD size first,
     * so it reports Long.MAX_VALUE: it can never be judged to fit.
     */
    fun requiredNow(fileSizeBytes: Long, partialBytes: Long): Long {
        if (fileSizeBytes <= 0L) return Long.MAX_VALUE
        return (fileSizeBytes - partialBytes.coerceAtLeast(0L)).coerceAtLeast(0L)
    }

    /** True when the sum of [requiredBytes] fits (overflow-safe). */
    fun fitsAll(capacity: VolumeCapacity, requiredBytes: Collection<Long>): Boolean {
        var sum = 0L
        for (needed in requiredBytes) {
            if (needed < 0L) return false
            if (needed > capacity.usableBytes - sum) return false
            sum += needed
        }
        return true
    }

    /** Sum of [requiredBytes], saturating at Long.MAX_VALUE on overflow. */
    fun totalRequired(requiredBytes: Collection<Long>): Long {
        var sum = 0L
        for (needed in requiredBytes) {
            if (needed < 0L || needed > Long.MAX_VALUE - sum) return Long.MAX_VALUE
            sum += needed
        }
        return sum
    }

    /** Actual capacity of the volume containing [directory], via StatFs. */
    fun forDirectory(directory: File): VolumeCapacity? {
        return try {
            val stat = StatFs(directory.absolutePath)
            of(stat.totalBytes, stat.availableBytes)
        } catch (_: Exception) {
            null
        }
    }
}
