package com.example.arkmobile.library

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryFileVisibilityTest {

    @Test
    fun legitimateUserImportedDbFilesRemainVisible() {
        withLibrary { libraryDir ->
            val userDb1 = createFile(libraryDir, "documents/user_notes.db")
            val userDb2 = createFile(libraryDir, "custom_folder/my_database.db")
            val userDb3 = createFile(libraryDir, "books.db")

            assertTrue("User notes DB should be visible", LibraryFileVisibility.isUserContent(libraryDir, userDb1))
            assertTrue("Custom folder DB should be visible", LibraryFileVisibility.isUserContent(libraryDir, userDb2))
            assertTrue("Books DB should be visible", LibraryFileVisibility.isUserContent(libraryDir, userDb3))
        }
    }

    @Test
    fun internalDatabasesAndJournalWalShmFilesAreHidden() {
        withLibrary { libraryDir ->
            val docIndexDb = createFile(libraryDir, "databases/document_index.db")
            val mapMemoryDb = createFile(libraryDir, "databases/map_memory.db")
            val docIndexRootDb = createFile(libraryDir, "document_index.db")
            val mapMemoryRootDb = createFile(libraryDir, "map_memory.db")

            val journalFile = createFile(libraryDir, "documents/data.db-journal")
            val walFile = createFile(libraryDir, "documents/data.db-wal")
            val shmFile = createFile(libraryDir, "documents/data.db-shm")

            assertFalse("document_index.db in databases/ should be hidden", LibraryFileVisibility.isUserContent(libraryDir, docIndexDb))
            assertFalse("map_memory.db in databases/ should be hidden", LibraryFileVisibility.isUserContent(libraryDir, mapMemoryDb))
            assertFalse("document_index.db at root should be hidden", LibraryFileVisibility.isUserContent(libraryDir, docIndexRootDb))
            assertFalse("map_memory.db at root should be hidden", LibraryFileVisibility.isUserContent(libraryDir, mapMemoryRootDb))

            assertFalse(".db-journal file should be hidden", LibraryFileVisibility.isUserContent(libraryDir, journalFile))
            assertFalse(".db-wal file should be hidden", LibraryFileVisibility.isUserContent(libraryDir, walFile))
            assertFalse(".db-shm file should be hidden", LibraryFileVisibility.isUserContent(libraryDir, shmFile))
        }
    }

    @Test
    fun internalApplicationDirectoriesAreHidden() {
        withLibrary { libraryDir ->
            val inDatabases = createFile(libraryDir, "databases/custom.txt")
            val inCache = createFile(libraryDir, "cache/temp.txt")
            val inCaches = createFile(libraryDir, "caches/data.bin")
            val inIndex = createFile(libraryDir, "index/terms.dat")
            val inIndexes = createFile(libraryDir, "indexes/search.idx")
            val inExtracted = createFile(libraryDir, "documents/extracted/by-id/00000000-0000-0000-0000-000000000001.txt")

            assertFalse("File in databases/ should be hidden", LibraryFileVisibility.isUserContent(libraryDir, inDatabases))
            assertFalse("File in cache/ should be hidden", LibraryFileVisibility.isUserContent(libraryDir, inCache))
            assertFalse("File in caches/ should be hidden", LibraryFileVisibility.isUserContent(libraryDir, inCaches))
            assertFalse("File in index/ should be hidden", LibraryFileVisibility.isUserContent(libraryDir, inIndex))
            assertFalse("File in indexes/ should be hidden", LibraryFileVisibility.isUserContent(libraryDir, inIndexes))
            assertFalse("File in documents/extracted/ should be hidden", LibraryFileVisibility.isUserContent(libraryDir, inExtracted))
        }
    }

    @Test
    fun temporaryAndCatalogFilesAreHidden() {
        withLibrary { libraryDir ->
            val partialFile = createFile(libraryDir, "documents/guide.pdf.partial")
            val tmpJsonFile = createFile(libraryDir, "catalog.json.tmp")
            val catalogFile = createFile(libraryDir, "library_catalog.json")

            assertFalse(".partial file should be hidden", LibraryFileVisibility.isUserContent(libraryDir, partialFile))
            assertFalse(".json.tmp file should be hidden", LibraryFileVisibility.isUserContent(libraryDir, tmpJsonFile))
            assertFalse("library_catalog.json should be hidden", LibraryFileVisibility.isUserContent(libraryDir, catalogFile))
        }
    }

    @Test
    fun legitimateUserDocumentsAndMapFilesRemainVisible() {
        withLibrary { libraryDir ->
            val pdf = createFile(libraryDir, "documents/manual.pdf")
            val txt = createFile(libraryDir, "documents/notes.txt")
            val md = createFile(libraryDir, "documents/readme.md")
            val docx = createFile(libraryDir, "documents/report.docx")
            val zim = createFile(libraryDir, "kiwix/wikipedia.zim")
            val mbtiles = createFile(libraryDir, "maps/region.mbtiles")
            val gpx = createFile(libraryDir, "maps/trail.gpx")
            val kml = createFile(libraryDir, "maps/area.kml")
            val geojson = createFile(libraryDir, "maps/data.geojson")

            assertTrue("PDF document should be visible", LibraryFileVisibility.isUserContent(libraryDir, pdf))
            assertTrue("TXT document should be visible", LibraryFileVisibility.isUserContent(libraryDir, txt))
            assertTrue("Markdown document should be visible", LibraryFileVisibility.isUserContent(libraryDir, md))
            assertTrue("DOCX document should be visible", LibraryFileVisibility.isUserContent(libraryDir, docx))
            assertTrue("ZIM file should be visible", LibraryFileVisibility.isUserContent(libraryDir, zim))
            assertTrue("MBTiles map should be visible", LibraryFileVisibility.isUserContent(libraryDir, mbtiles))
            assertTrue("GPX map should be visible", LibraryFileVisibility.isUserContent(libraryDir, gpx))
            assertTrue("KML map should be visible", LibraryFileVisibility.isUserContent(libraryDir, kml))
            assertTrue("GeoJSON map should be visible", LibraryFileVisibility.isUserContent(libraryDir, geojson))
        }
    }

    private fun createFile(libraryDir: File, relativePath: String): File {
        val file = File(libraryDir, relativePath)
        file.parentFile?.mkdirs()
        file.writeText("dummy content")
        return file
    }

    private fun withLibrary(block: (File) -> Unit) {
        val libraryDir = File(
            System.getProperty("java.io.tmpdir"),
            "ark-visibility-test-${System.nanoTime()}",
        ).apply { mkdirs() }
        try {
            block(libraryDir)
        } finally {
            libraryDir.deleteRecursively()
        }
    }
}
