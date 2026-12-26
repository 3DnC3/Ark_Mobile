package com.example.arkmobile.shared.library

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.arkmobile.shared.onUi
import kotlin.concurrent.Volatile
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.util.zip.ZipFile

internal class AndroidLibrary(private val appContext: Context) : ArkLibrary {
    private val root = File(appContext.filesDir, "library").apply { mkdirs() }
    private val originals = File(root, "originals").apply { mkdirs() }
    private val index = File(root, "index.txt")
    private val fileState = mutableStateListOf<LibraryFile>()
    private val lock = Any()
    @Volatile private var passages: List<Passage> = emptyList()
    @Volatile private var zimPaths: Map<String, String> = emptyMap()
    override var notice by mutableStateOf("")
    var picker: () -> Unit = {}

    init {
        PDFBoxResourceLoader.init(appContext)
        load()
    }

    override val files: List<LibraryFile> get() = fileState

    override fun chooseFiles() {
        picker()
    }

    override fun search(question: String): List<Passage> {
        val documents = synchronized(lock) { passages }
        val zims = synchronized(lock) { zimPaths.values.toList() }
        val zimHits = zims.take(4).flatMap { path ->
            ZimSearch.hits(path, question, 1).map { hit ->
                Passage(
                    source = File(path).name,
                    text = hit.snippet.take(700),
                    page = null,
                    section = hit.title.ifBlank { hit.path },
                    kind = SourceKind.ZIM,
                    target = File(path).name + "|" + hit.path,
                )
            }
        }
        return mergeSources(documents + zimHits, question)
    }

    override fun delete(id: String) {
        synchronized(lock) {
            val removedName = fileState.firstOrNull { it.id == id }?.name
            File(originals, id).deleteRecursively()
            val nextFiles = fileState.filter { it.id != id }
            passages = if (removedName == null) {
                passages
            } else {
                passages.filter { it.target.substringBefore('|') != removedName && it.source != removedName }
            }
            fileState.clear()
            fileState.addAll(nextFiles)
            zimPaths = zimPaths - id
            save()
        }
    }

    fun importUris(uris: List<Uri>) {
        val notes = mutableListOf<String>()
        for (uri in uris) {
            val name = displayName(uri)
            notes += importOne(name, uri)
        }
        onUi { notice = notes.joinToString("\n").ifBlank { "No files chosen." } }
    }

    private fun importOne(name: String, uri: Uri): String {
        val safe = name.substringAfterLast('/').substringAfterLast('\\').ifBlank { "file" }
        val extension = safe.substringAfterLast('.', "").lowercase()
        if (extension !in known) return "$safe was not imported."
        val id = System.currentTimeMillis().toString() + "-" + fileState.size
        val dir = File(originals, id).apply { mkdirs() }
        val dest = File(dir, uniqueName(safe))
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        } ?: return "$safe could not be opened."
        val extracted = runCatching { extract(dest, extension) }.getOrElse { "" }
        val indexable = extension in indexed
        val note = when {
            extension == "zim" -> "ZIM archive"
            !indexable -> "Stored. Text was not extracted."
            extracted.isBlank() -> "Text could not be extracted."
            else -> "Indexed"
        }
        val file = LibraryFile(id, dest.name, extension, dest.length(), note)
        val next = if (indexable && extracted.isNotBlank()) {
            splitPassages(dest.name, extracted.take(3_000_000)).map { it.copy(target = dest.name) }
        } else {
            emptyList()
        }
        synchronized(lock) {
            passages = passages + next
            if (extension == "zim") zimPaths = zimPaths + (id to dest.absolutePath)
        }
        onUi {
            synchronized(lock) {
                fileState.add(file)
                save()
            }
        }
        return "${dest.name}: $note"
    }

    private fun extract(file: File, extension: String): String {
        return when (extension) {
            "pdf" -> pdfText(file)
            "docx" -> zipEntryText(file, "word/document.xml")?.let(::docxXmlToText).orEmpty()
            "epub" -> epubText(file)
            "html", "htm" -> htmlToText(readText(file))
            "txt", "md", "markdown", "mdown", "csv", "json", "xml", "yaml", "yml" -> readText(file)
            else -> ""
        }
    }

    private fun pdfText(file: File): String {
        PDDocument.load(file).use { document ->
            val stripper = PDFTextStripper()
            val out = StringBuilder()
            for (page in 1..document.numberOfPages) {
                stripper.startPage = page
                stripper.endPage = page
                out.append("[").append(file.name).append(" - Page ").append(page).append("]\n")
                out.append(stripper.getText(document))
                out.append('\n')
                if (out.length > 3_000_000) break
            }
            return out.toString()
        }
    }

    private fun epubText(file: File): String {
        ZipFile(file).use { zip ->
            val entries = zip.entries().asSequence()
                .filter {
                    val name = it.name.lowercase()
                    !it.isDirectory && (name.endsWith(".xhtml") || name.endsWith(".html") || name.endsWith(".htm"))
                }
                .take(40)
                .toList()
            return entries.joinToString("\n\n") { entry ->
                val chapter = entry.name.substringAfterLast('/')
                "[$chapter]\n" + htmlToText(zip.getInputStream(entry).bufferedReader().use { it.readText() })
            }
        }
    }

    private fun zipEntryText(file: File, entryName: String): String? {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry(entryName) ?: return null
            return zip.getInputStream(entry).bufferedReader().use { it.readText() }
        }
    }

    private fun readText(file: File): String {
        val out = StringBuilder()
        file.bufferedReader().use { reader ->
            val buffer = CharArray(8192)
            while (out.length < 3_000_000) {
                val count = reader.read(buffer)
                if (count < 0) break
                out.append(buffer, 0, count)
            }
        }
        return out.toString()
    }

    private fun displayName(uri: Uri): String {
        val cursor = appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) return it.getString(index) ?: "file"
            }
        }
        return uri.lastPathSegment ?: "file"
    }

    private fun uniqueName(name: String): String {
        if (!File(originals, name).exists() && fileState.none { it.name.equals(name, ignoreCase = true) }) {
            val direct = originals.walkTopDown().any { it.isFile && it.name.equals(name, ignoreCase = true) }
            if (!direct) return name
        }
        val stem = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var number = 2
        while (true) {
            val candidate = if (ext == name) "$stem ($number)" else "$stem ($number).$ext"
            val taken = originals.walkTopDown().any { it.isFile && it.name.equals(candidate, ignoreCase = true) }
            if (!taken) return candidate
            number += 1
        }
    }

    private fun load() {
        if (!index.isFile) return
        val files = mutableListOf<LibraryFile>()
        val loaded = mutableListOf<Passage>()
        val zims = mutableMapOf<String, String>()
        for (line in index.readLines()) {
            val parts = unescape(line).split('\t')
            if (parts.isEmpty()) continue
            when (parts[0]) {
                "F" -> if (parts.size >= 6) {
                    files += LibraryFile(parts[1], parts[2], parts[3], parts[4].toLongOrNull() ?: 0L, parts[5])
                    if (parts[3] == "zim") {
                        val path = File(File(originals, parts[1]), parts[2])
                        if (path.isFile) zims[parts[1]] = path.absolutePath
                    }
                }
                "P" -> if (parts.size >= 5) {
                    loaded += Passage(
                        source = parts[1],
                        text = parts[4],
                        page = parts[2].toIntOrNull(),
                        section = parts[3].ifBlank { null },
                        kind = SourceKind.DOCUMENT,
                        target = parts[1],
                    )
                }
            }
        }
        fileState.clear()
        fileState.addAll(files)
        passages = loaded
        zimPaths = zims
    }

    private fun save() {
        val lines = mutableListOf<String>()
        for (file in fileState) {
            lines += listOf("F", file.id, file.name, file.extension, file.bytes.toString(), file.note).joinToString("\t") { escape(it) }
        }
        for (passage in passages) {
            lines += listOf(
                "P",
                passage.source,
                passage.page?.toString().orEmpty(),
                passage.section.orEmpty(),
                passage.text,
            ).joinToString("\t") { escape(it) }
        }
        index.writeText(lines.joinToString("\n"))
    }

    private fun escape(value: String): String =
        value.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")

    private fun unescape(value: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (char == '\\' && index + 1 < value.length) {
                when (value[index + 1]) {
                    '\\' -> out.append('\\')
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    else -> out.append(value[index + 1])
                }
                index += 2
            } else {
                out.append(char)
                index += 1
            }
        }
        return out.toString()
    }

    private companion object {
        val indexed = setOf(
            "pdf", "txt", "md", "markdown", "mdown", "docx", "epub",
            "html", "htm", "csv", "json", "xml", "yaml", "yml",
        )
        val known = indexed + setOf(
            "zim", "doc", "rtf", "pptx", "xlsx", "png", "jpg", "jpeg", "webp", "gif",
        )
    }
}

