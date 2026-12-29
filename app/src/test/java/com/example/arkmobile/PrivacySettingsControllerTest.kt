package com.example.arkmobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacySettingsControllerTest {

    @Test
    fun shutdownWantsAirplaneOnAndTheOtherServicesOff() {
        assertTrue(WirelessShutdown.desiredEnabled(PrivacySettingsController.Radio.AIRPLANE))
        listOf(
            PrivacySettingsController.Radio.WIFI,
            PrivacySettingsController.Radio.BLUETOOTH,
            PrivacySettingsController.Radio.NFC,
            PrivacySettingsController.Radio.LOCATION,
            PrivacySettingsController.Radio.MOBILE_DATA,
        ).forEach { radio ->
            assertFalse(WirelessShutdown.desiredEnabled(radio))
        }
    }

    @Test
    fun activeRequiresAirplaneOnAndEveryOtherServiceVerifiedOff() {
        val states = PrivacySettingsController.Radio.entries.associateWith { radio ->
            if (WirelessShutdown.desiredEnabled(radio)) {
                WirelessShutdown.LinkState.ON
            } else {
                WirelessShutdown.LinkState.OFF
            }
        }

        val result = WirelessShutdown.assess(states, inProgress = false, requested = false)

        assertEquals(WirelessShutdown.Status.ACTIVE, result.status)
        assertTrue(result.needsAction.isEmpty())
        assertTrue(result.unverified.isEmpty())
    }

    @Test
    fun airplaneOffIsNotReportedAsShutdown() {
        val states = mapOf(
            PrivacySettingsController.Radio.AIRPLANE to WirelessShutdown.LinkState.OFF,
            PrivacySettingsController.Radio.WIFI to WirelessShutdown.LinkState.OFF,
            PrivacySettingsController.Radio.MOBILE_DATA to WirelessShutdown.LinkState.OFF,
        )

        val result = WirelessShutdown.assess(states, inProgress = false, requested = true)

        assertEquals(WirelessShutdown.Status.PARTIALLY_ACTIVE, result.status)
        assertEquals(listOf(PrivacySettingsController.Radio.AIRPLANE), result.needsAction)
    }

    @Test
    fun unknownMobileDataIsNotTreatedAsOff() {
        val states = mapOf(
            PrivacySettingsController.Radio.AIRPLANE to WirelessShutdown.LinkState.ON,
            PrivacySettingsController.Radio.WIFI to WirelessShutdown.LinkState.OFF,
            PrivacySettingsController.Radio.MOBILE_DATA to WirelessShutdown.LinkState.UNKNOWN,
        )

        val result = WirelessShutdown.assess(states, inProgress = false, requested = true)

        assertEquals(WirelessShutdown.Status.PARTIALLY_ACTIVE, result.status)
        assertEquals(listOf(PrivacySettingsController.Radio.MOBILE_DATA), result.unverified)
        assertFalse(
            WirelessShutdown.matches(
                PrivacySettingsController.Radio.MOBILE_DATA,
                WirelessShutdown.LinkState.UNKNOWN,
            ),
        )
        assertFalse(WirelessShutdown.presentsOn(WirelessShutdown.LinkState.UNKNOWN))
    }

    @Test
    fun aNormalPhoneIsOffUntilShutdownIsRequested() {
        val states = mapOf(
            PrivacySettingsController.Radio.AIRPLANE to WirelessShutdown.LinkState.OFF,
            PrivacySettingsController.Radio.WIFI to WirelessShutdown.LinkState.ON,
            PrivacySettingsController.Radio.BLUETOOTH to WirelessShutdown.LinkState.ON,
            PrivacySettingsController.Radio.MOBILE_DATA to WirelessShutdown.LinkState.ON,
        )

        assertEquals(
            WirelessShutdown.Status.OFF,
            WirelessShutdown.assess(states, inProgress = false, requested = false).status,
        )
    }

    @Test
    fun aRequestedShutdownNamesTheServicesStillOn() {
        val states = mapOf(
            PrivacySettingsController.Radio.AIRPLANE to WirelessShutdown.LinkState.ON,
            PrivacySettingsController.Radio.WIFI to WirelessShutdown.LinkState.ON,
            PrivacySettingsController.Radio.BLUETOOTH to WirelessShutdown.LinkState.OFF,
        )

        val result = WirelessShutdown.assess(states, inProgress = false, requested = true)

        assertEquals(WirelessShutdown.Status.PARTIALLY_ACTIVE, result.status)
        assertEquals(listOf(PrivacySettingsController.Radio.WIFI), result.needsAction)
        assertEquals(listOf(PrivacySettingsController.Radio.AIRPLANE, PrivacySettingsController.Radio.BLUETOOTH), result.verified)
    }

    @Test
    fun turningARadioBackOnDropsActiveWhenShutdownWasRequested() {
        val states = mapOf(
            PrivacySettingsController.Radio.AIRPLANE to WirelessShutdown.LinkState.ON,
            PrivacySettingsController.Radio.WIFI to WirelessShutdown.LinkState.ON,
            PrivacySettingsController.Radio.BLUETOOTH to WirelessShutdown.LinkState.OFF,
        )

        assertEquals(
            WirelessShutdown.Status.PARTIALLY_ACTIVE,
            WirelessShutdown.assess(states, inProgress = false, requested = true).status,
        )
    }

    @Test
    fun inProgressStaysInProgressUntilTheAttemptFinishes() {
        val states = mapOf(
            PrivacySettingsController.Radio.AIRPLANE to WirelessShutdown.LinkState.ON,
            PrivacySettingsController.Radio.WIFI to WirelessShutdown.LinkState.OFF,
        )

        assertEquals(
            WirelessShutdown.Status.IN_PROGRESS,
            WirelessShutdown.assess(states, inProgress = true, requested = true).status,
        )
    }

    @Test
    fun mixedServicesUseOneWirelessPage() {
        val remaining = listOf(
            PrivacySettingsController.Radio.AIRPLANE,
            PrivacySettingsController.Radio.WIFI,
            PrivacySettingsController.Radio.LOCATION,
            PrivacySettingsController.Radio.MOBILE_DATA,
        )

        assertEquals(WirelessShutdown.Guide.WIRELESS, WirelessShutdown.guide(remaining))
        assertEquals(
            listOf(
                PrivacySettingsController.Radio.LOCATION,
                PrivacySettingsController.Radio.MOBILE_DATA,
            ),
            WirelessShutdown.otherPages(remaining),
        )
    }

    @Test
    fun mobileDataAloneUsesTheMobileDataPage() {
        assertEquals(
            WirelessShutdown.Guide.MOBILE,
            WirelessShutdown.guide(listOf(PrivacySettingsController.Radio.MOBILE_DATA)),
        )
        assertTrue(
            WirelessShutdown.otherPages(listOf(PrivacySettingsController.Radio.MOBILE_DATA)).isEmpty(),
        )
    }
}
