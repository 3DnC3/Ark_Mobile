package com.example.arkmobile.identify

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import androidx.core.net.toUri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import timber.log.Timber
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Downloads the plant database through a WebView so the host's Cloudflare
 * bot challenge (which rejects plain HTTP clients with 403) can be passed
 * by a real Chromium engine with JavaScript. When the server starts
 * serving the file, the download is handed to Android's DownloadManager
 * (with the challenge-clearance cookies) into the app's external files,
 * and progress is polled until success/failure.
 *
 * Must be called from the main thread (WebView requirement); callers use
 * lifecycleScope (Main) and this suspends on delay() between polls.
 *
 * @return the downloaded file on success, null on any failure (caller
 * falls back to the file picker).
 */
object PlantWebDownloader {

    private const val TAG = "ArkIdentify"
    private const val START_TIMEOUT_MS = 180_000L
    private const val POLL_INTERVAL_MS = 1_000L
    private const val PREFS = "ark_plant_download"
    private const val KEY_ID = "download_id"

    fun downloadedFile(context: Context): File =
        File(context.getExternalFilesDir(null), "plantdb/${PlantDatabase.FILE_NAME}")

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun downloadViaWebView(
        activity: AppCompatActivity,
        host: FrameLayout,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File? {
        // GrapheneOS-class devices may have no WebView provider installed;
        // creation throws MissingWebViewPackageException there. Guard it so
        // the caller falls back cleanly instead of crashing.
        val webView = try {
            WebView(activity)
        } catch (throwable: Throwable) {
            Timber.tag(TAG).w(throwable, "WebView unavailable on this device")
            IdentifyLog.write(activity, "WebView unavailable: ${throwable.javaClass.simpleName}")
            return null
        }
        webView.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            isFocusable = false
            isFocusableInTouchMode = false
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            webViewClient = WebViewClient()
        }
        host.addView(webView)
        var downloadId: Long? = null
        webView.setDownloadListener { url, userAgent, _, mime, _ ->
            if (downloadId == null) {
                downloadId = enqueue(activity, url, userAgent, mime)
                IdentifyLog.write(activity, "web download enqueued id=$downloadId")
            }
        }
        try {
            webView.loadUrl(PlantDatabase.DOWNLOAD_URL)
            val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
            while (downloadId == null && System.currentTimeMillis() < deadline) {
                coroutineContext.ensureActive()
                delay(500)
            }
            val id = downloadId
            if (id == null) {
                Timber.tag(TAG).w("plant web download never started (challenge not passed?)")
                IdentifyLog.write(activity, "web download never started within timeout")
                return null
            }
            var lastPercent = -1
            while (true) {
                coroutineContext.ensureActive()
                val (status, downloaded, total) = query(activity, id)
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        val file = downloadedFile(activity)
                        val ok = file.isFile && file.length() == PlantDatabase.EXPECTED_BYTES
                        IdentifyLog.write(activity, "web download complete ok=$ok size=${file.length()}")
                        if (ok) forget(activity)
                        return if (ok) file else null
                    }
                    DownloadManager.STATUS_FAILED -> {
                        Timber.tag(TAG).w("plant web download failed status=%s", status)
                        IdentifyLog.write(activity, "web download FAILED")
                        forget(activity)
                        return null
                    }
                    else -> {
                        val percent = if (total > 0L) {
                            ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                        } else {
                            -1
                        }
                        if (percent >= 0 && percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent, downloaded, total)
                        }
                        delay(POLL_INTERVAL_MS)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            // The DownloadManager transfer keeps going after this screen closes.
            throw cancelled
        } catch (throwable: Throwable) {
            Timber.tag(TAG).w(throwable, "plant web download failed")
            IdentifyLog.write(activity, "web download error ${throwable.javaClass.simpleName}: ${throwable.message}")
        } finally {
            runCatching {
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        return null
    }

    private fun downloadManager(context: Context): DownloadManager? =
        context.getSystemService(DownloadManager::class.java)

    private fun enqueue(context: Context, url: String, userAgent: String, mime: String?): Long? {
        val dest = downloadedFile(context)
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        val cookies = runCatching { CookieManager.getInstance().getCookie(url) }
            .getOrNull().orEmpty()
        val request = DownloadManager.Request(url.toUri()).apply {
            setTitle(PlantDatabase.FILE_NAME)
            setDescription("Plant Database")
            if (!mime.isNullOrBlank()) setMimeType(mime)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setAllowedOverMetered(true)
            setDestinationInExternalFilesDir(
                context,
                null,
                "plantdb/${PlantDatabase.FILE_NAME}",
            )
            if (userAgent.isNotBlank()) addRequestHeader("User-Agent", userAgent)
            if (cookies.isNotBlank()) addRequestHeader("Cookie", cookies)
        }
        val id = runCatching { downloadManager(context)?.enqueue(request) }.getOrNull()
        if (id != null) remember(context, id)
        return id
    }

    fun rememberedId(context: Context): Long? {
        val id = prefs(context).getLong(KEY_ID, -1L)
        return id.takeIf { it >= 0L }
    }

    /** True while DownloadManager still has this id, including a finished file waiting to be imported. */
    fun isPending(context: Context, id: Long): Boolean {
        val status = query(context, id).first
        return status == DownloadManager.STATUS_PENDING ||
            status == DownloadManager.STATUS_RUNNING ||
            status == DownloadManager.STATUS_PAUSED ||
            status == DownloadManager.STATUS_SUCCESSFUL
    }

    /**
     * Watches a download that was already handed to DownloadManager.
     * Cancelling this coroutine does not remove that download.
     */
    suspend fun await(context: Context, id: Long, onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit): File? {
        var lastPercent = -1
        while (true) {
            coroutineContext.ensureActive()
            val (status, downloaded, total) = query(context, id)
            when (status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    val file = downloadedFile(context)
                    val ok = file.isFile && file.length() == PlantDatabase.EXPECTED_BYTES
                    if (ok) forget(context)
                    return if (ok) file else null
                }
                DownloadManager.STATUS_FAILED, -1 -> {
                    forget(context)
                    return null
                }
                else -> {
                    val percent = if (total > 0L) {
                        ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                    } else {
                        -1
                    }
                    if (percent >= 0 && percent != lastPercent) {
                        lastPercent = percent
                        onProgress(percent, downloaded, total)
                    }
                    delay(POLL_INTERVAL_MS)
                }
            }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)

    private fun remember(context: Context, id: Long) {
        prefs(context).edit().putLong(KEY_ID, id).apply()
    }

    private fun forget(context: Context) {
        prefs(context).edit().remove(KEY_ID).apply()
    }

    private fun query(context: Context, id: Long): Triple<Int, Long, Long> {
        val manager = downloadManager(context) ?: return Triple(-1, 0L, 0L)
        manager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) return Triple(-1, 0L, 0L)
            return Triple(
                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                cursor.getLong(
                    cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                ),
                cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
            )
        }
        return Triple(-1, 0L, 0L)
    }
}
