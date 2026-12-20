package com.example.arkmobile.diagnose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurvivalDiagnosticsTest {

    @Test
    fun staysOffUntilTheSwitchIsOn() {
        assertFalse(SurvivalDiagnostics.isEnabled(compiledIn = true, preference = false))
        assertFalse(SurvivalDiagnostics.isEnabled(compiledIn = false, preference = true))
        assertTrue(SurvivalDiagnostics.isEnabled(compiledIn = true, preference = true))
    }

    @Test
    fun eventDropsQueryText() {
        val line = SurvivalDiagnostics.event(
            "search",
            mapOf(
                "ms" to "284",
                "status" to "HYBRID",
                "passages" to "6",
                "query" to "sample valve",
                "body" to "The sample valve note is a placeholder drill.",
            ),
        )
        assertEquals("search ms=284 status=HYBRID passages=6", line)
        assertFalse(line!!.contains("sample"))
        assertFalse(line.contains("valve"))
    }

    @Test
    fun exportRewritesAPoisonedLine() {
        val text = SurvivalDiagnostics.exportText(
            listOf("search ms=10 query=secret words status=HYBRID"),
        )
        assertTrue(text.contains("UNVALIDATED ESTIMATE"))
        assertTrue(text.contains("critical Recall@3 minimum=1.0"))
        assertTrue(text.contains("search ms=10 status=HYBRID"))
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("words"))
    }

    @Test
    fun criticalRecallStaysAtOne() {
        assertEquals(1.0, SurvivalDiagnostics.CRITICAL_RECALL_MIN, 0.0)
        assertTrue(SurvivalDiagnostics.header().contains("do-not-lower"))
    }

    @Test
    fun recallAt3MatchesTheHarnessRule() {
        assertEquals(1.0, RetrievalScore.at3(listOf(1L), listOf(1L, 2L, 3L)), 0.0)
        assertEquals(0.5, RetrievalScore.at3(listOf(1L, 2L), listOf(1L, 9L, 8L)), 0.0)
        assertEquals(0.0, RetrievalScore.at3(emptyList(), listOf(1L)), 0.0)
        val buckets = RetrievalScore.byBucket(
            listOf(
                RetrievalScore.Labeled("critical", listOf(1L), "placeholder alpha signal"),
                RetrievalScore.Labeled("general", listOf(4L), "placeholder column one"),
            ),
        ) { query -> if (query.contains("alpha")) listOf(1L) else listOf(9L) }
        assertEquals(listOf("critical", "general"), buckets.map { it.name })
        assertEquals(1.0, buckets[0].mean, 0.0)
        assertEquals(0.0, buckets[1].mean, 0.0)
        val rendered = buckets.joinToString(" ") { "${it.name}=${it.mean}" }
        assertFalse(rendered.contains("placeholder"))
    }

    @Test
    fun unknownKindIsDropped() {
        assertNull(SurvivalDiagnostics.event("note", mapOf("ms" to "1")))
    }
}
