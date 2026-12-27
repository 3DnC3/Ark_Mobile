package com.example.arkmobile.library


import com.example.arkmobile.TopToast
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.AiChatActivity
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.document.extractors.EpubBook
import com.example.arkmobile.document.extractors.EpubBookParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLDecoder

/**
 * Opens one EPUB eBook: the archive is safely extracted to the cache, and
 * chapters render in a WebView (JavaScript disabled, scripts stripped)
 * with images/CSS resolved from the extracted files. "Ask Ark about this
 * page" sends the current chapter's text to the offline AI chat.
 */
class EpubReaderActivity : AppCompatActivity() {
    private lateinit var sourceFile: File
    private lateinit var webView: WebView
    private lateinit var titleView: TextView
    private lateinit var chapterSpinner: Spinner
    private lateinit var askButton: Button
    private var extractDir: File? = null
    private var book: EpubBook? = null
    private var currentChapter = -1
    private var updatingSpinner = false
    private val visitedChapters = ArrayDeque<Int>()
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
                if (!file.isFile || !file.name.endsWith(".epub", ignoreCase = true)) {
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
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(enabled = true) {
                override fun handleOnBackPressed() = goBack()
            },
        )
        lifecycleScope.launch(Dispatchers.IO) {
            DocumentIndexer.ensureIndexed(applicationContext, libraryDir, sourceFile, deferrable = false)
        }
        openBook()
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
        toolbar.addView(Button(this).apply {
            text = getString(R.string.btn_back_description)
            setOnClickListener { goBack() }
        })
        titleView = TextView(this).apply {
            text = sourceFile.name
            textSize = 18f
            setTextColor(Color.WHITE)
            maxLines = 2
            setPadding(dp(10), 0, 0, 0)
        }
        toolbar.addView(titleView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(toolbar)

        chapterSpinner = Spinner(this).apply {
            isEnabled = false
        }
        root.addView(
            chapterSpinner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        chapterSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!updatingSpinner && position != currentChapter) {
                    showChapter(position)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = false
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            webViewClient = ReaderClient()
        }
        root.addView(webView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f,
        ))

        askButton = Button(this).apply {
            text = getString(R.string.library_zim_ask)
            isEnabled = false
            setOnClickListener { askAboutChapter() }
        }
        root.addView(askButton)
        setContentView(root)
        window.statusBarColor = Color.rgb(18, 23, 21)
        window.navigationBarColor = Color.rgb(18, 23, 21)
        ScreenDisplay.apply(window, SettingsManager(this), redFilter, Color.rgb(18, 23, 21))
    }

    private fun openBook() {
        webView.loadData(
            "<p style='font-family:sans-serif'>${getString(R.string.library_reader_loading)}</p>",
            "text/html",
            "utf-8",
        )
        lifecycleScope.launch {
            val opened = try {
                withContext(Dispatchers.IO) {
                    val dir = extractionDirFor(sourceFile)
                    val marker = File(dir, EXTRACT_MARKER)
                    if (!marker.isFile) {
                        dir.deleteRecursively()
                        dir.mkdirs()
                        EpubBookParser.extractToDirectory(sourceFile, dir)
                        marker.writeText("ok")
                        dir
                    } else {
                        dir
                    }
                    val parsed = EpubBookParser.parseFromDirectory(dir)
                    dir to parsed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isDestroyed) {
                    finishWithError(e.message ?: getString(R.string.library_file_unavailable))
                }
                return@launch
            }
            if (isDestroyed) return@launch
            extractDir = opened.first
            book = opened.second
            titleView.text = opened.second.title.ifBlank { sourceFile.name }
            val titles = opened.second.chapters.map { it.title }
            val adapter = object : ArrayAdapter<String>(this@EpubReaderActivity, android.R.layout.simple_spinner_item, titles) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val view = super.getView(position, convertView, parent)
                    (view as? TextView)?.setTextColor(Color.WHITE)
                    return view
                }
            }
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            chapterSpinner.adapter = adapter
            chapterSpinner.isEnabled = titles.isNotEmpty()
            askButton.isEnabled = titles.isNotEmpty()
            if (titles.isNotEmpty()) {
                showChapter(0, recordHistory = false)
            }
        }
    }

    private fun extractionDirFor(file: File): File {
        val key = "${file.canonicalPath}|${file.length()}|${file.lastModified()}"
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)
        return File(cacheDir, "epub/$digest")
    }

    private fun showChapter(index: Int, recordHistory: Boolean = true, fragment: String = "") {
        val currentBook = book ?: return
        val dir = extractDir ?: return
        if (index !in currentBook.chapters.indices) return
        if (recordHistory && currentChapter >= 0 && currentChapter != index) {
            if (visitedChapters.size >= 50) visitedChapters.removeFirst()
            visitedChapters.addLast(currentChapter)
        }
        currentChapter = index
        updatingSpinner = true
        chapterSpinner.setSelection(index, false)
        updatingSpinner = false
        val chapter = currentBook.chapters[index]
        val chapterFile = File(dir, chapter.href).canonicalFile
        if (!chapterFile.path.startsWith(dir.canonicalFile.path)) {
            toast(getString(R.string.library_file_unavailable))
            return
        }
        lifecycleScope.launch {
            val html = try {
                withContext(Dispatchers.IO) {
                    if (!chapterFile.isFile) null else chapterFile.readText(Charsets.UTF_8)
                }
            } catch (_: Exception) {
                null
            }
            if (isDestroyed || currentChapter != index) return@launch
            if (html == null) {
                toast(getString(R.string.library_file_unavailable))
                return@launch
            }
            val withoutScripts = html.replace(Regex("(?is)<script\\b[^>]*>.*?</script>"), " ")
            val baseUrl = "file://" + chapterFile.parentFile.canonicalPath + "/"
            webView.loadDataWithBaseURL(baseUrl, withoutScripts, "text/html", "UTF-8", null)
            if (fragment.isNotBlank()) {
                val target = baseUrl + chapterFile.name + "#" + fragment
                webView.post { webView.loadUrl(target) }
            }
        }
    }

    private fun goBack() {
        val previous = visitedChapters.removeLastOrNull()
        if (previous == null) {
            finish()
            return
        }
        showChapter(previous, recordHistory = false)
    }

    private fun askAboutChapter() {
        val currentBook = book ?: return
        val dir = extractDir ?: return
        val index = currentChapter
        if (index < 0 || index !in currentBook.chapters.indices) return
        askButton.isEnabled = false
        lifecycleScope.launch {
            val prepared = try {
                withContext(Dispatchers.IO) {
                    val chapter = currentBook.chapters[index]
                    val file = File(dir, chapter.href)
                    if (!file.isFile) {
                        null
                    } else {
                        val plain = EpubBookParser.chapterText(file.readBytes()).take(4000)
                        if (plain.isBlank()) null else plain to chapter.title
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (isDestroyed) return@launch
            askButton.isEnabled = true
            if (prepared == null) {
                toast(getString(R.string.library_zim_empty_article))
                return@launch
            }
            val source = "${sourceFile.name} · ${prepared.second}"
            startActivity(AiChatActivity.createIntent(this@EpubReaderActivity, redFilter, zimExcerpt = prepared.first, zimSource = source))
        }
    }

    private fun finishWithError(message: String) {
        if (!isFinishing) toast(message)
        finish()
    }

    private fun toast(message: String) {
        TopToast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        if (this::webView.isInitialized) {
            webView.stopLoading()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }

    private inner class ReaderClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            return openInside(view, request.url.toString())
        }

        @Deprecated("Kept so older WebView builds stay inside the book")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
            return openInside(view, url)
        }

        private fun openInside(view: WebView, url: String): Boolean {
            val currentBook = book ?: return true
            val dir = extractDir ?: return true
            if (!url.startsWith("file://", ignoreCase = true)) {
                toast(getString(R.string.epub_external_link))
                return true
            }
            val uri = url.toUri()
            val path = runCatching {
                URLDecoder.decode(uri.path.orEmpty(), "UTF-8")
            }.getOrDefault(uri.path.orEmpty())
            val fragment = uri.fragment.orEmpty()
            val targetIndex = currentBook.chapters.indexOfFirst { chapter ->
                val chapterPath = File(dir, chapter.href).canonicalPath
                chapterPath == path || path.endsWith("/" + chapter.href)
            }
            if (targetIndex < 0) {
                toast(getString(R.string.epub_external_link))
                return true
            }
            if (targetIndex == currentChapter) {
                if (fragment.isNotBlank()) view.loadUrl(url)
                return true
            }
            showChapter(targetIndex, fragment = fragment)
            return true
        }
    }

    companion object {
        private const val EXTRACT_MARKER = ".ark-epub-ok"
        private const val EXTRA_RELATIVE = "extra_relative_path"
        private const val EXTRA_ABSOLUTE = "extra_absolute_path"
        private const val EXTRA_RED_FILTER = "extra_red_filter"

        fun createIntent(context: Context, relativePath: String, isRedFilterActive: Boolean): Intent {
            return Intent(context, EpubReaderActivity::class.java)
                .putExtra(EXTRA_RELATIVE, relativePath)
                .putExtra(EXTRA_RED_FILTER, isRedFilterActive)
        }

        fun createAbsoluteIntent(context: Context, absolutePath: String, isRedFilterActive: Boolean): Intent {
            return Intent(context, EpubReaderActivity::class.java)
                .putExtra(EXTRA_ABSOLUTE, absolutePath)
                .putExtra(EXTRA_RED_FILTER, isRedFilterActive)
        }
    }
}
