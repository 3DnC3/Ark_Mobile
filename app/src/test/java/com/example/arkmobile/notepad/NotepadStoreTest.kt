package com.example.arkmobile.notepad

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NotepadStoreTest {

    private fun tempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "ark-notepad-${System.nanoTime()}").apply { mkdirs() }

    @Test
    fun saveCreatesListableNoteWithDefaultTitleFromFirstFiveWords() {
        val store = NotepadStore(tempDir())
        val saved = store.save(null, "Shopping list\nMilk\nEggs")
        assertEquals("Shopping list Milk Eggs", saved.title)
        assertEquals("Shopping list\nMilk\nEggs", store.read(saved.name))
        val listed = store.list()
        assertEquals(listOf(saved.name), listed.map { it.name })
        assertEquals("Shopping list Milk Eggs", listed[0].title)
    }

    @Test
    fun explicitTitleIsStoredAndRenameUpdatesListTitle() {
        val store = NotepadStore(tempDir())
        val saved = store.save(null, "Body text here", "My Title")
        assertEquals("My Title", saved.title)
        assertEquals("My Title", store.list().single().title)
        val renamed = store.save(saved.name, "Body text here", "Renamed Title")
        assertEquals(saved.name, renamed.name)
        assertEquals("Renamed Title", store.list().single().title)
    }

    @Test
    fun saveExistingOverwritesAndDeleteRemoves() {
        val store = NotepadStore(tempDir())
        val first = store.save(null, "First draft")
        val updated = store.save(first.name, "Final version\nBody")
        assertEquals(first.name, updated.name)
        assertEquals("Final version Body", updated.title)
        assertEquals("Final version\nBody", store.read(first.name))
        assertEquals(1, store.list().size)
        assertTrue(store.delete(first.name))
        assertTrue(store.list().isEmpty())
        assertFalse(File(store.list().let { tempDir() }, "x").exists())
    }

    @Test
    fun blankTitleFallsBackToFirstFiveWordsOrUntitled() {
        val store = NotepadStore(tempDir())
        val saved = store.save(null, "\n \n" + "x".repeat(100) + "\nbody")
        assertEquals("x".repeat(100) + " body", saved.title)
        val blank = store.save(null, "   \n  ")
        assertEquals("Untitled note", blank.title)
        assertEquals("one two three four five", NotepadText.defaultTitle("one two three four five six seven"))
    }

    @Test
    fun attachmentStaysWithTheNoteUntilTheNoteIsDeleted() {
        val store = NotepadStore(tempDir())
        val saved = store.save(null, "Field note")
        val shot = File(tempDir(), "shot.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val attached = store.addAttachment(saved.name, shot)
        assertNotNull(attached)
        assertTrue(attached!!.isFile)
        assertEquals(listOf(attached.name), store.listAttachments(saved.name).map { it.name })
        assertEquals(listOf(saved.name), store.list().map { it.name })
        assertTrue(shot.exists())
        assertTrue(store.delete(saved.name))
        assertTrue(store.list().isEmpty())
        assertTrue(store.listAttachments(saved.name).isEmpty())
        assertFalse(attached.exists())
    }

    @Test
    fun wordCountCountsNonBlankTokens() {
        assertEquals(0, NotepadText.wordCount(""))
        assertEquals(0, NotepadText.wordCount("  \n\t "))
        assertEquals(4, NotepadText.wordCount("the quick  brown\nfox"))
    }

    @Test
    fun findMatchesIsNonOverlappingAndCaseInsensitiveByDefault() {
        val matches = NotepadText.findMatches("Foo foo FOO fo", "foo")
        assertEquals(3, matches.size)
        assertEquals(0..2, matches[0])
        assertEquals(4..6, matches[1])
        assertEquals(8..10, matches[2])
        assertEquals(listOf(0..2), NotepadText.findMatches("Foo", "foo"))
        assertEquals(0, NotepadText.findMatches("Foo", "FOO", ignoreCase = false).size)
        assertEquals(0, NotepadText.findMatches("abc", "").size)
    }

    @Test
    fun replaceAllReplacesEveryMatch() {
        assertEquals(
            "bar bar bar",
            NotepadText.replaceAll("foo foo Foo", "foo", "bar"),
        )
        assertEquals("unchanged", NotepadText.replaceAll("unchanged", "zzz", "bar"))
        assertEquals("unchanged", NotepadText.replaceAll("unchanged", "", "bar"))
        assertEquals(
            "aXbXc",
            NotepadText.replaceAll("aXbXc", "x", "-", ignoreCase = false),
        )
        assertEquals(
            "a-b-c",
            NotepadText.replaceAll("axbxc", "x", "-", ignoreCase = false),
        )
    }
}
