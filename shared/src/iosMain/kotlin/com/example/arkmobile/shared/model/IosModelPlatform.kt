package com.example.arkmobile.shared.model

internal class IosModelPlatform : ModelPlatform {
    override fun totalRamBytes(): Long? = null
    override fun freeBytes(): Long = 0L
    override fun readyBytes(fileName: String): Long = 0L
    override fun partialBytes(fileName: String): Long = 0L
    override fun readyPath(fileName: String): String? = null
    override fun download(model: CatalogModel, onProgress: (Long) -> Unit): TransferResult = TransferResult.Interrupted
    override fun cancelDownload() = Unit
    override fun delete(fileName: String) = Unit
    override fun load(path: String, contextTokens: Int): String? = "The answer engine is not in this build."
    override fun lastModified(fileName: String): Long? = null
    override fun stream(
        userText: String,
        fallbackPrompt: String,
        maxTokens: Int,
        onToken: (String) -> Unit,
    ): String? = "The answer engine is not in this build."
    override fun cancelGeneration() = Unit
    override fun unload() = Unit
}
