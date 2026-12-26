package com.example.arkmobile.shared.offline

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class TiltReading(val pitch: Float, val roll: Float, val available: Boolean)

class DisplaySettings(
    red: Boolean,
    redBrightness: Float,
    screenBrightness: Float,
    private val writer: (Boolean, Float, Float) -> Unit,
) {
    var red by mutableStateOf(red)
    var redBrightness by mutableStateOf(redBrightness)
    var screenBrightness by mutableStateOf(screenBrightness)
    fun persist() = writer(red, redBrightness, screenBrightness)
}

data class PinDraft(val lat: Double, val lon: Double, val gps: Boolean)

class MapSession {
    val pins = mutableStateListOf<SavedPin>()
    var pinDraft by mutableStateOf<PinDraft?>(null)
    val regions = mutableStateListOf<MapRegionChoice>()
    val layers = mutableStateMapOf<Int, Boolean>()
    var archive by mutableStateOf<String?>(null)
    var miles by mutableStateOf(false)
    var measuring by mutableStateOf(false)
    var headingOn by mutableStateOf(false)
    var info by mutableStateOf("")
    var busy by mutableStateOf(false)
    var downloadProgress by mutableStateOf<Float?>(null)
    var showRegions by mutableStateOf(false)
    var measureText by mutableStateOf("")
    var zoomTick by mutableIntStateOf(0)
    var locateTick by mutableIntStateOf(0)
    var gpsPinTick by mutableIntStateOf(0)
    var pinTick by mutableIntStateOf(0)
    var measureTick by mutableIntStateOf(0)
    var aLat by mutableStateOf<Double?>(null)
    var aLon by mutableStateOf<Double?>(null)
    var bLat by mutableStateOf<Double?>(null)
    var bLon by mutableStateOf<Double?>(null)
    var headingDegrees by mutableStateOf<Float?>(null)
    var currentLat by mutableStateOf<Double?>(null)
    var currentLon by mutableStateOf<Double?>(null)
    var saver: (List<SavedPin>) -> Unit = {}
    var downloader: (MapRegionChoice) -> Unit = {}
    fun rememberPins() {
        pinTick += 1
        saver(pins.toList())
    }
}

class RadioRow(val address: String, val name: String)
class MeshNodeRow(val id: Int, val label: String)

interface CommsBridge {
    fun start()
    fun stop()
    fun connect(address: String)
    fun disconnect()
    fun saveNames(longName: String, shortName: String): String?
    fun send(node: Int?, text: String): String?
}

class CommsModel {
    val radios = mutableStateListOf<RadioRow>()
    val nodes = mutableStateListOf<MeshNodeRow>()
    val lines = mutableStateListOf<String>()
    var detail by mutableStateOf("Mesh radio is idle.")
    var connected by mutableStateOf(false)
    var longName by mutableStateOf("")
    var shortName by mutableStateOf("")
    var selected by mutableStateOf<Int?>(null)
    var bridge: CommsBridge? = null
    var requestPermission: () -> Unit = {}
}

class StorageBrowser {
    val rows = mutableStateListOf<StorageEntry>()
    var path by mutableStateOf("")
    var reloader: (String) -> List<StorageEntry> = { emptyList() }
    var maker: (String, String) -> Boolean = { _, _ -> false }
    var remover: (String) -> Boolean = { false }
    var allow: () -> Unit = {}
    fun reload() {
        val next = reloader(path)
        rows.clear()
        rows.addAll(next)
    }
}

@Composable
expect fun rememberNoteFiles(): NoteFiles

@Composable
expect fun rememberDisplaySettings(): DisplaySettings

@Composable
expect fun rememberBibleStore(): BibleStore

@Composable
expect fun rememberStorageBrowser(): StorageBrowser

@Composable
expect fun rememberMapSession(): MapSession

@Composable
expect fun MapPane(session: MapSession)

@Composable
expect fun rememberTilt(): TiltReading

@Composable
expect fun rememberComms(): CommsModel

@Composable
expect fun rememberDeviceReport(): String

@Composable
expect fun rememberLockerFiles(): LockerFiles
