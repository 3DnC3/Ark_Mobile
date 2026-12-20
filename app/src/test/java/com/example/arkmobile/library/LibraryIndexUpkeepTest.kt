package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryIndexUpkeepTest {

    @Test
    fun missingFileIsRemovedAndAChangedFileIsReindexed() {
        val actions = LibraryIndexUpkeep.decide(
            tracked = listOf(
                tracked("documents/gone.pdf", 10, 1),
                tracked("documents/edited.pdf", 10, 1),
                tracked("documents/same.pdf", 10, 1),
            ),
            present = listOf(
                present("documents/edited.pdf", 12, 2),
                present("documents/same.pdf", 10, 1),
            ),
            contentKey = { error("unique sizes must not be hashed") },
        )
        assertEquals(LibraryIndexUpkeep.Action.REMOVE, actions["documents/gone.pdf"])
        assertEquals(LibraryIndexUpkeep.Action.REINDEX, actions["documents/edited.pdf"])
        assertEquals(LibraryIndexUpkeep.Action.UNCHANGED, actions["documents/same.pdf"])
    }

    @Test
    fun duplicateContentKeepsTheEarliestPath() {
        val hashed = mutableListOf<String>()
        val actions = LibraryIndexUpkeep.decide(
            tracked = listOf(tracked("documents/b-copy.txt", 4, 1)),
            present = listOf(
                present("documents/b-copy.txt", 4, 1),
                present("documents/a-original.txt", 4, 9),
                present("documents/other.txt", 8, 1),
            ),
            contentKey = { path ->
                hashed += path
                if (path == "documents/other.txt") "other" else "same"
            },
        )
        assertEquals(null, actions["documents/a-original.txt"])
        assertEquals(LibraryIndexUpkeep.Action.DUPLICATE, actions["documents/b-copy.txt"])
        assertTrue(actions["documents/other.txt"] == null)
        assertTrue("documents/other.txt" !in hashed)
    }

    @Test
    fun sameSizeWithDifferentContentIsNotADuplicate() {
        val actions = LibraryIndexUpkeep.decide(
            tracked = emptyList(),
            present = listOf(
                present("maps/one.kml", 20, 1),
                present("maps/two.kml", 20, 1),
            ),
            contentKey = { path -> path },
        )
        assertTrue(actions.isEmpty())
    }

    @Test
    fun identicalBytesShareAContentKey() {
        val dir = File(System.getProperty("java.io.tmpdir"), "ark-upkeep-${System.nanoTime()}")
        dir.mkdirs()
        try {
            val first = File(dir, "a.txt").apply { writeText("cook the red meat") }
            val second = File(dir, "b.txt").apply { writeText("cook the red meat") }
            val third = File(dir, "c.txt").apply { writeText("park trails and cookies") }
            assertEquals(LibraryIndexUpkeep.contentKey(first), LibraryIndexUpkeep.contentKey(second))
            assertTrue(LibraryIndexUpkeep.contentKey(first) != LibraryIndexUpkeep.contentKey(third))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun duplicatePathMatchesOnlyAnotherExistingCopy() {
        val copies = listOf(
            LibraryIndexUpkeep.HashedCopy("documents/a.txt", "abc", exists = true),
            LibraryIndexUpkeep.HashedCopy("documents/missing.txt", "abc", exists = false),
            LibraryIndexUpkeep.HashedCopy("documents/other.txt", "zzz", exists = true),
        )
        assertEquals(
            "documents/a.txt",
            LibraryIndexUpkeep.duplicatePath("ABC", copies, "documents/new.txt"),
        )
        assertEquals(null, LibraryIndexUpkeep.duplicatePath("abc", copies, "documents/a.txt"))
        assertEquals(null, LibraryIndexUpkeep.duplicatePath("abc", listOf(copies[1]), "documents/new.txt"))
        assertEquals(null, LibraryIndexUpkeep.duplicatePath("", copies, "documents/new.txt"))
    }

    private fun tracked(path: String, size: Long, modified: Long) =
        LibraryIndexUpkeep.Tracked(path, size, modified)

    private fun present(path: String, size: Long, modified: Long) =
        LibraryIndexUpkeep.Present(path, size, modified)
}
