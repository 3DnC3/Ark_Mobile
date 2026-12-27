package com.example.arkmobile.shared.screens

import com.example.arkmobile.shared.ArkTextField

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.arkmobile.shared.ArkAccent
import com.example.arkmobile.shared.ArkMuted
import com.example.arkmobile.shared.ArkPage
import com.example.arkmobile.shared.ArkPicker
import com.example.arkmobile.shared.ArkScroll
import com.example.arkmobile.shared.ArkText
import com.example.arkmobile.shared.launchBackground
import com.example.arkmobile.shared.offline.BIBLE_BOOKS
import com.example.arkmobile.shared.offline.BibleStore
import com.example.arkmobile.shared.offline.bibleShowsChapter
import com.example.arkmobile.shared.onUi
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.menu_bible
import com.example.arkmobile.shared.generated.resources.retry
import org.jetbrains.compose.resources.stringResource

@Composable
fun BibleScreen(store: BibleStore, onBack: () -> Unit) {
    val names = BIBLE_BOOKS.map { it.first }
    var bookIndex by remember { mutableIntStateOf(0) }
    var chapter by remember { mutableIntStateOf(1) }
    var query by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val book = names[bookIndex]
    val chapters = (1..BIBLE_BOOKS[bookIndex].second).map { "Ch. $it" }
    fun show() {
        if (!store.installed()) {
            body = ""
            note = "The Bible database is not in this build."
            return
        }
        note = ""
        launchBackground {
            val text = if (bibleShowsChapter(query)) store.chapter(book, chapter) else store.search(query)
            onUi {
                body = if (text.isBlank() && !bibleShowsChapter(query)) "No matches." else text
            }
        }
    }
    LaunchedEffect(store) { show() }
    ArkPage(stringResource(Res.string.menu_bible), onBack) {
        ArkScroll {
            ArkPicker("Translation", listOf("World English Bible"), 0) {}
            ArkPicker("Book", names, bookIndex) {
                bookIndex = it
                chapter = 1
                show()
            }
            ArkPicker("Chapter", chapters, (chapter - 1).coerceIn(0, chapters.lastIndex)) {
                chapter = it + 1
                show()
            }
            ArkTextField(
                value = query,
                onValueChange = {
                    query = it
                    show()
                },
                label = { Text("Search") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            if (!store.installed()) {
                OutlinedButton(
                    onClick = {
                        if (busy) return@OutlinedButton
                        busy = true
                        note = "Loading"
                        launchBackground {
                            val message = store.download { }
                            onUi {
                                busy = false
                                note = message
                                show()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(Res.string.retry), color = ArkAccent)
                }
            }
            if (note.isNotEmpty()) Text(note, color = ArkText)
            if (body.isNotEmpty()) Text(body, color = ArkMuted)
        }
    }
}
