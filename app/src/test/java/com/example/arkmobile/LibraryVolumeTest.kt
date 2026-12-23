package com.example.arkmobile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class LibraryVolumeTest {

    @Test
    fun primarySelectionStaysOnThePhone() {
        val root = tempRoot()
        val primary = File(root, "phone").apply { mkdirs() }
        val usb = File(root, "usb").apply { mkdirs() }
        val chosen = LibraryVolume.chooseRoot(
            selectedId = LibraryVolume.PRIMARY_ID,
            volumes = listOf(volume("ABCD-1234", usb)),
            primary = primary,
            internalFallback = File(root, "internal"),
        )
        assertEquals(primary, chosen)
    }

    @Test
    fun selectedRemovableVolumeIsUsedWhenItIsMounted() {
        val root = tempRoot()
        val primary = File(root, "phone").apply { mkdirs() }
        val usb = File(root, "usb").apply { mkdirs() }
        val chosen = LibraryVolume.chooseRoot(
            selectedId = "ABCD-1234",
            volumes = listOf(volume("ABCD-1234", usb)),
            primary = primary,
            internalFallback = File(root, "internal"),
        )
        assertEquals(usb, chosen)
    }

    @Test
    fun missingOrUnpluggedVolumeFallsBackToThePhone() {
        val root = tempRoot()
        val primary = File(root, "phone").apply { mkdirs() }
        val internal = File(root, "internal").apply { mkdirs() }
        val unplugged = File(root, "gone")
        val missing = LibraryVolume.chooseRoot(
            selectedId = "GONE-0000",
            volumes = emptyList(),
            primary = primary,
            internalFallback = internal,
        )
        val notADirectory = LibraryVolume.chooseRoot(
            selectedId = "ABCD-1234",
            volumes = listOf(volume("ABCD-1234", unplugged)),
            primary = primary,
            internalFallback = internal,
        )
        assertEquals(primary, missing)
        assertEquals(primary, notADirectory)
    }

    @Test
    fun aNonRemovableMatchIsIgnored() {
        val root = tempRoot()
        val primary = File(root, "phone").apply { mkdirs() }
        val other = File(root, "other").apply { mkdirs() }
        val chosen = LibraryVolume.chooseRoot(
            selectedId = "INTERNAL",
            volumes = listOf(volume("INTERNAL", other, removable = false)),
            primary = primary,
            internalFallback = File(root, "internal"),
        )
        assertEquals(primary, chosen)
    }

    @Test
    fun missingPhoneStorageUsesTheInternalFallback() {
        val root = tempRoot()
        val internal = File(root, "internal").apply { mkdirs() }
        val chosen = LibraryVolume.chooseRoot(
            selectedId = LibraryVolume.PRIMARY_ID,
            volumes = emptyList(),
            primary = File(root, "absent"),
            internalFallback = internal,
        )
        assertEquals(internal, chosen)
    }

    private fun volume(id: String, directory: File, removable: Boolean = true) =
        LibraryVolume.Volume(id = id, label = id, directory = directory, removable = removable)

    private fun tempRoot(): File =
        File(System.getProperty("java.io.tmpdir"), "ark-volume-${System.nanoTime()}").apply { mkdirs() }
}
