package com.example.arkmobile.library


import com.example.arkmobile.TopToast
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.AiChatActivity
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.document.extractors.EpubBookParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reader for saved single HTML pages and simple local sites: renders in a
 * WebView with navigation kept inside the page's own folder (sibling
 * assets/pages), external links identified via dialog. "Ask Ark" sends
 * the page's stripped text to the offline AI chat.
 */
class HtmlReaderActivity : AppCompatActivity() {
    private lateinit var sourceFile: File
    private lateinit var webView: WebView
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
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(enabled = true) {
                override fun handleOnBackPressed() = goBack()
            },
        )
        lifecycleScope.launch(Dispatchers.IO) {
            DocumentIndexer.ensureIndexed(applicationContext, libraryDir, sourceFile, deferrable = false)
        }
        webView.loadUrl("file://" + sourceFile.canonicalPath)
    }

    @Suppress("DEPRECATION") // statusBarColor/navigationBarColor setters still apply pre-API 35
    // JavaScript is required by many saved web pages; navigation is still
    // restricted to the page's own folder by ReaderClient.
    @SuppressLint("SetJavaScriptEnabled")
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
        toolbar.addView(TextView(this).apply {
            text = sourceFile.name
            textSize = 18f
            setTextColor(Color.WHITE)
            maxLines = 2
            setPadding(dp(10), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(toolbar)

        webView = WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            settings.domStorageEnabled = true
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
            setOnClickListener { askAboutPage() }
        }
        root.addView(askButton)
        setContentView(root)
        window.statusBarColor = Color.rgb(18, 23, 21)
        window.navigationBarColor = Color.rgb(18, 23, 21)
        ScreenDisplay.apply(window, SettingsManager(this), redFilter, Color.rgb(18, 23, 21))
    }

    private fun goBack() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            finish()
        }
    }

    private fun askAboutPage() {
        askButton.isEnabled = false
        lifecycleScope.launch {
            val text = try {
                withContext(Dispatchers.IO) {
                    if (!sourceFile.isFile) {
                        null
                    } else {
                        EpubBookParser.stripHtml(sourceFile.readText(Charsets.UTF_8)).take(4000)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (isDestroyed) return@launch
            askButton.isEnabled = true
            if (text.isNullOrBlank()) {
                toast(getString(R.string.library_zim_empty_article))
                return@launch
            }
            startActivity(
                AiChatActivity.createIntent(
                    this@HtmlReaderActivity,
                    redFilter,
                    zimExcerpt = text,
                    zimSource = sourceFile.name,
                ),
            )
        }
    }

    private fun showExternalLinkNotice(url: String) {
        if (isDestroyed || isFinishing) return
        AlertDialog.Builder(this)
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
            return openInside(request.url.toString())
        }

        @Deprecated("Kept so older WebView builds stay inside the page folder")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
            return openInside(url)
        }

        private fun openInside(url: String): Boolean {
            if (url.startsWith("file://", ignoreCase = true)) {
                val path = runCatching {
                    java.net.URLDecoder.decode(url.toUri().path.orEmpty(), "UTF-8")
                }.getOrDefault("")
                val allowedRoot = sourceFile.canonicalFile.parentFile?.canonicalFile
                val target = File(path).canonicalFile
                return !(allowedRoot != null &&
                    (target.path == allowedRoot.path || target.path.startsWith(allowedRoot.path + File.separator)))
            }
            if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
                showExternalLinkNotice(url)
            } else if (!url.startsWith("#") && !url.startsWith("javascript:", ignoreCase = true)) {
                toast(getString(R.string.epub_external_link))
            }
            return true
        }
    }

    companion object {
        private const val EXTRA_RELATIVE = "extra_relative_path"
        private const val EXTRA_ABSOLUTE = "extra_absolute_path"
        private const val EXTRA_RED_FILTER = "extra_red_filter"

        fun createIntent(context: Context, relativePath: String, isRedFilterActive: Boolean): Intent {
            return Intent(context, HtmlReaderActivity::class.java)
                .putExtra(EXTRA_RELATIVE, relativePath)
                .putExtra(EXTRA_RED_FILTER, isRedFilterActive)
        }

        fun createAbsoluteIntent(context: Context, absolutePath: String, isRedFilterActive: Boolean): Intent {
            return Intent(context, HtmlReaderActivity::class.java)
                .putExtra(EXTRA_ABSOLUTE, absolutePath)
                .putExtra(EXTRA_RED_FILTER, isRedFilterActive)
        }
    }
}
