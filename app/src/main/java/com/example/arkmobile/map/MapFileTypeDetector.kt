package com.example.arkmobile.map

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap

/**
 * Reads the display name, size, and MIME type of a content:// or file:// URI.
 * Format classification is done by [com.example.arkmobile.importing.ImportSniffer].
 */
class MapFileTypeDetector(private val context: Context) {

    data class MapUriInfo(
        val displayName: String,
        val sizeBytes: Long,
        val mimeType: String?,
    )

    fun queryUriInfo(uri: Uri): MapUriInfo {
        var name = "unknown_map"
        var size = 0L
        var mime: String? = null

        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIndex != -1 && !cursor.isNull(nameIndex)) {
                        name = cursor.getString(nameIndex)
                    }
                    if (sizeIndex != -1 && !cursor.isNull(sizeIndex)) {
                        size = cursor.getLong(sizeIndex)
                    }
                }
            }
            mime = context.contentResolver.getType(uri)
        } else if (uri.scheme == ContentResolver.SCHEME_FILE || uri.path != null) {
            val path = uri.path ?: ""
            val file = java.io.File(path)
            if (file.exists()) {
                name = file.name
                size = file.length()
            } else {
                name = uri.lastPathSegment ?: "unknown_map"
            }
            val ext = MimeTypeMap.getFileExtensionFromUrl(uri.toString())
            if (ext.isNotEmpty()) {
                mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase())
            }
        }

        return MapUriInfo(displayName = name, sizeBytes = size, mimeType = mime)
    }
}
