package com.example.arkmobile.shared.offline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

private class EmptyNotes : NoteFiles {
    override fun load(): List<StoredNote> = emptyList()
    override fun save(id: String, title: String, body: String) = Unit
    override fun delete(id: String) = Unit
    override fun importInto(onText: (String) -> Unit) = Unit
}

private class EmptyBible : BibleStore {
    override fun installed(): Boolean = false
    override fun chapter(book: String, chapter: Int): String = ""
    override fun search(query: String): String = ""
    override fun download(onStatus: (String) -> Unit): String = "The Bible database is not in this build."
    override fun excerpt(question: String): String? = null
}

@Composable
actual fun rememberNoteFiles(): NoteFiles = remember { EmptyNotes() }

@Composable
actual fun rememberDisplaySettings(): DisplaySettings = remember {
    DisplaySettings(false, 0.20f, 1f) { _, _, _ -> }
}

@Composable
actual fun rememberBibleStore(): BibleStore = remember { EmptyBible() }

@Composable
actual fun rememberStorageBrowser(): StorageBrowser = remember { StorageBrowser() }

@Composable
actual fun rememberMapSession(): MapSession = remember { MapSession() }

@Composable
actual fun MapPane(session: MapSession) = Unit

@Composable
actual fun rememberTilt(): TiltReading = TiltReading(0f, 0f, false)

@Composable
actual fun rememberComms(): CommsModel = remember { CommsModel() }

@Composable
actual fun rememberDeviceReport(): String = "RAM unknown\nFree unknown"


private class EmptyLocker : LockerFiles {
    override fun read(): String = ""
    override fun write(text: String) = Unit
}

@Composable
actual fun rememberLockerFiles(): LockerFiles = remember { EmptyLocker() }
