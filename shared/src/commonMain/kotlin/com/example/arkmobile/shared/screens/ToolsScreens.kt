
package com.example.arkmobile.shared.screens

import com.example.arkmobile.shared.ArkTextField

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.shared.ArkAccent
import com.example.arkmobile.shared.ArkFieldGreen
import com.example.arkmobile.shared.ArkMuted
import com.example.arkmobile.shared.ArkPage
import com.example.arkmobile.shared.ArkText
import com.example.arkmobile.shared.calculator.AllInOneCalculatorScreen
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.dialog_cancel
import com.example.arkmobile.shared.rememberShareText
import com.example.arkmobile.shared.rememberTextCopier
import org.jetbrains.compose.resources.stringResource

private val gaugeTools = listOf(
    "Digital level",
    "Inclinometer & slope",
    "Angle finder",
    "Relative angle",
    "Alignment check",
    "Pitch & roll / vehicle",
    "Plumb line",
    "Height & distance",
    "Measurement log",
    "Calibrate",
)

@Composable
fun ToolsHomeScreen(onBack: () -> Unit, onCalculator: () -> Unit, onGauge: () -> Unit, onNotepad: () -> Unit) {
    val tiles = listOf(
        Triple("Calculators", onCalculator, 0),
        Triple("FieldGauge", onGauge, 1),
        Triple("Notepad", onNotepad, 2),
    )
    ArkPage("Tools", onBack) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(116.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(tiles) { (title, click, kind) ->
                Column(
                    Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = click).padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ToolGlyph(kind)
                    Text(title, color = ArkText, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun ToolGlyph(kind: Int) {
    Canvas(Modifier.size(84.dp)) {
        val amber = ArkAccent
        val green = ArkFieldGreen
        if (kind == 0) {
            drawRoundRect(amber, Offset(size.width * 0.2f, 4f), Size(size.width * 0.6f, size.height - 8f), CornerRadius(10f, 10f), style = Stroke(4f))
            drawRoundRect(green, Offset(size.width * 0.28f, size.height * 0.72f), Size(size.width * 0.44f, size.height * 0.12f), CornerRadius(4f, 4f))
        } else if (kind == 1) {
            drawRoundRect(amber, Offset(4f, size.height * 0.32f), Size(size.width - 8f, size.height * 0.36f), CornerRadius(12f, 12f), style = Stroke(4f))
            drawCircle(green, size.height * 0.08f, center)
        } else {
            drawRoundRect(amber, Offset(size.width * 0.22f, 6f), Size(size.width * 0.5f, size.height - 12f), CornerRadius(8f, 8f), style = Stroke(4f))
            repeat(4) { i ->
                val y = size.height * (0.28f + i * 0.14f)
                drawLine(amber, Offset(size.width * 0.32f, y), Offset(size.width * 0.62f, y), strokeWidth = 3f)
            }
        }
    }
}

@Composable
fun CalculatorPage(onBack: () -> Unit) {
    ArkPage("Calculator", onBack) { AllInOneCalculatorScreen() }
}

@Composable
fun FieldGaugeScreen(onBack: () -> Unit, onTool: (String) -> Unit) {
    ArkPage("FieldGauge", onBack) {
        Column(Modifier.fillMaxSize()) {
            gaugeTools.forEach { name ->
                Text(
                    name,
                    color = ArkText,
                    modifier = Modifier.fillMaxWidth().clickable { onTool(name) }.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
        }
    }
}

@Composable
fun GaugeToolScreen(tool: String, tilt: com.example.arkmobile.shared.offline.TiltReading, onBack: () -> Unit) {
    ArkPage(tool, onBack) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (tilt.available) "Pitch ${tilt.pitch.toInt()}°   Roll ${tilt.roll.toInt()}°" else "Sensor readings stay at rest.", color = if (tilt.available) ArkText else ArkMuted, fontSize = if (tilt.available) 28.sp else 13.sp, fontWeight = if (tilt.available) FontWeight.Bold else FontWeight.Normal)
            when (tool) {
                "Digital level" -> {
                    Text("Vertical", color = ArkMuted)
                    Text("Horizontal", color = ArkText)
                    Text("Flat", color = ArkMuted)
                    Text("Pitch (front/back)   Roll (side/side)", color = ArkMuted)
                }
                "Inclinometer & slope" -> {
                    Text("Slope calculator", color = ArkText, fontWeight = FontWeight.SemiBold)
                    Text("0.00°", color = ArkText)
                }
                "Angle finder", "Relative angle", "Alignment check" -> {
                    Text("Set a reference to begin", color = ArkMuted)
                    TextButton(onClick = {}) { Text("Set reference", color = ArkAccent) }
                    TextButton(onClick = {}) { Text("Clear", color = ArkAccent) }
                }
                "Pitch & roll / vehicle" -> {
                    Text("Pitch (nose up +)", color = ArkText)
                    Text("Roll (right side up +)", color = ArkText)
                    Text("Warn above 0°", color = ArkMuted)
                    TextButton(onClick = {}) { Text("Zero here", color = ArkAccent) }
                    TextButton(onClick = {}) { Text("Clear zero", color = ArkAccent) }
                }
                "Plumb line" -> {
                    Text("Side-to-side (top leans right +)", color = ArkText)
                    Text("Lean: 0.00", color = ArkText)
                }
                "Height & distance" -> {
                    Text("Live elevation angle", color = ArkText)
                    Text("Roll: 0.00 (keep near 0°)", color = ArkMuted)
                    TextButton(onClick = {}) { Text("Measure distance on map", color = ArkAccent) }
                }
                "Measurement log" -> Text("No measurements yet.", color = ArkMuted)
                else -> {
                    Text("Camera zero: 0.00", color = ArkText)
                    TextButton(onClick = {}) { Text("Reset camera zero", color = ArkAccent) }
                }
            }
        }
    }
}

class FieldNote(val id: String) {
    var title by mutableStateOf("")
    var body by mutableStateOf("")
}

class NoteStore(private val files: com.example.arkmobile.shared.offline.NoteFiles? = null) {
    val notes = mutableStateListOf<FieldNote>()
    private var next = 1
    init {
        files?.load()?.forEach { stored ->
            val note = FieldNote(stored.id)
            note.title = stored.title
            note.body = stored.body
            notes.add(note)
            val number = stored.id.removePrefix("n").toIntOrNull() ?: 0
            if (number >= next) next = number + 1
        }
    }
    fun create(): FieldNote {
        val note = FieldNote("n$next")
        next += 1
        notes.add(0, note)
        save(note)
        return note
    }
    fun save(note: FieldNote) {
        val title = com.example.arkmobile.shared.offline.noteTitle(note.title, note.body)
        if (note.title.isBlank() && title.isNotBlank()) note.title = title
        files?.save(note.id, note.title, note.body)
    }
    fun delete(id: String) {
        notes.removeAll { it.id == id }
        files?.delete(id)
    }
}

@Composable
fun NotepadScreen(store: NoteStore, onBack: () -> Unit, onOpen: (String) -> Unit, onNew: () -> Unit) {
    var query by remember { mutableStateOf("") }
    ArkPage("Notepad", onBack) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row {
                TextButton(onClick = onNew) { Text("New", color = ArkAccent) }
            }
            ArkTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Find") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            val shown = store.notes.filter {
                query.isBlank() || it.title.contains(query, true) || it.body.contains(query, true)
            }
            shown.forEach { note ->
                Column(
                    Modifier.fillMaxWidth().clickable { onOpen(note.id) }.padding(vertical = 10.dp),
                ) {
                    Text(note.title.ifBlank { "New note" }, color = ArkText, maxLines = 1)
                    Text(note.body.lineSequence().firstOrNull().orEmpty(), color = ArkMuted, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun NoteEditorScreen(note: FieldNote, onBack: () -> Unit, onDelete: () -> Unit, onNew: () -> Unit, onSave: () -> Unit = {}, onPhoto: () -> Unit = {}, onImport: () -> Unit = {}) {
    val copy = rememberTextCopier()
    val share = rememberShareText()
    var size by remember { mutableIntStateOf(16) }
    var find by remember { mutableStateOf("") }
    var showFind by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    val undo = remember { mutableStateListOf<String>() }
    val redo = remember { mutableStateListOf<String>() }
    fun edit(next: String) {
        undo.add(note.body)
        if (undo.size > 50) undo.removeAt(0)
        redo.clear()
        note.body = next
    }
    ArkPage(note.title.ifBlank { "New note" }, { onSave(); onBack() }) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            ArkTextField(
                value = note.title,
                onValueChange = { note.title = it },
                label = { Text("Title") },
                placeholder = { Text("Enter a title (optional)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Row {
                TextButton(onClick = onNew) { Text("New", color = ArkAccent) }
                TextButton(onClick = { onSave(); notice = "Saved" }) { Text("Save", color = ArkAccent) }
                TextButton(onClick = { if (undo.isNotEmpty()) { redo.add(note.body); note.body = undo.removeAt(undo.lastIndex) } }, enabled = undo.isNotEmpty()) { Text("Undo") }
                TextButton(onClick = { if (redo.isNotEmpty()) { undo.add(note.body); note.body = redo.removeAt(redo.lastIndex) } }, enabled = redo.isNotEmpty()) { Text("Redo") }
                TextButton(onClick = { showFind = !showFind }) { Text("Find") }
            }
            Row {
                TextButton(onClick = onPhoto) { Text("Photo", color = ArkAccent) }
                TextButton(onClick = onImport) { Text("Import", color = ArkAccent) }
                TextButton(onClick = { size = (size - 2).coerceAtLeast(12) }) { Text("A−") }
                TextButton(onClick = { size = (size + 2).coerceAtMost(32) }) { Text("A+") }
                TextButton(onClick = { copy(note.body); notice = "Note copied" }) { Text("Copy") }
                TextButton(onClick = { share(note.body) }) { Text("Share") }
                TextButton(onClick = { edit("") }) { Text("Clear") }
                TextButton(onClick = { confirm = true }) { Text("Delete", color = androidx.compose.ui.graphics.Color(0xFFFF5252)) }
            }
            if (notice.isNotEmpty()) Text(notice, color = ArkMuted, fontSize = 12.sp)
            if (showFind) {
                ArkTextField(find, { find = it }, label = { Text("Find") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                ArkTextField(replace, { replace = it }, label = { Text("Replace with") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                TextButton(onClick = { if (find.isNotEmpty()) edit(note.body.replace(find, replace)) }) { Text("Replace all") }
            }
            ArkTextField(
                value = note.body,
                onValueChange = { edit(it) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                placeholder = { Text("Write your note…") },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = size.sp, color = ArkText),
            )
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete this note?") },
            text = { Text("This cannot be undone.") },
            confirmButton = { TextButton(onClick = { confirm = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(Res.string.dialog_cancel)) } },
        )
    }
}
