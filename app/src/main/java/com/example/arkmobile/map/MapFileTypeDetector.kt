package com.example.arkmobile.map

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap

/**
 * Identifies offline map file formats from content:// and file:// URIs using name extensions, MIME types, and header magic bytes.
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

    /**
     * Detects MapFileType by Extension, MIME type, and magic bytes.
     */
    fun detectMapFileType(uri: Uri): MapFileType {
        val info = queryUriInfo(uri)
        val ext = getExtensionFromName(info.displayName)

        val extType = MapFileType.fromExtension(ext)
        if (extType != MapFileType.UNKNOWN) {
            val magicType = detectByMagicBytes(uri, ext)
            if (magicType != MapFileType.UNKNOWN) {
                return magicType
            }
            return extType
        }

        val magicType = detectByMagicBytes(uri, ext)
        if (magicType != MapFileType.UNKNOWN) {
            return magicType
        }

        return MapFileType.UNKNOWN
    }

    private fun detectByMagicBytes(uri: Uri, filenameExt: String): MapFileType {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val header = ByteArray(64)
                val read = stream.read(header, 0, header.size)
                if (read < 4) return MapFileType.UNKNOWN

                val headerStr = String(header, 0, read, Charsets.UTF_8)

                // 1. SQLite Header: "SQLite format 3\0"
                if (headerStr.startsWith("SQLite format 3")) {
                    return if (filenameExt.equals("gpkg", ignoreCase = true)) MapFileType.GPKG else MapFileType.MBTILES
                }

                // 2. PMTiles Header: "PMTiles" (first 7 bytes)
                if (headerStr.startsWith("PMTiles")) {
                    return MapFileType.PMTILES
                }

                // 3. XML Formats (<gpx or <kml)
                if (headerStr.contains("<gpx", ignoreCase = true)) return MapFileType.GPX
                if (headerStr.contains("<kml", ignoreCase = true)) return MapFileType.KML

                // 4. GeoJSON
                if (headerStr.contains("FeatureCollection", ignoreCase = true) ||
                    (headerStr.contains("\"type\"") && headerStr.contains("\"coordinates\""))
                ) {
                    return MapFileType.GEOJSON
                }

                MapFileType.UNKNOWN
            } ?: MapFileType.UNKNOWN
        } catch (_: Exception) {
            MapFileType.UNKNOWN
        }
    }

    private fun getExtensionFromName(name: String): String {
        val idx = name.lastIndexOf('.')
        return if (idx != -1 && idx < name.length - 1) {
            name.substring(idx + 1).lowercase()
        } else ""
    }
}
