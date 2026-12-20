package com.example.arkmobile.identify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlantCandidateRankingTest {

    private val leader = BioClipCandidate("Taraxacum officinale", 0.66f)
    private val runner = BioClipCandidate("Hypochaeris radicata", 0.64f)
    private val third = BioClipCandidate("Sonchus oleraceus", 0.61f)

    @Test
    fun articleForALowerCandidateDoesNotReplaceTheLeader() {
        val candidates = listOf(leader, runner, third)
        assertEquals(
            "Taraxacum officinale",
            PlantCandidateRanking.displayedSpecies(leader.label, runner.label),
        )
        assertFalse(PlantCandidateRanking.mayAdoptRound(leader.label, runner.label))
        assertTrue(PlantCandidateRanking.mayAdoptRound(leader.label, leader.label))
        val alternatives = PlantCandidateRanking.alternatives(
            candidates,
            displayedName = leader.label,
            articles = listOf(runner.label to "edibleplantdb.zim · Hypochaeris radicata — Catsear"),
        )
        assertEquals(listOf(runner.label, third.label), alternatives.map { it.label })
        assertEquals(listOf(0.64f, 0.61f), alternatives.map { it.score })
        assertEquals("edibleplantdb.zim · Hypochaeris radicata — Catsear", alternatives[0].source)
        assertNull(alternatives[1].source)
        assertTrue(alternatives.none { it.label == leader.label })
    }

    @Test
    fun plausibleCandidatesStayVisibleInTheOriginalOrder() {
        val alternatives = PlantCandidateRanking.alternatives(
            listOf(leader, runner, third),
            displayedName = leader.label,
            articles = listOf(runner.label to "edibleplantdb.zim · Hypochaeris radicata"),
        )
        val note = PlantCandidateRanking.alternativesNote(alternatives)
        assertTrue(note!!.startsWith("Other candidates in the original ranking."))
        assertTrue(note.contains("does not confirm the identification."))
        assertTrue(note.indexOf(runner.label) < note.indexOf(third.label))
        assertTrue(note.contains("0.64"))
        assertTrue(note.contains("0.61"))
        assertTrue(note.contains("edibleplantdb.zim · Hypochaeris radicata"))
        assertTrue(note.contains("no plant-archive article."))
        assertFalse(note.contains("Taraxacum officinale"))
    }

    @Test
    fun genusRoundIsNotAdoptedAsTheSpecies() {
        assertFalse(PlantCandidateRanking.mayAdoptRound("Taraxacum officinale", "Taraxacum sp."))
        assertFalse(PlantCandidateRanking.mayAdoptRound("Taraxacum officinale", "Taraxacum"))
    }
}
