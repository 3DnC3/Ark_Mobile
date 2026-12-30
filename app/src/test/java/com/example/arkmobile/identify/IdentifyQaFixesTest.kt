package com.example.arkmobile.identify

import com.example.arkmobile.LabelScore
import com.example.arkmobile.ai.resource.OperatingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class IdentifyQaFixesTest {

    @Test
    fun bioClipSessionIsReleasedOnlyWhenMemoryIsTight() {
        assertFalse(releaseCachedBioClip(OperatingMode.PERFORMANCE))
        assertFalse(releaseCachedBioClip(OperatingMode.BALANCED))
        assertFalse(releaseCachedBioClip(OperatingMode.BATTERY_SAVER))
        assertTrue(releaseCachedBioClip(OperatingMode.LOW_MEMORY))
        assertTrue(releaseCachedBioClip(OperatingMode.EMERGENCY))
    }

    @Test
    fun reusedMlKitLabelsDoNotNeedAnotherInference() {
        val named = descriptionFromLabels(listOf(LabelScore("Dandelion", 0.91f)))
        assertEquals("Dandelion", named?.name)
        assertEquals(DescriberSource.ML_LABELS, named?.source)
        assertNull(descriptionFromLabels(listOf(LabelScore("Plant", 0.95f))))
        assertNull(descriptionFromLabels(emptyList()))
    }

    @Test
    fun failedOrEmptyCapturesAreDeletedAndAcceptedPhotosAreKept() {
        val root = File(System.getProperty("java.io.tmpdir"), "ark-capture-" + System.nanoTime())
        val identify = File(root, "identify")
        assertTrue(identify.mkdirs())
        try {
            val empty = File(identify, "capture_empty.jpg")
            assertTrue(empty.createNewFile())
            deleteUnusableCapture(empty.absolutePath, root, accepted = false)
            assertFalse(empty.exists())

            val failed = File(identify, "capture_failed.jpg")
            failed.writeBytes(byteArrayOf(1, 2, 3))
            deleteUnusableCapture(failed.absolutePath, root, accepted = false)
            assertFalse(failed.exists())

            val kept = File(identify, "capture_kept.jpg")
            kept.writeBytes(byteArrayOf(9, 9))
            deleteUnusableCapture(kept.absolutePath, root, accepted = true)
            assertTrue(kept.isFile)
            assertEquals(2, kept.length())

            val outside = File(root, "history.jpg")
            assertTrue(outside.createNewFile())
            deleteUnusableCapture(outside.absolutePath, root, accepted = false)
            assertTrue(outside.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
