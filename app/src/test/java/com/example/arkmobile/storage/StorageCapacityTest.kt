package com.example.arkmobile.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageCapacityTest {

    @Test
    fun reserveIsFivePercentOfTotalInExactBytes() {
        assertEquals(50L, StorageCapacity.reserveFor(1_000L))
        assertEquals(51L, StorageCapacity.reserveFor(1_030L))
        assertEquals(0L, StorageCapacity.reserveFor(0L))
        assertEquals(0L, StorageCapacity.reserveFor(-5_000L))
        // 256 GiB total -> 12.8 GiB reserve (256 * 5 / 100 GiB), integer bytes.
        val gib = 1_073_741_824L
        assertEquals((256 * gib * 5) / 100, StorageCapacity.reserveFor(256 * gib))
    }

    @Test
    fun usableIsAvailableMinusReserve() {
        val gib = 1_073_741_824L
        val capacity = VolumeCapacity(totalBytes = 256 * gib, availableBytes = 80 * gib)
        assertEquals(80 * gib - (256 * gib * 5) / 100, capacity.usableBytes)
        assertTrue(capacity.canFit(60 * gib))
        assertFalse(capacity.canFit(70 * gib))
        assertFalse(capacity.belowReserve)
    }

    @Test
    fun belowReserveVolumeAllowsNothing() {
        val capacity = VolumeCapacity(totalBytes = 1_000L, availableBytes = 40L)
        assertEquals(50L, capacity.reserveBytes)
        assertEquals(0L, capacity.usableBytes)
        assertTrue(capacity.belowReserve)
        assertFalse(capacity.canFit(1L))
        assertTrue(capacity.canFit(0L))
    }

    @Test
    fun requiredNowCountsOnlyBytesStillMissing() {
        assertEquals(600L, StorageCapacity.requiredNow(1_000L, 400L))
        assertEquals(0L, StorageCapacity.requiredNow(1_000L, 1_000L))
        assertEquals(0L, StorageCapacity.requiredNow(1_000L, 1_500L))
        assertEquals(Long.MAX_VALUE, StorageCapacity.requiredNow(0L, 0L))
        assertEquals(Long.MAX_VALUE, StorageCapacity.requiredNow(-1L, 0L))
    }

    @Test
    fun combinedSelectionMustFitTogether() {
        val capacity = VolumeCapacity(totalBytes = 1_000L, availableBytes = 200L) // usable 150
        assertTrue(StorageCapacity.fitsAll(capacity, listOf(100L, 50L)))
        assertFalse(StorageCapacity.fitsAll(capacity, listOf(100L, 51L)))
        assertFalse(StorageCapacity.fitsAll(capacity, listOf(Long.MAX_VALUE)))
        assertEquals(150L, StorageCapacity.totalRequired(listOf(100L, 50L)))
        assertEquals(Long.MAX_VALUE, StorageCapacity.totalRequired(listOf(Long.MAX_VALUE, 1L)))
    }

    @Test
    fun negativeInputsAreClamped() {
        val capacity = StorageCapacity.of(-1L, -1L)
        assertEquals(0L, capacity.totalBytes)
        assertEquals(0L, capacity.availableBytes)
        assertEquals(0L, capacity.usedBytes)
        assertFalse(capacity.canFit(-1L))
    }
}
