package com.example.arkmobile.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persisted single-flight queue for Wikipedia tier downloads.
 *
 * Records survive process death in `wikipedia_downloads.json` next to the
 * library catalog. Downloads themselves still run one at a time through
 * [LibraryDownloadService], so queued work can never breach the storage
 * reserve in parallel. A record left in DOWNLOADING/VERIFYING by a killed
 * process is reconciled back to QUEUED on load: its `.partial` file (if any)
 * makes the retry a resume, and no installed archive is affected.
 */
object WikipediaDownloadQueue {

    enum class State { QUEUED, DOWNLOADING, VERIFYING, INSTALLED, FAILED }

    data class Record(
        val tierKey: String,
        val catalogId: String,
        val fileName: String,
        val url: String,
        val expectedBytes: Long,
        val sha256Url: String,
        val state: State = State.QUEUED,
        val error: String = "",
        val updatedAtEpochMs: Long = 0L,
    )

    private val mutableRecords = MutableStateFlow<List<Record>>(emptyList())
    val records: StateFlow<List<Record>> = mutableRecords.asStateFlow()

    @Volatile
    private var queueFile: File? = null

    @Synchronized
    fun init(file: File) {
        queueFile = file
        mutableRecords.value = reconcile(loadFrom(file))
        saveLocked()
    }

    @Synchronized
    fun recordFor(fileName: String): Record? =
        mutableRecords.value.firstOrNull { it.fileName == fileName.substringAfterLast('/') }

    /** Download-state mapping used by the tier cards for [fileName]. */
    @Synchronized
    fun uiStateFor(fileName: String): WikipediaTierState? {
        val record = recordFor(fileName) ?: return null
        return when (record.state) {
            State.DOWNLOADING, State.VERIFYING, State.QUEUED -> WikipediaTierState.DOWNLOADING
            State.FAILED -> WikipediaTierState.FAILED
            State.INSTALLED -> null
        }
    }

    /** Records (or replaces) [record] as QUEUED and persists it. */
    @Synchronized
    fun enqueue(record: Record) {
        val now = System.currentTimeMillis()
        val stored = record.copy(state = State.QUEUED, error = "", updatedAtEpochMs = now)
        val rest = mutableRecords.value.filterNot { it.fileName == stored.fileName }
        mutableRecords.value = rest + stored
        saveLocked()
    }

    @Synchronized
    fun mark(fileName: String, state: State, error: String = "") {
        val base = fileName.substringAfterLast('/')
        val current = mutableRecords.value
        if (current.none { it.fileName == base }) return
        mutableRecords.value = current.map { record ->
            if (record.fileName == base) {
                record.copy(
                    state = state,
                    error = if (state == State.FAILED) error else "",
                    updatedAtEpochMs = System.currentTimeMillis(),
                )
            } else {
                record
            }
        }
        saveLocked()
    }

    @Synchronized
    fun clearInstalledExcept(keepFileName: String?) {
        val keep = keepFileName?.substringAfterLast('/')
        mutableRecords.value = mutableRecords.value.filterNot {
            it.state == State.INSTALLED && it.fileName != keep
        }
        saveLocked()
    }

    private fun reconcile(loaded: List<Record>): List<Record> = loaded.map { record ->
        when (record.state) {
            State.DOWNLOADING, State.VERIFYING -> record.copy(
                state = State.QUEUED,
                error = "Interrupted — tap Download to resume.",
                updatedAtEpochMs = record.updatedAtEpochMs,
            )
            else -> record
        }
    }

    @Synchronized
    private fun saveLocked() {
        val file = queueFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(encode(mutableRecords.value))
        }
    }

    private fun loadFrom(file: File): List<Record> {
        if (!file.isFile || file.length() == 0L) return emptyList()
        return runCatching { decode(file.readText()) }.getOrDefault(emptyList())
    }

    internal fun encode(records: List<Record>): String {
        val array = JSONArray()
        for (record in records) {
            array.put(
                JSONObject()
                    .put("tier", record.tierKey)
                    .put("id", record.catalogId)
                    .put("fileName", record.fileName)
                    .put("url", record.url)
                    .put("expectedBytes", record.expectedBytes)
                    .put("sha256Url", record.sha256Url)
                    .put("state", record.state.name)
                    .put("error", record.error)
                    .put("updatedAt", record.updatedAtEpochMs),
            )
        }
        return JSONObject().put("records", array).toString()
    }

    internal fun decode(json: String): List<Record> {
        val array = JSONObject(json).optJSONArray("records") ?: return emptyList()
        val out = mutableListOf<Record>()
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            val tier = obj.optString("tier")
            // Tier keys are Wikipedia tier keys or "curated:<prefix>".
            if (tier.isBlank()) continue
            val state = runCatching { State.valueOf(obj.optString("state", State.QUEUED.name)) }
                .getOrDefault(State.QUEUED)
            out += Record(
                tierKey = tier,
                catalogId = obj.optString("id"),
                fileName = obj.optString("fileName"),
                url = obj.optString("url"),
                expectedBytes = obj.optLong("expectedBytes", -1L),
                sha256Url = obj.optString("sha256Url"),
                state = state,
                error = obj.optString("error"),
                updatedAtEpochMs = obj.optLong("updatedAt", 0L),
            )
        }
        return out
    }
}
