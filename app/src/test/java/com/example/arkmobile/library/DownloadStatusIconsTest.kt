package com.example.arkmobile.library

import android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DownloadStatusIconsTest {
    @Test
    fun finishedTransferLeavesTheAnimatedDownloadArrow() {
        assertEquals(R.drawable.stat_sys_download, DownloadStatusIcons.smallIcon(inProgress = true))
        assertEquals(R.drawable.stat_sys_download_done, DownloadStatusIcons.smallIcon(inProgress = false))
        assertNotEquals(
            DownloadStatusIcons.smallIcon(inProgress = true),
            DownloadStatusIcons.smallIcon(inProgress = false),
        )
    }
}
