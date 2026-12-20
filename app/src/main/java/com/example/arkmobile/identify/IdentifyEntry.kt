package com.example.arkmobile.identify

/**
 * The camera needs the plant repository. The first time Identify is opened
 * before that file is installed, stay on the chat screen. The next open
 * starts the camera.
 */
internal object IdentifyEntry {
    /** Chat first only while the camera still has no plant repository to use. */
    fun stayOnChat(openedBefore: Boolean, plantDatabaseInstalled: Boolean): Boolean =
        !openedBefore && !plantDatabaseInstalled

    /** The callout points at the download control, which is hidden once the repository is installed. */
    fun showDownloadHint(stayOnChat: Boolean, plantDatabaseInstalled: Boolean): Boolean =
        stayOnChat && !plantDatabaseInstalled
}
