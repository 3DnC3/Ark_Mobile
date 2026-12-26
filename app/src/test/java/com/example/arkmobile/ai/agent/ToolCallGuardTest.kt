package com.example.arkmobile.ai.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolCallGuardTest {

    private val titles = listOf("North Camp", "Camp", "Truck", "Hospital")

    @Test
    fun aLibraryQuestionIsNotAPlaceQuestion() {
        assertFalse(ToolCallGuard.mightAskForAPlace("How do I purify water?", titles))
        assertFalse(ToolCallGuard.mightAskForAPlace("What is a pharmacy?", titles))
        assertFalse(ToolCallGuard.mightAskForAPlace("Hello, how do I purify water?", titles))
        assertFalse(ToolCallGuard.mightAskForAPlace("Tell me about camp", titles))
    }

    @Test
    fun whereIsASavedPinCanAskTheModel() {
        assertTrue(ToolCallGuard.mightAskForAPlace("Where is camp?", titles))
        assertTrue(ToolCallGuard.mightAskForAPlace("Where am I standing?", titles))
    }

    @Test
    fun aCategoryWithoutASavedPinDoesNotAsk() {
        assertFalse(ToolCallGuard.mightAskForAPlace("Where is a pharmacy?", titles))
        assertFalse(ToolCallGuard.mightAskForAPlace("How far is camp?", titles))
        assertFalse(ToolCallGuard.mightAskForAPlace("How long to drive to Denver?", titles))
    }

    @Test
    fun parseReadsOneJsonObject() {
        val call = ToolCallGuard.parse(
            "Sure.\n{\"tool\":\"search_map\",\"query\":\"Camp\"}",
        )
        assertEquals(ToolName.SEARCH_MAP, call?.name)
        assertEquals("Camp", call?.query)
        assertEquals(ToolName.NONE, ToolCallGuard.parse("{\"tool\":\"none\"}")?.name)
        assertNull(ToolCallGuard.parse("I do not know."))
    }

    @Test
    fun anAgreedSavedPinBecomesAMapDecision() {
        val call = ToolCall(ToolName.SEARCH_MAP, "Camp")
        val decision = ToolCallGuard.acceptedMap("Where is the camp?", call, titles)
        assertEquals(AgentKind.MAP, decision?.kind)
        assertEquals(MapAction.SAVED_PIN, decision?.mapAction)
        assertTrue(decision?.pinMatches?.contains("Camp") == true)
    }

    @Test
    fun aSavedHospitalIsAPinAndAPharmacyIsNot() {
        val hospital = ToolCall(ToolName.SEARCH_MAP, "Hospital")
        assertEquals(
            AgentKind.MAP,
            ToolCallGuard.acceptedMap("Where is the hospital?", hospital, titles)?.kind,
        )
        val pharmacy = ToolCall(ToolName.SEARCH_MAP, "pharmacy")
        assertNull(ToolCallGuard.acceptedMap("Where is a pharmacy?", pharmacy, titles))
    }

    @Test
    fun theModelCannotNameADifferentPlace() {
        val truck = ToolCall(ToolName.SEARCH_MAP, "Truck")
        assertNull(ToolCallGuard.acceptedMap("Where is camp?", truck, titles))
        assertNull(ToolCallGuard.acceptedMap("How do I stop bleeding?", ToolCall(ToolName.SEARCH_MAP, "Camp"), titles))
        assertNull(ToolCallGuard.acceptedMap("Where is camp?", ToolCall(ToolName.NONE), titles))
    }

    @Test
    fun whereAmIStaysOnTheUserAndNotAPinTheModelInvented() {
        val here = ToolCall(ToolName.SEARCH_MAP, "here")
        val decision = ToolCallGuard.acceptedMap("Where am I standing?", here, titles)
        assertEquals(MapAction.WHERE_AM_I, decision?.mapAction)
        assertNull(ToolCallGuard.acceptedMap("Where am I?", ToolCall(ToolName.SEARCH_MAP, "Truck"), titles))
    }

    @Test
    fun thePromptNamesTheSavedPlacesAndRefusesOtherQuestions() {
        val prompt = ToolCallGuard.decisionPrompt("Where is camp?", listOf("Camp"))
        assertTrue(prompt.contains("Where is camp?"))
        assertTrue(prompt.contains("Camp"))
        assertTrue(prompt.contains("\"tool\":\"none\""))
    }
}