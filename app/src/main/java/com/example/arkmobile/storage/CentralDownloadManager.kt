package com.example.arkmobile.storage

import android.content.Context

enum class DownloadStateStatus {
    ACTIVE,
    QUEUED,
    FAILED,
    COMPLETED,
    PAUSED,
}

data class UnifiedDownloadItem(
    val id: String,
    val name: String,
    val categoryName: String,
    val progressPercent: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val status: DownloadStateStatus,
    val statusMessage: String,
    val errorMessage: String? = null,
    val canPause: Boolean = false,
    val canResume: Boolean = false,
    val canCancel: Boolean = true,
    val canRetry: Boolean = false,
    val sourceUrl: String? = null,
)

object CentralDownloadManager {

    private val completedHistory = mutableListOf<UnifiedDownloadItem>()
    private val failedHistory = mutableListOf<UnifiedDownloadItem>()

    fun recordCompleted(item: UnifiedDownloadItem) {
        synchronized(completedHistory) {
            completedHistory.removeAll { it.id == item.id }
            completedHistory.add(0, item)
        }
    }

    fun recordFailed(item: UnifiedDownloadItem) {
        synchronized(failedHistory) {
            failedHistory.removeAll { it.id == item.id }
            failedHistory.add(0, item)
        }
    }

    fun getCompletedHistory(): List<UnifiedDownloadItem> = synchronized(completedHistory) { completedHistory.toList() }
    fun getFailedHistory(): List<UnifiedDownloadItem> = synchronized(failedHistory) { failedHistory.toList() }

    fun clearCompleted() {
        synchronized(completedHistory) { completedHistory.clear() }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 KB/s"
        if (bytesPerSec >= 1_048_576L) {
            return String.format(java.util.Locale.US, "%.1f MB/s", bytesPerSec / 1_048_576.0)
        }
        return String.format(java.util.Locale.US, "%d KB/s", bytesPerSec / 1024L)
    }

    fun formatEta(seconds: Long): String {
        if (seconds <= 0L) return "Unknown"
        if (seconds < 60) return "${seconds}s"
        val mins = seconds / 60
        val secs = seconds % 60
        if (mins < 60) return "${mins}m ${secs}s"
        val hrs = mins / 60
        val remMins = mins % 60
        return "${hrs}h ${remMins}m"
    }

    fun retryDownload(context: Context, item: UnifiedDownloadItem) {
        // Dispatches retry based on category/url if available
        when (item.categoryName) {
            "Regional Maps" -> {
                // Trigger map redownload via ProtomapsDownloadService if possible
            }
            "AI Models" -> {
                // Trigger model download via ChatModelDownload if possible
            }
            else -> {
                // Trigger generic library download
            }
        }
    }
}
