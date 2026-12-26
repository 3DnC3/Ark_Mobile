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
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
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
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Opens one ZIM archive in a WebView. Article bytes come from libzim, not the network.
 */
class ZimReaderActivity : AppCompatActivity() {
    private lateinit var sourceFile: File
    private lateinit var webView: WebView
    private lateinit var titleView: TextView
    private lateinit var resultsScroll: ScrollView
    private lateinit var results: LinearLayout
    private lateinit var searchBox: EditText
    private lateinit var searchButton: Button
    private lateinit var askButton: Button
    @Volatile
    private var archive: ZimArchive? = null
    private var currentPath: String = ""
    private val visitedPages = ArrayDeque<String>()
    private var archiveTitle: String = ""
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
                    finishWithError(it.message ?: getString(R.string.library_zim_reader_unavailable))
                    return
                }
            !absolute.isNullOrBlank() -> {
                val file = File(absolute)
                if (!file.isFile || !file.name.endsWith(".zim", ignoreCase = true)) {
                    finishWithError(getString(R.string.library_zim_reader_unavailable))
                    return
                }
                file
            }
            else -> {
                finishWithError(getString(R.string.library_zim_reader_unavailable))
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
        openArchive()
    }

    // JavaScript is required by local ZIM/kiwix content; file/content access stays disabled.
    // statusBarColor/navigationBarColor setters still apply pre-API 35.
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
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

        val searchRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), dp(8))
        }
        searchBox = EditText(this).apply {
            hint = getString(R.string.library_zim_search_hint)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(170, 176, 168))
            isSingleLine = true
        }
        searchRow.addView(searchBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        searchButton = Button(this).apply {
            text = getString(R.string.library_zim_search)
            isEnabled = false
            setOnClickListener { search() }
        }
        searchRow.addView(searchButton)
        root.addView(searchRow)

        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        resultsScroll = ScrollView(this).apply {
            visibility = View.GONE
            addView(results, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
        root.addView(resultsScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(180),
        ))

        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = true
            webViewClient = ReaderClient()
        }
        PinchZoom.webView(webView)
        root.addView(webView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f,
        ))

        askButton = Button(this).apply {
            text = getString(R.string.library_zim_ask)
            isEnabled = false
            setOnClickListener { askAboutPage() }
        }
        root.addView(askButton)
        setContentView(root)
        window.statusBarColor = Color.rgb(18, 23, 21)
        window.navigationBarColor = Color.rgb(18, 23, 21)
        ScreenDisplay.apply(window, SettingsManager(this), redFilter, Color.rgb(18, 23, 21))
    }

    private fun openArchive() {
        webView.loadData(
            "<p style='font-family:sans-serif'>${getString(R.string.library_reader_loading)}</p>",
            "text/html",
            "utf-8",
        )
        lifecycleScope.launch {
            val opened = try {
                withContext(Dispatchers.IO) { ZimArchive.open(applicationContext, sourceFile) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                finishWithError(e.message ?: getString(R.string.library_zim_reader_unavailable))
                return@launch
            } catch (e: LinkageError) {
                finishWithError(e.message ?: getString(R.string.library_zim_reader_unavailable))
                return@launch
            }
            if (isDestroyed) {
                opened.close()
                return@launch
            }
            archive = opened
            val (startPath, startTitle) = withContext(Dispatchers.IO) {
                opened.mainPath() to opened.archiveTitle()
            }
            if (isDestroyed) return@launch
            archiveTitle = startTitle
            titleView.text = startTitle.ifBlank { sourceFile.name }
            searchButton.isEnabled = true
            askButton.isEnabled = true
            val articlePath = intent.getStringExtra(EXTRA_ARTICLE_PATH).orEmpty()
            val targetPath = articlePath.ifBlank { startPath }
            if (targetPath.isBlank()) {
                showMessage(getString(R.string.library_zim_no_main))
            } else {
                showPath(targetPath)
            }
        }
    }

    private fun showPath(path: String, recordHistory: Boolean = true, fragment: String = "") {
        val open = archive ?: return
        if (recordHistory) rememberPage(currentPath, path)
        currentPath = path
        resultsScroll.visibility = View.GONE
        lifecycleScope.launch {
            val item = try {
                withContext(Dispatchers.IO) { open.get(path) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if ((isDestroyed) || (currentPath != path)) return@launch
            if (item == null) {
                showMessage(getString(R.string.library_text_unavailable))
                return@launch
            }
            if (item.tooLarge) {
                showMessage(getString(R.string.library_zim_too_large))
                return@launch
            }
            currentPath = item.path.ifBlank { path }
            webView.loadUrl(ZimText.zimUrl(currentPath, fragment))
        }
    }

    private fun goBack() {
        if (resultsScroll.isVisible) {
            resultsScroll.visibility = View.GONE
            return
        }
        val previous = visitedPages.removeLastOrNull()
        if (previous == null) {
            finish()
            return
        }
        showPath(previous, recordHistory = false)
    }

    private fun rememberPage(from: String, to: String) {
        if (from.isBlank() || from == to) return
        if (visitedPages.lastOrNull() == from) return
        if (visitedPages.size >= 50) visitedPages.removeFirst()
        visitedPages.addLast(from)
    }

    private fun showMessage(message: String) {
        currentPath = ""
        webView.loadData(
            "<p style='font-family:sans-serif'>${escape(message)}</p>",
            "text/html",
            "utf-8",
        )
    }

    private fun search() {
        val query = searchBox.text.toString().trim()
        val open = archive
        if (query.isEmpty() || open == null) return
        searchButton.isEnabled = false
        lifecycleScope.launch {
            val found = try {
                withContext(Dispatchers.IO) { open.search(query, 12) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isDestroyed) {
                    searchButton.isEnabled = true
                    toast(e.message ?: getString(R.string.library_zim_no_matches))
                }
                return@launch
            }
            if (isDestroyed) return@launch
            searchButton.isEnabled = true
            showResults(found)
        }
    }

    private fun showResults(found: List<ZimHit>?) {
        results.removeAllViews()
        val message = when {
            found == null -> getString(R.string.library_zim_no_index)
            found.isEmpty() -> getString(R.string.library_zim_no_matches)
            else -> null
        }
        if (message != null) {
            results.addView(resultLabel(message, null))
        } else {
            found?.forEach { hit ->
                val label = hit.title.ifBlank { hit.path }
                val detail = ZimText.snippet(hit.snippet)
                val text = if (detail.isBlank()) label else "$label\n$detail"
                results.addView(resultLabel(text, hit.path))
            }
        }
        resultsScroll.visibility = View.VISIBLE
    }

    private fun resultLabel(text: String, path: String?): TextView {
        return TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (path != null) {
                setOnClickListener { showPath(path) }
            }
        }
    }

    private fun askAboutPage() {
        val open = archive ?: return
        val path = currentPath
        if (path.isBlank()) {
            toast(getString(R.string.library_zim_empty_article))
            return
        }
        askButton.isEnabled = false
        lifecycleScope.launch {
            val prepared = try {
                withContext(Dispatchers.IO) {
                    val item = open.get(path) ?: return@withContext null
                    if (item.tooLarge) return@withContext null
                    val plain = ZimText.plain(item.mime, item.bytes).take(900)
                    if (plain.isBlank()) null else plain to item.title.ifBlank { archiveTitle }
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
            val source = "${sourceFile.name} · ${prepared.second.ifBlank { sourceFile.nameWithoutExtension }}"
            startActivity(AiChatActivity.createIntent(
                this@ZimReaderActivity,
                redFilter,
                zimExcerpt = prepared.first,
                zimSource = source,
            ))
        }
    }

    private fun responseFor(url: String): WebResourceResponse {
        val open = archive ?: return blocked()
        val direct = ZimText.pathFromUrl(url)
        val path = if (direct != null) {
            if (direct.isEmpty()) return blocked()
            open.find(direct) ?: return notFound()
        } else {
            val web = ZimText.webPath(url) ?: return blocked()
            open.find("C/$web") ?: open.find(web) ?: return blocked()
        }
        val item = try {
            open.get(path)
        } catch (_: Exception) {
            null
        } ?: return notFound()
        if (item.tooLarge) {
            // Oversize images degrade to a transparent placeholder so the
            // page layout survives; other oversize items keep the notice.
            if (item.mime.substringBefore(';').trim().lowercase().startsWith("image/")) {
                return WebResourceResponse("image/png", "utf-8", ByteArrayInputStream(TRANSPARENT_PNG))
            }
            return textResponse(getString(R.string.library_zim_too_large))
        }
        val mime = item.mime.substringBefore(';').trim().ifBlank { "application/octet-stream" }
        val lower = mime.lowercase()
        val encoding = if (
            lower.startsWith("text/") ||
            lower.contains("json") ||
            lower.contains("xml") ||
            lower.contains("javascript")
        ) {
            "utf-8"
        } else {
            null
        }
        return WebResourceResponse(mime, encoding, ByteArrayInputStream(item.bytes))
    }

    private fun blocked(): WebResourceResponse = textResponse("")

    private fun notFound(): WebResourceResponse = textResponse("Not found in this archive.")

    private fun textResponse(message: String): WebResourceResponse {
        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(message.toByteArray()))
    }

    /** External (non-archive) links are identified, never silently followed. */
    private fun showExternalLinkNotice(url: String) {
        if (isDestroyed || isFinishing) return
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.library_zim_external_title))
            .setMessage(getString(R.string.library_zim_external_message, url))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun finishWithError(message: String) {
        if (!isFinishing) toast(message)
        finish()
    }

    private fun toast(message: String) {
        TopToast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun escape(text: String): String {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        if (this::webView.isInitialized) {
            webView.stopLoading()
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        archive?.close()
        archive = null
        super.onDestroy()
    }

    private inner class ReaderClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            return openInside(view, request.url.toString())
        }

        @Deprecated("Kept so older WebView builds stay inside the archive")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
            return openInside(view, url)
        }

        private fun openInside(view: WebView, url: String): Boolean {
            val open = archive
            val fragment = ZimText.fragmentFromUrl(url)
            val direct = ZimText.pathFromUrl(url)
            if (direct != null) {
                if (direct.isEmpty() || open == null) return true
                val canonical = open.find(direct) ?: return false
                if (canonical == currentPath) {
                    // Same page: move to the anchor without reloading or
                    // pushing another back-history entry.
                    if (fragment.isNotBlank()) view.loadUrl(ZimText.zimUrl(canonical, fragment))
                    return true
                }
                rememberPage(currentPath, canonical)
                currentPath = canonical
                if (canonical == direct && fragment.isBlank()) return false
                view.loadUrl(ZimText.zimUrl(canonical, fragment))
                return true
            }
            val web = ZimText.webPath(url)
            val archived = if (web == null || open == null) {
                null
            } else {
                open.find("C/$web") ?: open.find(web)
            }
            if (archived != null) {
                if (archived == currentPath) {
                    if (fragment.isNotBlank()) view.loadUrl(ZimText.zimUrl(archived, fragment))
                    return true
                }
                rememberPage(currentPath, archived)
                currentPath = archived
                view.loadUrl(ZimText.zimUrl(archived, fragment))
                return true
            }
            showExternalLinkNotice(url)
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            return responseFor(request.url.toString())
        }

        @Deprecated("Kept so older WebView builds stay inside the archive")
        override fun shouldInterceptRequest(view: WebView, url: String): WebResourceResponse {
            return responseFor(url)
        }
    }

    companion object {
        // 1x1 transparent PNG, served for images too large to load whole.
        private val TRANSPARENT_PNG: ByteArray =
            java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8Xw8AAwMCAO+ip1sAAAAASUVORK5CYII=",
            )

        private const val EXTRA_RELATIVE = "extra_relative_path"
        private const val EXTRA_ABSOLUTE = "extra_absolute_path"
        private const val EXTRA_RED_FILTER = "extra_red_filter_active"
        private const val EXTRA_ARTICLE_PATH = "extra_article_path"

        fun createIntent(context: Context, relativePath: String, isRedFilterActive: Boolean): Intent {
            return Intent(context, ZimReaderActivity::class.java)
                .putExtra(EXTRA_RELATIVE, relativePath)
                .putExtra(EXTRA_RED_FILTER, isRedFilterActive)
        }

        /** Opens the archive directly at [articlePath] (citation links). */
        fun createArticleIntent(
            context: Context,
            relativePath: String,
            articlePath: String,
            isRedFilterActive: Boolean,
        ): Intent {
            return createIntent(context, relativePath, isRedFilterActive)
                .putExtra(EXTRA_ARTICLE_PATH, articlePath)
        }

        fun createAbsoluteIntent(context: Context, absolutePath: String, isRedFilterActive: Boolean): Intent {
            return Intent(context, ZimReaderActivity::class.java)
                .putExtra(EXTRA_ABSOLUTE, absolutePath)
                .putExtra(EXTRA_RED_FILTER, isRedFilterActive)
        }
    }
}
