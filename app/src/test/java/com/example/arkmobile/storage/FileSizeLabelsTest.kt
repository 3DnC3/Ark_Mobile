package com.example.arkmobile.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class FileSizeLabelsTest {

    @Test
    fun unknownLabelsAreNotASize() {
        assertEquals(0L, FileSizeLabels.bytes("Shown when opened"))
        assertEquals(0L, FileSizeLabels.bytes("unknown"))
        assertEquals(0L, FileSizeLabels.bytes(""))
    }

    @Test
    fun parses1024BasedUnits() {
        assertEquals((26.7 * 1024.0 * 1024.0).toLong(), FileSizeLabels.bytes("26.7 MB"))
        assertEquals((4.9 * 1024.0 * 1024.0 * 1024.0).toLong(), FileSizeLabels.bytes("4.9 GB"))
        assertEquals((283.1 * 1024.0 * 1024.0).toLong(), FileSizeLabels.bytes("A file · 283.1 MB"))
    }
}
