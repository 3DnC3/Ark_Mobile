package com.example.arkmobile.shared.model

import androidx.compose.runtime.getValue
import kotlin.concurrent.Volatile
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.arkmobile.shared.launchBackground
import com.example.arkmobile.shared.library.AnswerPlan
import com.example.arkmobile.shared.library.ArkLibrary
import com.example.arkmobile.shared.library.asksAboutBible
import com.example.arkmobile.shared.library.planAnswer
import com.example.arkmobile.shared.library.retrievalQuestion
import com.example.arkmobile.shared.library.termsOf
import com.example.arkmobile.shared.offline.BibleStore
import com.example.arkmobile.shared.offline.bibleReply
import com.example.arkmobile.shared.onUi
import com.example.arkmobile.shared.screens.ChatLine

enum class TransferResult { Finished, Cancelled, NoSpace, Mismatch, Interrupted }

interface ModelPlatform {
    fun totalRamBytes(): Long?
    fun freeBytes(): Long
    fun readyBytes(fileName: String): Long
    fun partialBytes(fileName: String): Long
    fun readyPath(fileName: String): String?
    fun download(model: CatalogModel, onProgress: (Long) -> Unit): TransferResult
    fun cancelDownload()
    fun delete(fileName: String)
    fun load(path: String, contextTokens: Int): String?
    fun switchModel(path: String, contextTokens: Int): String? {
        unload()
        return load(path, contextTokens)
    }
    fun lastModified(fileName: String): Long?
    fun stream(userText: String, fallbackPrompt: String, maxTokens: Int, onToken: (String) -> Unit): String?
    fun cancelGeneration()
    fun unload()
}

class ModelRow(val model: CatalogModel) {
    var stage by mutableStateOf(WeightStage.Absent)
    var received by mutableStateOf(0L)
    var busy by mutableStateOf(false)
    var note by mutableStateOf("")
}

class ChatEngineState(
    private val platform: ModelPlatform,
    private val library: ArkLibrary,
    private val bible: BibleStore? = null,
) {
    val rows = ModelCatalog.entries.map { ModelRow(it) }
    val recommendedId: String? = recommendModel(platform.totalRamBytes())?.id
    var selectedId by mutableStateOf(recommendedId)
    var status by mutableStateOf(EngineStatus.Unloaded)
    var generating by mutableStateOf(false)
    var loadedId by mutableStateOf<String?>(null)

    @Volatile
    private var stopRequested = false
    private var pendingLoadId: String? = null
    private var loadingId: String? = null
    private var loadWorkerRunning = false
    private var loadSerial = 0

    init {
        refresh()
        autoLoadLastDownloaded()
    }

    fun refresh() {
        rows.forEach { refreshRow(it) }
    }

    fun installedSummary(): String? {
        val ready = rows.filter { it.stage == WeightStage.Ready }
        if (ready.isEmpty()) return null
        return ready.joinToString("\n") { "${it.model.name} · ${formatBytes(it.model.bytes)}" }
    }

    fun select(id: String) {
        selectedId = id
    }

    private fun autoLoadLastDownloaded() {
        val ready = rows.filter { it.stage == WeightStage.Ready }
        if (ready.isEmpty()) return
        val latest = ready.maxByOrNull { platform.lastModified(it.model.fileName) ?: 0L } ?: return
        loadModel(latest.model.id)
    }

    fun loadModel(id: String) {
        val row = rows.firstOrNull { it.model.id == id } ?: return
        if (row.stage != WeightStage.Ready) return
        if (loadedId == id && status == EngineStatus.Ready) {
            selectedId = id
            return
        }
        if (loadWorkerRunning && loadingId == id && pendingLoadId == null) {
            selectedId = id
            return
        }
        stopRequested = true
        platform.cancelGeneration()
        generating = false
        loadedId = null
        selectedId = id
        status = EngineStatus.Loading
        row.note = ""
        loadSerial++
        pendingLoadId = id
        if (!loadWorkerRunning) {
            loadWorkerRunning = true
            launchNextLoad()
        }
    }

    private fun launchNextLoad() {
        val id = pendingLoadId
        if (id == null) {
            loadWorkerRunning = false
            loadingId = null
            return
        }
        pendingLoadId = null
        val row = rows.firstOrNull { it.model.id == id }
        if (row == null || row.stage != WeightStage.Ready) {
            launchNextLoad()
            return
        }
        loadingId = id
        val serial = loadSerial
        launchBackground {
            val path = platform.readyPath(row.model.fileName)
            val error = if (path == null) {
                "The model file is missing."
            } else {
                platform.switchModel(path, row.model.context)
            }
            onUi {
                if (serial == loadSerial) {
                    loadingId = null
                    loadWorkerRunning = false
                    if (error == null) {
                        loadedId = id
                        status = EngineStatus.Ready
                    } else {
                        loadedId = null
                        status = EngineStatus.Unloaded
                        row.note = error
                    }
                } else {
                    onLoadSuperseded()
                }
            }
        }
    }

    private fun onLoadSuperseded() {
        if (pendingLoadId != null) {
            launchNextLoad()
        } else {
            loadingId = null
            loadWorkerRunning = false
            if (status == EngineStatus.Unloaded) {
                launchBackground { platform.unload() }
            }
        }
    }

    fun startDownload(id: String) {
        val row = rows.firstOrNull { it.model.id == id } ?: return
        if (rows.any { it.busy }) return
        if (!downloadAllowed(platform.freeBytes(), row.model)) {
            row.note = "Not enough free space."
            return
        }
        row.busy = true
        row.note = ""
        launchBackground {
            val result = platform.download(row.model) { got ->
                onUi { row.received = got }
            }
            onUi {
                row.busy = false
                refreshRow(row)
                row.note = when (result) {
                    TransferResult.Finished, TransferResult.Cancelled -> ""
                    TransferResult.NoSpace -> "Not enough free space."
                    TransferResult.Mismatch -> "The file did not match its checksum."
                    TransferResult.Interrupted -> "The download was interrupted."
                }
                if (result == TransferResult.Finished && row.stage == WeightStage.Ready) {
                    loadModel(row.model.id)
                }
            }
        }
    }

    fun cancelDownload() {
        platform.cancelDownload()
    }

    fun delete(id: String) {
        val row = rows.firstOrNull { it.model.id == id } ?: return
        if (row.busy) platform.cancelDownload()
        val deletingLoaded = loadedId == id
        val deletingPending = loadingId == id || pendingLoadId == id
        if (deletingLoaded || deletingPending) {
            loadSerial++
            if (pendingLoadId == id) pendingLoadId = null
            if (loadingId == id) loadingId = null
            stopRequested = true
            platform.cancelGeneration()
            platform.unload()
            loadedId = null
            status = EngineStatus.Unloaded
            generating = false
        }
        platform.delete(row.model.fileName)
        refreshRow(row)
        row.note = ""
    }

    fun reply(
        userText: String,
        assistant: ChatLine,
        missing: String,
        missLine: String,
        bibleLine: String,
        earlierUser: String?,
        earlierAnswer: String?,
    ) {
        fun shownWithoutModel(plan: AnswerPlan): String = when {
            plan.bible -> bibleLine
            plan.greeting -> missing
            plan.fromLibrary -> {
                val body = plan.excerpt
                if (plan.footer.isBlank()) body else if (body.isBlank()) plan.footer else "$body\n\n${plan.footer}"
            }
            else -> missLine
        }
        stopRequested = false
        generating = true
        status = EngineStatus.Loading
        launchBackground {
            try {
                val searched = retrievalQuestion(userText, earlierUser, earlierAnswer)
                val hits = if (asksAboutBible(userText) || termsOf(searched).isEmpty()) {
                    emptyList()
                } else {
                    library.search(searched)
                }
                val plan = planAnswer(userText, hits, earlierUser, earlierAnswer, missLine, bibleLine)
                if (plan.bible) {
                    val excerpt = bible?.excerpt(userText)
                    onUi {
                        generating = false
                        status = if (loadedId == null) EngineStatus.Unloaded else EngineStatus.Ready
                        assistant.text = bibleReply(excerpt, bibleLine)
                    }
                    return@launchBackground
                }
                val model = activeReady()
                if (model == null) {
                    onUi {
                        generating = false
                        status = EngineStatus.Unloaded
                        assistant.text = shownWithoutModel(plan)
                    }
                    return@launchBackground
                }
                val path = platform.readyPath(model.fileName)
                if (path == null || stopRequested) {
                    onUi {
                        generating = false
                        status = EngineStatus.Unloaded
                        if (path == null) assistant.text = shownWithoutModel(plan)
                    }
                    return@launchBackground
                }
                if (loadedId != model.id) {
                    val error = platform.switchModel(path, model.context)
                    if (stopRequested) {
                        platform.unload()
                        onUi {
                            loadedId = null
                            generating = false
                            status = EngineStatus.Unloaded
                        }
                        return@launchBackground
                    }
                    if (error != null) {
                        platform.unload()
                        val next = nextSmallerQwen(model.id)
                        onUi {
                            loadedId = null
                            generating = false
                            status = EngineStatus.Unloaded
                            assistant.text = if (next == null) error else "$error Next: ${next.name}."
                        }
                        return@launchBackground
                    }
                    onUi {
                        loadedId = model.id
                        selectedId = model.id
                    }
                }
                if (stopRequested) {
                    onUi {
                        generating = false
                        status = if (loadedId == null) EngineStatus.Unloaded else EngineStatus.Ready
                    }
                    return@launchBackground
                }
                onUi { status = EngineStatus.Generating }
                val fallback = formatChatPrompt(model.family, plan.prompt)
                val error = platform.stream(plan.prompt, fallback, 512) { piece ->
                    if (!stopRequested) onUi { assistant.text += piece }
                }
                onUi {
                    generating = false
                    if (stopRequested || loadedId == null) {
                        status = EngineStatus.Unloaded
                    } else {
                        status = EngineStatus.Ready
                    }
                    if (!error.isNullOrBlank() && assistant.text.isBlank()) {
                        assistant.text = error
                    } else if (error.isNullOrBlank() && !stopRequested && plan.footer.isNotBlank()) {
                        if (assistant.text.isNotBlank()) assistant.text += "\n\n"
                        assistant.text += plan.footer
                    }
                }
            } catch (error: Exception) {
                onUi {
                    generating = false
                    status = if (loadedId == null) EngineStatus.Unloaded else EngineStatus.Ready
                    if (assistant.text.isBlank()) assistant.text = "The library search failed."
                }
            }
        }
    }

    fun stop() {
        stopRequested = true
        platform.cancelGeneration()
    }

    fun unload() {
        loadSerial++
        pendingLoadId = null
        loadingId = null
        stopRequested = true
        platform.cancelGeneration()
        platform.unload()
        loadedId = null
        generating = false
        status = EngineStatus.Unloaded
    }

    private fun activeReady(): CatalogModel? {
        fun ready(id: String?) = rows.firstOrNull { it.model.id == id && it.stage == WeightStage.Ready }?.model
        return ready(selectedId) ?: ready(recommendedId) ?: rows.firstOrNull { it.stage == WeightStage.Ready }?.model
    }

    private fun refreshRow(row: ModelRow) {
        val files = WeightFiles(platform.readyBytes(row.model.fileName), platform.partialBytes(row.model.fileName))
        row.stage = weightStage(files)
        row.received = when (row.stage) {
            WeightStage.Ready -> files.readyBytes
            WeightStage.Partial -> files.partialBytes
            WeightStage.Absent -> 0L
        }
    }
}

enum class EngineStatus { Unloaded, Loading, Ready, Generating }
