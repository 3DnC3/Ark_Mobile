package com.example.arkmobile.shared.identify

import com.example.arkmobile.shared.model.TransferResult

internal class IosPlantPlatform : PlantPlatform {
    override fun freeBytes(): Long = 0L
    override fun readyBytes(fileName: String): Long = 0L
    override fun download(file: PlantFile, onProgress: (Long) -> Unit): TransferResult = TransferResult.Interrupted
    override fun cancelDownload() = Unit
    override fun deleteAll() = Unit
    override fun identify(photoPath: String, missing: String, couldNot: String): String = missing
    override fun release() = Unit
}
