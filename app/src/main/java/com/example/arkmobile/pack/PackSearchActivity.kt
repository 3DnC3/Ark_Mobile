package com.example.arkmobile.pack

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shows passages from the offline manual pack. It does not load a chat model
 * and it does not open the library database.
 */
class PackSearchActivity : AppCompatActivity() {

    private var searchGeneration = 0
    private val deliveryListener: (String) -> Unit = { text ->
        runOnUiThread {
            if (!isDestroyed) findViewById<TextView>(R.id.pack_delivery_status).text = text
        }
    }
    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) stageEmbedder(uri, EmbedderFiles.model)
    }
    private val vocabPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) stageEmbedder(uri, EmbedderFiles.vocab)
    }
    private val packPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) stagePack(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pack_search)
        val redFilter = intent.getBooleanExtra(EXTRA_RED_FILTER, false)
        val background = ContextCompat.getColor(this, R.color.bg_dark)
        ScreenDisplay.apply(window, SettingsManager(this), redFilter, background)

        findViewById<View>(R.id.pack_back).setOnClickListener { finish() }
        findViewById<View>(R.id.pack_download_embedder).setOnClickListener {
            EmbedderDownload.start(this)
        }
        findViewById<View>(R.id.pack_sideload_model).setOnClickListener {
            modelPicker.launch(arrayOf("*/*"))
        }
        findViewById<View>(R.id.pack_sideload_vocab).setOnClickListener {
            vocabPicker.launch(arrayOf("*/*"))
        }
        findViewById<View>(R.id.pack_sideload_pack).setOnClickListener {
            packPicker.launch(arrayOf("*/*"))
        }
        findViewById<View>(R.id.pack_search_button).setOnClickListener { runSearch() }
        findViewById<EditText>(R.id.pack_query).setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runSearch()
                true
            } else {
                false
            }
        }
    }

    override fun onStart() {
        super.onStart()
        EmbedderDownload.addListener(deliveryListener)
        showDelivery()
    }

    override fun onStop() {
        EmbedderDownload.removeListener(deliveryListener)
        super.onStop()
    }

    private fun showDelivery() {
        val status = findViewById<TextView>(R.id.pack_delivery_status)
        val download = findViewById<TextView>(R.id.pack_download_embedder)
        val root = getExternalFilesDir(null)
        val resume = root != null && (
            EmbedderFiles.hasPartial(root, EmbedderFiles.model) ||
                EmbedderFiles.hasPartial(root, EmbedderFiles.vocab)
            )
        download.text = getString(
            if (resume) R.string.pack_embedder_resume else R.string.pack_embedder_download,
        )
        if (EmbedderDownload.running && EmbedderDownload.message.isNotBlank()) {
            status.text = EmbedderDownload.message
            return
        }
        if (root != null && EmbedderFiles.isActive(root)) {
            val reported = EmbedderDownload.message
            status.text = if ("installed" in reported.lowercase()) {
                reported
            } else {
                getString(R.string.pack_embedder_installed)
            }
            return
        }
        if (EmbedderDownload.message.isNotBlank()) {
            status.text = EmbedderDownload.message
            return
        }
        status.text = if (root == null) {
            getString(R.string.pack_storage_unavailable)
        } else {
            getString(R.string.pack_embedder_missing)
        }
    }

    private fun stageEmbedder(uri: Uri, spec: EmbedderFiles.Spec) {
        val status = findViewById<TextView>(R.id.pack_delivery_status)
        status.text = getString(R.string.pack_delivery_working)
        lifecycleScope.launch {
            val message = withContext(Dispatchers.IO) {
                SurvivalDelivery.stageEmbedder(this@PackSearchActivity, uri, spec)
            }
            if (isDestroyed) return@launch
            status.text = message
            showDelivery()
            if (!EmbedderDownload.running) status.text = message
        }
    }

    private fun stagePack(uri: Uri) {
        val status = findViewById<TextView>(R.id.pack_delivery_status)
        status.text = getString(R.string.pack_delivery_working)
        lifecycleScope.launch {
            val message = withContext(Dispatchers.IO) {
                SurvivalDelivery.stagePack(this@PackSearchActivity, uri)
            }
            if (!isDestroyed) status.text = message
        }
    }

    private fun runSearch() {
        val query = findViewById<EditText>(R.id.pack_query).text?.toString().orEmpty()
        val status = findViewById<TextView>(R.id.pack_status)
        findViewById<LinearLayout>(R.id.pack_results).removeAllViews()
        if (query.isBlank()) {
            status.text = getString(R.string.pack_search_hint)
            return
        }
        val generation = ++searchGeneration
        status.text = getString(R.string.pack_search_working)
        lifecycleScope.launch {
            val answer = withContext(Dispatchers.IO) {
                PackSearcher.search(this@PackSearchActivity, query)
            }
            if (generation != searchGeneration || isDestroyed) return@launch
            show(answer, query)
        }
    }

    private fun show(answer: PackAnswer, query: String) {
        val status = findViewById<TextView>(R.id.pack_status)
        val mode = when (answer.status) {
            PackStatus.MISSING -> getString(R.string.pack_search_missing)
            PackStatus.REJECTED, PackStatus.UNREADABLE -> answer.detail
            PackStatus.KEYWORD_ONLY_NO_EMBEDDER -> getString(R.string.pack_search_keyword_only)
            PackStatus.KEYWORD_ONLY_NO_VECTORS -> getString(R.string.pack_search_no_vectors)
            PackStatus.KEYWORD_ONLY_EMBED_FAILED -> getString(R.string.pack_search_embed_failed)
            PackStatus.KEYWORD_SCAN_NO_EMBEDDER -> getString(R.string.pack_search_scan_no_embedder)
            PackStatus.KEYWORD_SCAN_NO_VECTORS -> getString(R.string.pack_search_scan_no_vectors)
            PackStatus.KEYWORD_SCAN_EMBED_FAILED -> getString(R.string.pack_search_scan_embed_failed)
            PackStatus.HYBRID -> ""
        }
        val none = if (
            answer.passages.isEmpty() &&
            answer.status != PackStatus.MISSING &&
            answer.status != PackStatus.REJECTED &&
            answer.status != PackStatus.UNREADABLE
        ) {
            getString(R.string.pack_search_none)
        } else {
            ""
        }
        status.text = listOf(mode, none).filter { it.isNotBlank() }.joinToString("\n")
        val results = findViewById<LinearLayout>(R.id.pack_results)
        val density = resources.displayMetrics.density
        val gap = (12 * density).roundToInt()
        for (passage in answer.passages) {
            results.addView(passageView(passage, query, gap))
        }
    }

    private fun passageView(passage: PackPassage, query: String, gap: Int): View {
        val block = LinearLayout(this)
        block.orientation = LinearLayout.VERTICAL
        block.setBackgroundColor(ContextCompat.getColor(this, R.color.card_bg))
        val pad = gap
        block.setPadding(pad, pad, pad, pad)
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
        params.bottomMargin = gap
        block.layoutParams = params

        if (passage.healthWarning.isNotBlank()) {
            block.addView(line(passage.healthWarning, R.color.amber_accent, 14f))
        }
        if (passage.sectionTitle.isNotBlank()) {
            block.addView(line(highlight(passage.sectionTitle, query), R.color.amber_accent, 14f))
        }
        block.addView(line(highlight(passage.body, query), R.color.text_primary, 16f))
        val page = passage.pageNumber?.let { getString(R.string.pack_search_page, it) }.orEmpty()
        val source = getString(R.string.pack_search_source, passage.sourceName, passage.source)
        val cite = listOf(page, source).filter { it.isNotBlank() }.joinToString("\n")
        block.addView(line(cite, R.color.text_secondary, 14f))
        return block
    }

    private fun line(text: CharSequence, colorRes: Int, sizeSp: Float): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextColor(ContextCompat.getColor(this, colorRes))
        view.textSize = sizeSp
        view.setPadding(0, 4, 0, 4)
        return view
    }

    private fun highlight(text: String, query: String): CharSequence {
        val span = SpannableString(text)
        val color = ContextCompat.getColor(this, R.color.amber_accent)
        for (range in PassageHighlight.ranges(text, query)) {
            if (range.first < 0 || range.last >= text.length) continue
            span.setSpan(
                ForegroundColorSpan(color),
                range.first,
                range.last + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return span
    }

    companion object {
        private const val EXTRA_RED_FILTER = "red_filter_active"

        fun createIntent(context: Context, redFilterActive: Boolean): Intent =
            Intent(context, PackSearchActivity::class.java)
                .putExtra(EXTRA_RED_FILTER, redFilterActive)
    }
}
