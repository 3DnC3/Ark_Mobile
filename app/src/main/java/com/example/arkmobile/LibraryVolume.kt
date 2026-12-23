package com.example.arkmobile

import java.io.File

/**
 * Picks the app-specific directory that holds new library and model files.
 * Existing files are never moved or deleted. Phone databases stay on internal storage.
 */
internal object LibraryVolume {
    const val PRIMARY_ID = "primary"

    data class Volume(
        val id: String,
        val label: String,
        val directory: File,
        val removable: Boolean,
    )

    fun chooseRoot(
        selectedId: String,
        volumes: List<Volume>,
        primary: File,
        internalFallback: File,
    ): File {
        val fallback = if (primary.isDirectory) primary else internalFallback
        if (selectedId.isBlank() || selectedId == PRIMARY_ID) return fallback
        val match = volumes.firstOrNull { it.removable && it.id == selectedId }?.directory
        return if (match != null && match.isDirectory) match else fallback
    }
}
