
package com.example.arkmobile.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.identify_could_not
import com.example.arkmobile.shared.generated.resources.identify_model_missing
import com.example.arkmobile.shared.model.ChatEngineState
import org.jetbrains.compose.resources.stringResource
import com.example.arkmobile.shared.screens.AboutScreen
import com.example.arkmobile.shared.screens.AiInfoScreen
import com.example.arkmobile.shared.screens.BibleScreen
import com.example.arkmobile.shared.screens.ChatLine
import com.example.arkmobile.shared.screens.ChatScreen
import com.example.arkmobile.shared.screens.CommsNodeScreen
import com.example.arkmobile.shared.screens.CommsScreen
import com.example.arkmobile.shared.screens.CommsThreadScreen
import com.example.arkmobile.shared.screens.DiagnosticsScreen
import com.example.arkmobile.shared.screens.DisplayScreen
import com.example.arkmobile.shared.screens.DownloadScreen
import com.example.arkmobile.shared.screens.FieldGaugeScreen
import com.example.arkmobile.shared.screens.GaugeToolScreen
import com.example.arkmobile.shared.screens.ImportScreen
import com.example.arkmobile.shared.screens.ImportSettingsScreen
import com.example.arkmobile.shared.screens.LibraryFilesScreen
import com.example.arkmobile.shared.screens.LibraryScreen
import com.example.arkmobile.shared.screens.LockerCategoryScreen
import com.example.arkmobile.shared.screens.LockerHouseholdScreen
import com.example.arkmobile.shared.screens.LockerModel
import com.example.arkmobile.shared.screens.LockerScreen
import com.example.arkmobile.shared.screens.MapScreen
import com.example.arkmobile.shared.screens.NoteEditorScreen
import com.example.arkmobile.shared.screens.NoteStore
import com.example.arkmobile.shared.screens.NotepadScreen
import com.example.arkmobile.shared.screens.PrivacyScreen
import com.example.arkmobile.shared.screens.SettingsScreen
import com.example.arkmobile.shared.screens.StorageScreen
import com.example.arkmobile.shared.offline.rememberBibleStore
import com.example.arkmobile.shared.offline.rememberComms
import com.example.arkmobile.shared.offline.rememberDeviceReport
import com.example.arkmobile.shared.offline.rememberDisplaySettings
import com.example.arkmobile.shared.offline.rememberLockerFiles
import com.example.arkmobile.shared.offline.rememberMapSession
import com.example.arkmobile.shared.offline.rememberNoteFiles
import com.example.arkmobile.shared.offline.rememberStorageBrowser
import com.example.arkmobile.shared.offline.rememberTilt
import com.example.arkmobile.shared.screens.ToolsHomeScreen

@Composable
fun App() {
    val battery = rememberBatteryPercent()
    var stack by remember { mutableStateOf(listOf<Screen>(Screen.Home)) }
    val display = rememberDisplaySettings()
    var redFilter by remember { mutableStateOf(display.red) }
    var redBrightness by remember { mutableStateOf(display.redBrightness) }
    var screenBrightness by remember { mutableStateOf(display.screenBrightness) }
    val lines = remember { mutableStateListOf<ChatLine>() }
    val platform = rememberModelPlatform()
    val library = rememberLibrary()
    val plants = rememberPlantEngine()
    val bible = rememberBibleStore()
    val couldNot = stringResource(Res.string.identify_could_not)
    val missingPlant = stringResource(Res.string.identify_model_missing)
    val engine = remember(platform, library, bible) { ChatEngineState(platform, library, bible) }
    val noteFiles = rememberNoteFiles()
    val notes = remember(noteFiles) { NoteStore(noteFiles) }
    val lockerFiles = rememberLockerFiles()
    val locker = remember(lockerFiles) {
        LockerModel().apply {
            persist = { lockerFiles.write(it) }
            restore(lockerFiles.read())
        }
    }
    val maps = rememberMapSession()
    val comms = rememberComms()
    val storage = rememberStorageBrowser()
    val report = rememberDeviceReport()
    val tilt = rememberTilt()
    var photoNote by remember { mutableStateOf<String?>(null) }
    val grade = if (redFilter) redBrightness else screenBrightness
    PlatformBackHandler(enabled = stack.size > 1) { stack = popScreen(stack) }
    MaterialTheme(colorScheme = arkColors(), shapes = arkShapes) {
        Box(
            Modifier
                .fillMaxSize()
                .background(ArkBackground)
                .displayGrade(redFilter, grade)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            when (val screen = stack.last()) {
                Screen.Home -> HomeScreen(
                    batteryLevel = battery,
                    onBannerClick = { stack = pushScreen(stack, Screen.Bible) },
                    onTileClick = { tile ->
                        if (tile.id == "red_filter") {
                            redFilter = !redFilter
                        } else {
                            screenForHomeId(tile.id)?.let { stack = pushScreen(stack, it) }
                        }
                    },
                )
                is Screen.Chat -> {
                    DisposableEffect(screen.identify) {
                        onDispose {
                            if (screen.identify) plants.release()
                        }
                    }
                    ChatScreen(
                        identify = screen.identify,
                        lines = lines,
                        engine = engine,
                        plants = plants,
                        onBack = { stack = popScreen(stack) },
                        onPhoto = { stack = pushScreen(stack, Screen.PlantCamera) },
                        onAskInChat = {
                            plants.release()
                            stack = pushScreen(stack, Screen.Chat(identify = false))
                        },
                        onPlantDatabase = { stack = pushScreen(stack, Screen.Import) },
                        onSend = { text, missing, missLine, bibleLine ->
                            if (!engine.generating) {
                                val earlierUser = lines.lastOrNull { it.fromUser }?.text
                                val earlierAnswer = lines.lastOrNull { !it.fromUser }?.text
                                lines.add(ChatLine(fromUser = true, text = text))
                                if (!screen.identify) {
                                    val assistant = ChatLine(fromUser = false, text = "")
                                    lines.add(assistant)
                                    engine.reply(
                                        text,
                                        assistant,
                                        missing,
                                        missLine,
                                        bibleLine,
                                        earlierUser,
                                        earlierAnswer,
                                    )
                                }
                            }
                        },
                        onClear = { lines.clear() },
                    )
                }
                Screen.PlantCamera -> PlantCameraScreen(
                    onPhoto = { path ->
                        stack = popScreen(stack)
                        val assistant = ChatLine(fromUser = false, text = "")
                        lines.add(ChatLine(fromUser = true, text = "Photo"))
                        lines.add(assistant)
                        plants.identify(path, assistant, missingPlant, couldNot)
                    },
                    onCancel = { stack = popScreen(stack) },
                )
                Screen.Comms -> CommsScreen(
                    model = comms,
                    onBack = { stack = popScreen(stack) },
                    onNode = { stack = pushScreen(stack, Screen.CommsNode) },
                    onNewThread = { stack = pushScreen(stack, Screen.CommsThread) },
                )
                Screen.CommsNode -> CommsNodeScreen(comms) { stack = popScreen(stack) }
                Screen.CommsThread -> CommsThreadScreen(comms) { stack = popScreen(stack) }
                Screen.Maps -> MapScreen(
                    session = maps,
                    onBack = { stack = popScreen(stack) },
                    onAsk = { stack = pushScreen(stack, Screen.Chat(identify = false)) },
                )
                Screen.Tools -> ToolsHomeScreen(
                    onBack = { stack = popScreen(stack) },
                    onCalculator = { stack = pushScreen(stack, Screen.Calculator) },
                    onGauge = { stack = pushScreen(stack, Screen.FieldGauge) },
                    onNotepad = { stack = pushScreen(stack, Screen.Notepad) },
                )
                Screen.Calculator -> com.example.arkmobile.shared.screens.CalculatorPage { stack = popScreen(stack) }
                Screen.FieldGauge -> FieldGaugeScreen(
                    onBack = { stack = popScreen(stack) },
                    onTool = { stack = pushScreen(stack, Screen.Gauge(it)) },
                )
                is Screen.Gauge -> GaugeToolScreen(screen.tool, tilt) { stack = popScreen(stack) }
                Screen.Notepad -> NotepadScreen(
                    store = notes,
                    onBack = { stack = popScreen(stack) },
                    onOpen = { stack = pushScreen(stack, Screen.NoteEditor(it)) },
                    onNew = { stack = pushScreen(stack, Screen.NoteEditor(notes.create().id)) },
                )
                is Screen.NoteEditor -> {
                    val note = notes.notes.firstOrNull { it.id == screen.id }
                    if (note != null) {
                        NoteEditorScreen(
                            note = note,
                            onBack = { stack = popScreen(stack) },
                            onDelete = {
                                notes.delete(screen.id)
                                stack = popScreen(stack)
                            },
                            onNew = { stack = pushScreen(popScreen(stack), Screen.NoteEditor(notes.create().id)) },
                            onSave = { notes.save(note) },
                            onPhoto = {
                                photoNote = note.id
                                stack = pushScreen(stack, Screen.NotePhoto)
                            },
                            onImport = { noteFiles.importInto { imported -> note.body = note.body + "\n" + imported; notes.save(note) } },
                        )
                    }
                }
                Screen.Locker -> LockerScreen(
                    model = locker,
                    onBack = { stack = popScreen(stack) },
                    onCategory = { stack = pushScreen(stack, Screen.LockerCategory(it)) },
                    onHousehold = { stack = pushScreen(stack, Screen.LockerHousehold) },
                )
                is Screen.LockerCategory -> LockerCategoryScreen(locker, screen.name) { stack = popScreen(stack) }
                Screen.LockerHousehold -> LockerHouseholdScreen(locker) { stack = popScreen(stack) }
                Screen.Library -> LibraryScreen(
                    onBack = { stack = popScreen(stack) },
                    onImport = { stack = pushScreen(stack, Screen.Import) },
                    onDownload = { stack = pushScreen(stack, Screen.Download) },
                    onFiles = { stack = pushScreen(stack, Screen.LibraryFiles) },
                )
                Screen.LibraryFiles -> LibraryFilesScreen(library) { stack = popScreen(stack) }
                Screen.Import -> ImportScreen(library) { stack = popScreen(stack) }
                Screen.Download -> DownloadScreen(
                    onBack = { stack = popScreen(stack) },
                    onImport = { stack = pushScreen(stack, Screen.Import) },
                )
                Screen.Settings -> SettingsScreen(
                    onBack = { stack = popScreen(stack) },
                    onOpen = { stack = pushScreen(stack, it) },
                )
                Screen.Storage -> StorageScreen(storage) { stack = popScreen(stack) }
                Screen.Privacy -> PrivacyScreen { stack = popScreen(stack) }
                Screen.ImportSettings -> ImportSettingsScreen { stack = popScreen(stack) }
                Screen.Display -> DisplayScreen(
                    redFilter = redFilter,
                    onRedFilter = { redFilter = it; display.red = it; display.persist() },
                    redBrightness = redBrightness,
                    onRedBrightness = { redBrightness = it; display.redBrightness = it; display.persist() },
                    screenBrightness = screenBrightness,
                    onScreenBrightness = { screenBrightness = it; display.screenBrightness = it; display.persist() },
                    onBack = { stack = popScreen(stack) },
                )
                Screen.AiInfo -> AiInfoScreen(engine.installedSummary()) { stack = popScreen(stack) }
                Screen.Diagnostics -> DiagnosticsScreen(report) { stack = popScreen(stack) }
                Screen.About -> AboutScreen { stack = popScreen(stack) }
                Screen.Bible -> BibleScreen(bible) { stack = popScreen(stack) }
                Screen.NotePhoto -> PlantCameraScreen(
                    onPhoto = { path ->
                        val note = notes.notes.firstOrNull { it.id == photoNote }
                        if (note != null) {
                            note.body = note.body + "\nPhoto: " + path
                            notes.save(note)
                        }
                        stack = popScreen(stack)
                    },
                    onCancel = { stack = popScreen(stack) },
                )
            }
        }
    }
}

private fun arkColors() = darkColorScheme(
    primary = ArkAccent,
    onPrimary = ArkBackground,
    background = ArkBackground,
    onBackground = ArkText,
    surface = ArkCard,
    onSurface = ArkText,
    onSurfaceVariant = ArkMuted,
    surfaceVariant = ArkCard,
    surfaceContainer = ArkCard,
    surfaceContainerLow = ArkCard,
    surfaceContainerLowest = ArkBackground,
    surfaceContainerHigh = ArkCard,
    surfaceContainerHighest = ArkCard,
    outline = ArkAccent,
    outlineVariant = ArkStroke,
)

private val arkShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(16.dp),
)
