package com.example.arkmobile.pack

import java.io.File
import java.io.FileOutputStream

/**
 * Checks the embedder pair and writes it under [root]. One verified file
 * does not activate the pair. An existing file is replaced only after both
 * staged files match their checksums, and a failed second file puts the
 * first file back.
 */
internal object EmbedderFiles {
    data class Spec(
        val fileName: String,
        val sha256: String,
        val bytes: Long,
        val label: String,
    )

    val model = Spec(
        fileName = "model_uint8.onnx",
        sha256 = EmbedderManifest.MODEL_SHA256,
        bytes = EmbedderManifest.MODEL_BYTES,
        label = "model",
    )
    val vocab = Spec(
        fileName = "vocab.txt",
        sha256 = EmbedderManifest.VOCAB_SHA256,
        bytes = EmbedderManifest.VOCAB_BYTES,
        label = "vocab",
    )

    private val gate = Any()

    fun directory(root: File): File = File(root, "models/bge-small-en-v1.5")

    fun finalFile(root: File, spec: Spec): File = File(directory(root), spec.fileName)

    fun stampFile(root: File): File = File(root, EmbedderManifest.STAMP_FILE)

    fun isActive(root: File, modelSpec: Spec = model, vocabSpec: Spec = vocab): Boolean {
        val modelFile = finalFile(root, modelSpec)
        val vocabFile = finalFile(root, vocabSpec)
        if (!modelFile.isFile || modelFile.length() != modelSpec.bytes) return false
        if (!vocabFile.isFile || vocabFile.length() != vocabSpec.bytes) return false
        val stamp = stampFile(root)
        if (!stamp.isFile) return false
        return stamp.readText() == stampText(modelSpec, vocabSpec)
    }

    fun hasPartial(root: File, spec: Spec = model): Boolean {
        val incoming = CheckedReplace.incomingFile(finalFile(root, spec))
        return incoming.isFile && incoming.length() in 1 until spec.bytes
    }

    /**
     * Copies [source] to the incoming file and activates the pair when both
     * checksums match. A checksum miss deletes only the incoming file.
     */
    fun stage(
        root: File,
        spec: Spec,
        source: File,
        usableBytes: Long,
        modelSpec: Spec = model,
        vocabSpec: Spec = vocab,
    ): String = synchronized(gate) {
        if (!source.isFile) return "The selected ${spec.label} file is missing."
        if (source.length() != spec.bytes) {
            return "This ${spec.label} file is ${source.length()} bytes. " +
                "The published file is ${spec.bytes} bytes. The installed embedder was left as it is."
        }
        val destination = finalFile(root, spec)
        val incoming = CheckedReplace.incomingFile(destination)
        val already = if (incoming.isFile) incoming.length() else 0L
        val required = (source.length() - already).coerceAtLeast(0L)
        if (required > usableBytes.coerceAtLeast(0L)) return spaceMessage()
        if (incoming.exists() && !incoming.delete()) {
            return "The unfinished ${spec.label} file could not be replaced. The installed embedder was left as it is."
        }
        val copied = CheckedReplace.copyNew(source, incoming)
        if (copied != null) return "$copied The installed embedder was left as it is."
        if (!FileDigest.matches(incoming, spec.sha256, spec.bytes)) {
            incoming.delete()
            return "The ${spec.label} checksum did not match. The installed embedder was left as it is."
        }
        activate(root, usableBytes, modelSpec, vocabSpec)
    }

    fun activate(
        root: File,
        usableBytes: Long,
        modelSpec: Spec = model,
        vocabSpec: Spec = vocab,
    ): String = synchronized(gate) {
        val modelFile = finalFile(root, modelSpec)
        val vocabFile = finalFile(root, vocabSpec)
        CheckedReplace.restoreIfBroken(modelFile) { FileDigest.matches(it, modelSpec.sha256, modelSpec.bytes) }
        CheckedReplace.restoreIfBroken(vocabFile) { FileDigest.matches(it, vocabSpec.sha256, vocabSpec.bytes) }
        val modelIncoming = readyIncoming(modelFile, modelSpec)
        val vocabIncoming = readyIncoming(vocabFile, vocabSpec)
        val modelReady = FileDigest.matches(modelFile, modelSpec.sha256, modelSpec.bytes) || modelIncoming != null
        val vocabReady = FileDigest.matches(vocabFile, vocabSpec.sha256, vocabSpec.bytes) || vocabIncoming != null
        if (!modelReady || !vocabReady) return waitingMessage(modelReady, vocabReady)
        val modelNeeded = modelIncoming?.let { CheckedReplace.bytesNeeded(modelFile, it) } ?: 0L
        val vocabNeeded = vocabIncoming?.let { CheckedReplace.bytesNeeded(vocabFile, it) } ?: 0L
        if (modelNeeded > usableBytes.coerceAtLeast(0L) ||
            vocabNeeded > usableBytes.coerceAtLeast(0L) - modelNeeded
        ) {
            return spaceMessage()
        }
        val modelWasReady = FileDigest.matches(modelFile, modelSpec.sha256, modelSpec.bytes)
        val vocabWasReady = FileDigest.matches(vocabFile, vocabSpec.sha256, vocabSpec.bytes)
        if (!modelWasReady) {
            val error = CheckedReplace.replace(
                destination = modelFile,
                incoming = modelIncoming!!,
                usableBytes = usableBytes,
                retainBackup = true,
                valid = { FileDigest.matches(it, modelSpec.sha256, modelSpec.bytes) },
            )
            if (error != null) return "$error Keyword search still works."
        }
        if (!vocabWasReady) {
            val error = CheckedReplace.replace(
                destination = vocabFile,
                incoming = vocabIncoming!!,
                usableBytes = (usableBytes - modelNeeded).coerceAtLeast(0L),
                retainBackup = true,
                valid = { FileDigest.matches(it, vocabSpec.sha256, vocabSpec.bytes) },
            )
            if (error != null) {
                if (!modelWasReady) CheckedReplace.restoreBackup(modelFile)
                return "$error Keyword search still works."
            }
        }
        if (!FileDigest.matches(modelFile, modelSpec.sha256, modelSpec.bytes) ||
            !FileDigest.matches(vocabFile, vocabSpec.sha256, vocabSpec.bytes)
        ) {
            if (!modelWasReady) CheckedReplace.restoreBackup(modelFile)
            if (!vocabWasReady) CheckedReplace.restoreBackup(vocabFile)
            return "The embedder files were not both verified, so they were not activated. Keyword search still works."
        }
        writeStamp(root, modelSpec, vocabSpec)
        CheckedReplace.deleteBackup(modelFile)
        CheckedReplace.deleteBackup(vocabFile)
        CheckedReplace.incomingFile(modelFile).delete()
        CheckedReplace.incomingFile(vocabFile).delete()
        "The embedder is installed. Keyword search also works without it."
    }

    private fun readyIncoming(finalFile: File, spec: Spec): File? {
        if (FileDigest.matches(finalFile, spec.sha256, spec.bytes)) return null
        val incoming = CheckedReplace.incomingFile(finalFile)
        return incoming.takeIf { FileDigest.matches(it, spec.sha256, spec.bytes) }
    }

    private fun waitingMessage(modelReady: Boolean, vocabReady: Boolean): String = when {
        modelReady && !vocabReady ->
            "The model file checked out. The vocab file is still missing, so the embedder was not activated. Keyword search still works."
        vocabReady && !modelReady ->
            "The vocab file checked out. The model file is still missing, so the embedder was not activated. Keyword search still works."
        else ->
            "The embedder files are not installed. Keyword search still works."
    }

    private fun spaceMessage(): String =
        "There is not enough free space left after the 5% reserve. The installed embedder was left as it is."

    private fun writeStamp(root: File, modelSpec: Spec, vocabSpec: Spec) {
        val stamp = stampFile(root)
        stamp.parentFile?.mkdirs()
        FileOutputStream(stamp).use { output ->
            output.write(stampText(modelSpec, vocabSpec).toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
    }

    private fun stampText(modelSpec: Spec, vocabSpec: Spec): String =
        "${modelSpec.sha256} ${modelSpec.bytes} ${modelSpec.fileName}\n" +
            "${vocabSpec.sha256} ${vocabSpec.bytes} ${vocabSpec.fileName}\n"
}
