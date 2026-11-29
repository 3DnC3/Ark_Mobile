package com.example.arkmobile

import com.example.arkmobile.library.DocumentExtractionStatus
import com.example.arkmobile.library.DocumentIndexRules
import com.example.arkmobile.library.LibraryPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class DocumentIndexRulesTest {

    @Test
    fun generatedDocumentIdsAreUniqueUuidStrings() {
        val first = DocumentIndexRules.newDocumentId()
        val second = DocumentIndexRules.newDocumentId()

        assertNotEquals(first, second)
        assertEquals(first, UUID.fromString(first).toString())
        assertEquals(second, UUID.fromString(second).toString())
    }

    @Test
    fun relativePathsNormalizeToForwardSlashes() {
        assertEquals(
            "02_DOCUMENTS/08_General_Reference/guide.pdf",
            DocumentIndexRules.normalizeRelativePath(
                "02_DOCUMENTS\\08_General_Reference\\guide.pdf",
            ),
        )
    }

    @Test
    fun relativePathsRejectTraversalAndAbsolutePaths() {
        assertThrows(IllegalArgumentException::class.java) {
            DocumentIndexRules.normalizeRelativePath("../outside.pdf")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentIndexRules.normalizeRelativePath("/outside.pdf")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DocumentIndexRules.normalizeRelativePath("C:\\outside.pdf")
        }
    }

    @Test
    fun extractionTransitionsAllowOnlySpecifiedEdges() {
        val pending = DocumentExtractionStatus.PENDING
        val extracting = DocumentExtractionStatus.EXTRACTING
        val ready = DocumentExtractionStatus.READY
        val failed = DocumentExtractionStatus.FAILED

        assertTrue(DocumentIndexRules.canTransition(pending, extracting))
        assertTrue(DocumentIndexRules.canTransition(extracting, ready))
        assertTrue(DocumentIndexRules.canTransition(extracting, failed))
        assertTrue(DocumentIndexRules.canTransition(failed, extracting))
        assertTrue(DocumentIndexRules.canTransition(extracting, pending))

        assertFalseTransition(pending, ready)
        assertFalseTransition(failed, ready)
        assertFalseTransition(ready, extracting)
        assertFalseTransition(ready, pending)
    }

    @Test
    fun sameBasenameWithDifferentIdsGetsDifferentSidecars() = withLibrary { library ->
        val firstDocument = File(library, "one/manual.pdf")
        val secondDocument = File(library, "two/manual.pdf")
        val firstSidecar = DocumentSidecarPaths.sidecarFile(library, uuid(1))
        val secondSidecar = DocumentSidecarPaths.sidecarFile(library, uuid(2))

        assertEquals(firstDocument.name, secondDocument.name)
        assertNotEquals(firstSidecar, secondSidecar)
        assertEquals("documents/extracted/by-id/${uuid(1)}.txt", relativeTo(library, firstSidecar))
        assertEquals("documents/extracted/by-id/${uuid(2)}.txt", relativeTo(library, secondSidecar))
    }

    @Test
    fun sameIdAlwaysProducesSameSidecarAndDocumentRenameDoesNotChangeIt() = withLibrary { library ->
        val original = File(library, "first/manual.pdf").apply {
            parentFile?.mkdirs()
            writeText("document")
        }
        val renamed = File(library, "second/renamed.pdf").apply {
            parentFile?.mkdirs()
        }
        val id = uuid(3)
        val initialSidecar = DocumentSidecarPaths.sidecarFile(library, id)

        assertTrue(original.renameTo(renamed))
        assertEquals(initialSidecar, DocumentSidecarPaths.sidecarFile(library, id))
        assertEquals(initialSidecar, DocumentSidecarPaths.sidecarFile(library, id))
    }

    @Test
    fun invalidIdsAndTraversalAttemptsAreRejected() = withLibrary { library ->
        listOf(
            "not-a-uuid",
            "../${uuid(4)}",
            "..\\${uuid(4)}",
            "/${uuid(4)}",
            "C:\\${uuid(4)}",
            "${uuid(4)}.txt",
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                DocumentSidecarPaths.sidecarFile(library, invalid)
            }
        }
    }

    @Test
    fun sidecarCanonicalPathRemainsInsideLibrary() = withLibrary { library ->
        val sidecar = DocumentSidecarPaths.sidecarFile(library, uuid(5))

        assertTrue(LibraryPaths.isInside(library.canonicalFile, sidecar.canonicalFile))
        assertEquals("documents/extracted/by-id/${uuid(5)}.txt", relativeTo(library, sidecar))
    }

    private fun assertFalseTransition(
        from: DocumentExtractionStatus,
        to: DocumentExtractionStatus,
    ) {
        assertFalse(DocumentIndexRules.canTransition(from, to))
    }

    private fun uuid(number: Int): String = when (number) {
        1 -> "00000000-0000-4000-8000-000000000001"
        2 -> "00000000-0000-4000-8000-000000000002"
        3 -> "00000000-0000-4000-8000-000000000003"
        4 -> "00000000-0000-4000-8000-000000000004"
        else -> "00000000-0000-4000-8000-000000000005"
    }

    private fun relativeTo(root: File, file: File): String =
        file.relativeTo(root).path.replace('\\', '/')

    private fun withLibrary(block: (File) -> Unit) {
        val library = File(
            System.getProperty("java.io.tmpdir"),
            "ark-sidecars-${System.nanoTime()}",
        ).apply { mkdirs() }
        try {
            block(library)
        } finally {
            library.deleteRecursively()
        }
    }
}
