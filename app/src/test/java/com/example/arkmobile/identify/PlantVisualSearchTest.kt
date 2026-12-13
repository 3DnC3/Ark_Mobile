package com.example.arkmobile.identify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataOutputStream
import java.io.File

class PlantVisualSearchTest {

    @Test
    fun cosineIdenticalOrthogonalOpposite() {
        val a = floatArrayOf(1f, 2f, 3f)
        assertEquals(1.0, VisualMath.cosine(a, a), 0.001)
        assertEquals(0.0, VisualMath.cosine(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 0.001)
        assertEquals(-1.0, VisualMath.cosine(a, floatArrayOf(-1f, -2f, -3f)), 0.001)
        assertEquals(0.0, VisualMath.cosine(FloatArray(0), a), 0.001)
        assertEquals(0.0, VisualMath.cosine(a, floatArrayOf(1f, 2f)), 0.001)
    }

    @Test
    fun indexRoundTripPreservesEntries() {
        val file = File.createTempFile("plant-index", ".bin")
        try {
            DataOutputStream(file.outputStream().buffered()).use { out ->
                out.writeUTF("plants/1/dandelion")
                out.writeUTF("Dandelion")
                out.writeInt(3)
                out.writeFloat(0.5f)
                out.writeFloat(0.5f)
                out.writeFloat(0.0f)
                out.writeUTF("plants/2/fern")
                out.writeUTF("Fern")
                out.writeInt(2)
                out.writeFloat(1f)
                out.writeFloat(0f)
            }
            val read = mutableListOf<Triple<String, String, FloatArray>>()
            PlantVisualSearch.readEntries(file) { path, title, vector ->
                read += Triple(path, title, vector)
            }
            assertEquals(2, read.size)
            assertEquals("plants/1/dandelion", read[0].first)
            assertEquals("Dandelion", read[0].second)
            assertTrue(read[0].third.contentEquals(floatArrayOf(0.5f, 0.5f, 0.0f)))
            assertEquals("Fern", read[1].second)
            // Cosine ranking sanity over the round-tripped vectors.
            assertTrue(
                VisualMath.cosine(floatArrayOf(0.5f, 0.5f, 0f), read[0].third) >
                    VisualMath.cosine(floatArrayOf(0.5f, 0.5f, 0f), read[1].third),
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun truncatedIndexTailIsIgnored() {
        val file = File.createTempFile("plant-index-trunc", ".bin")
        try {
            DataOutputStream(file.outputStream().buffered()).use { out ->
                out.writeUTF("plants/1/dandelion")
                out.writeUTF("Dandelion")
                out.writeInt(2)
                out.writeFloat(1f)
                out.writeFloat(0f)
                // Truncated second entry (interrupted append).
                out.writeUTF("plants/2/fern")
                out.writeInt(4)
                out.writeFloat(0.25f)
            }
            val read = mutableListOf<String>()
            PlantVisualSearch.readEntries(file) { path, _, _ -> read += path }
            assertEquals(listOf("plants/1/dandelion"), read)
        } finally {
            file.delete()
        }
    }

    @Test
    fun rankByGenusPrefersBestGenusAndCapsSpeciesPerGenus() {
        val candidates = listOf(
            VisualCandidate("a", "Tradescantia virginiana", 0.61),
            VisualCandidate("b", "Tradescantia spathacea", 0.60),
            VisualCandidate("c", "Tradescantia pallida", 0.59),
            VisualCandidate("d", "Phaenocoma prolifera", 0.58),
            VisualCandidate("e", "Phaenocoma ciliata", 0.57),
        )
        val ranked = VisualMath.rankByGenus(candidates, topK = 3)
        assertEquals(
            listOf("Tradescantia virginiana", "Tradescantia spathacea", "Phaenocoma prolifera"),
            ranked.map { it.title },
        )
        assertEquals("tradescantia", VisualMath.genusOf(ranked.first().title))
    }

    @Test
    fun rankByGenusRejectsEmptyInput() {
        assertTrue(VisualMath.rankByGenus(emptyList(), topK = 5).isEmpty())
        assertTrue(
            VisualMath.rankByGenus(listOf(VisualCandidate("a", "Dandelion", 0.9)), topK = 0).isEmpty(),
        )
    }

    @Test
    fun readEntriesReportsByteOffsetOfLastCompleteRecord() {
        val good = java.io.ByteArrayOutputStream()
        DataOutputStream(good).use { out ->
            out.writeUTF("plants/1/dandelion")
            out.writeUTF("Dandelion")
            out.writeInt(2)
            out.writeFloat(1f)
            out.writeFloat(0f)
        }
        val file = File.createTempFile("plant-index-offset", ".bin")
        try {
            DataOutputStream(file.outputStream().buffered()).use { out ->
                out.write(good.toByteArray())
                out.writeUTF("plants/2/fern")
                out.writeInt(4)
                out.writeFloat(0.25f)
            }
            val validBytes = PlantVisualSearch.readEntries(file) { _, _, _ -> }
            assertEquals(good.size().toLong(), validBytes)
        } finally {
            file.delete()
        }
    }
}
