package com.example.arkmobile.importing

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.arkmobile.library.CatalogEntry
import com.example.arkmobile.storage.StorageBrowser
import com.example.arkmobile.library.DocumentExtractionStatus
import com.example.arkmobile.library.IndexedDocument
import com.example.arkmobile.library.LibraryCatalog
import com.example.arkmobile.library.LibraryDocumentIndex
import com.example.arkmobile.library.LibraryFileIndex
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Syscall check for the no-follow walk. These links stay inside this test
 * directory. A passing Clear result is one read; it is not atomic with a later
 * Java delete or rename.
 */
@RunWith(AndroidJUnit4::class)
class MarkerDirectoryGuardTest {
    private lateinit var testDir: File
    private lateinit var internalRoot: File
    private lateinit var library: File
    private lateinit var symlinkLibrary: File
    private val links = ArrayList<File>()

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val external = requireNotNull(context.getExternalFilesDir(null))
        testDir = File(external, "test_marker_${UUID.randomUUID()}").apply { mkdirs() }
        library = prepareLibrary(testDir)
        internalRoot = File(context.filesDir, "test_marker_${UUID.randomUUID()}").apply { mkdirs() }
        symlinkLibrary = prepareLibrary(internalRoot)
    }

    @After
    fun tearDown() {
        links.asReversed().forEach { link -> link.delete() }
        if (::testDir.isInitialized) testDir.deleteRecursively()
        if (::internalRoot.isInitialized) internalRoot.deleteRecursively()
    }

    private fun prepareLibrary(parent: File): File {
        val created = File(parent, "library").apply { mkdirs() }
        File(created, "documents").mkdirs()
        File(created, "databases").mkdirs()
        listOf(
            "categorize-pending",
            "categorize-held",
            "categorize-invalid",
            "categorize-staging",
        ).forEach { File(created, "databases/$it").mkdirs() }
        return created
    }

    @Test
    fun nativeWalkAcceptsAnOrdinaryFileAndOrdinaryAbsence() {
        val note = file("documents/note.txt", "note")
        val missing = File(library, "documents/missing.txt")

        assertEquals(MarkerDirectoryGuard.Inspection.Clear(false), MarkerDirectoryGuard.inspect(library, note))
        assertEquals(MarkerDirectoryGuard.Inspection.Clear(true), MarkerDirectoryGuard.inspect(library, missing))
        assertNull(MarkerDirectoryGuard.refusal(library, note))
    }

    @Test
    fun outwardAndAncestorSymlinksAreProtectedWithoutFollowingTheTarget() {
        val note = file("documents/note.txt", "note", symlinkLibrary)
        val outward = link(note.absolutePath, File(symlinkLibrary, "databases/categorize-pending/out"))
        val ancestor = link(note.absolutePath, File(symlinkLibrary, "databases/alias"))
        val top = link(note.absolutePath, File(symlinkLibrary, "top"))

        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryInside), MarkerDirectoryGuard.inspect(symlinkLibrary, outward))
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryAncestor), MarkerDirectoryGuard.inspect(symlinkLibrary, ancestor))
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryAncestor), MarkerDirectoryGuard.inspect(symlinkLibrary, top))
        assertTrue(note.isFile)
    }

    @Test
    fun inwardRelativeAndAbsoluteSymlinksAreProtected() {
        val secret = file("databases/categorize-pending/secret.txt", "secret", symlinkLibrary)
        val absolute = link(secret.absolutePath, File(symlinkLibrary, "documents/absolute"))
        val relative = link("../databases/categorize-pending/secret.txt", File(symlinkLibrary, "documents/relative"))
        val leaf = link(File(symlinkLibrary, "databases/categorize-pending").absolutePath, File(symlinkLibrary, "documents/leaf"))
        val ancestor = link(File(symlinkLibrary, "databases").absolutePath, File(symlinkLibrary, "documents/ancestor"))
        val index = file("databases/document_index.db", "db", symlinkLibrary)
        val indexLink = link(index.absolutePath, File(symlinkLibrary, "documents/index"))

        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetInside), MarkerDirectoryGuard.inspect(symlinkLibrary, absolute))
        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetInside), MarkerDirectoryGuard.inspect(symlinkLibrary, relative))
        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetEquals), MarkerDirectoryGuard.inspect(symlinkLibrary, leaf))
        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetAncestor), MarkerDirectoryGuard.inspect(symlinkLibrary, ancestor))
        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(false, link = true),
            MarkerDirectoryGuard.inspect(symlinkLibrary, indexLink),
        )
        assertTrue(secret.isFile)
    }

    @Test
    fun danglingSymlinkIsUnresolvedEvenWhenCanonicalFileReturns() {
        val dangling = link(
            File(symlinkLibrary, "documents/missing-target").absolutePath,
            File(symlinkLibrary, "documents/dangling"),
        )
        val namedLikeProtected = link(
            File(symlinkLibrary, "databases/categorize-pending/missing").absolutePath,
            File(symlinkLibrary, "documents/dangling-protected-name"),
        )
        val canonicalResults = listOf(dangling, namedLikeProtected).map { link ->
            runCatching { link.canonicalFile.path }.toString()
        }

        assertTrue(canonicalResults.all { it.isNotEmpty() })
        assertEquals(unresolved(MarkerDirectoryGuard.Reason.Dangling), MarkerDirectoryGuard.inspect(symlinkLibrary, dangling))
        assertEquals(
            unresolved(MarkerDirectoryGuard.Reason.Dangling),
            MarkerDirectoryGuard.inspect(symlinkLibrary, namedLikeProtected),
        )
        assertEquals(
            MarkerDirectoryGuard.Inspection.Clear(true),
            MarkerDirectoryGuard.inspect(symlinkLibrary, File(symlinkLibrary, "documents/missing-target")),
        )
        assertEquals(
            protected(MarkerDirectoryGuard.Reason.EntryInside),
            MarkerDirectoryGuard.inspect(symlinkLibrary, File(symlinkLibrary, "databases/categorize-pending/missing")),
        )
    }

    @Test
    fun inaccessiblePathIsUnresolved() {
        val blocked = File(library, "documents/blocked")
        blocked.mkdirs()
        val child = File(blocked, "child.txt")
        child.writeText("x")
        try {
            Os.chmod(blocked.absolutePath, 0)
            val inspection = MarkerDirectoryGuard.inspect(library, child)
            if (inspection == unresolved(MarkerDirectoryGuard.Reason.Inaccessible)) return
            val probe = MarkerDirectoryGuard.inspect(library, File("/data/adb"))
            assertEquals(unresolved(MarkerDirectoryGuard.Reason.Inaccessible), probe)
        } finally {
            restoreMode(blocked)
        }
    }

    @Test
    fun protectedAncestorsLookalikesAndReplacementAreDistinct() {
        val leaves = listOf(
            "categorize-pending",
            "categorize-held",
            "categorize-invalid",
            "categorize-staging",
        )
        assertEquals(protected(MarkerDirectoryGuard.Reason.EntryAncestor), MarkerDirectoryGuard.inspect(library, library))
        assertEquals(
            protected(MarkerDirectoryGuard.Reason.EntryAncestor),
            MarkerDirectoryGuard.inspect(library, File(library, "databases")),
        )
        leaves.forEach { leaf ->
            val dir = File(library, "databases/$leaf")
            assertEquals(protected(MarkerDirectoryGuard.Reason.EntryEquals), MarkerDirectoryGuard.inspect(library, dir))
            dir.delete()
            assertEquals(protected(MarkerDirectoryGuard.Reason.EntryEquals), MarkerDirectoryGuard.inspect(library, dir))
            dir.mkdirs()
        }

        val extra = file("databases/categorize-pending-extra/ok.txt", "ok")
        val note = file("documents/note.txt", "note")
        assertEquals(MarkerDirectoryGuard.Inspection.Clear(false), MarkerDirectoryGuard.inspect(library, extra))
        assertEquals(MarkerDirectoryGuard.Inspection.Clear(false), MarkerDirectoryGuard.inspect(library, note))
    }

    @Test
    fun replacedOrdinaryFileWithProtectedSymlinkIsRefused() {
        val note = file("documents/note.txt", "note", symlinkLibrary)
        assertTrue(note.delete())
        link(File(symlinkLibrary, "databases/categorize-pending").absolutePath, note)
        assertEquals(protected(MarkerDirectoryGuard.Reason.TargetEquals), MarkerDirectoryGuard.inspect(symlinkLibrary, note))
    }

    @Test
    fun batchPreflightRefusesAProtectedPartialBeforeDeletingAnything() {
        val safe = file("documents/safe.txt", "safe", symlinkLibrary)
        val safePartial = link(
            File(symlinkLibrary, "databases/categorize-pending").absolutePath,
            File(symlinkLibrary, "documents/safe.txt.partial"),
        )
        val secret = file("databases/categorize-pending/secret.txt", "secret", symlinkLibrary)
        val catalog = LibraryFileIndex.catalogFile(symlinkLibrary)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(
                entry("safe", "safe.txt", "documents/safe.txt"),
                entry("secret", "secret.txt", "databases/categorize-pending/secret.txt"),
            ),
        )
        val index = DeviceIndex().apply {
            add("documents/safe.txt")
            add("databases/categorize-pending/secret.txt")
        }
        val before = catalog.readText()

        listOf(listOf(safe, secret), listOf(secret, safe)).forEach { batch ->
            assertEquals(
                MarkerDirectoryGuard.PROTECTED_MESSAGE,
                LibraryFileIndex.delete(symlinkLibrary, batch, index),
            )
        }
        assertEquals(
            MarkerDirectoryGuard.PROTECTED_MESSAGE,
            LibraryFileIndex.delete(symlinkLibrary, listOf(safe), index),
        )
        assertTrue(safe.isFile)
        assertTrue(secret.isFile)
        assertTrue(safePartial.exists())
        assertEquals(before, catalog.readText())
        assertTrue(index.findByPath("documents/safe.txt") != null)
        assertTrue(index.findByPath("databases/categorize-pending/secret.txt") != null)
    }

    @Test
    fun symlinkChildOfAClearDirectoryRefusesDeleteAndCopy() {
        val early = file("documents/job/early.txt", "early", symlinkLibrary)
        val later = link(
            File(symlinkLibrary, "databases/categorize-pending").absolutePath,
            File(symlinkLibrary, "documents/job/later"),
        )
        val folder = File(symlinkLibrary, "documents/job")
        assertEquals(
            MarkerDirectoryGuard.PROTECTED_MESSAGE,
            StorageBrowser.deleteTree(folder, listOf(internalRoot), symlinkLibrary),
        )
        assertEquals("early", early.readText())
        assertTrue(later.exists())

        val destParent = File(symlinkLibrary, "documents/out")
        destParent.mkdirs()
        val copied = StorageBrowser.transfer(folder, destParent, listOf(internalRoot), false, symlinkLibrary)
        assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, copied.second)
        assertFalse(File(destParent, "job").exists())
        assertEquals("early", early.readText())
    }

    @Test
    fun indexedDeleteRefusesWhenByIdIsASymlinkAndLeavesTheFollowedFile() {
        val note = file("documents/note.txt", "note", symlinkLibrary)
        val index = DeviceIndex().apply { add("documents/note.txt") }
        val row = index.findByPath("documents/note.txt")!!
        File(symlinkLibrary, "documents/extracted").mkdirs()
        link(File(symlinkLibrary, "documents").absolutePath, File(symlinkLibrary, "documents/extracted/by-id"))
        val decoy = file("documents/${row.documentId}.txt", "stay", symlinkLibrary)
        val catalog = LibraryFileIndex.catalogFile(symlinkLibrary)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(entry("note", "note.txt", "documents/note.txt")),
        )
        val before = catalog.readText()

        assertEquals(
            MarkerDirectoryGuard.UNRESOLVED_MESSAGE,
            LibraryFileIndex.delete(symlinkLibrary, listOf(note), index),
        )
        assertEquals("stay", decoy.readText())
        assertEquals("note", note.readText())
        assertEquals(before, catalog.readText())
        assertTrue(index.findByPath("documents/note.txt") != null)
    }

    private fun file(relative: String, text: String, root: File = library): File {
        val created = File(root, relative)
        created.parentFile?.mkdirs()
        created.writeText(text)
        return created
    }

    private fun link(target: String, link: File): File {
        try {
            Os.symlink(target, link.absolutePath)
        } catch (e: ErrnoException) {
            throw AssertionError("symlink ${link.name} failed with errno ${e.errno}", e)
        }
        links += link
        return link
    }

    private fun restoreMode(dir: File) {
        try {
            Os.chmod(dir.absolutePath, OsConstants.S_IRWXU)
        } catch (e: ErrnoException) {
            dir.setReadable(true, true)
            dir.setWritable(true, true)
            dir.setExecutable(true, true)
        }
    }

    private fun protected(reason: MarkerDirectoryGuard.Reason) = MarkerDirectoryGuard.Inspection.Protected(reason)

    private fun unresolved(reason: MarkerDirectoryGuard.Reason) = MarkerDirectoryGuard.Inspection.Unresolved(reason)

    private fun entry(id: String, filename: String, relativePath: String) = CatalogEntry(
        id = id,
        filename = filename,
        relativePath = relativePath,
        extension = ".txt",
        sizeBytes = 4L,
        sizeGB = 0.0,
        category = "",
        downloadUrl = null,
    )
}

private class DeviceIndex : LibraryDocumentIndex {
    private val documents = LinkedHashMap<String, IndexedDocument>()

    fun add(relativePath: String) {
        val id = UUID.randomUUID().toString()
        documents[relativePath] = IndexedDocument(
            documentId = id,
            relativePath = relativePath,
            displayName = File(relativePath).name,
            extension = "txt",
            mimeType = null,
            sizeBytes = 1L,
            lastModifiedMs = 0L,
            extractionStatus = DocumentExtractionStatus.PENDING,
            sidecarName = "$id.txt",
            extractedSizeBytes = 0L,
            extractedAtMs = null,
            errorMessage = null,
        )
    }

    override fun findByPath(path: String): IndexedDocument? = documents[path]

    override fun removeDocument(documentId: String): Boolean {
        val entry = documents.entries.firstOrNull { it.value.documentId == documentId } ?: return false
        documents.remove(entry.key)
        return true
    }

    override fun isExtractionActive(documentId: String): Boolean = false
}
