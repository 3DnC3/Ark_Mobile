package com.example.arkmobile.identify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentifyEntryTest {
    @Test
    fun firstOpenStaysOnChatUntilTheRepositoryCanBeDownloaded() {
        assertTrue(IdentifyEntry.stayOnChat(openedBefore = false, plantDatabaseInstalled = false))
        assertTrue(
            IdentifyEntry.showDownloadHint(
                stayOnChat = true,
                plantDatabaseInstalled = false,
            ),
        )
    }

    @Test
    fun laterOpenStartsTheCameraAndHidesTheCallout() {
        assertFalse(IdentifyEntry.stayOnChat(openedBefore = true, plantDatabaseInstalled = false))
        assertFalse(
            IdentifyEntry.showDownloadHint(
                stayOnChat = false,
                plantDatabaseInstalled = false,
            ),
        )
    }

    @Test
    fun installedRepositoryOpensTheCameraImmediately() {
        assertFalse(IdentifyEntry.stayOnChat(openedBefore = false, plantDatabaseInstalled = true))
    }

    @Test
    fun calloutStaysHiddenWhenTheDownloadRowIsGone() {
        assertFalse(
            IdentifyEntry.showDownloadHint(
                stayOnChat = true,
                plantDatabaseInstalled = true,
            ),
        )
    }
}
