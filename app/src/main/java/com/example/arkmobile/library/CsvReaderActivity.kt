package com.example.arkmobile.library


import com.example.arkmobile.TopToast
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.AiChatActivity
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.PinchZoom
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Minimal RFC-4180-style CSV parser (quoted fields, escaped quotes, CRLF). */
object CsvParser {
    fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var index = 0
        fun endField() {
            row += field.toString()
            field.setLength(0)
        }
        fun endRow() {
            endField()
            rows += row
            row = mutableListOf()
        }
        while (index < text.length) {
            val ch = text[index]
            if (inQuotes) {
                when {
                    ch == '"' && index + 1 < text.length && text[index + 1] == '"' -> {
                        field.append('"')
                        index += 1
                    }
                    ch == '"' -> inQuotes = false
                    else -> field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> endField()
                    '\r' -> Unit
                    '\n' -> endRow()
                    else -> field.append(ch)
                }
            }
            index += 1
        }
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows.filter { cells -> cells.any { it.isNotBlank() } }
    }
}

/**
 * Table reader for CSV reference data: header row highlighted, cells in a
 * horizontally scrollable grid, Ask Ark sends the raw table text.
 */
class CsvReaderActivity : AppCompatActivity() {
    private lateinit var sourceFile: File
    private lateinit var table: LinearLayout
    private lateinit var askButton: Button
    private var redFilter = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val libraryDir = LibraryStorageManager(this).libraryDir
        redFilter = intent.getBooleanExtra(EXTRA_RED_FILTER, false)
        val relative = intent.getStringExtra(EXTRA_RELATIVE)
        val absolute = intent.getStringExtra(EXTRA_ABSOLUTE)
        sourceFile = when {
            !relative.isNullOrBlank() -> runCatching { LibraryFileAccess.resolve(libraryDir, relative) }
                .getOrElse {
                    finishWithError(it.message ?: getString(R.string.library_file_unavailable))
                    return
                }
            !absolute.isNullOrBlank() -> {
                val file = File(absolute)
                if (!file.isFile) {
                    finishWithError(getString(R.string.library_file_unavailable))
                    return
                }
                file
            }
            else -> {
                finishWithError(getString(R.string.library_file_unavailable))
                return
            }
        }
        buildScreen()
        lifecycleScope.launch(Dispatchers.IO) {
            DocumentIndexer.ensureIndexed(applicationContext, libraryDir, sourceFile, deferrable = false)
        }
        loadCsv()
    }

    @Suppress("DEPRECATION") // statusBarColor/decorView setters still apply pre-API 35
    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(18, 23, 21))
        }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(12), dp(8))
        }
        toolbar.addView(Button(this).apply {
            text = getString(R.string.btn_back_description)
            setOnClickListener { finish() }
        })
        toolbar.addView(TextView(this).apply {
            text = sourceFile.name
            textSize = 18f
            setTextColor(Color.WHITE)
            maxLines = 2
            setPadding(dp(10), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(toolbar)

        table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val horizontal = HorizontalScrollView(this).apply {
            isFillViewport = true
            addView(table)
        }
        val scroller = ScrollView(this).apply {
            isFillViewport = true
            addView(horizontal)
        }
        PinchZoom.scale(table, touchTarget = scroller)
        root.addView(scroller, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        askButton = Button(this).apply {
            text = getString(R.string.library_zim_ask)
            isEnabled = false
            setOnClickListener { askAboutTable() }
        }
        root.addView(askButton)
        setContentView(root)
        window.statusBarColor = Color.rgb(18, 23, 21)
        window.navigationBarColor = Color.rgb(18, 23, 21)
        ScreenDisplay.apply(window, SettingsManager(this), redFilter, Color.rgb(18, 23, 21))
    }

    private fun loadCsv() {
        lifecycleScope.launch {
            val parsed = try {
                withContext(Dispatchers.IO) {
                    val text = sourceFile.readText(Charsets.UTF_8)
                    CsvParser.parse(text) to text
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (isDestroyed) return@launch
            if (parsed == null || parsed.first.isEmpty()) {
                finishWithError(getString(R.string.library_file_unavailable))
                return@launch
            }
            val (rows, rawText) = parsed
            val shown = rows.take(MAX_DISPLAY_ROWS)
            shown.forEachIndexed { rowIndex, cells ->
                val rowView = LinearLayout(this@CsvReaderActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setBackgroundColor(
                        if (rowIndex == 0) Color.rgb(58, 61, 52) else Color.TRANSPARENT,
                    )
                }
                cells.forEach { cell ->
                    rowView.addView(TextView(this@CsvReaderActivity).apply {
                        text = cell
                        textSize = 13f
                        setTextColor(if (rowIndex == 0) Color.rgb(255, 197, 90) else Color.rgb(238, 239, 233))
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                        minWidth = dp(110)
                        maxWidth = dp(320)
                        maxLines = 3
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                table.addView(rowView)
            }
            if (rows.size > shown.size) {
                table.addView(TextView(this@CsvReaderActivity).apply {
                    text = resources.getQuantityString(
                        R.plurals.csv_showing_rows, rows.size, shown.size, rows.size,
                    )
                    textSize = 13f
                    setTextColor(Color.rgb(170, 176, 168))
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                })
            }
            askButton.isEnabled = true
            askButton.tag = rawText.take(4000)
        }
    }

    private fun askAboutTable() {
        val text = askButton.tag as? String
        if (text.isNullOrBlank()) {
            TopToast.makeText(this, getString(R.string.library_zim_empty_article), Toast.LENGTH_LONG).show()
            return
        }
        startActivity(
            AiChatActivity.createIntent(
                this,
                redFilter,
                zimExcerpt = text,
                zimSource = sourceFile.name,
            ),
        )
    }

    private fun finishWithError(message: String) {
        if (!isFinishing) TopToast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_RELATIVE = "extra_relative_path"
        private const val EXTRA_ABSOLUTE = "extra_absolute_path"
        private const val EXTRA_RED_FILTER = "extra_red_filter"
        private const val MAX_DISPLAY_ROWS = 500

        fun createIntent(context: Context, relativePath: String, isRedFilterActive: Boolean): Intent {
            return Intent(context, CsvReaderActivity::class.java)
                .putExtra(EXTRA_RELATIVE, relativePath)
                .putExtra(EXTRA_RED_FILTER, isRedFilterActive)
        }

        fun createAbsoluteIntent(context: Context, absolutePath: String, isRedFilterActive: Boolean): Intent {
            return Intent(context, CsvReaderActivity::class.java)
                .putExtra(EXTRA_ABSOLUTE, absolutePath)
                .putExtra(EXTRA_RED_FILTER, isRedFilterActive)
        }
    }
}
