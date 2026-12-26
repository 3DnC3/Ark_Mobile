
package com.example.arkmobile.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NavigationTest {
    @Test
    fun homeTilesOpenTheMatchingScreens() {
        assertEquals(Screen.Chat(identify = false), screenForHomeId("ai_chat"))
        assertEquals(Screen.Chat(identify = true), screenForHomeId("identify"))
        assertEquals(Screen.Comms, screenForHomeId("comms"))
        assertEquals(Screen.Maps, screenForHomeId("offline_maps"))
        assertEquals(Screen.Tools, screenForHomeId("tools"))
        assertEquals(Screen.Locker, screenForHomeId("locker"))
        assertEquals(Screen.Library, screenForHomeId("my_library"))
        assertEquals(Screen.Download, screenForHomeId("download_center"))
        assertEquals(Screen.Settings, screenForHomeId("settings"))
        assertEquals(Screen.Bible, screenForHomeId("BIBLE"))
        assertNull(screenForHomeId("red_filter"))
    }

    @Test
    fun backStackStopsAtHome() {
        val home = listOf<Screen>(Screen.Home)
        val settings = pushScreen(home, Screen.Settings)
        val storage = pushScreen(settings, Screen.Storage)
        assertEquals(Screen.Storage, storage.last())
        assertEquals(listOf(Screen.Home, Screen.Settings), popScreen(storage))
        assertEquals(home, popScreen(popScreen(storage)))
        assertEquals(home, popScreen(home))
    }
}
