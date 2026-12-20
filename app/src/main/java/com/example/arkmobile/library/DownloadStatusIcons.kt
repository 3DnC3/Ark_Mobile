package com.example.arkmobile.library

/**
 * android.R.drawable.stat_sys_download is the animated status-bar arrow.
 * A finished transfer has to leave that icon or the arrow keeps flashing
 * after the file is already saved.
 */
internal object DownloadStatusIcons {
    fun smallIcon(inProgress: Boolean): Int =
        if (inProgress) {
            android.R.drawable.stat_sys_download
        } else {
            android.R.drawable.stat_sys_download_done
        }
}
