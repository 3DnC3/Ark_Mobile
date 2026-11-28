package com.example.arkmobile.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DownloadUi(
    val running: Boolean = false,
    val title: String = "",
    val written: Long = 0L,
    val total: Long = 0L,
    val message: String = "Look up an Internet Archive item, choose a file, then download it.",
    val succeeded: Boolean = false,
    val failed: Boolean = false,
)

/**
 * Process-wide status for the single library download. The foreground service updates it.
 */
object LibraryDownloads {

    private val state = MutableStateFlow(DownloadUi())
    val ui: StateFlow<DownloadUi> = state.asStateFlow()

    @Volatile
    var cancelRequested: Boolean = false
        private set

    fun publish(next: DownloadUi) {
        state.value = next
    }

    fun requestCancel() {
        cancelRequested = true
    }

    fun begin(title: String) {
        cancelRequested = false
        state.value = DownloadUi(running = true, title = title, message = "Starting download of $title")
    }

    fun resetCancel() {
        cancelRequested = false
    }
}
