package com.example.arkmobile.shared.identify

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlantScoringTest {
    private fun rank(embedding: FloatArray, taxa: FloatArray, norms: FloatArray, labels: List<String>, topK: Int = 5) =
        rankPlants(embedding, taxa, norms, labels, dim = 2, topK = topK)

    @Test
    fun rankOrdersByCosine() {
        val result = rank(
            floatArrayOf(1f, 0f),
            floatArrayOf(1f, 0f, 0f, 1f, 0.6f, 0.8f),
            floatArrayOf(1f, 1f, 1f),
            listOf("Alpha one", "Beta two", "Gamma three"),
            topK = 2,
        )
        assertEquals(listOf("Alpha one", "Gamma three"), result.map { it.label })
        assertTrue(abs(result[0].similarity - 1f) < 0.0001f)
        assertTrue(abs(result[1].similarity - 0.6f) < 0.0001f)
    }

    @Test
    fun rankRejectsABadShape() {
        val labels = listOf("Alpha one")
        assertTrue(rank(floatArrayOf(1f), floatArrayOf(1f, 0f), floatArrayOf(1f), labels).isEmpty())
        assertTrue(rank(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f, 0f), floatArrayOf(1f), labels).isEmpty())
        assertTrue(rank(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f), emptyList()).isEmpty())
    }

    @Test
    fun acceptanceNeedsCorroboration() {
        val candidates = listOf(
            PlantCandidate("Hypochaeris radicata", 0.60f),
            PlantCandidate("Taraxacum officinale", 0.59f),
        )
        assertTrue(plantAccepted(candidates, listOf("Taraxacum officinale — Dandelion"), false, false))
        assertFalse(plantAccepted(candidates, listOf("Pilea microphylla — Rockweed"), false, false))
        val clear = listOf(
            PlantCandidate("Taraxacum officinale", 0.62f),
            PlantCandidate("Hypochaeris radicata", 0.60f),
        )
        assertTrue(plantAccepted(clear, emptyList(), mlPlantLike = true, mlNonPlantVeto = false))
        val tight = listOf(
            PlantCandidate("Taraxacum officinale", 0.62f),
            PlantCandidate("Hypochaeris radicata", 0.615f),
        )
        assertFalse(plantAccepted(tight, emptyList(), true, false))
        assertFalse(plantAccepted(clear, emptyList(), false, false))
        assertFalse(
            plantAccepted(
                listOf(PlantCandidate("Taraxacum officinale", 0.62f)),
                listOf("Taraxacum officinale — Dandelion"),
                true,
                true,
            ),
        )
    }

    @Test
    fun labelsAndReplyStayCautious() {
        assertTrue(plantLike(listOf(PhotoLabel("Flower", 0.9f))))
        assertFalse(plantLike(listOf(PhotoLabel("Flower", 0.5f))))
        assertTrue(nonPlantVeto(listOf(PhotoLabel("Tablet", 0.95f))))
        assertTrue(nonPlantVeto(listOf(PhotoLabel("Dog", 0.95f))))
        assertFalse(nonPlantVeto(listOf(PhotoLabel("Flower", 0.95f))))
        assertFalse(nonPlantVeto(listOf(PhotoLabel("Person", 0.96f))))
        assertFalse(nonPlantVeto(listOf(PhotoLabel("Bottle", 0.91f))))
        assertFalse(nonPlantVeto(listOf(PhotoLabel("Hand", 0.88f))))
        val reply = plantReply(listOf(PlantCandidate("Taraxacum officinale", 0.62f)), accepted = false)
        assertTrue(reply.startsWith("Not confirmed."))
        assertTrue(reply.contains("not an identification"))
        val named = plantReply(listOf(PlantCandidate("Taraxacum officinale", 0.62f)), accepted = true)
        assertTrue(named.contains("Taraxacum officinale"))
        assertTrue(named.contains("not an edibility"))
    }

    @Test
    fun npyHeaderAndScientificNames() {
        val dict = "{'descr': '<f4', 'fortran_order': False, 'shape': (4271, 1024), }"
        val header = dict.padEnd(117, ' ') + "\n"
        assertEquals(118, header.length)
        val bytes = ByteArray(10 + header.length)
        bytes[0] = 0x93.toByte()
        "NUMPY".encodeToByteArray().copyInto(bytes, 1)
        bytes[6] = 1
        bytes[8] = (header.length and 0xFF).toByte()
        bytes[9] = ((header.length shr 8) and 0xFF).toByte()
        header.encodeToByteArray().copyInto(bytes, 10)
        val layout = npyLayout(bytes)
        assertEquals(true, layout?.float32)
        assertEquals(4271, layout?.rows)
        assertEquals(1024, layout?.cols)
        assertEquals(128, layout?.offset)
        assertEquals(listOf("Abies alba"), scientificNames("{\"scientific\": \"Abies alba\", \"common\": null}"))
    }
}
