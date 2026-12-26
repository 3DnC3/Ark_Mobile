package com.example.arkmobile.ai.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToLong

class MapCardsTest {

    private val camp = MapPinRef("camp-id", "Camp", 39.00000, -76.50000)
    private val north = MapPinRef("north-id", "North Camp", 39.10000, -76.60000)
    private val truck = MapPinRef("truck-id", "Truck", 38.90000, -76.40000)

    @Test
    fun whereAmIWithAFixShowsCoordinatesAndNoTown() {
        val fix = MapFix(39.0, -76.5)
        val card = MapCards.build(where(), emptyList(), fix)

        assertEquals("Here\n39.00000, -76.50000", card.text)
        assertEquals(39.0, card.latitude!!, 0.0)
        assertEquals(-76.5, card.longitude!!, 0.0)
        assertTrue(card.showMapButton)
        assertNull(card.distanceMeters)
        assertTrue(card.choices.isEmpty())
    }

    @Test
    fun whereAmIWithoutAFixDoesNotInventAPlace() {
        val card = MapCards.build(where(), listOf(camp), null)

        assertEquals("Location is unavailable.", card.text)
        assertTrue(card.showMapButton)
        assertNull(card.latitude)
        assertNull(card.longitude)
        assertTrue(card.choices.isEmpty())
    }

    @Test
    fun oneSavedPinIncludesStraightLineDistanceWhenAFixExists() {
        val fix = MapFix(39.0, -76.0)
        val card = MapCards.build(saved("camp", listOf("Camp")), listOf(camp, truck), fix)
        val expected = MapCards.distanceMeters(fix.latitude, fix.longitude, camp.latitude, camp.longitude)

        assertEquals(camp.latitude, card.latitude!!, 0.0)
        assertEquals(camp.longitude, card.longitude!!, 0.0)
        assertEquals(expected, card.distanceMeters!!, 0.001)
        assertTrue(expected > 1000.0)
        assertTrue(card.text.contains("Camp"))
        assertTrue(card.text.contains("39.00000, -76.50000"))
        assertTrue(card.text.contains("Straight line: ${expected.roundToLong()} m"))
        assertEquals(listOf("Camp"), card.choices)
        assertEquals(listOf("camp-id"), card.choicePinIds)
        assertTrue(card.showMapButton)
    }

    @Test
    fun oneSavedPinOmitsDistanceWhenThereIsNoFix() {
        val card = MapCards.build(saved("camp", listOf("Camp")), listOf(camp), null)

        assertNull(card.distanceMeters)
        assertFalse(card.text.contains("Straight line"))
        assertTrue(card.text.contains("39.00000, -76.50000"))
        assertTrue(card.showMapButton)
    }

    @Test
    fun twoPinsBecomeAChooserWithoutATarget() {
        val card = MapCards.build(
            saved("camp", listOf("North Camp", "Camp")),
            listOf(north, camp, truck),
            MapFix(39.0, -76.5),
        )

        assertEquals("Which pin?\n1. North Camp\n2. Camp", card.text)
        assertEquals(listOf("North Camp", "Camp"), card.choices)
        assertEquals(listOf("north-id", "camp-id"), card.choicePinIds)
        assertFalse(card.showMapButton)
        assertNull(card.latitude)
        assertNull(card.distanceMeters)
    }

    @Test
    fun aMissingPinListsSavedTitles() {
        val card = MapCards.build(saved("shed", emptyList()), listOf(camp, truck), null)

        assertEquals("\"shed\" is not a saved pin.\nSaved pins:\n1. Camp\n2. Truck", card.text)
        assertEquals(listOf("Camp", "Truck"), card.choices)
        assertEquals(listOf("camp-id", "truck-id"), card.choicePinIds)
        assertFalse(card.showMapButton)
        assertNull(card.latitude)
    }

    @Test
    fun aMissingPinWithNothingSavedHasNoList() {
        val card = MapCards.build(saved("shed", emptyList()), emptyList(), null)

        assertEquals("\"shed\" is not a saved pin.", card.text)
        assertTrue(card.choices.isEmpty())
        assertFalse(card.showMapButton)
    }

    @Test
    fun theSecondChoiceUsesTheEarlierPinId() {
        val first = MapPinRef("a", "Camp", 1.0, 2.0)
        val second = MapPinRef("b", "Camp", 3.0, 4.0)
        val decision = AgentDecision(
            kind = AgentKind.MAP,
            mapAction = MapAction.CHOICE,
            pinQuery = "Camp",
            pinMatches = listOf("Camp"),
            choiceIndex = 1,
        )
        val card = MapCards.build(decision, listOf(first, second), null, previousPinIds = listOf("a", "b"))

        assertEquals(3.0, card.latitude!!, 0.0)
        assertEquals(4.0, card.longitude!!, 0.0)
        assertEquals(listOf("b"), card.choicePinIds)
        assertTrue(card.showMapButton)
    }

    @Test
    fun previousUsesTheLastPin() {
        val decision = AgentDecision(
            kind = AgentKind.MAP,
            mapAction = MapAction.PREVIOUS,
            pinQuery = "Truck",
            pinMatches = listOf("Truck"),
        )
        val card = MapCards.build(
            decision,
            listOf(camp, truck),
            null,
            previousPinIds = listOf("camp-id"),
        )

        assertEquals(camp.latitude, card.latitude!!, 0.0)
        assertEquals(listOf("camp-id"), card.choicePinIds)
    }

    @Test
    fun straightLineDistanceMatchesTheMapRadius() {
        val oneDegree = MapCards.distanceMeters(0.0, 0.0, 0.0, 1.0)
        val expected = MapCards.EARTH_RADIUS_METERS * PI / 180.0
        assertTrue(abs(oneDegree - expected) < 0.01)
        assertEquals(0.0, MapCards.distanceMeters(10.0, 20.0, 10.0, 20.0), 0.001)
    }

    private fun where() = AgentDecision(AgentKind.MAP, mapAction = MapAction.WHERE_AM_I)

    private fun saved(query: String, matches: List<String>) = AgentDecision(
        kind = AgentKind.MAP,
        mapAction = MapAction.SAVED_PIN,
        pinQuery = query,
        pinMatches = matches,
    )
}