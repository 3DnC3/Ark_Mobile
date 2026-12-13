package com.example.arkmobile

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Manages storage locations and file operations for downloaded offline library content.
 */
class LibraryStorageManager(private val context: Context) {

    /**
     * Resolved once: getExternalFilesDir crosses into the system package
     * manager, and every directory getter used to call it again.
     */
    private val filesRoot: File? by lazy { context.getExternalFilesDir(null) }

    /**
     * Main folder for downloaded library files:
     * /sdcard/Android/data/com.example.arkmobile/files/library/
     */
    val libraryDir: File
        get() {
            val dir = File(filesRoot, LIBRARY_FOLDER)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            return dir
        }

    /**
     * Directory dedicated to offline AI models (.litert, .bin, .tflite).
     * Path: .../files/models/
     */
    val modelsDir: File
        get() = File(filesRoot, "models").also { if (!it.exists()) it.mkdirs() }

    /**
     * Directory dedicated to repositories downloaded via the Download Center.
     * Path: .../files/library/repositories/
     */
    val documentsDir: File
        get() = File(libraryDir, "documents").also { if (!it.exists()) it.mkdirs() }

    /** Returns the stable sidecar path for a registered document ID. */
    fun extractedSidecarFile(documentId: String): File =
        DocumentSidecarPaths.sidecarFile(libraryDir, documentId)

    val mapsDir: File
        get() = File(libraryDir, "maps").also { if (!it.exists()) it.mkdirs() }

    /**
     * Returns a list of all downloaded map files (.mbtiles, .gpx, .kml, .geojson, etc.).
     * Suspends on the IO dispatcher: walking the tree on the caller's thread
     * (often the UI thread) was the main-thread I/O this API invited.
     */
    suspend fun getDownloadedMaps(): List<File> = withContext(Dispatchers.IO) {
        mapsDir.walkTopDown().filter { it.isFile }.toList()
    }

    /**
     * Returns a list of all downloaded files in the library.
     */
    suspend fun getDownloadedFiles(): List<File> = withContext(Dispatchers.IO) {
        libraryDir.walkTopDown().filter { file ->
            file.isFile &&
                !file.name.endsWith(".partial") &&
                file.name != "library_catalog.json" &&
                !file.name.endsWith(".json.tmp")
        }.toList()
    }

    companion object {
        const val LIBRARY_FOLDER = "library"
    }
}

internal object DocumentSidecarPaths {
    private val uuidPattern = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
    )

    fun ensureByIdDirectory(libraryDir: File): File {
        if (!libraryDir.exists()) {
            require(libraryDir.mkdirs()) { "Could not create the library directory." }
        }
        require(libraryDir.isDirectory) { "The library path is not a directory." }

        val root = libraryDir.canonicalFile
        var current = root
        for (segment in listOf("documents", "extracted", "by-id")) {
            val child = File(current, segment)
            if (!child.exists()) {
                require(child.mkdir()) { "Could not create the ID-based extracted-text directory." }
            }
            require(child.isDirectory) { "An extracted-text path component is not a directory." }

            current = child.canonicalFile
            require(current != root && com.example.arkmobile.library.LibraryPaths.isInside(root, current)) {
                "The ID-based extracted-text directory must stay inside the library."
            }
        }
        return current
    }

    fun sidecarFile(libraryDir: File, documentId: String): File {
        val normalizedId = normalizeDocumentId(documentId)
        val directory = ensureByIdDirectory(libraryDir)
        val expected = File(directory, "$normalizedId.txt").absoluteFile
        val canonical = expected.canonicalFile
        require(canonical == expected && canonical.parentFile == directory) {
            "The ID-based sidecar path must remain directly inside its directory."
        }
        val root = libraryDir.canonicalFile
        require(com.example.arkmobile.library.LibraryPaths.isInside(root, canonical)) {
            "The ID-based sidecar path must stay inside the library."
        }
        return canonical
    }

    private fun normalizeDocumentId(documentId: String): String {
        require(uuidPattern.matches(documentId)) { "Document ID must be a UUID." }
        val uuid = try {
            java.util.UUID.fromString(documentId)
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("Document ID must be a UUID.", error)
        }
        return uuid.toString()
    }
}
