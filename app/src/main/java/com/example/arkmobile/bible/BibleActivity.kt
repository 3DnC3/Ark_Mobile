@file:OptIn(ExperimentalMaterial3Api::class)


package com.example.arkmobile.bible

import com.example.arkmobile.TopToast
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import android.os.Bundle
import android.widget.Toast
import com.example.arkmobile.AiChatActivity
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.ui.arkDarkColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class BookInfo(val id: Int, val name: String, val chapters: Int)
private data class Verse(val number: Int, val text: String)
private data class SearchHit(val translation: String, val book: Int, val chapter: Int, val verse: Int, val text: String)
private data class VerseMark(val bookmark: Boolean = false, val highlight: Boolean = false, val note: String = "")

private val TRANSLATIONS = listOf(
    "WEB" to "World English Bible",
)

class BibleActivity : ComponentActivity() {
    private var isRedFilterActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        ScreenDisplay.apply(
            window,
            SettingsManager(this),
            isRedFilterActive,
            getColor(R.color.bg_dark),
        )
        val initialTranslation = intent.getStringExtra(EXTRA_TRANSLATION) ?: "WEB"
        val initialBookId = intent.getIntExtra(EXTRA_BOOK_ID, 43)
        val initialChapter = intent.getIntExtra(EXTRA_CHAPTER, 3)
        val initialVerse = intent.getIntExtra(EXTRA_VERSE, -1).takeIf { it > 0 }
        setContent {
            MaterialTheme(colorScheme = arkDarkColorScheme()) {
                var dbFile by remember { mutableStateOf<File?>(null) }
                var updatePercent by remember { mutableStateOf<Int?>(null) }
                val updateError by BibleDatabaseInstaller.error.collectAsState()
                LaunchedEffect(Unit) {
                    val appContext = this@BibleActivity.applicationContext
                    val installed = withContext(Dispatchers.IO) {
                        BibleDatabaseInstaller.ensureInstalled(appContext)
                    }
                    if (installed != null) {
                        dbFile = installed
                        return@LaunchedEffect
                    }
                    BibleDatabaseWorker.enqueue(appContext)
                    BibleDatabaseInstaller.progress.collect { percent ->
                        updatePercent = percent
                        if (percent == null) {
                            val ready = withContext(Dispatchers.IO) {
                                BibleDatabaseInstaller.ensureInstalled(appContext)
                            }
                            if (ready != null) {
                                dbFile = ready
                            }
                        }
                    }
                }
                val ready = dbFile
                if (ready != null && ready.isFile) {
                    BibleRoute(
                        dbFile = ready,
                        initialTranslation = initialTranslation,
                        initialBookId = initialBookId,
                        initialChapter = initialChapter,
                        initialVerse = initialVerse,
                    ) { finish() }
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (updateError != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    stringResource(R.string.bible_update_failed),
                                    Modifier.padding(horizontal = 24.dp),
                                )
                                TextButton(onClick = {
                                    BibleDatabaseInstaller.clearError()
                                    BibleDatabaseWorker.enqueue(this@BibleActivity)
                                }) { Text(stringResource(R.string.retry)) }
                            }
                        } else {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator()
                                Text(
                                    stringResource(R.string.bible_updating),
                                    Modifier.padding(top = 12.dp),
                                )
                                updatePercent?.let { percent ->
                                    Text("$percent%")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_TRANSLATION = "extra_translation"
        private const val EXTRA_BOOK_ID = "extra_book_id"
        private const val EXTRA_CHAPTER = "extra_chapter"
        private const val EXTRA_VERSE = "extra_verse"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, BibleActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }

        /** Opens the reader at a specific reference (citation links). */
        fun createRefIntent(
            context: Context,
            translation: String,
            bookId: Int,
            chapter: Int,
            verse: Int,
            isRedFilterActive: Boolean,
        ): Intent {
            return createIntent(context, isRedFilterActive).apply {
                putExtra(EXTRA_TRANSLATION, translation)
                putExtra(EXTRA_BOOK_ID, bookId)
                putExtra(EXTRA_CHAPTER, chapter)
                putExtra(EXTRA_VERSE, verse)
            }
        }
    }
}

/** Per-verse user marks (bookmarks, highlights, notes), keyed by translation:book:chapter:verse. */
private class BibleMarksHelper(context: Context) :
    SQLiteOpenHelper(context, "bible_user.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE marks(ref TEXT PRIMARY KEY, bookmark INTEGER NOT NULL DEFAULT 0, " +
                "highlight INTEGER NOT NULL DEFAULT 0, note TEXT NOT NULL DEFAULT '')",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun loadChapter(translation: String, book: Int, chapter: Int): Map<Int, VerseMark> {
        val prefix = "$translation:$book:$chapter:"
        val result = mutableMapOf<Int, VerseMark>()
        readableDatabase.rawQuery(
            "SELECT ref, bookmark, highlight, note FROM marks WHERE ref LIKE ?",
            arrayOf("$prefix%"),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val verse = cursor.getString(0).substringAfterLast(':').toIntOrNull() ?: continue
                result[verse] = VerseMark(
                    bookmark = cursor.getInt(1) != 0,
                    highlight = cursor.getInt(2) != 0,
                    note = cursor.getString(3).orEmpty(),
                )
            }
        }
        return result
    }

    fun save(ref: String, mark: VerseMark) {
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO marks(ref, bookmark, highlight, note) VALUES (?, ?, ?, ?)",
            arrayOf<Any>(ref, if (mark.bookmark) 1 else 0, if (mark.highlight) 1 else 0, mark.note),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BibleRoute(
    dbFile: File,
    initialTranslation: String = "WEB",
    initialBookId: Int = 43,
    initialChapter: Int = 3,
    initialVerse: Int? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val db = remember(dbFile) { SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY) }
    DisposableEffect(db) { onDispose { db.close() } }
    val marksHelper = remember { BibleMarksHelper(context) }
    DisposableEffect(marksHelper) { onDispose { marksHelper.close() } }
    val scope = rememberCoroutineScope()

    var translation by rememberSaveable { mutableStateOf(initialTranslation) }
    var bookId by rememberSaveable { mutableIntStateOf(initialBookId) } // John by default
    var chapter by rememberSaveable { mutableIntStateOf(initialChapter) }
    var books by remember { mutableStateOf<List<BookInfo>>(emptyList()) }
    var verses by remember { mutableStateOf<List<Verse>>(emptyList()) }
    var marks by remember { mutableStateOf<Map<Int, VerseMark>>(emptyMap()) }
    var selectedVerse by remember { mutableStateOf<Int?>(null) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var bookMenuOpen by remember { mutableStateOf(false) }
    var chapterMenuOpen by remember { mutableStateOf(false) }
    var noteEditing by remember { mutableStateOf(false) }
    var noteText by remember { mutableStateOf("") }
    var pendingScrollVerse by remember { mutableStateOf(initialVerse) }
    val listState = rememberLazyListState()

    val currentBook = books.firstOrNull { it.id == bookId }
    val chapterCount = currentBook?.chapters ?: 1
    val reference = "${currentBook?.name ?: ""} $chapter"

    LaunchedEffect(db) {
        books = withContext(Dispatchers.IO) {
            val list = mutableListOf<BookInfo>()
            db.rawQuery("SELECT id, name, chapters FROM books ORDER BY id", null).use { cursor ->
                while (cursor.moveToNext()) {
                    list += BookInfo(cursor.getInt(0), cursor.getString(1), cursor.getInt(2))
                }
            }
            list
        }
    }

    LaunchedEffect(translation, bookId, chapter) {
        selectedVerse = null
        verses = withContext(Dispatchers.IO) {
            val list = mutableListOf<Verse>()
            db.rawQuery(
                "SELECT verse, text FROM verses WHERE translation = ? AND book = ? AND chapter = ? ORDER BY verse",
                arrayOf(translation, bookId.toString(), chapter.toString()),
            ).use { cursor ->
                while (cursor.moveToNext()) list += Verse(cursor.getInt(0), cursor.getString(1))
            }
            list
        }
        marks = withContext(Dispatchers.IO) { marksHelper.loadChapter(translation, bookId, chapter) }
    }

    LaunchedEffect(pendingScrollVerse, verses) {
        val target = pendingScrollVerse ?: return@LaunchedEffect
        listState.animateScrollToItem((target - 1).coerceAtLeast(0))
        pendingScrollVerse = null
    }

    fun refKey(verse: Int) = "$translation:$bookId:$chapter:$verse"

    fun updateMark(verse: Int, transform: (VerseMark) -> VerseMark) {
        val updated = transform(marks[verse] ?: VerseMark())
        marks = marks + (verse to updated)
        scope.launch(Dispatchers.IO) { marksHelper.save(refKey(verse), updated) }
    }

    fun moveChapter(delta: Int) {
        val targetChapter = chapter + delta
        when {
            targetChapter in 1..chapterCount -> chapter = targetChapter
            delta > 0 && bookId < 66 -> {
                bookId += 1
                chapter = 1
            }
            delta < 0 && bookId > 1 -> {
                bookId -= 1
                chapter = books.firstOrNull { it.id == bookId }?.chapters ?: 1
            }
        }
    }

    fun runSearch() {
        val query = searchQuery.trim()
        if (query.isEmpty()) return
        searching = true
        scope.launch {
            searchResults = withContext(Dispatchers.IO) {
                val terms = query.split(Regex("\\s+")).joinToString(" ") { "\"${it.replace("\"", "")}\"" }
                try {
                    val hits = mutableListOf<SearchHit>()
                    db.rawQuery(
                        "SELECT v.translation, v.book, v.chapter, v.verse, v.text " +
                            "FROM verses_fts JOIN verses v ON v.id = verses_fts.rowid " +
                            "WHERE verses_fts MATCH ? AND v.translation = ? " +
                            "ORDER BY bm25(verses_fts) LIMIT 100",
                        arrayOf(terms, translation),
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            hits += SearchHit(
                                cursor.getString(0), cursor.getInt(1), cursor.getInt(2),
                                cursor.getInt(3), cursor.getString(4),
                            )
                        }
                    }
                    hits
                } catch (_: SQLiteException) {
                    val hits = mutableListOf<SearchHit>()
                    db.rawQuery(
                        "SELECT translation, book, chapter, verse, text FROM verses " +
                            "WHERE translation = ? AND text LIKE ? LIMIT 100",
                        arrayOf(translation, "%$query%"),
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            hits += SearchHit(
                                cursor.getString(0), cursor.getInt(1), cursor.getInt(2),
                                cursor.getInt(3), cursor.getString(4),
                            )
                        }
                    }
                    hits
                }
            }
            searching = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Bible") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showSearch = !showSearch }) {
                        Icon(Icons.Filled.Search, contentDescription = "Search the Bible")
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TRANSLATIONS.forEach { (code, _) ->
                    FilterChip(
                        selected = translation == code,
                        onClick = { translation = code },
                        label = { Text(code) },
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    Button(onClick = { bookMenuOpen = true }, Modifier.fillMaxWidth()) {
                        Text(currentBook?.name ?: "Book")
                    }
                    DropdownMenu(expanded = bookMenuOpen, onDismissRequest = { bookMenuOpen = false }) {
                        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                            books.forEach { book ->
                                Text(
                                    book.name,
                                    Modifier.fillMaxWidth().clickable {
                                        bookId = book.id
                                        chapter = 1
                                        bookMenuOpen = false
                                    }.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
                Box(Modifier.width(110.dp)) {
                    Button(onClick = { chapterMenuOpen = true }, Modifier.fillMaxWidth()) {
                        Text("Ch. $chapter")
                    }
                    DropdownMenu(expanded = chapterMenuOpen, onDismissRequest = { chapterMenuOpen = false }) {
                        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                            (1..chapterCount).forEach { ch ->
                                Text(
                                    "Chapter $ch",
                                    Modifier.fillMaxWidth().clickable {
                                        chapter = ch
                                        chapterMenuOpen = false
                                    }.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { moveChapter(-1) }, enabled = !(bookId == 1 && chapter == 1)) {
                    Text("← Prev")
                }
                Text(reference, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TextButton(
                    onClick = { moveChapter(1) },
                    enabled = !(bookId == 66 && chapter == chapterCount),
                ) { Text("Next →") }
            }

            selectedVerse?.let { verseNumber ->
                val mark = marks[verseNumber] ?: VerseMark()
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        "$reference:$verseNumber",
                        Modifier.weight(1f),
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = {
                        val verse = verses.firstOrNull { it.number == verseNumber }
                        if (verse != null) {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard.setPrimaryClip(
                                ClipData.newPlainText(
                                    "$reference:$verseNumber",
                                    "${verse.text} ($reference:$verseNumber, $translation)",
                                ),
                            )
                            TopToast.makeText(context, "Verse copied", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Copy") }
                    TextButton(onClick = { updateMark(verseNumber) { it.copy(bookmark = !it.bookmark) } }) {
                        Text(if (mark.bookmark) "★ Bookmarked" else "Bookmark")
                    }
                    TextButton(onClick = { updateMark(verseNumber) { it.copy(highlight = !it.highlight) } }) {
                        Text(if (mark.highlight) "Highlighted" else "Highlight")
                    }
                    TextButton(onClick = {
                        noteText = mark.note
                        noteEditing = true
                    }) { Text(if (mark.note.isBlank()) "Note" else "Edit note") }
                    TextButton(onClick = {
                        val verse = verses.firstOrNull { it.number == verseNumber }
                        if (verse != null) {
                            val contextText = verses
                                .filter { it.number in (verseNumber - 2)..(verseNumber + 2) }
                                .joinToString("\n") { "${it.number}. ${it.text}" }
                            val excerpt = buildString {
                                append(contextText)
                                if (mark.note.isNotBlank()) append("\n\nYour note: ").append(mark.note)
                            }.take(4000)
                            context.startActivity(
                                AiChatActivity.createIntent(
                                    context,
                                    SettingsManager(context).isRedFilterActive,
                                    zimExcerpt = excerpt,
                                    zimSource = "Bible · $reference:$verseNumber ($translation)",
                                ),
                            )
                        }
                    }) { Text("Ask Ark") }
                }
            }

            if (showSearch) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search $translation") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { runSearch() }, enabled = !searching) {
                        Text(if (searching) "…" else "Search")
                    }
                }
                if (searchResults.isEmpty() && !searching && searchQuery.isNotBlank()) {
                    Text("No matches in $translation.")
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(searchResults) { hit ->
                        val hitBook = books.firstOrNull { it.id == hit.book }?.name ?: "Book ${hit.book}"
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                translation = hit.translation
                                bookId = hit.book
                                chapter = hit.chapter
                                selectedVerse = hit.verse
                                pendingScrollVerse = hit.verse
                                showSearch = false
                            }.padding(vertical = 8.dp),
                        ) {
                            Text(
                                "$hitBook ${hit.chapter}:${hit.verse}",
                                fontWeight = FontWeight.Bold,
                            )
                            Text(hit.text)
                        }
                    }
                }
            } else {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(verses) { verse ->
                        val mark = marks[verse.number] ?: VerseMark()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    when {
                                        selectedVerse == verse.number -> MaterialTheme.colorScheme.primaryContainer
                                        mark.highlight -> MaterialTheme.colorScheme.surfaceContainerHigh
                                        else -> MaterialTheme.colorScheme.surface
                                    },
                                )
                                .clickable { selectedVerse = verse.number }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                        ) {
                            Text(
                                "${verse.number}",
                                Modifier.width(36.dp),
                                fontWeight = FontWeight.Bold,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(verse.text)
                                if (mark.bookmark) {
                                    Text("★ bookmarked", style = MaterialTheme.typography.labelSmall)
                                }
                                if (mark.note.isNotBlank()) {
                                    Text(mark.note, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    item {
                        Text(
                            "Text: World English Bible — public domain, via midvash/bible-data.",
                            Modifier.padding(vertical = 16.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (noteEditing) {
        val verseNumber = selectedVerse ?: 0
        AlertDialog(
            onDismissRequest = { noteEditing = false },
            title = { Text("Note — $reference:$verseNumber") },
            text = {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    label = { Text("Note") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    updateMark(verseNumber) { it.copy(note = noteText.trim()) }
                    noteEditing = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { noteEditing = false }) { Text("Cancel") }
            },
        )
    }
}
