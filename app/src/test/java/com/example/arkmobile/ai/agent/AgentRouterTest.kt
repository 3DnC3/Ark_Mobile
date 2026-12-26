package com.example.arkmobile.ai.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentRouterTest {

    @Test
    fun greetingsThanksJokesAndRewritesAreChat() {
        listOf(
            "Hi",
            "Hello there",
            "Thanks!",
            "Thank you",
            "Tell me a joke",
            "Make that shorter",
            "Please translate that",
        ).forEach { message ->
            assertEquals(message, AgentKind.CHAT, AgentRouter.decide(message).kind)
        }
    }

    @Test
    fun aGreetingFollowedByAQuestionStaysOnTheLibrary() {
        val decision = AgentRouter.decide("Hello, how do I purify water?")
        assertEquals(AgentKind.LIBRARY, decision.kind)
    }

    @Test
    fun whereAmIIsAMapQuestion() {
        val decision = AgentRouter.decide("Where am I?")
        assertEquals(AgentKind.MAP, decision.kind)
        assertEquals(MapAction.WHERE_AM_I, decision.mapAction)
    }

    @Test
    fun takeMeToASavedPinMatchesTheTitle() {
        val decision = AgentRouter.decide(
            "Take me to camp",
            AgentContext(savedPinTitles = listOf("North Camp", "Camp", "Truck")),
        )
        assertEquals(AgentKind.MAP, decision.kind)
        assertEquals(MapAction.SAVED_PIN, decision.mapAction)
        assertEquals(listOf("North Camp", "Camp"), decision.pinMatches)
    }

    @Test
    fun whereDidISaveUsesTheSavedTitle() {
        val decision = AgentRouter.decide(
            "Where did I save the truck?",
            AgentContext(savedPinTitles = listOf("Truck")),
        )
        assertEquals(AgentKind.MAP, decision.kind)
        assertEquals(listOf("Truck"), decision.pinMatches)
    }

    @Test
    fun anUnsavedNameIsStillAPinRequest() {
        val decision = AgentRouter.decide(
            "Take me to the shed",
            AgentContext(savedPinTitles = listOf("Camp")),
        )
        assertEquals(AgentKind.MAP, decision.kind)
        assertEquals(MapAction.SAVED_PIN, decision.mapAction)
        assertEquals(emptyList<String>(), decision.pinMatches)
        assertEquals("shed", decision.pinQuery)
    }

    @Test
    fun aSavedPlaceNamedLikeACategoryIsAPin() {
        val decision = AgentRouter.decide(
            "Take me to Hospital",
            AgentContext(savedPinTitles = listOf("Hospital")),
        )
        assertEquals(listOf("Hospital"), decision.pinMatches)
        assertEquals(AgentKind.MAP, decision.kind)
    }

    @Test
    fun placeCategoriesRoutesAndAlertsStayOnTheLibrary() {
        val pins = AgentContext(savedPinTitles = listOf("Camp", "Truck"))
        listOf(
            "history of field hospitals",
            "what is a pharmacy?",
            "take me to a pharmacy",
            "how long does it take to drive to Denver",
            "route from home to town",
            "family meeting point",
            "weather alerts near me",
            "how do I purify water",
        ).forEach { message ->
            assertEquals(message, AgentKind.LIBRARY, AgentRouter.decide(message, pins).kind)
        }
    }

    @Test
    fun theSecondChoiceNeedsThePreviousCard() {
        val withCard = AgentRouter.decide(
            "the second one",
            AgentContext(previousMapChoices = listOf("Camp", "Truck")),
        )
        assertEquals(AgentKind.MAP, withCard.kind)
        assertEquals(MapAction.CHOICE, withCard.mapAction)
        assertEquals(1, withCard.choiceIndex)
        assertEquals("Truck", withCard.pinQuery)

        val withoutCard = AgentRouter.decide("the second one")
        assertEquals(AgentKind.LIBRARY, withoutCard.kind)
        assertNull(withoutCard.choiceIndex)
    }

    @Test
    fun howDoIGetThereUsesThePreviousCard() {
        val decision = AgentRouter.decide(
            "How do I get there?",
            AgentContext(previousMapChoices = listOf("Camp")),
        )
        assertEquals(AgentKind.MAP, decision.kind)
        assertEquals(MapAction.PREVIOUS, decision.mapAction)
        assertEquals("Camp", decision.pinQuery)
    }

    @Test
    fun anOutOfRangeChoiceIsNotAMapCard() {
        val decision = AgentRouter.decide(
            "the fifth one",
            AgentContext(previousMapChoices = listOf("Camp", "Truck")),
        )
        assertEquals(AgentKind.LIBRARY, decision.kind)
    }
}
