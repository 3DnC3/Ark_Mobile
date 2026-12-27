package com.example.arkmobile.library


import com.example.arkmobile.TopToast
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.view.ViewGroup
import android.text.Html
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.AiChatActivity
import com.example.arkmobile.PinchZoom
import com.example.arkmobile.R
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.ScreenDisplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.charset.Charset

class TextDocumentReaderActivity : AppCompatActivity() {
    private lateinit var libraryDir: File
    private lateinit var relativePath: String
    private lateinit var sourceFile: File
    private lateinit var body: TextView
    private lateinit var notice: TextView
    private lateinit var openOriginal: Button
    private lateinit var askButton: Button
    private var extractedDocx = false
    private var loadedTextFull: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        libraryDir = LibraryStorageManager(this).libraryDir
        relativePath = intent.getStringExtra(EXTRA_RELATIVE_PATH).orEmpty()
        extractedDocx = intent.getBooleanExtra(EXTRA_EXTRACTED_DOCX, false)

        sourceFile = runCatching { LibraryFileAccess.resolve(libraryDir, relativePath) }
            .getOrElse {
                finishWithError(it.message ?: getString(R.string.library_file_unavailable))
                return
            }

        buildScreen()
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                DocumentIndexer.ensureIndexed(applicationContext, libraryDir, sourceFile, deferrable = false)
            }
        }
        loadText()
    }

    @Suppress("DEPRECATION") // statusBarColor/navigationBarColor setters still apply pre-API 35
    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(18, 23, 21))
        }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(12), dp(8))
        }
        toolbar.addView(
            Button(this).apply {
                text = getString(R.string.btn_back_description)
                setOnClickListener { finish() }
            },
        )
        toolbar.addView(TextView(this).apply {
            val wording = LibraryFileLabel.of(sourceFile)
            text = wording.metadataSubject?.let { getString(R.string.library_metadata_for, it) }
                ?: wording.title.ifBlank { sourceFile.name }
            textSize = 18f
            setTextColor(Color.WHITE)
            maxLines = 2
            setPadding(dp(10), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(toolbar)

        notice = TextView(this).apply {
            setTextColor(Color.rgb(255, 197, 90))
            textSize = 14f
            setPadding(dp(16), dp(8), dp(16), dp(8))
            visibility = View.GONE
        }
        root.addView(notice)

        body = TextView(this).apply {
            setTextColor(Color.rgb(238, 239, 233))
            textSize = 16f
            setTextIsSelectable(true)
            setPadding(dp(18), dp(14), dp(18), dp(24))
            text = getString(R.string.library_reader_loading)
        }
        val scroller = ScrollView(this).apply {
            isFillViewport = true
            addView(body, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        PinchZoom.textSize(scroller, body)
        root.addView(scroller, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        openOriginal = Button(this).apply {
            text = getString(R.string.library_open_original)
            visibility = View.GONE
            setOnClickListener { LibraryDocumentOpener.openExternally(this@TextDocumentReaderActivity, sourceFile) }
        }
        root.addView(openOriginal)
        askButton = Button(this).apply {
            text = getString(R.string.library_zim_ask)
            setOnClickListener { askAboutText() }
        }
        root.addView(askButton)
        setContentView(root)
        window.statusBarColor = Color.rgb(18, 23, 21)
        window.navigationBarColor = Color.rgb(18, 23, 21)
        ScreenDisplay.apply(window, SettingsManager(this), SettingsManager(this).isRedFilterActive, Color.rgb(18, 23, 21))
    }

    private fun loadText() {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val loaded = if (extractedDocx) readDocxExtraction() else readBoundedText(sourceFile)
                    val pretty = if (!extractedDocx &&
                        sourceFile.extension.equals("json", ignoreCase = true) &&
                        loaded.text.length <= MAX_PRETTY_JSON_CHARS
                    ) {
                        JsonLite.prettyPrint(loaded.text)
                    } else {
                        null
                    }
                    if (pretty != null) loaded.copy(text = pretty) else loaded
                }
            }
            if (isFinishing || isDestroyed) return@launch
            result.fold(
                onSuccess = { loaded ->
                    notice.text = loaded.notice.orEmpty()
                    notice.visibility = if (loaded.notice == null) View.GONE else View.VISIBLE
                    loadedTextFull = loaded.text
                    val markdown = sourceFile.extension.lowercase() in setOf("md", "markdown", "mdown")
                    body.text = if (markdown) {
                        Html.fromHtml(MarkdownHtml.convert(loaded.text), Html.FROM_HTML_MODE_LEGACY)
                    } else {
                        loaded.text
                    }
                    if (extractedDocx && loaded.text.isBlank()) showOriginalFallback()
                },
            ) {
                body.text = it.message ?: getString(R.string.library_text_unavailable)
                if (extractedDocx) showOriginalFallback()
            }
        }
    }

    private fun readDocxExtraction(): LoadedText {
        val dbFile = File(File(libraryDir, "databases"), "document_index.db")
        check(dbFile.isFile) { getString(R.string.library_docx_extraction_missing) }

        val indexed = DocumentIndexRepository(this, libraryDir).use { index ->
            index.findByPath(relativePath)
        } ?: error(getString(R.string.library_docx_extraction_missing))
        check(indexed.extractionStatus == DocumentExtractionStatus.READY) {
            getString(R.string.library_docx_extraction_missing)
        }
        check(((indexed.sidecarName == "${indexed.documentId}.txt") &&
            indexed.sidecarName.matches(Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.txt$")))
        ) { getString(R.string.library_docx_extraction_invalid) }

        val sidecarRelativePath = "documents/extracted/by-id/${indexed.sidecarName}"
        val sidecar = LibraryFileAccess.resolve(libraryDir, sidecarRelativePath)
        check(sidecar.isFile && indexed.extractedSizeBytes > 0L &&
            sidecar.length() == indexed.extractedSizeBytes
        ) { getString(R.string.library_docx_extraction_invalid) }

        val loaded = readBoundedText(sidecar)
        check(loaded.text.isNotBlank()) { getString(R.string.library_docx_extraction_invalid) }
        val noticeId = if (sourceFile.extension.equals("docx", ignoreCase = true)) {
            R.string.library_docx_extracted_notice
        } else {
            R.string.library_extracted_notice
        }
        return loaded.copy(
            notice = getString(noticeId) +
                if (loaded.truncated) " " + getString(R.string.library_reader_truncated_notice) else "",
        )
    }

    private fun readBoundedText(file: File): LoadedText {
        val limit = MAX_TEXT_CHARS
        val output = StringBuilder(minOf(file.length(), limit.toLong()).toInt().coerceAtLeast(0))
        var truncated = false
        BufferedReader(InputStreamReader(file.inputStream(), Charset.forName("UTF-8"))).use { reader ->
            val buffer = CharArray(8 * 1024)
            while (output.length < limit) {
                val count = reader.read(buffer, 0, minOf(buffer.size, limit - output.length))
                if (count < 0) break
                output.appendRange(buffer, 0, count)
            }
            if (output.length == limit && reader.read() != -1) truncated = true
        }
        return LoadedText(
            text = output.toString(),
            truncated = truncated,
            notice = if (truncated && !extractedDocx) getString(R.string.library_reader_truncated_notice) else null,
        )
    }

    private fun askAboutText() {
        val excerpt = loadedTextFull.take(4000)
        if (excerpt.isBlank()) {
            TopToast.makeText(this, getString(R.string.library_zim_empty_article), Toast.LENGTH_LONG).show()
            return
        }
        startActivity(
            AiChatActivity.createIntent(
                this,
                SettingsManager(this).isRedFilterActive,
                zimExcerpt = excerpt,
                zimSource = sourceFile.name,
            ),
        )
    }

    private fun showOriginalFallback() {
        openOriginal.visibility = View.VISIBLE
    }

    private fun finishWithError(message: String) {
        TopToast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
        finish()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class LoadedText(
        val text: String,
        val truncated: Boolean = false,
        val notice: String? = null,
    )

    companion object {
        private const val EXTRA_RELATIVE_PATH = "library_relative_path"
        private const val EXTRA_EXTRACTED_DOCX = "library_extracted_docx"
        private const val MAX_TEXT_CHARS = 2_000_000
        private const val MAX_PRETTY_JSON_CHARS = 250_000

        fun createIntent(context: Context, relativePath: String, extractedDocx: Boolean): Intent =
            Intent(context, TextDocumentReaderActivity::class.java).apply {
                putExtra(EXTRA_RELATIVE_PATH, relativePath)
                putExtra(EXTRA_EXTRACTED_DOCX, extractedDocx)
            }
    }
}
