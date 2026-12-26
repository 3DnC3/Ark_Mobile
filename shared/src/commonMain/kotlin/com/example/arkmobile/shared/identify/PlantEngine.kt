package com.example.arkmobile.shared.identify

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.arkmobile.shared.launchBackground
import com.example.arkmobile.shared.model.DOWNLOAD_HEADROOM_BYTES
import com.example.arkmobile.shared.model.TransferResult
import com.example.arkmobile.shared.onUi
import com.example.arkmobile.shared.screens.ChatLine
import kotlin.concurrent.Volatile

interface PlantPlatform {
    fun freeBytes(): Long
    fun readyBytes(fileName: String): Long
    fun download(file: PlantFile, onProgress: (Long) -> Unit): TransferResult
    fun cancelDownload()
    fun deleteAll()
    fun identify(photoPath: String, missing: String, couldNot: String): String
    fun release()
}

class PlantEngineState(private val platform: PlantPlatform) {
    var ready by mutableStateOf(false)
    var received by mutableLongStateOf(0L)
    var busy by mutableStateOf(false)
    var note by mutableStateOf("")

    @Volatile
    private var cancelBatch = false

    init {
        refresh()
    }

    fun refresh() {
        ready = PlantCatalog.files.all { platform.readyBytes(it.fileName) == it.bytes }
        if (ready) received = PlantCatalog.totalBytes
    }

    fun startDownload() {
        if (busy || ready) return
        if (platform.freeBytes() < PlantCatalog.totalBytes + DOWNLOAD_HEADROOM_BYTES) {
            note = "Not enough free space."
            return
        }
        cancelBatch = false
        busy = true
        note = ""
        launchBackground {
            var done = 0L
            for (file in PlantCatalog.files) {
                if (cancelBatch) {
                    onUi { busy = false }
                    return@launchBackground
                }
                if (platform.readyBytes(file.fileName) == file.bytes) {
                    done += file.bytes
                    onUi { received = done }
                    continue
                }
                val result = platform.download(file) { got -> onUi { received = done + got } }
                if (result != TransferResult.Finished) {
                    onUi {
                        busy = false
                        refresh()
                        note = when (result) {
                            TransferResult.Finished, TransferResult.Cancelled -> ""
                            TransferResult.NoSpace -> "Not enough free space."
                            TransferResult.Mismatch -> "The file did not match its checksum."
                            TransferResult.Interrupted -> "The download was interrupted."
                        }
                    }
                    return@launchBackground
                }
                done += file.bytes
            }
            onUi {
                busy = false
                refresh()
                note = ""
            }
        }
    }

    fun cancelDownload() {
        cancelBatch = true
        platform.cancelDownload()
    }

    fun deleteAll() {
        cancelBatch = true
        platform.cancelDownload()
        platform.release()
        platform.deleteAll()
        received = 0L
        note = ""
        refresh()
    }

    fun identify(photoPath: String, assistant: ChatLine, missing: String, couldNot: String) {
        launchBackground {
            val text = runCatching { platform.identify(photoPath, missing, couldNot) }.getOrElse { couldNot }
            onUi { assistant.text = text.ifBlank { couldNot } }
        }
    }

    fun release() {
        platform.release()
    }
}
