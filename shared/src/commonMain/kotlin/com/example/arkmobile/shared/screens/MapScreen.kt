package com.example.arkmobile.shared.screens

import com.example.arkmobile.shared.ArkTextField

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.shared.ArkAccent
import com.example.arkmobile.shared.ArkBackground
import com.example.arkmobile.shared.ArkCard
import com.example.arkmobile.shared.ArkHeader
import com.example.arkmobile.shared.ArkMuted
import com.example.arkmobile.shared.ArkText
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.*
import com.example.arkmobile.shared.offline.MapPane
import com.example.arkmobile.shared.offline.MapSession
import com.example.arkmobile.shared.offline.SavedPin
import com.example.arkmobile.shared.offline.formatDistance
import com.example.arkmobile.shared.offline.haversineMeters
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.random.Random
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(session: MapSession, onBack: () -> Unit, onAsk: () -> Unit) {
    val layerNames = listOf(
        stringResource(Res.string.map_layer_streets),
        stringResource(Res.string.map_layer_buildings),
        stringResource(Res.string.map_layer_waterways),
        stringResource(Res.string.map_layer_railroad),
        stringResource(Res.string.map_layer_power),
        stringResource(Res.string.map_layer_names),
        stringResource(Res.string.map_layer_trails),
        stringResource(Res.string.map_layer_airports),
    )
    val empty = stringResource(Res.string.map_empty_hint)
    val noPins = stringResource(Res.string.map_memory_empty)
    var toolsOpen by remember { mutableStateOf(false) }
    var layersOpen by remember { mutableStateOf(false) }
    var activeTool by remember { mutableStateOf("") }
    val toolsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val layersSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    Box(Modifier.fillMaxSize().background(ArkBackground)) {
        MapPane(session)
        if (session.archive == null && session.info.isBlank()) {
            Text(empty, color = ArkText, modifier = Modifier.align(Alignment.Center).padding(24.dp))
        }
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
        ) {
            androidx.compose.foundation.Image(
                painter = org.jetbrains.compose.resources.painterResource(Res.drawable.ic_back),
                contentDescription = "Back",
                modifier = Modifier.size(20.dp),
            )
        }
        Row(
            Modifier.align(Alignment.TopCenter).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { session.zoomTick -= 1 }) { Text(stringResource(Res.string.map_zoom_out_mark), color = ArkAccent) }
            OutlinedButton(onClick = { session.locateTick += 1 }) { Text(stringResource(Res.string.map_locate_mark), color = ArkAccent) }
            OutlinedButton(onClick = { session.zoomTick += 1 }) { Text(stringResource(Res.string.map_zoom_in_mark), color = ArkAccent) }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            if (session.showRegions || session.measuring || activeTool == "memory" ||
                session.info.isNotEmpty() || session.busy
            ) {
                Column(Modifier.fillMaxWidth().background(ArkCard).padding(12.dp)) {
                    if (session.showRegions) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            session.regions.forEach { region ->
                                Text(
                                    region.name,
                                    color = ArkText,
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        session.showRegions = false
                                        session.downloader(region)
                                    }.padding(vertical = 8.dp),
                                )
                            }
                        }
                    }
                    if (session.busy) {
                        LinearProgressIndicator(
                            progress = { session.downloadProgress ?: 0f },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            color = ArkAccent,
                        )
                    }
                    if (activeTool == "memory") {
                        if (session.pins.isEmpty()) {
                            Text(noPins, color = ArkMuted, fontSize = 13.sp)
                        } else {
                            session.pins.forEach { pin ->
                                Text(pin.title, color = ArkText, fontSize = 13.sp)
                            }
                        }
                    }
                    if (session.measuring) {
                        val aLat = session.aLat
                        val aLon = session.aLon
                        val bLat = session.bLat
                        val bLon = session.bLon
                        val text = if (aLat != null && aLon != null && bLat != null && bLon != null) {
                            formatDistance(haversineMeters(aLat, aLon, bLat, bLon), session.miles)
                        } else {
                            stringResource(Res.string.map_measure_first)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(text, color = ArkText, modifier = Modifier.weight(1f))
                            Text(stringResource(Res.string.map_measure_km_label), color = ArkMuted)
                            Switch(checked = session.miles, onCheckedChange = { session.miles = it })
                            Text(stringResource(Res.string.map_measure_mi_label), color = ArkMuted)
                        }
                    }
                    if (session.info.isNotEmpty()) Text(session.info, color = ArkMuted, fontSize = 12.sp)
                }
            }
            Row(
                Modifier.fillMaxWidth().background(ArkCard).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { toolsOpen = true }) {
                    androidx.compose.foundation.Image(
                        painter = org.jetbrains.compose.resources.painterResource(Res.drawable.ic_map_tools),
                        contentDescription = stringResource(Res.string.map_tools),
                        modifier = Modifier.size(20.dp),
                    )
                }
                val lat = session.currentLat
                val lon = session.currentLon
                val coords = if (lat != null && lon != null) {
                    formatCoordinate(lat) + ", " + formatCoordinate(lon)
                } else {
                    "--"
                }
                Text(
                    coords,
                    color = ArkAccent,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
            }
        }
    }

    if (toolsOpen) {
        ModalBottomSheet(
            onDismissRequest = { toolsOpen = false },
            sheetState = toolsSheetState,
            containerColor = ArkBackground,
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                SheetTool(stringResource(Res.string.map_download_button)) {
                    toolsOpen = false
                    session.showRegions = !session.showRegions
                }
                SheetTool(stringResource(Res.string.map_layers)) {
                    toolsOpen = false
                    layersOpen = true
                }
                SheetTool(stringResource(Res.string.map_memory), active = activeTool == "memory") {
                    toolsOpen = false
                    activeTool = "memory"
                }
                SheetTool(stringResource(Res.string.map_gps_pin)) {
                    toolsOpen = false
                    session.gpsPinTick += 1
                }
                SheetTool(stringResource(Res.string.map_remove)) {
                    toolsOpen = false
                    if (session.pins.isNotEmpty()) {
                        session.pins.removeAt(session.pins.lastIndex)
                        session.rememberPins()
                    }
                }
                SheetTool(stringResource(Res.string.map_measure), active = session.measuring) {
                    toolsOpen = false
                    session.measuring = !session.measuring
                    activeTool = if (session.measuring) "measure" else ""
                }
                SheetTool(stringResource(Res.string.map_heading), active = session.headingOn) {
                    toolsOpen = false
                    session.headingOn = !session.headingOn
                }
                SheetTool(stringResource(Res.string.map_ask)) {
                    toolsOpen = false
                    onAsk()
                }
            }
        }
    }

    if (layersOpen) {
        ModalBottomSheet(
            onDismissRequest = { layersOpen = false },
            sheetState = layersSheetState,
            containerColor = ArkBackground,
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
                Text(stringResource(Res.string.map_layers_title), color = ArkText, fontSize = 18.sp)
                layerNames.forEachIndexed { index, name ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(name, color = ArkText, modifier = Modifier.weight(1f), fontSize = 14.sp)
                        Switch(
                            checked = session.layers[index] != false,
                            onCheckedChange = {
                                session.layers[index] = it
                                session.pinTick += 1
                            },
                        )
                    }
                }
                OutlinedButton(
                    onClick = { layersOpen = false },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                ) {
                    Text(stringResource(Res.string.map_ok), color = ArkAccent)
                }
            }
        }
    }

    val draft = session.pinDraft
    if (draft != null) {
        var name by remember(draft) { mutableStateOf("") }
        var notes by remember(draft) { mutableStateOf("") }
        val coords = formatCoordinate(draft.lat) + ", " + formatCoordinate(draft.lon)
        AlertDialog(
            onDismissRequest = { session.pinDraft = null },
            title = { Text(stringResource(Res.string.map_pin_new), color = ArkText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(coords, color = ArkMuted, fontSize = 14.sp)
                    ArkTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(Res.string.map_pin_title)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ArkTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text(stringResource(Res.string.map_pin_notes)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val title = name.trim().ifBlank { coords }
                    session.pins.add(
                        SavedPin(
                            id = "p${Random.nextInt()}-${session.pins.size}",
                            title = title,
                            notes = notes.trim(),
                            lat = draft.lat,
                            lon = draft.lon,
                            gps = draft.gps,
                        ),
                    )
                    session.rememberPins()
                    session.pinDraft = null
                }) {
                    Text(stringResource(Res.string.map_pin_save), color = ArkAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { session.pinDraft = null }) {
                    Text(stringResource(Res.string.map_pin_cancel), color = ArkAccent)
                }
            },
        )
    }
}

private fun formatCoordinate(value: Double): String {
    val scaled = (value * 100000.0).roundToLong()
    val sign = if (scaled < 0) "-" else ""
    val absValue = abs(scaled)
    val fraction = (absValue % 100000L).toString().padStart(5, '0')
    return "$sign${absValue / 100000L}.$fraction"
}

@Composable
private fun SheetTool(label: String, active: Boolean = false, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            label,
            color = if (active) ArkAccent else ArkText,
            fontSize = 16.sp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
