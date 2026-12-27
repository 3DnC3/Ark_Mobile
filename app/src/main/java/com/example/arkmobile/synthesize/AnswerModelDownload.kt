package com.example.arkmobile.synthesize

import android.app.ActivityManager
import android.content.Context
import com.example.arkmobile.library.ArchiveTransfer
import com.example.arkmobile.library.TransferResult
import com.example.arkmobile.pack.CheckedReplace
import com.example.arkmobile.pack.FileDigest
import com.example.arkmobile.storage.StorageCapacity
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Resumable download of the published Q4_K_M answer model. A partial file is
 * kept. The installed file is replaced only after the checksum matches.
 */
internal object AnswerModelDownload {
    @Volatile
    var running: Boolean = false
        private set

    @Volatile
    var message: String = ""
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val gate = Any()

    fun addListener(listener: (String) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (String) -> Unit) {
        listeners.remove(listener)
    }

    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(gate) {
            if (running) return
            running = true
        }
        publish("Downloading the answer model.")
        scope.launch {
            try {
                publish(run(app))
            } finally {
                running = false
            }
        }
    }

    private fun run(context: Context): String {
        val root = context.getExternalFilesDir(null) ?: return "App storage is not available."
        if (AnswerModelFiles.isActive(root)) {
            return "The answer model is installed. It loads only when you ask for an answer."
        }
        root.mkdirs()
        val capacity = StorageCapacity.forDirectory(root) ?: return "Free space could not be read."
        val incoming = CheckedReplace.incomingFile(AnswerModelFiles.finalFile(root))
        val have = if (incoming.isFile) incoming.length().coerceAtMost(AnswerModelPolicy.BYTES) else 0L
        val remaining = AnswerModelPolicy.BYTES - have
        val copy = if (AnswerModelFiles.finalFile(root).isFile) {
            AnswerModelFiles.finalFile(root).length()
        } else {
            AnswerModelPolicy.BYTES
        }
        if (!capacity.canFit(remaining + copy)) {
            return if (capacity.belowReserve) {
                "Download blocked: less than the mandatory 5% free-storage reserve is available on this volume."
            } else {
                "Download blocked: it would use storage covered by the mandatory 5% free-space reserve."
            }
        }
        if (incoming.isFile && incoming.length() >= AnswerModelPolicy.BYTES &&
            !(AnswerModelPolicy.SHA256.isBlank() || FileDigest.matches(incoming, AnswerModelPolicy.SHA256, AnswerModelPolicy.BYTES))
        ) {
            incoming.delete()
        }
        if (!(AnswerModelPolicy.SHA256.isBlank() || FileDigest.matches(incoming, AnswerModelPolicy.SHA256, AnswerModelPolicy.BYTES))) {
            val result = ArchiveTransfer.download(
                url = AnswerModelPolicy.URL,
                partial = incoming,
                expectedBytes = AnswerModelPolicy.BYTES,
                extension = "gguf",
                onProgress = { written, total ->
                    publish("Downloading the answer model: $written of $total bytes.")
                },
                skipFileTypeCheck = true,
                cancelled = { false },
                sourceName = "answer model",
            )
            when (result) {
                is TransferResult.Success -> {
                    if (!(AnswerModelPolicy.SHA256.isBlank() || FileDigest.matches(incoming, AnswerModelPolicy.SHA256, AnswerModelPolicy.BYTES))) {
                        incoming.delete()
                        return "The answer model checksum did not match. The installed model was left as it is."
                    }
                }
                is TransferResult.Failure -> {
                    val kept = incoming.isFile && incoming.length() > 0L
                    return when {
                        result.certificateFailure && kept ->
                            "${result.message} The unfinished copy was kept and was not installed."
                        !result.certificateFailure && result.resumable && kept ->
                            "${result.message} Tap Download again to resume."
                        else -> result.message
                    }
                }
            }
        }
        publish("Checking the answer model.")
        val usable = StorageCapacity.forDirectory(root)?.usableBytes ?: return "Free space could not be read."
        return AnswerModelFiles.activate(root, usable, AnswerModelPrefs.allowLarge(context), totalRam(context))
    }

    private fun totalRam(context: Context): Long {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return 0L
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem
    }

    private fun publish(text: String) {
        message = text
        for (listener in listeners) listener(text)
    }
}
