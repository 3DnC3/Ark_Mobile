package com.example.arkmobile

import org.junit.Assert.assertEquals
import org.junit.Test

class PrivacySettingsControllerTest {

    @Test
    fun turnOffSkipsRadiosThatAreAlreadyOff() {
        val states = mapOf(
            PrivacySettingsController.Radio.AIRPLANE to false,
            PrivacySettingsController.Radio.WIFI to true,
            PrivacySettingsController.Radio.BLUETOOTH to false,
            PrivacySettingsController.Radio.LOCATION to null,
        )

        assertEquals(
            listOf(
                PrivacySettingsController.Radio.WIFI,
                PrivacySettingsController.Radio.LOCATION,
            ),
            PrivacySettingsController.radiosToTurnOff(states),
        )
    }

    @Test
    fun turnOffKeepsDeclarationOrder() {
        val states = PrivacySettingsController.Radio.entries.associateWith { true }

        assertEquals(
            PrivacySettingsController.Radio.entries,
            PrivacySettingsController.radiosToTurnOff(states),
        )
    }
}
