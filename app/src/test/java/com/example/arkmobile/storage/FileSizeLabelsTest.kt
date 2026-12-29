package com.example.arkmobile.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileSizeLabelsTest {

    @Test
    fun unknownLabelsAreNotASize() {
        assertEquals(0L, FileSizeLabels.upperBoundBytes("Shown when opened"))
        assertEquals(0L, FileSizeLabels.upperBoundBytes("unknown"))
        assertEquals(0L, FileSizeLabels.upperBoundBytes(""))
    }

    @Test
    fun parses1024BasedUnits() {
        assertEquals(
            kotlin.math.ceil((26.7 + 0.05) * 1024.0 * 1024.0).toLong(),
            FileSizeLabels.upperBoundBytes("26.7 MB"),
        )
        assertEquals(
            kotlin.math.ceil((4.9 + 0.05) * 1024.0 * 1024.0 * 1024.0).toLong(),
            FileSizeLabels.upperBoundBytes("4.9 GB"),
        )
        assertEquals(
            kotlin.math.ceil((283.1 + 0.05) * 1024.0 * 1024.0).toLong(),
            FileSizeLabels.upperBoundBytes("A file · 283.1 MB"),
        )
    }

    @Test
    fun upperBoundCoversTheRoundedInterval() {
        val onePointSix = FileSizeLabels.upperBoundBytes("1.6 MB")
        // A 1.6 MB label covers roughly 1.55 to 1.65 MiB; the real
        // Survival Codex PDF (1,675,372 bytes) falls inside that interval.
        assertEquals(kotlin.math.ceil(1.65 * 1024.0 * 1024.0).toLong(), onePointSix)
        assertTrue(onePointSix >= 1_675_372L)
        assertEquals(550_400L, FileSizeLabels.upperBoundBytes("537 KB"))
    }
}
