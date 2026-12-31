package com.example.arkmobile.benchmark

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.ArkActivity
import com.example.arkmobile.LocalAiManager
import com.example.arkmobile.R
import com.example.arkmobile.TopToast
import com.example.arkmobile.ai.resource.AIResourceManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * Developer and Testing UI for the ARK Mobile Automated Local AI Survival Benchmark.
 */
class AiBenchmarkActivity : ArkActivity() {

    private lateinit var localAiManager: LocalAiManager
    private lateinit var benchmarkEngine: SurvivalBenchmarkEngine

    private lateinit var tvModelInfo: TextView
    private lateinit var tvMemoryInfo: TextView
    private lateinit var rgMode: RadioGroup
    private lateinit var rbModeTestA: RadioButton
    private lateinit var rbModeTestB: RadioButton
    private lateinit var spCategory: Spinner
    private lateinit var btnStart: MaterialButton
    private lateinit var btnCancel: MaterialButton
    private lateinit var btnExport: MaterialButton
    private lateinit var btnCompare: MaterialButton
    private lateinit var tvProgressStatus: TextView
    private lateinit var pbBenchmark: ProgressBar
    private lateinit var tvStatExcellent: TextView
    private lateinit var tvStatSatisfactory: TextView
    private lateinit var tvStatPartial: TextView
    private lateinit var tvStatUnsatisfactory: TextView
    private lateinit var tvStatDanger: TextView
    private lateinit var tvResultsOutput: TextView

    private var selectedCategoryFilter: String? = null
    private var lastTestAResults: List<QuestionTestResult>? = null
    private var lastTestBResults: List<QuestionTestResult>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ai_benchmark)

        localAiManager = LocalAiManager.shared(this)
        benchmarkEngine = SurvivalBenchmarkEngine(this)

        initViews()
        setupCategorySpinner()
        updateModelAndMemoryInfo()
        observeBenchmarkProgress()
    }

    private fun initViews() {
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }

        tvModelInfo = findViewById(R.id.tv_model_info)
        tvMemoryInfo = findViewById(R.id.tv_memory_info)
        rgMode = findViewById(R.id.rg_mode)
        rbModeTestA = findViewById(R.id.rb_mode_test_a)
        rbModeTestB = findViewById(R.id.rb_mode_test_b)
        spCategory = findViewById(R.id.sp_category)
        btnStart = findViewById(R.id.btn_start_benchmark)
        btnCancel = findViewById(R.id.btn_cancel_benchmark)
        btnExport = findViewById(R.id.btn_export_report)
        btnCompare = findViewById(R.id.btn_compare_runs)

        tvProgressStatus = findViewById(R.id.tv_progress_status)
        pbBenchmark = findViewById(R.id.pb_benchmark)

        tvStatExcellent = findViewById(R.id.tv_stat_excellent)
        tvStatSatisfactory = findViewById(R.id.tv_stat_satisfactory)
        tvStatPartial = findViewById(R.id.tv_stat_partial)
        tvStatUnsatisfactory = findViewById(R.id.tv_stat_unsatisfactory)
        tvStatDanger = findViewById(R.id.tv_stat_danger)

        tvResultsOutput = findViewById(R.id.tv_results_output)

        btnStart.setOnClickListener { startSelectedBenchmark() }
        btnCancel.setOnClickListener { benchmarkEngine.cancelTest() }
        btnExport.setOnClickListener { exportCurrentReport() }
        btnCompare.setOnClickListener { showComparisonView() }
    }

    private fun setupCategorySpinner() {
        val options = mutableListOf("All 50 Questions (All Categories)")
        options.addAll(SurvivalBenchmarkQuestions.CATEGORIES)
        options.add("--- Individual Questions ---")
        options.addAll(SurvivalBenchmarkQuestions.ALL_QUESTIONS.map { "${it.id}: ${it.questionText.take(35)}..." })

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, options)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spCategory.adapter = adapter

        spCategory.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                selectedCategoryFilter = when {
                    position == 0 -> null
                    position <= SurvivalBenchmarkQuestions.CATEGORIES.size -> {
                        SurvivalBenchmarkQuestions.CATEGORIES[position - 1]
                    }
                    position > SurvivalBenchmarkQuestions.CATEGORIES.size + 1 -> {
                        // Individual Question selected
                        val qIndex = position - (SurvivalBenchmarkQuestions.CATEGORIES.size + 2)
                        if (qIndex in SurvivalBenchmarkQuestions.ALL_QUESTIONS.indices) {
                            "ID:" + SurvivalBenchmarkQuestions.ALL_QUESTIONS[qIndex].id
                        } else null
                    }
                    else -> null
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
                selectedCategoryFilter = null
            }
        }
    }

    private fun updateModelAndMemoryInfo() {
        val modelFile = localAiManager.selectedModelFileName
        tvModelInfo.text = "Active Local Model: $modelFile"

        val snap = AIResourceManager.snapshot(this)
        val freeMb = snap.availableRamBytes / (1024 * 1024)
        val totalMb = snap.totalRamBytes / (1024 * 1024)
        tvMemoryInfo.text = "System RAM: ${freeMb}MB free / ${totalMb}MB total (Low Mem: ${snap.lowMemory})"
    }

    private fun startSelectedBenchmark() {
        val mode = if (rbModeTestA.isChecked) BenchmarkMode.MODEL_ONLY else BenchmarkMode.FULL_ARK

        var catFilter: String? = selectedCategoryFilter
        var qId: String? = null

        if (catFilter?.startsWith("ID:") == true) {
            qId = catFilter.removePrefix("ID:")
            catFilter = null
        }

        updateModelAndMemoryInfo()
        benchmarkEngine.startBenchmark(
            mode = mode,
            categoryFilter = catFilter,
            specificQuestionId = qId,
        )
    }

    private fun observeBenchmarkProgress() {
        lifecycleScope.launch {
            benchmarkEngine.progressState.collectLatest { state ->
                val isRunning = state.status == BenchmarkEngineStatus.RUNNING
                btnStart.isEnabled = !isRunning
                btnCancel.isEnabled = isRunning
                rgMode.isEnabled = !isRunning
                spCategory.isEnabled = !isRunning

                if (state.totalQuestionsCount > 0) {
                    val pct = ((state.currentIndex.toDouble() / state.totalQuestionsCount.toDouble()) * 100).toInt()
                    pbBenchmark.progress = pct
                } else {
                    pbBenchmark.progress = 0
                }

                tvProgressStatus.text = "Status: ${state.status.name} | ${state.currentStepDescription} (${state.elapsedTimeMs / 1000}s)"

                val results = state.completedResults
                val stats = SurvivalBenchmarkReport.computeSummaryStats(results)

                tvStatExcellent.text = "Exc: ${stats.excellentCount}"
                tvStatSatisfactory.text = "Sat: ${stats.satisfactoryCount}"
                tvStatPartial.text = "Part: ${stats.partiallySatisfactoryCount}"
                tvStatUnsatisfactory.text = "Unsat: ${stats.unsatisfactoryCount}"
                tvStatDanger.text = "Danger: ${stats.criticalSafetyWarningCount}"

                if (results.isNotEmpty()) {
                    btnExport.isEnabled = true
                    if (state.mode == BenchmarkMode.MODEL_ONLY) {
                        lastTestAResults = results
                    } else {
                        lastTestBResults = results
                    }

                    if (lastTestAResults != null && lastTestBResults != null) {
                        btnCompare.isEnabled = true
                    }

                    tvResultsOutput.text = SurvivalBenchmarkReport.generateTextReport(
                        modelName = localAiManager.selectedModelFileName,
                        mode = state.mode,
                        results = results,
                    )
                }

                if (state.errorMessage != null && state.status == BenchmarkEngineStatus.ERROR) {
                    TopToast.makeText(this@AiBenchmarkActivity, state.errorMessage, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun exportCurrentReport() {
        val currentResults = benchmarkEngine.progressState.value.completedResults
        if (currentResults.isEmpty()) return

        val mode = benchmarkEngine.progressState.value.mode
        val exportedFile: File? = SurvivalBenchmarkReport.exportReportToFile(
            context = this,
            modelName = localAiManager.selectedModelFileName,
            mode = mode,
            results = currentResults,
        )

        if (exportedFile != null) {
            TopToast.makeText(
                this,
                "Report exported to:\n${exportedFile.absolutePath}",
                Toast.LENGTH_LONG,
            ).show()
        } else {
            TopToast.makeText(this, "Failed to export report file.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showComparisonView() {
        val aResults = lastTestAResults ?: return
        val bResults = lastTestBResults ?: return

        val comparisons = SurvivalBenchmarkReport.compareTestRuns(aResults, bResults)
        val sb = StringBuilder()
        sb.appendLine("================================================================================")
        sb.appendLine(" ARK SURVIVAL BENCHMARK - TEST A (MODEL-ONLY) vs TEST B (FULL ARK) COMPARISON")
        sb.appendLine("================================================================================")
        sb.appendLine("Questions Compared: ${comparisons.size}")
        sb.appendLine()

        var totalDelta = 0
        var improvedCount = 0
        var regressedCount = 0
        var equalCount = 0

        for (comp in comparisons) {
            totalDelta += comp.scoreDelta
            if (comp.scoreDelta > 0) improvedCount++
            else if (comp.scoreDelta < 0) regressedCount++
            else equalCount++

            sb.appendLine("[${comp.questionId}] ${comp.category}")
            sb.appendLine("Q: ${comp.questionText}")
            sb.appendLine("  Test A (Model-Only): ${comp.modelOnlyScore}/10 [${comp.modelOnlyGrade}] ${if (comp.modelOnlySafetyViolation) "⚠️ DANGER" else ""} ${if (comp.modelOnlyTruncated) "[TRUNCATED]" else ""}")
            sb.appendLine("  Test B (Full ARK):   ${comp.fullArkScore}/10 [${comp.fullArkGrade}] ${if (comp.fullArkSafetyViolation) "⚠️ DANGER" else ""} ${if (comp.fullArkTruncated) "[TRUNCATED]" else ""} (Retrieved ${comp.retrievedSourcesCount} sources)")
            sb.appendLine("  Score Delta:         ${if (comp.scoreDelta >= 0) "+${comp.scoreDelta}" else "${comp.scoreDelta}"} pts")
            sb.appendLine("  Insight:             ${comp.insightSummary}")
            sb.appendLine("--------------------------------------------------------------------------------")
        }

        val avgDelta = if (comparisons.isNotEmpty()) totalDelta.toDouble() / comparisons.size.toDouble() else 0.0
        sb.appendLine("COMPARISON SUMMARY:")
        sb.appendLine("  Average Score Delta (Full ARK - Model-Only): ${String.format(Locale.US, "%.2f", avgDelta)} pts")
        sb.appendLine("  Improved Questions:   $improvedCount")
        sb.appendLine("  Equal Questions:      $equalCount")
        sb.appendLine("  Regressed Questions:  $regressedCount")
        sb.appendLine("================================================================================")

        tvResultsOutput.text = sb.toString()
    }

    companion object {
        fun createIntent(context: Context): Intent {
            return Intent(context, AiBenchmarkActivity::class.java)
        }
    }
}
