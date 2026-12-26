package com.example.arkmobile

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatAnswerMergeTest {

    @Test
    fun repeatedDraftIsRemovedBeforeAppendingAddition() {
        val original = "Boil water for at least one minute."
        val revised = "Boil water for at least one minute.\nAt high altitude boil it longer."
        assertEquals(
            "At high altitude boil it longer.",
            ChatAnswerMerge.additionalOnly(original, revised),
        )
    }

    @Test
    fun streamingReplayOfDraftShowsNothing() {
        val original = "Boil water for at least one minute."
        assertEquals("", ChatAnswerMerge.additionalOnly(original, "Boil water for at"))
        assertEquals("", ChatAnswerMerge.additionalOnly(original, original))
    }

    @Test
    fun spacingAndMarkdownDifferencesStillMatchDraft() {
        val original = "Boil water for one minute."
        val revised = "**Boil water\nfor one minute.**\nUse a rolling boil."
        assertEquals(
            "Use a rolling boil.",
            ChatAnswerMerge.additionalOnly(original, revised),
        )
    }

    @Test
    fun pureAdditionalTextIsKept() {
        val original = "Boil water for one minute."
        val revised = "The CDC recommends one minute at elevations below 6,500 feet."
        assertEquals(
            revised,
            ChatAnswerMerge.additionalOnly(original, revised),
        )
    }

    @Test
    fun labeledAdditionLosesItsLabel() {
        val original = "Boil water for one minute."
        val revised = "Additional information: Filter it through cloth first."
        assertEquals(
            "Filter it through cloth first.",
            ChatAnswerMerge.additionalOnly(original, revised),
        )
    }

    @Test
    fun repeatedDraftAfterTheAdditionIsAlsoRemoved() {
        val original = "Boil water for one minute."
        val revised = "Use a rolling boil.\n\nBoil water for one minute."
        assertEquals(
            "Use a rolling boil.",
            ChatAnswerMerge.additionalOnly(original, revised),
        )
    }

    @Test
    fun partiallyRewrittenDraftDoesNotDropNewEnding() {
        val original = "Boil water for one minute, then let it cool."
        val revised = "Boil water for one minute, then let it cool. Store it covered."
        assertEquals(
            "Store it covered.",
            ChatAnswerMerge.additionalOnly(original, revised),
        )
    }
}
