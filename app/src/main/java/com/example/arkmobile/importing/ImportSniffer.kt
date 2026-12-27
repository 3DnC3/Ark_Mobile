package com.example.arkmobile.importing

import com.example.arkmobile.document.FileType
import com.example.arkmobile.map.MapFileType
import java.nio.charset.Charset

/**
 * Classifies a file from its name and a short header. This does not open the payload.
 * Only formats with a tested reader are reported as importable.
 */
enum class ImportDisposition {
    DOCUMENT,
    MAP,
    ARCHIVE,
    UNSUPPORTED,
    CORRUPT,
}

data class SniffResult(
    val disposition: ImportDisposition,
    val fileType: FileType? = null,
    val mapType: MapFileType? = null,
    val extension: String? = null,
    val message: String,
)

object ImportSniffer {

    const val SUPPORTED_SUMMARY =
        "Supported documents: TXT, Markdown, PDF, DOC, DOCX, RTF, ODT, EPUB, MOBI, HTML, CSV, JSON, XML, XLS, XLSX, ODS, PPT, and PPTX. " +
            "Supported maps: MBTiles, GPX, KML. Supported archives: ZIM. ZIP files are unpacked into those documents."

    private val latin1: Charset = Charsets.ISO_8859_1

    fun classify(fileName: String, header: ByteArray): SniffResult {
        val ext = extensionOf(fileName)
        val text = headerText(header)
        val kind = headerKind(header, text)

        return when (ext) {
            "txt" -> textDocument(FileType.TXT, "txt", header)
            "md", "markdown", "mdown" -> textDocument(FileType.MARKDOWN, "md", header)
            "pdf" -> if (kind == HeaderKind.PDF) {
                document(FileType.PDF, "pdf", "PDF")
            } else {
                corrupt("This file is named as a PDF but does not start with %PDF.")
            }
            "docx" -> if (kind == HeaderKind.ZIP) {
                document(FileType.DOCX, "docx", "DOCX")
            } else {
                corrupt("This file is named as a DOCX but is not a ZIP package.")
            }
            "epub" -> if (kind == HeaderKind.ZIP) {
                document(FileType.EPUB, "epub", "EPUB")
            } else {
                corrupt("This file is named as an EPUB but is not a ZIP package.")
            }
            "html", "htm" -> textDocument(FileType.HTML, ext, header)
            "csv" -> textDocument(FileType.CSV, "csv", header)
            "json" -> textDocument(FileType.JSON, "json", header)
            "xml" -> textDocument(FileType.XML, "xml", header)
            "yaml", "yml" -> textDocument(FileType.YAML, ext, header)
            "rtf" -> if (text.trimStart().startsWith("{\\rtf", ignoreCase = true)) {
                document(FileType.RTF, "rtf", "RTF")
            } else {
                corrupt("This file is named as RTF but does not start with {\\rtf.")
            }
            "doc" -> oleDocument(FileType.DOC, "doc", "DOC", kind)
            "xls" -> oleDocument(FileType.XLS, "xls", "XLS", kind)
            "ppt" -> oleDocument(FileType.PPT, "ppt", "PPT", kind)
            "odt" -> zipDocument(FileType.ODT, "odt", "ODT", kind)
            "ods" -> zipDocument(FileType.ODS, "ods", "ODS", kind)
            "xlsx" -> zipDocument(FileType.XLSX, "xlsx", "XLSX", kind)
            "pptx" -> zipDocument(FileType.PPTX, "pptx", "PPTX", kind)
            "mobi" -> if (isMobi(header)) {
                document(FileType.MOBI, "mobi", "MOBI")
            } else {
                corrupt("This file is named as MOBI but does not have a MOBI header.")
            }
            "zip" -> if (kind == HeaderKind.ZIP) {
                SniffResult(
                    disposition = ImportDisposition.ARCHIVE,
                    extension = "zip",
                    message = "ZIP",
                )
            } else {
                corrupt("This file is named as a ZIP archive but is not a ZIP package.")
            }
            "mbtiles" -> if (kind == HeaderKind.SQLITE) {
                map(MapFileType.MBTILES, "mbtiles", "MBTiles")
            } else {
                corrupt("This file is named as MBTiles but is not a SQLite database.")
            }
            "gpx" -> if (text.contains("<gpx", ignoreCase = true)) {
                map(MapFileType.GPX, "gpx", "GPX")
            } else {
                corrupt("This file is named as GPX but does not contain a <gpx> element.")
            }
            "kml" -> if (text.contains("<kml", ignoreCase = true)) {
                map(MapFileType.KML, "kml", "KML")
            } else {
                corrupt("This file is named as KML but does not contain a <kml> element.")
            }
            "zim" -> if (kind == HeaderKind.ZIM) {
                archive()
            } else {
                corrupt("This file is named as a ZIM archive but does not start with the ZIM header.")
            }
            else -> when {
                ext in KNOWN_UNSUPPORTED -> unsupported(unsupportedMessage(ext))
                kind == HeaderKind.PDF -> document(FileType.PDF, "pdf", "PDF")
                kind == HeaderKind.SQLITE && (ext.isEmpty() || ext == "sqlite" || ext == "db") ->
                    map(MapFileType.MBTILES, "mbtiles", "MBTiles")
                text.contains("<gpx", ignoreCase = true) -> map(MapFileType.GPX, "gpx", "GPX")
                text.contains("<kml", ignoreCase = true) -> map(MapFileType.KML, "kml", "KML")
                kind == HeaderKind.ZIP -> unsupported(
                    "This ZIP package is not a supported document. $SUPPORTED_SUMMARY",
                )
                else -> unsupported("Unsupported file. $SUPPORTED_SUMMARY")
            }
        }
    }

    private fun textDocument(type: FileType, extension: String, header: ByteArray): SniffResult {
        if (header.any { it == 0.toByte() }) {
            return corrupt("This .$extension file contains binary data and cannot be read as text.")
        }
        return document(type, extension, type.displayName)
    }

    private fun oleDocument(type: FileType, extension: String, label: String, kind: HeaderKind): SniffResult {
        if (kind == HeaderKind.OLE) return document(type, extension, label)
        return corrupt("This file is named as $label but is not an OLE document.")
    }

    private fun zipDocument(type: FileType, extension: String, label: String, kind: HeaderKind): SniffResult {
        if (kind == HeaderKind.ZIP) return document(type, extension, label)
        return corrupt("This file is named as $label but is not a ZIP package.")
    }

    private fun isMobi(header: ByteArray): Boolean {
        if (header.size < 68) return false
        return String(header, 60, 8, latin1) == "BOOKMOBI"
    }

    private fun document(type: FileType, extension: String, label: String) = SniffResult(
        disposition = ImportDisposition.DOCUMENT,
        fileType = type,
        extension = extension,
        message = label,
    )

    private fun archive() = SniffResult(
        disposition = ImportDisposition.ARCHIVE,
        fileType = FileType.ZIM,
        extension = "zim",
        message = "ZIM",
    )

    private fun map(type: MapFileType, extension: String, label: String) = SniffResult(
        disposition = ImportDisposition.MAP,
        mapType = type,
        extension = extension,
        message = label,
    )

    private fun corrupt(message: String) = SniffResult(
        disposition = ImportDisposition.CORRUPT,
        message = message,
    )

    private fun unsupported(message: String) = SniffResult(
        disposition = ImportDisposition.UNSUPPORTED,
        message = message,
    )

    private fun unsupportedMessage(ext: String): String {
        val label = ext.uppercase()
        return "$label is recognized but does not have a tested reader yet. $SUPPORTED_SUMMARY"
    }

    fun extensionOf(fileName: String): String {
        val leaf = fileName.substringAfterLast('/').substringAfterLast('\\')
        val dot = leaf.lastIndexOf('.')
        if (dot < 0 || dot == leaf.lastIndex) return ""
        return leaf.substring(dot + 1).lowercase()
    }

    private fun headerText(header: ByteArray): String {
        if (header.isEmpty()) return ""
        var start = 0
        if (header.size >= 3 &&
            header[0] == 0xEF.toByte() &&
            header[1] == 0xBB.toByte() &&
            header[2] == 0xBF.toByte()
        ) {
            start = 3
        }
        return String(header, start, header.size - start, Charsets.UTF_8)
    }

    private fun headerKind(header: ByteArray, text: String): HeaderKind {
        if (header.size >= 5) {
            val prefix = String(header, 0, minOf(8, header.size), latin1).trimStart()
            if (prefix.startsWith("%PDF")) return HeaderKind.PDF
        }
        if (text.trimStart().startsWith("%PDF")) return HeaderKind.PDF
        if (header.size >= 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            (header[2] == 0x03.toByte() || header[2] == 0x05.toByte() || header[2] == 0x07.toByte())
        ) {
            return HeaderKind.ZIP
        }
        if (header.size >= 15 && String(header, 0, 15, latin1) == "SQLite format 3") {
            return HeaderKind.SQLITE
        }
        if (header.size >= 4 &&
            header[0] == 0x5A.toByte() &&
            header[1] == 0x49.toByte() &&
            header[2] == 0x4D.toByte() &&
            header[3] == 0x04.toByte()
        ) {
            return HeaderKind.ZIM
        }
        if (header.size >= 8 &&
            header[0] == 0xD0.toByte() && header[1] == 0xCF.toByte() &&
            header[2] == 0x11.toByte() && header[3] == 0xE0.toByte()
        ) {
            return HeaderKind.OLE
        }
        return HeaderKind.OTHER
    }

    private enum class HeaderKind {
        PDF,
        ZIP,
        SQLITE,
        ZIM,
        OLE,
        OTHER,
    }

    private val KNOWN_UNSUPPORTED = setOf(
        "pmtiles", "gpkg", "osm", "pbf", "kmz", "geojson", "shp", "tif", "tiff",
        "dem", "hgt", "gguf", "litertlm", "onnx", "tflite", "apk", "so",
    )
}
