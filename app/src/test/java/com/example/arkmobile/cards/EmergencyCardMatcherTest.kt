package com.example.arkmobile.cards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EmergencyCardMatcherTest {

    private val cards = listOf(
        card("placeholder-alpha", "placeholder alpha", "alpha card"),
        card("placeholder-bravo", "placeholder bravo", "bravo card"),
        card("placeholder-charlie", "placeholder charlie", "charlie card"),
    )

    private val synonyms = mapOf(
        "placeholder alpha" to listOf("sample alpha", "alpha drill"),
        "placeholder bravo" to listOf("sample bravo", "shared sample"),
        "placeholder charlie" to listOf("sample charlie", "shared sample"),
    )

    @Test
    fun exactPhraseMatchesOneCard() {
        val hits = EmergencyCardMatcher.match("placeholder alpha", cards, synonyms)
        assertEquals(listOf("placeholder-alpha"), hits.map { it.id })
    }

    @Test
    fun synonymMatchesTheSameCard() {
        val hits = EmergencyCardMatcher.match("alpha drill", cards, synonyms)
        assertEquals(listOf("placeholder-alpha"), hits.map { it.id })
    }

    @Test
    fun ambiguousPhraseShowsEveryCardThatSharesIt() {
        val hits = EmergencyCardMatcher.match("shared sample", cards, synonyms)
        assertEquals(listOf("placeholder-bravo", "placeholder-charlie"), hits.map { it.id })
    }

    @Test
    fun unrelatedWordsMatchNothing() {
        assertTrue(EmergencyCardMatcher.match("weather forecast", cards, synonyms).isEmpty())
    }

    @Test
    fun blankQueryShowsTheWholeIndex() {
        assertEquals(cards.map { it.id }, EmergencyCardMatcher.match("  ", cards, synonyms).map { it.id })
    }

    @Test
    fun placeholdersStayOutOfAReleaseLoad() {
        val text = File("src/debug/assets/emergency_cards.json").readText()
        val debugCards = EmergencyCardLoader.load(text, allowPlaceholders = true)
        val releaseCards = EmergencyCardLoader.load(text, allowPlaceholders = false)
        assertEquals(3, debugCards.size)
        assertTrue(debugCards.all { it.placeholder })
        assertTrue(releaseCards.isEmpty())
    }

    @Test
    fun releaseAssetsDoNotContainPlaceholderCards() {
        val roots = listOf(File("src/main/assets"), File("src/release/assets"))
        val marker = Regex(""""placeholder"\s*:\s*true""")
        val offenders = roots.flatMap { root ->
            if (!root.isDirectory) emptyList()
            else root.walkTopDown().filter { it.isFile }.filter { marker.containsMatchIn(it.readText()) }.toList()
        }
        assertTrue(offenders.isEmpty())
        val debugCards = File("src/debug/assets/emergency_cards.json")
        assertTrue(debugCards.isFile)
        assertTrue(marker.containsMatchIn(debugCards.readText()))
    }

    private fun card(id: String, vararg phrases: String) = EmergencyCard(
        id = id,
        title = "PLACEHOLDER $id",
        urgency = "low",
        steps = listOf("Sample step."),
        warnings = listOf("PLACEHOLDER."),
        sourceName = "Placeholder source",
        source = "placeholder://$id",
        reviewDate = "2026-01-01",
        placeholder = true,
        phrases = phrases.toList(),
    )
}
