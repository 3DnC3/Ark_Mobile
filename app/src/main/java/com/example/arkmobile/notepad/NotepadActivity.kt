package com.example.arkmobile.notepad


import com.example.arkmobile.TopToast
import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import com.example.arkmobile.ImageViewerActivity
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.identify.IdentifyCameraActivity
import com.example.arkmobile.ui.arkDarkColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotepadActivity : ComponentActivity() {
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
        setContent {
            MaterialTheme(colorScheme = arkDarkColorScheme()) {
                NotepadApp { finish() }
            }
        }
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, NotepadActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotepadApp(onFinish: () -> Unit) {
    val context = LocalContext.current
    val store = remember { NotepadStore(File(context.filesDir, "notepad")) }
    val prefs = remember { context.getSharedPreferences("notepad", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    var notes by remember { mutableStateOf<List<NoteFile>>(emptyList()) }
    var editing by remember { mutableStateOf(false) }
    var editingName by remember { mutableStateOf<String?>(null) }
    var titleField by remember { mutableStateOf("") }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var dirty by remember { mutableStateOf(false) }
    var savedMessage by remember { mutableStateOf("") }
    var fontSizeSp by remember { mutableFloatStateOf(prefs.getFloat("font_sp", 16f)) }
    var showFind by remember { mutableStateOf(false) }
    var showListFind by remember { mutableStateOf(false) }
    var listQuery by remember { mutableStateOf("") }
    var visibleNotes by remember { mutableStateOf<List<NoteFile>>(emptyList()) }
    var attachments by remember { mutableStateOf<List<File>>(emptyList()) }
    var findQuery by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var findIndex by remember { mutableIntStateOf(0) }
    var deleteCandidate by remember { mutableStateOf<String?>(null) }
    val undoStack = remember { mutableStateListOf<TextFieldValue>() }
    val redoStack = remember { mutableStateListOf<TextFieldValue>() }
    var lastUndoPushMs by remember { mutableLongStateOf(0L) }

    fun refreshList() {
        scope.launch(Dispatchers.IO) {
            val loaded = store.list()
            withContext(Dispatchers.Main) { notes = loaded }
        }
    }

    fun persistCurrent(snapshot: String = field.text, snapshotTitle: String = titleField) {
        if (snapshot.isBlank() && snapshotTitle.isBlank() && editingName == null) {
            dirty = false
            return
        }
        scope.launch(Dispatchers.IO) {
            val saved = store.save(editingName, snapshot, snapshotTitle)
            val loaded = store.list()
            withContext(Dispatchers.Main) {
                editingName = saved.name
                dirty = false
                notes = loaded
                savedMessage = "Saved"
            }
        }
    }

    fun openNote(name: String, title: String) {
        scope.launch(Dispatchers.IO) {
            val text = store.read(name)
            val photos = store.listAttachments(name)
            withContext(Dispatchers.Main) {
                editingName = name
                titleField = title
                field = TextFieldValue(text, selection = TextRange(0))
                attachments = photos
                undoStack.clear()
                redoStack.clear()
                dirty = false
                savedMessage = ""
                showFind = false
                findQuery = ""
                editing = true
            }
        }
    }

    fun newNote() {
        if (editing && field.text.isNotBlank()) {
            persistCurrent()
        }
        editingName = null
        titleField = ""
        field = TextFieldValue("")
        attachments = emptyList()
        undoStack.clear()
        redoStack.clear()
        dirty = false
        savedMessage = ""
        showFind = false
        findQuery = ""
        editing = true
    }

    fun leaveEditor() {
        if (dirty) persistCurrent()
        editing = false
        refreshList()
    }

    fun pushUndo(current: TextFieldValue, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (force || now - lastUndoPushMs > 700L) {
            undoStack.add(current)
            if (undoStack.size > 100) undoStack.removeAt(0)
            lastUndoPushMs = now
        }
        redoStack.clear()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.add(field)
        field = undoStack.removeAt(undoStack.lastIndex)
        dirty = true
        savedMessage = ""
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(field)
        field = redoStack.removeAt(redoStack.lastIndex)
        dirty = true
        savedMessage = ""
    }

    LaunchedEffect(notes, listQuery) {
        val query = listQuery.trim()
        visibleNotes = if (query.isEmpty()) {
            notes
        } else {
            withContext(Dispatchers.IO) {
                notes.filter { note ->
                    note.title.contains(query, ignoreCase = true) ||
                        store.read(note.name).contains(query, ignoreCase = true)
                }
            }
        }
    }

    fun imageExtension(mime: String?): String = when (mime) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/heic", "image/heif" -> "heic"
        else -> "jpg"
    }

    fun rememberSavedNote(noteName: String, textAtStart: String, titleAtStart: String) {
        editingName = noteName
        if (field.text != textAtStart || titleField != titleAtStart) {
            dirty = true
        } else {
            dirty = false
            savedMessage = "Saved"
        }
    }

    fun attachCaptured(source: File) {
        scope.launch {
            val textAtStart = field.text
            val titleAtStart = titleField
            val name = editingName
            val saved = withContext(Dispatchers.IO) {
                val note = store.save(name, textAtStart, titleAtStart)
                val attached = store.addAttachment(note.name, source)
                if (attached != null && source.parentFile?.name == "identify") source.delete()
                note.name to attached
            }
            notes = withContext(Dispatchers.IO) { store.list() }
            attachments = withContext(Dispatchers.IO) { store.listAttachments(saved.first) }
            rememberSavedNote(saved.first, textAtStart, titleAtStart)
            if (saved.second == null) {
                TopToast.makeText(context, "Could not attach photo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun attachUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val textAtStart = field.text
            val titleAtStart = titleField
            val name = editingName
            val noteName = withContext(Dispatchers.IO) {
                val note = store.save(name, textAtStart, titleAtStart)
                for (uri in uris) {
                    val ext = imageExtension(context.contentResolver.getType(uri))
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        store.addAttachment(note.name, input, ext)
                    }
                }
                note.name
            }
            notes = withContext(Dispatchers.IO) { store.list() }
            attachments = withContext(Dispatchers.IO) { store.listAttachments(noteName) }
            rememberSavedNote(noteName, textAtStart, titleAtStart)
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val path = result.data?.getStringExtra(IdentifyCameraActivity.EXTRA_PHOTO_PATH)
            ?: return@rememberLauncherForActivityResult
        attachCaptured(File(path))
    }
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            cameraLauncher.launch(IdentifyCameraActivity.createIntent(context))
        } else {
            TopToast.makeText(context, context.getString(R.string.identify_no_camera), Toast.LENGTH_LONG).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        attachUris(uris)
    }

    fun takePhoto() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            cameraLauncher.launch(IdentifyCameraActivity.createIntent(context))
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    fun openAttachment(file: File) {
        context.startActivity(ImageViewerActivity.createIntent(context, file.absolutePath))
    }

    LaunchedEffect(Unit) { refreshList() }

    // Autosave shortly after typing stops.
    LaunchedEffect(field.text, titleField, dirty) {
        if (dirty) {
            delay(900)
            persistCurrent(field.text, titleField)
        }
    }

    BackHandler(enabled = editing) { leaveEditor() }

    if (deleteCandidate != null) {
        val candidate = deleteCandidate!!
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("Delete this note?") },
            text = { Text("This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteCandidate = null
                        scope.launch(Dispatchers.IO) {
                            store.delete(candidate)
                            val loaded = store.list()
                            withContext(Dispatchers.Main) {
                                notes = loaded
                                if (editingName == candidate) {
                                    editingName = null
                                    titleField = ""
                                    field = TextFieldValue("")
                                    attachments = emptyList()
                                    dirty = false
                                    editing = false
                                }
                            }
                        }
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("Cancel") }
            },
        )
    }

    if (!editing) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Notepad") },
                    navigationIcon = {
                        IconButton(onClick = onFinish) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                showListFind = !showListFind
                                if (!showListFind) listQuery = ""
                            },
                        ) { Text("Find") }
                        IconButton(onClick = { newNote() }) {
                            Icon(Icons.Default.Add, contentDescription = "New note")
                        }
                    },
                )
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                if (showListFind) {
                    OutlinedTextField(
                        value = listQuery,
                        onValueChange = { listQuery = it },
                        label = { Text("Find") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                val shown = if (listQuery.isBlank()) notes else visibleNotes
                when {
                    notes.isEmpty() -> {
                        Text(
                            "No notes yet. Tap + to start writing.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    shown.isEmpty() -> {
                        Text(
                            "No matching notes.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    else -> {
                        val dateFormat = remember {
                            SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
                        }
                        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                            items(shown, key = { it.name }) { note ->
                                ListItem(
                                    headlineContent = { Text(note.title, maxLines = 1) },
                                    supportingContent = {
                                        Text(dateFormat.format(Date(note.modifiedMs)), maxLines = 1)
                                    },
                                    trailingContent = {
                                        IconButton(onClick = { deleteCandidate = note.name }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete note")
                                        }
                                    },
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                        .clickable { openNote(note.name, note.title) },
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val matches = remember(field.text, findQuery) {
        NotepadText.findMatches(field.text, findQuery)
    }
    fun goToMatch(index: Int) {
        if (matches.isEmpty()) return
        val wrapped = ((index % matches.size) + matches.size) % matches.size
        findIndex = wrapped
        val range = matches[wrapped]
        field = field.copy(selection = TextRange(range.first, range.last + 1))
    }

    val editorTitle = titleField.trim().ifBlank {
        if (editingName == null && field.text.isBlank()) "" else NotepadText.defaultTitle(field.text)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(editorTitle.ifBlank { "New note" }, maxLines = 1)
                },
                navigationIcon = {
                    IconButton(onClick = { leaveEditor() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            OutlinedTextField(
                value = titleField,
                onValueChange = { newTitle ->
                    if (newTitle != titleField) {
                        titleField = newTitle
                        dirty = true
                        savedMessage = ""
                    }
                },
                label = { Text("Title") },
                placeholder = { Text("Enter a title (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TextButton(onClick = { newNote() }) { Text("New") }
                TextButton(onClick = { persistCurrent() }) { Text("Save") }
                TextButton(onClick = { undo() }, enabled = undoStack.isNotEmpty()) { Text("Undo") }
                TextButton(onClick = { redo() }, enabled = redoStack.isNotEmpty()) { Text("Redo") }
                TextButton(onClick = { showFind = !showFind }) { Text("Find") }
                TextButton(onClick = { takePhoto() }) { Text("Photo") }
                TextButton(onClick = { importLauncher.launch(arrayOf("image/*")) }) { Text("Import") }
                TextButton(
                    onClick = {
                        fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(10f)
                        prefs.edit { putFloat("font_sp", fontSizeSp) }
                    },
                ) { Text("A−") }
                TextButton(
                    onClick = {
                        fontSizeSp = (fontSizeSp + 2f).coerceAtMost(32f)
                        prefs.edit { putFloat("font_sp", fontSizeSp) }
                    },
                ) { Text("A+") }
                TextButton(
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Ark note", field.text))
                        TopToast.makeText(context, "Note copied", Toast.LENGTH_SHORT).show()
                    },
                ) { Text("Copy") }
                TextButton(
                    onClick = {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, field.text)
                        }
                        context.startActivity(Intent.createChooser(share, "Share note"))
                    },
                ) { Text("Share") }
                TextButton(
                    onClick = {
                        pushUndo(field, force = true)
                        field = TextFieldValue("")
                        dirty = true
                        savedMessage = ""
                    },
                ) { Text("Clear") }
                if (editingName != null) {
                    TextButton(onClick = { deleteCandidate = editingName }) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (showFind) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it; findIndex = 0 },
                        label = { Text("Find") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (matches.isEmpty()) "0 matches" else "${findIndex + 1} of ${matches.size}",
                        modifier = Modifier.padding(horizontal = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { goToMatch(findIndex - 1) }, enabled = matches.isNotEmpty()) { Text("Prev") }
                    TextButton(onClick = { goToMatch(findIndex + 1) }, enabled = matches.isNotEmpty()) { Text("Next") }
                    IconButton(onClick = { showFind = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Close find")
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = replaceText,
                        onValueChange = { replaceText = it },
                        label = { Text("Replace with") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            val replaced = NotepadText.replaceAll(field.text, findQuery, replaceText)
                            if (replaced != field.text) {
                                pushUndo(field, force = true)
                                field = TextFieldValue(replaced, selection = TextRange(replaced.length))
                                dirty = true
                                savedMessage = ""
                                findIndex = 0
                            }
                        },
                        enabled = findQuery.isNotBlank() && matches.isNotEmpty(),
                    ) { Text("Replace all") }
                }
            }

            if (attachments.isNotEmpty()) {
                LazyRow(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(attachments, key = { it.absolutePath }) { file ->
                        NotePhotoThumb(file, onClick = { openAttachment(file) })
                    }
                }
            }

            OutlinedTextField(
                value = field,
                onValueChange = { newValue ->
                    if (newValue.text != field.text) {
                        pushUndo(field)
                        dirty = true
                        savedMessage = ""
                        findIndex = 0
                    }
                    field = newValue
                },
                placeholder = { Text("Write your note…") },
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = fontSizeSp.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                modifier = Modifier.fillMaxWidth().weight(1f).padding(12.dp),
            )

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Words: ${NotepadText.wordCount(field.text)} · Characters: ${field.text.length}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (savedMessage.isNotBlank()) {
                    Text(
                        savedMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun NotePhotoThumb(file: File, onClick: () -> Unit) {
    var image by remember(file.absolutePath, file.length()) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(file.absolutePath, file.length()) {
        image = withContext(Dispatchers.IO) { decodeNotePhoto(file) }
    }
    Box(
        Modifier
            .size(88.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "Attached photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text("Photo", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun decodeNotePhoto(file: File): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > 400 || bounds.outHeight / sample > 400) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
    return bitmap.asImageBitmap()
}
