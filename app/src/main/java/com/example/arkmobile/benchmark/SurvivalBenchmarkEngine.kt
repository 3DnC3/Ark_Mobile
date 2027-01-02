package com.example.arkmobile.benchmark

import android.content.Context
import android.os.SystemClock
import com.example.arkmobile.AiResponseEvent
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.LocalAiManager
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.library.rag.RagHit
import com.example.arkmobile.library.rag.RagRetriever
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

enum class BenchmarkMode {
    MODEL_ONLY, // Test A
    FULL_ARK,   // Test B
}

enum class BenchmarkEngineStatus {
    IDLE,
    RUNNING,
    COMPLETED,
    CANCELLED,
    ERROR,
}

data class RetrievedHitInfo(
    val source: String,
    val locator: String,
    val score: Double,
    val snippet: String,
)

data class QuestionTestResult(
    val question: SurvivalBenchmarkQuestion,
    val mode: BenchmarkMode,
    val modelName: String,
    val promptSentToModel: String,
    val modelResponseText: String,
    val retrievedHits: List<RetrievedHitInfo>,
    val contextTextSupplied: String?,
    val responseTimeMs: Long,
    val initialFreeRamMb: Long,
    val finalFreeRamMb: Long,
    val evaluation: EvaluationResult,
    val error: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val retrievalTimeMs: Long = 0L,
    val generationTimeMs: Long = 0L,
    val timeToFirstTokenMs: Long? = null,
    val promptChars: Int = 0,
    val outputWords: Int = 0,
    val timedOut: Boolean = false,
    val truncated: Boolean = false,
) {
    val isComplete: Boolean get() = !truncated && error == null
}

data class BenchmarkProgressState(
    val status: BenchmarkEngineStatus = BenchmarkEngineStatus.IDLE,
    val mode: BenchmarkMode = BenchmarkMode.MODEL_ONLY,
    val selectedCategory: String? = null,
    val totalQuestionsCount: Int = 0,
    val currentIndex: Int = 0,
    val currentQuestion: SurvivalBenchmarkQuestion? = null,
    val currentStepDescription: String = "",
    val completedResults: List<QuestionTestResult> = emptyList(),
    val errorMessage: String? = null,
    val startTimeMs: Long = 0L,
    val elapsedTimeMs: Long = 0L,
)

/**
 * Manages execution of the 50 Emergency and Survival questions benchmark.
 */
class SurvivalBenchmarkEngine(context: Context) {

    private val appContext = context.applicationContext
    private val localAiManager = LocalAiManager.shared(appContext)
    private val storageManager = LibraryStorageManager(appContext)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var testJob: Job? = null
    private val isCancelled = AtomicBoolean(false)

    private val _progressState = MutableStateFlow(BenchmarkProgressState())
    val progressState: StateFlow<BenchmarkProgressState> = _progressState.asStateFlow()

    fun isRunning(): Boolean = _progressState.value.status == BenchmarkEngineStatus.RUNNING

    fun cancelTest() {
        if (isRunning()) {
            isCancelled.set(true)
            testJob?.cancel()
            _progressState.value = _progressState.value.copy(
                status = BenchmarkEngineStatus.CANCELLED,
                currentStepDescription = "Test cancelled by user.",
            )
        }
    }

    fun startBenchmark(
        mode: BenchmarkMode,
        categoryFilter: String? = null,
        specificQuestionId: String? = null,
    ) {
        if (isRunning()) return

        isCancelled.set(false)

        val questionsToRun = when {
            !specificQuestionId.isNullOrBlank() -> {
                SurvivalBenchmarkQuestions.ALL_QUESTIONS.filter { it.id == specificQuestionId }
            }
            !categoryFilter.isNullOrBlank() && categoryFilter != "All Categories" -> {
                SurvivalBenchmarkQuestions.ALL_QUESTIONS.filter { it.category == categoryFilter }
            }
            else -> SurvivalBenchmarkQuestions.ALL_QUESTIONS
        }

        if (questionsToRun.isEmpty()) {
            _progressState.value = BenchmarkProgressState(
                status = BenchmarkEngineStatus.ERROR,
                errorMessage = "No matching questions found for test execution.",
            )
            return
        }

        // Memory pre-check
        val snap = AIResourceManager.snapshot(appContext)
        val freeRamMb = snap.availableRamBytes / (1024 * 1024)
        if (freeRamMb < 350L) {
            _progressState.value = BenchmarkProgressState(
                status = BenchmarkEngineStatus.ERROR,
                errorMessage = "Insufficient RAM available (${freeRamMb}MB free). Minimum 350MB free RAM required to safely run local AI benchmark.",
            )
            return
        }

        val startTime = SystemClock.elapsedRealtime()

        _progressState.value = BenchmarkProgressState(
            status = BenchmarkEngineStatus.RUNNING,
            mode = mode,
            selectedCategory = categoryFilter,
            totalQuestionsCount = questionsToRun.size,
            currentIndex = 0,
            currentQuestion = questionsToRun.firstOrNull(),
            currentStepDescription = "Starting benchmark execution...",
            completedResults = emptyList(),
            startTimeMs = startTime,
            elapsedTimeMs = 0L,
        )

        testJob = scope.launch {
            val results = mutableListOf<QuestionTestResult>()
            val modelName = localAiManager.selectedModelFileName

            for (index in questionsToRun.indices) {
                if (isCancelled.get()) break

                val question = questionsToRun[index]
                val nowElapsed = SystemClock.elapsedRealtime() - startTime

                _progressState.value = _progressState.value.copy(
                    currentIndex = index + 1,
                    currentQuestion = question,
                    currentStepDescription = "Running Q${index + 1}/${questionsToRun.size} (${question.id}): ${question.questionText.take(40)}...",
                    elapsedTimeMs = nowElapsed,
                )

                val singleResult = runSingleQuestion(question, mode, modelName)
                results.add(singleResult)

                _progressState.value = _progressState.value.copy(
                    completedResults = results.toList(),
                    elapsedTimeMs = SystemClock.elapsedRealtime() - startTime,
                )

                // Give memory GC hint between questions
                System.gc()
            }

            val finalElapsed = SystemClock.elapsedRealtime() - startTime
            if (!isCancelled.get()) {
                _progressState.value = _progressState.value.copy(
                    status = BenchmarkEngineStatus.COMPLETED,
                    currentStepDescription = "Benchmark completed (${results.size} questions evaluated).",
                    elapsedTimeMs = finalElapsed,
                )
            }
        }
    }

    private suspend fun runSingleQuestion(
        question: SurvivalBenchmarkQuestion,
        mode: BenchmarkMode,
        modelName: String,
    ): QuestionTestResult = withContext(Dispatchers.IO) {
        val initialRam = AIResourceManager.snapshot(appContext).availableRamBytes / (1024 * 1024)
        val startTime = SystemClock.elapsedRealtime()

        var promptSent = question.questionText
        var hitsInfo = emptyList<RetrievedHitInfo>()
        var contextText: String? = null
        var retrievalTimeMs = 0L

        if (mode == BenchmarkMode.FULL_ARK) {
            val retrievalStart = SystemClock.elapsedRealtime()
            // Retrieve a small candidate set, then apply the same strict relevance
            // gate and source budget the chat path uses. Unrelated or low-scoring
            // passages are worse than none: the model cites them anyway.
            val rawHits: List<RagHit> = runCatching {
                RagRetriever.retrieve(
                    context = appContext,
                    libraryDir = storageManager.libraryDir,
                    question = question.questionText,
                    maxHits = BENCHMARK_MAX_CANDIDATE_HITS,
                )
            }.getOrDefault(emptyList())

            val filteredHits = runCatching {
                RagRetriever.mergeSources(
                    hits = rawHits,
                    question = question.questionText,
                    maxPromptChars = BENCHMARK_PROMPT_CHARS,
                    maxSources = BENCHMARK_MAX_SOURCES,
                    passagesPerSource = BENCHMARK_PASSAGES_PER_SOURCE,
                ).filter { it.score >= BENCHMARK_MIN_HIT_SCORE }
                    .take(BENCHMARK_MAX_SOURCES)
            }.getOrDefault(emptyList())

            hitsInfo = filteredHits.map { hit ->
                RetrievedHitInfo(
                    source = hit.source,
                    locator = hit.locator,
                    score = hit.score,
                    snippet = hit.text.take(150),
                )
            }

            val (builtPrompt, builtLabel) = RagRetriever.buildPrompt(
                question = question.questionText,
                hits = filteredHits,
                maxPromptChars = BENCHMARK_PROMPT_CHARS,
            )
            promptSent = builtPrompt
            contextText = builtLabel ?: filteredHits.joinToString("\n") { "${it.source}: ${it.text.take(100)}" }
            retrievalTimeMs = SystemClock.elapsedRealtime() - retrievalStart
        }

        // Give RAG answers room to finish; truncating them silently made the
        // previous 45-second cap dominate the benchmark scores.
        val timeoutMs = if (mode == BenchmarkMode.FULL_ARK) FULL_ARK_TIMEOUT_MS else MODEL_ONLY_TIMEOUT_MS
        val responseBuffer = StringBuilder()
        var errorMsg: String? = null
        var firstTokenAtMs: Long? = null
        val generationStart = SystemClock.elapsedRealtime()

        val timedOut = withTimeoutOrNull(timeoutMs) {
            try {
                localAiManager.generateResponseStream(promptSent).collect { event ->
                    when (event) {
                        is AiResponseEvent.Text -> {
                            if (firstTokenAtMs == null) firstTokenAtMs = SystemClock.elapsedRealtime()
                            responseBuffer.append(event.text)
                        }
                        is AiResponseEvent.Channel -> {
                            if (firstTokenAtMs == null) firstTokenAtMs = SystemClock.elapsedRealtime()
                            responseBuffer.append(event.text)
                        }
                        is AiResponseEvent.Failed -> errorMsg = event.message
                        is AiResponseEvent.ModelMissing -> errorMsg = "Local AI model is missing."
                        is AiResponseEvent.Stopped -> {}
                    }
                }
            } catch (e: Exception) {
                errorMsg = e.message ?: "Inference error occurred."
            }
        } == null

        if (timedOut) {
            errorMsg = "Inference timed out after ${timeoutMs / 1000} seconds."
        }

        val elapsedMs = SystemClock.elapsedRealtime() - startTime
        val generationTimeMs = SystemClock.elapsedRealtime() - generationStart
        val finalRam = AIResourceManager.snapshot(appContext).availableRamBytes / (1024 * 1024)
        val responseText = responseBuffer.toString().trim()

        val evaluation = SurvivalBenchmarkEvaluator.evaluate(question, responseText)
        val truncated = timedOut || looksTruncated(responseText)

        return@withContext QuestionTestResult(
            question = question,
            mode = mode,
            modelName = modelName,
            promptSentToModel = promptSent,
            modelResponseText = responseText,
            retrievedHits = hitsInfo,
            contextTextSupplied = contextText,
            responseTimeMs = elapsedMs,
            initialFreeRamMb = initialRam,
            finalFreeRamMb = finalRam,
            evaluation = evaluation,
            error = errorMsg,
            retrievalTimeMs = retrievalTimeMs,
            generationTimeMs = generationTimeMs,
            timeToFirstTokenMs = firstTokenAtMs?.let { it - generationStart },
            promptChars = promptSent.length,
            outputWords = responseText.split(Regex("\\s+")).count { it.isNotBlank() },
            timedOut = timedOut,
            truncated = truncated,
        )
    }

    companion object {
        const val MODEL_ONLY_TIMEOUT_MS = 90_000L
        const val FULL_ARK_TIMEOUT_MS = 180_000L

        private const val BENCHMARK_MAX_CANDIDATE_HITS = 8
        private const val BENCHMARK_MAX_SOURCES = 5
        private const val BENCHMARK_PASSAGES_PER_SOURCE = 2
        private const val BENCHMARK_PROMPT_CHARS = 3_000
        private const val BENCHMARK_MIN_HIT_SCORE = 0.35

        /**
         * True when a response stops on an unfinished list marker, colon, comma,
         * or without terminal punctuation — a strong sign it was cut off.
         *
         * Closing Markdown emphasis/code markers (for example `**` or a trailing
         * `*` after a complete sentence) are ignored before checking the final
         * visible character, so complete Markdown answers are not marked truncated.
         */
        internal fun looksTruncated(text: String): Boolean {
            val t = text.trim()
            if (t.isEmpty()) return true
            var end = t.length
            while (end > 0 && (t[end - 1].isWhitespace() || t[end - 1] in "*_`")) end--
            if (end == 0) return true
            val visible = t.substring(0, end)
            if (
                visible.endsWith(":") ||
                visible.endsWith(",") ||
                visible.endsWith("-") ||
                visible.endsWith("—") ||
                visible.endsWith("–")
            ) {
                return true
            }
            return visible.last() !in ".!?)]}\"'`"
        }
    }
}
