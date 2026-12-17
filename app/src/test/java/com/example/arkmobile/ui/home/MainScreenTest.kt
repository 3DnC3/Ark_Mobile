package com.example.arkmobile.ui.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.arkmobile.MenuItem
import com.example.arkmobile.R
import com.example.arkmobile.ui.arkDarkColorScheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xxhdpi")
class MainScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val items = listOf(
        MenuItem("ai_chat", R.string.menu_ai_chat, R.drawable.tile_ai_chat, tintIcon = false),
        MenuItem("comms", R.string.menu_comms, R.drawable.tile_comms, tintIcon = false),
        MenuItem("settings", R.string.menu_settings, R.drawable.tile_settings, tintIcon = false),
    )

    @Test
    fun showsBatteryLevelAndStatus() {
        setScreen(MainUiState(items = items, batteryLevel = 42))
        composeRule.onNodeWithText("BATTERY 42%").assertIsDisplayed()
        composeRule.onNodeWithText("FIELD MODE • OFFLINE").assertIsDisplayed()
    }

    @Test
    fun clampsBatteryLevel() {
        setScreen(MainUiState(items = items, batteryLevel = 150))
        composeRule.onNodeWithText("BATTERY 100%").assertIsDisplayed()
    }

    @Test
    fun tileClickReportsSelectedItem() {
        var clicked: MenuItem? = null
        composeRule.setContent {
            MaterialTheme(colorScheme = arkDarkColorScheme()) {
                MainScreen(
                    state = MainUiState(items = items, batteryLevel = 78),
                    onItemClick = { clicked = it },
                    onBannerClick = {},
                )
            }
        }
        composeRule.onNodeWithContentDescription("SETTINGS").performClick()
        assertEquals("settings", clicked?.id)
    }

    @Test
    fun bannerClickInvokesCallback() {
        var clicks = 0
        composeRule.setContent {
            MaterialTheme(colorScheme = arkDarkColorScheme()) {
                MainScreen(
                    state = MainUiState(items = items, batteryLevel = 78),
                    onItemClick = {},
                    onBannerClick = { clicks++ },
                )
            }
        }
        composeRule.onNodeWithContentDescription("Ark Mobile Logo").performClick()
        assertEquals(1, clicks)
    }

    private fun setScreen(state: MainUiState) {
        composeRule.setContent {
            MaterialTheme(colorScheme = arkDarkColorScheme()) {
                MainScreen(
                    state = state,
                    onItemClick = {},
                    onBannerClick = {},
                )
            }
        }
    }
}
