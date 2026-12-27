package com.example.arkmobile.pack

import android.content.Context
import com.example.arkmobile.library.ArchiveTransfer
import com.example.arkmobile.library.TransferResult
import com.example.arkmobile.storage.StorageCapacity
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Resumable download of the two published embedder files. A partial file is
 * kept when the transfer can resume. The installed pair is replaced only
 * after both checksums match.
 */
internal object EmbedderDownload {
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
        publish("Downloading the embedder.")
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
        if (EmbedderFiles.isActive(root)) return "The embedder is already installed."
        root.mkdirs()
        val capacity = StorageCapacity.forDirectory(root)
            ?: return "Free space could not be read."
        val needed = bytesStillRequired(root)
        if (!capacity.canFit(needed)) {
            return if (capacity.belowReserve) {
                "Download blocked: less than the mandatory 5% free-storage reserve is available on this volume."
            } else {
                "Download blocked: it would use storage covered by the mandatory 5% free-space reserve."
            }
        }
        val vocabError = fetch(
            url = EmbedderManifest.VOCAB_URL,
            partial = CheckedReplace.incomingFile(EmbedderFiles.finalFile(root, EmbedderFiles.vocab)),
            spec = EmbedderFiles.vocab,
            skipFileTypeCheck = false,
        )
        if (vocabError != null) return vocabError
        val modelError = fetch(
            url = EmbedderManifest.MODEL_URL,
            partial = CheckedReplace.incomingFile(EmbedderFiles.finalFile(root, EmbedderFiles.model)),
            spec = EmbedderFiles.model,
            skipFileTypeCheck = true,
        )
        if (modelError != null) return modelError
        publish("Checking the embedder files.")
        val after = StorageCapacity.forDirectory(root)?.usableBytes
            ?: return "Free space could not be read."
        return SurvivalDelivery.finishEmbedder(context, EmbedderFiles.activate(root, after))
    }

    private fun fetch(
        url: String,
        partial: File,
        spec: EmbedderFiles.Spec,
        skipFileTypeCheck: Boolean,
    ): String? {
        val finalFile = File(partial.parentFile, spec.fileName)
        if (FileDigest.matches(finalFile, spec.sha256, spec.bytes)) return null
        if (FileDigest.matches(partial, spec.sha256, spec.bytes)) return null
        if (partial.isFile && partial.length() >= spec.bytes) partial.delete()
        val result = ArchiveTransfer.download(
            url = url,
            partial = partial,
            expectedBytes = spec.bytes,
            extension = spec.fileName.substringAfterLast('.', "bin"),
            onProgress = { written, total ->
                publish("Downloading the ${spec.label} file: $written of $total bytes.")
            },
            cancelled = { false },
            skipFileTypeCheck = skipFileTypeCheck,
            sourceName = spec.label,
        )
        return when (result) {
            is TransferResult.Success -> {
                if (FileDigest.matches(partial, spec.sha256, spec.bytes)) {
                    null
                } else {
                    partial.delete()
                    "The ${spec.label} checksum did not match. The installed embedder was left as it is."
                }
            }
            is TransferResult.Failure -> {
                val kept = partial.isFile && partial.length() > 0L
                when {
                    result.certificateFailure && kept ->
                        "${result.message} The unfinished copy was kept and was not installed."
                    !result.certificateFailure && result.resumable && kept ->
                        "${result.message} Tap Download again to resume."
                    else -> result.message
                }
            }
        }
    }

    private fun bytesStillRequired(root: File): Long {
        var sum = 0L
        for (spec in listOf(EmbedderFiles.vocab, EmbedderFiles.model)) {
            val finalFile = EmbedderFiles.finalFile(root, spec)
            if (FileDigest.matches(finalFile, spec.sha256, spec.bytes)) continue
            val incoming = CheckedReplace.incomingFile(finalFile)
            if (!FileDigest.matches(incoming, spec.sha256, spec.bytes)) {
                val have = if (incoming.isFile) incoming.length().coerceAtMost(spec.bytes) else 0L
                val remaining = spec.bytes - have
                if (remaining > Long.MAX_VALUE - sum) return Long.MAX_VALUE
                sum += remaining
            }
            val incomingLength = spec.bytes
            val copy = if (!finalFile.exists()) {
                incomingLength
            } else if (finalFile.length() == incomingLength &&
                FileDigest.matches(finalFile, spec.sha256, spec.bytes)
            ) {
                0L
            } else {
                finalFile.length() + (incomingLength - finalFile.length()).coerceAtLeast(0L)
            }
            if (copy > Long.MAX_VALUE - sum) return Long.MAX_VALUE
            sum += copy
        }
        return sum
    }

    private fun publish(text: String) {
        message = text
        for (listener in listeners) listener(text)
    }
}
