package com.example.arkmobile.document

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap

/**
 * Identifies document file types by content URI metadata, extension, and header magic bytes.
 */
class FileTypeDetector(private val context: Context) {

    data class FileUriInfo(
        val displayName: String,
        val sizeBytes: Long,
        val mimeType: String?,
    )

    /**
     * Queries display name, size, and MIME type for a content:// or file:// URI.
     */
    fun queryUriInfo(uri: Uri): FileUriInfo {
        var name = "unknown_document"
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
                name = uri.lastPathSegment ?: "unknown_document"
            }
            val ext = MimeTypeMap.getFileExtensionFromUrl(uri.toString())
            if (ext.isNotEmpty()) {
                mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase())
            }
        }

        return FileUriInfo(displayName = name, sizeBytes = size, mimeType = mime)
    }

    /**
     * Detects FileType using URI metadata, extension, and magic bytes inspection.
     */
    fun detectFileType(uri: Uri): FileType {
        val uriInfo = queryUriInfo(uri)
        val ext = getExtensionFromName(uriInfo.displayName)

        // 1. Extension inspection
        val extType = FileType.fromExtension(ext)
        if (extType != FileType.UNKNOWN) {
            // Verify magic bytes if practical (e.g. PDF, DOCX, ZIM)
            val magicType = detectByMagicBytes(uri)
            if (magicType != FileType.UNKNOWN) {
                return magicType
            }
            return extType
        }

        // 2. MIME type inspection
        if (!uriInfo.mimeType.isNullOrEmpty()) {
            when {
                uriInfo.mimeType.contains("pdf") -> return FileType.PDF
                uriInfo.mimeType.contains("wordprocessingml") -> return FileType.DOCX
                uriInfo.mimeType.contains("msword") -> return FileType.DOC
                uriInfo.mimeType.contains("markdown") -> return FileType.MARKDOWN
                uriInfo.mimeType.contains("json") -> return FileType.JSON
                uriInfo.mimeType.contains("yaml") -> return FileType.YAML
                uriInfo.mimeType.contains("text/plain") -> return FileType.TXT
                uriInfo.mimeType.contains("text/html") -> return FileType.HTML
                uriInfo.mimeType.contains("epub") -> return FileType.EPUB
                uriInfo.mimeType.contains("rtf") -> return FileType.RTF
                uriInfo.mimeType.contains("csv") -> return FileType.CSV
                uriInfo.mimeType.contains("xml") -> return FileType.XML
                uriInfo.mimeType.contains("presentationml") -> return FileType.PPTX
                uriInfo.mimeType.contains("spreadsheetml") -> return FileType.XLSX
                uriInfo.mimeType.startsWith("image/") -> return FileType.IMAGE
                uriInfo.mimeType.contains("zim") -> return FileType.ZIM
            }
        }

        // 3. Fallback to magic bytes
        val magicType = detectByMagicBytes(uri)
        if (magicType != FileType.UNKNOWN) {
            return magicType
        }

        return FileType.UNKNOWN
    }

    /**
     * Inspects initial file header magic bytes to detect PDF, ZIP-based formats (DOCX/EPUB/XLSX/PPTX), ZIM, etc.
     */
    fun detectByMagicBytes(uri: Uri): FileType {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val header = ByteArray(16)
                val read = stream.read(header, 0, header.size)
                if (read < 4) return FileType.UNKNOWN

                // Check PDF: %PDF
                if (header[0] == 0x25.toByte() && header[1] == 0x50.toByte() &&
                    header[2] == 0x44.toByte() && header[3] == 0x46.toByte()
                ) {
                    return FileType.PDF
                }

                // Check ZIM: Magic 0x04 0x5A 0x49 0x4D or ZIM\x04
                if ((header[0] == 0x5A.toByte() && header[1] == 0x49.toByte() && header[2] == 0x4D.toByte()) ||
                    (header[0] == 0x04.toByte() && header[1] == 0x5A.toByte() && header[2] == 0x49.toByte())
                ) {
                    return FileType.ZIM
                }

                // Check RTF: {\rtf
                if (header[0] == 0x7B.toByte() && header[1] == 0x5C.toByte() &&
                    header[2] == 0x72.toByte() && header[3] == 0x74.toByte()
                ) {
                    return FileType.RTF
                }

                // Check PK Zip header: PK\x03\x04
                if (header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() && header[3] == 0x04.toByte()
                ) {
                    val name = queryUriInfo(uri).displayName
                    val ext = getExtensionFromName(name)
                    return when (ext) {
                        "docx" -> FileType.DOCX
                        "epub" -> FileType.EPUB
                        "xlsx" -> FileType.XLSX
                        "pptx" -> FileType.PPTX
                        "odt" -> FileType.ODT
                        "ods" -> FileType.ODS
                        else -> FileType.UNKNOWN
                    }
                }

                if (header[0] == 0xD0.toByte() && header[1] == 0xCF.toByte() &&
                    header[2] == 0x11.toByte() && header[3] == 0xE0.toByte()
                ) {
                    val ext = getExtensionFromName(queryUriInfo(uri).displayName)
                    return when (ext) {
                        "doc" -> FileType.DOC
                        "xls" -> FileType.XLS
                        "ppt" -> FileType.PPT
                        else -> FileType.UNKNOWN
                    }
                }

                FileType.UNKNOWN
            } ?: FileType.UNKNOWN
        } catch (_: Exception) {
            FileType.UNKNOWN
        }
    }

    private fun getExtensionFromName(name: String): String {
        val idx = name.lastIndexOf('.')
        return if (idx != -1 && idx < name.length - 1) {
            name.substring(idx + 1).lowercase()
        } else ""
    }
}
