package com.example.arkmobile

import android.content.Context
import java.io.File

/**
 * Manages storage locations and file operations for downloaded offline library content.
 */
class LibraryStorageManager(private val context: Context) {

    /**
     * Main folder for downloaded library files:
     * /sdcard/Android/data/com.example.arkmobile/files/library/
     */
    val libraryDir: File
        get() {
            val dir = File(context.getExternalFilesDir(null), LIBRARY_FOLDER)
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
        get() = File(context.getExternalFilesDir(null), "models").also { if (!it.exists()) it.mkdirs() }

    /**
     * Directory dedicated to repositories downloaded via the Download Center.
     * Path: .../files/library/repositories/
     */
    val repositoriesDir: File
        get() = File(libraryDir, "repositories").also { if (!it.exists()) it.mkdirs() }

    val documentsDir: File
        get() = File(libraryDir, "documents").also { if (!it.exists()) it.mkdirs() }

    val extractedDir: File
        get() = File(documentsDir, "extracted").also { if (!it.exists()) it.mkdirs() }

    val databaseDir: File
        get() = File(libraryDir, "databases").also { if (!it.exists()) it.mkdirs() }

    val mediaDir: File
        get() = File(libraryDir, "media").also { if (!it.exists()) it.mkdirs() }

    val mapsDir: File
        get() = File(libraryDir, "maps").also { if (!it.exists()) it.mkdirs() }

    /**
     * Returns a list of all downloaded map files (.mbtiles, .gpx, .kml, .geojson, etc.).
     */
    fun getDownloadedMaps(): List<File> {
        return mapsDir.walkTopDown().filter { it.isFile }.toList()
    }

    /**
     * Returns a list of all downloaded repository files and folders.
     */
    fun getDownloadedRepositories(): List<File> {
        return repositoriesDir.listFiles()?.toList() ?: emptyList()
    }

    /**
     * Returns the total storage space (in bytes) used by downloaded content.
     */
    fun getTotalStorageUsedBytes(): Long {
        return libraryDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * Returns a list of all downloaded files in the library.
     */
    fun getDownloadedFiles(): List<File> {
        return libraryDir.walkTopDown().filter { file ->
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
