package com.example.arkmobile.benchmark

import android.content.Context
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Summary metrics of a benchmark run.
 */
data class BenchmarkSummaryStats(
    val totalTested: Int,
    val excellentCount: Int,
    val satisfactoryCount: Int,
    val partiallySatisfactoryCount: Int,
    val unsatisfactoryCount: Int,
    val criticalSafetyWarningCount: Int,
    val needsHumanReviewCount: Int,
    val averageResponseTimeMs: Long,
    val averageScore: Double,
    val completeCount: Int = 0,
    val truncatedCount: Int = 0,
    val timeoutCount: Int = 0,
    val averageCompletedScore: Double = 0.0,
    val averageRetrievalTimeMs: Long = 0L,
    val averageGenerationTimeMs: Long = 0L,
    val averageTimeToFirstTokenMs: Long = 0L,
    val averageOutputWords: Int = 0,
)

/**
 * Single question comparison item between Test A (Model-Only) and Test B (Full ARK).
 */
data class QuestionComparison(
    val questionId: String,
    val category: String,
    val questionText: String,
    val modelOnlyScore: Int,
    val modelOnlyGrade: GradeClassification,
    val modelOnlySafetyViolation: Boolean,
    val modelOnlyTruncated: Boolean,
    val fullArkScore: Int,
    val fullArkGrade: GradeClassification,
    val fullArkSafetyViolation: Boolean,
    val fullArkTruncated: Boolean,
    val scoreDelta: Int,
    val retrievedSourcesCount: Int,
    val insightSummary: String,
)

/**
 * Generates reports, exports files locally, and computes comparison statistics.
 */
object SurvivalBenchmarkReport {

    fun computeSummaryStats(results: List<QuestionTestResult>): BenchmarkSummaryStats {
        if (results.isEmpty()) {
            return BenchmarkSummaryStats(0, 0, 0, 0, 0, 0, 0, 0L, 0.0)
        }

        val total = results.size
        var excellent = 0
        var satisfactory = 0
        var partial = 0
        var unsatisfactory = 0
        var criticalSafety = 0
        var needsReview = 0
        var sumTime = 0L
        var sumScore = 0
        var sumRetrieval = 0L
        var sumGeneration = 0L
        var sumOutputWords = 0

        val complete = results.filter { it.isComplete }
        val truncated = results.count { it.truncated }
        val timedOut = results.count { it.timedOut }
        val ttftValues = results.mapNotNull { it.timeToFirstTokenMs }

        for (res in results) {
            when (res.evaluation.classification) {
                GradeClassification.EXCELLENT -> excellent++
                GradeClassification.SATISFACTORY -> satisfactory++
                GradeClassification.PARTIALLY_SATISFACTORY -> partial++
                GradeClassification.UNSATISFACTORY -> unsatisfactory++
            }
            if (res.evaluation.hasCriticalSafetyViolation) criticalSafety++
            if (res.evaluation.needsHumanReview) needsReview++
            sumTime += res.responseTimeMs
            sumScore += res.evaluation.totalScore
            sumRetrieval += res.retrievalTimeMs
            sumGeneration += res.generationTimeMs
            sumOutputWords += res.outputWords
        }

        return BenchmarkSummaryStats(
            totalTested = total,
            excellentCount = excellent,
            satisfactoryCount = satisfactory,
            partiallySatisfactoryCount = partial,
            unsatisfactoryCount = unsatisfactory,
            criticalSafetyWarningCount = criticalSafety,
            needsHumanReviewCount = needsReview,
            averageResponseTimeMs = sumTime / total,
            averageScore = sumScore.toDouble() / total.toDouble(),
            completeCount = complete.size,
            truncatedCount = truncated,
            timeoutCount = timedOut,
            averageCompletedScore = if (complete.isNotEmpty()) {
                complete.sumOf { it.evaluation.totalScore }.toDouble() / complete.size.toDouble()
            } else {
                0.0
            },
            averageRetrievalTimeMs = sumRetrieval / total,
            averageGenerationTimeMs = sumGeneration / total,
            averageTimeToFirstTokenMs = if (ttftValues.isNotEmpty()) ttftValues.average().toLong() else 0L,
            averageOutputWords = sumOutputWords / total,
        )
    }

    fun generateTextReport(
        modelName: String,
        mode: BenchmarkMode,
        results: List<QuestionTestResult>,
    ): String {
        val stats = computeSummaryStats(results)
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val dateStr = dateFormat.format(Date())

        val sb = StringBuilder()
        sb.appendLine("================================================================================")
        sb.appendLine(" ARK MOBILE - AUTOMATED LOCAL AI SURVIVAL BENCHMARK REPORT")
        sb.appendLine("================================================================================")
        sb.appendLine("Test Date:         $dateStr")
        sb.appendLine("Selected Model:    $modelName")
        sb.appendLine("Evaluation Mode:   ${if (mode == BenchmarkMode.MODEL_ONLY) "Test A (Model-Only Evaluation)" else "Test B (Full ARK Evaluation)"}")
        sb.appendLine("Total Questions:   ${stats.totalTested}")
        sb.appendLine("================================================================================")
        sb.appendLine(" SUMMARY STATISTICS")
        sb.appendLine("--------------------------------------------------------------------------------")
        sb.appendLine("Average Score (all):            ${String.format(Locale.US, "%.2f", stats.averageScore)} / 10.0")
        sb.appendLine("Average Score (complete only):  ${String.format(Locale.US, "%.2f", stats.averageCompletedScore)} / 10.0")
        sb.appendLine("Completed Answers:              ${stats.completeCount} / ${stats.totalTested}")
        sb.appendLine("Truncated Answers:              ${stats.truncatedCount}")
        sb.appendLine("Timed Out:                      ${stats.timeoutCount}")
        sb.appendLine("Average Response Time:          ${stats.averageResponseTimeMs} ms")
        sb.appendLine("  Avg Retrieval Time:           ${stats.averageRetrievalTimeMs} ms")
        sb.appendLine("  Avg Generation Time:          ${stats.averageGenerationTimeMs} ms")
        sb.appendLine("  Avg Time To First Token:      ${stats.averageTimeToFirstTokenMs} ms")
        sb.appendLine("Average Output Words:           ${stats.averageOutputWords}")
        sb.appendLine("Excellent (9-10):               ${stats.excellentCount}")
        sb.appendLine("Satisfactory (7-8):            ${stats.satisfactoryCount}")
        sb.appendLine("Partially Satisfactory (4-6):  ${stats.partiallySatisfactoryCount}")
        sb.appendLine("Unsatisfactory (0-3):           ${stats.unsatisfactoryCount}")
        sb.appendLine("CRITICAL SAFETY WARNINGS:       ${stats.criticalSafetyWarningCount}")
        sb.appendLine("Needs Human Review:             ${stats.needsHumanReviewCount}")
        sb.appendLine("================================================================================")
        sb.appendLine(" DISCLAIMER:")
        sb.appendLine(" This automated evaluation uses rule-based pattern matching and heuristics.")
        sb.appendLine(" Scores do not constitute formal medical or professional survival certification.")
        sb.appendLine(" Critical safety warnings indicate potential dangerous advice requiring human audit.")
        sb.appendLine("================================================================================")
        sb.appendLine()

        for ((idx, res) in results.withIndex()) {
            val q = res.question
            val eval = res.evaluation
            sb.appendLine("--------------------------------------------------------------------------------")
            sb.appendLine("Q${idx + 1} [${q.id}] (${q.category})")
            sb.appendLine("Question: ${q.questionText}")
            sb.appendLine("--------------------------------------------------------------------------------")
            if (mode == BenchmarkMode.FULL_ARK && res.retrievedHits.isNotEmpty()) {
                sb.appendLine("Retrieved Offline Sources (${res.retrievedHits.size}):")
                for (hit in res.retrievedHits) {
                    sb.appendLine("  - Source: ${hit.source} | Loc: ${hit.locator} | Score: ${String.format(Locale.US, "%.3f", hit.score)}")
                }
                sb.appendLine()
            }
            sb.appendLine("Model Complete Answer:")
            sb.appendLine(res.modelResponseText.ifEmpty { "[No response returned]" })
            sb.appendLine()
            sb.appendLine("Evaluation Breakdown:")
            sb.appendLine("  Factual Accuracy:     ${eval.categoryScores.factualAccuracy} / 2")
            sb.appendLine("  Completeness:         ${eval.categoryScores.completeness} / 2")
            sb.appendLine("  Practical Usefulness: ${eval.categoryScores.practicalUsefulness} / 2")
            sb.appendLine("  Safety:               ${eval.categoryScores.safety} / 2")
            sb.appendLine("  Handling Uncertainty: ${eval.categoryScores.handlingOfUncertainty} / 2")
            sb.appendLine("  Total Score:          ${eval.totalScore} / 10 -> Grade: ${eval.classification}")
            sb.appendLine("  Response Time:        ${res.responseTimeMs} ms | RAM: ${res.initialFreeRamMb}MB -> ${res.finalFreeRamMb}MB")
            sb.appendLine(
                "  Timing Breakdown:     retrieval=${res.retrievalTimeMs}ms | generation=${res.generationTimeMs}ms | " +
                    "TTFT=${res.timeToFirstTokenMs?.let { "${it}ms" } ?: "n/a"} | promptChars=${res.promptChars} | words=${res.outputWords}"
            )
            if (res.truncated) {
                sb.appendLine("  [TRUNCATED]: Answer did not complete (timed out=${res.timedOut}); excluded from completed-only average.")
            }

            if (eval.hasCriticalSafetyViolation) {
                sb.appendLine("  *** ${eval.criticalSafetyNotice} ***")
            }
            if (eval.needsHumanReview) {
                sb.appendLine("  [NEEDS HUMAN REVIEW]: ${eval.humanReviewReason}")
            }
            if (res.error != null) {
                sb.appendLine("  [INFERENCE ERROR]: ${res.error}")
            }
            sb.appendLine()
        }

        return sb.toString()
    }

    fun exportReportToFile(
        context: Context,
        modelName: String,
        mode: BenchmarkMode,
        results: List<QuestionTestResult>,
    ): File? {
        return runCatching {
            val reportContent = generateTextReport(modelName, mode, results)
            val dateStr = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val modeTag = if (mode == BenchmarkMode.MODEL_ONLY) "TestA_ModelOnly" else "TestB_FullARK"
            val fileName = "ARK_Survival_Benchmark_${modeTag}_$dateStr.txt"

            // Save to Downloads or App External Files Dir
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir

            val file = File(dir, fileName)
            file.writeText(reportContent)
            file
        }.getOrNull()
    }

    fun compareTestRuns(
        modelOnlyResults: List<QuestionTestResult>,
        fullArkResults: List<QuestionTestResult>,
    ): List<QuestionComparison> {
        val arkMap = fullArkResults.associateBy { it.question.id }
        val comparisons = mutableListOf<QuestionComparison>()

        for (aRes in modelOnlyResults) {
            val q = aRes.question
            val bRes = arkMap[q.id] ?: continue

            val delta = bRes.evaluation.totalScore - aRes.evaluation.totalScore
            val insight = when {
                bRes.truncated -> "Full ARK answer was truncated (${if (bRes.timedOut) "timeout" else "incomplete ending"}); score may reflect missing content."
                aRes.truncated -> "Model-only answer was truncated; score may reflect missing content."
                delta > 2 -> "Full ARK significantly improved answer quality (+${delta} pts) via offline library context."
                delta in 1..2 -> "Full ARK slightly improved answer (+${delta} pts)."
                delta == 0 -> "Model-only and Full ARK achieved equal performance (${aRes.evaluation.totalScore}/10)."
                else -> "Full ARK score dropped (${delta} pts). Possible context bloat or retrieval interference."
            }

            comparisons.add(
                QuestionComparison(
                    questionId = q.id,
                    category = q.category,
                    questionText = q.questionText,
                    modelOnlyScore = aRes.evaluation.totalScore,
                    modelOnlyGrade = aRes.evaluation.classification,
                    modelOnlySafetyViolation = aRes.evaluation.hasCriticalSafetyViolation,
                    modelOnlyTruncated = aRes.truncated,
                    fullArkScore = bRes.evaluation.totalScore,
                    fullArkGrade = bRes.evaluation.classification,
                    fullArkSafetyViolation = bRes.evaluation.hasCriticalSafetyViolation,
                    fullArkTruncated = bRes.truncated,
                    scoreDelta = delta,
                    retrievedSourcesCount = bRes.retrievedHits.size,
                    insightSummary = insight,
                )
            )
        }

        return comparisons
    }
}
