package com.example.arkmobile.library


import com.example.arkmobile.TopToast
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.util.LruCache
import android.util.TypedValue
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.ScaleGestureDetector
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.arkmobile.AiChatActivity
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.R
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.ScreenDisplay
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.max
import kotlin.math.sqrt

/**
 * On-demand PDF page renderer. The single worker serializes PdfRenderer access, and only
 * RecyclerView's nearby pages hold bitmaps at once.
 */
class PdfReaderActivity : AppCompatActivity() {
    private val rendererWorker: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var libraryDir: File
    private lateinit var relativePath: String
    private lateinit var sourceFile: File
    private lateinit var pages: RecyclerView
    private lateinit var pageLabel: TextView
    private lateinit var zoomLabel: TextView
    private var pageAdapter: PdfPageAdapter? = null
    private var renderer: PdfRenderer? = null // accessed only by rendererWorker
    private var zoom = 1.0f
    private var pageCount = 0
    private var openPage = 0
    @Volatile private var closing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        libraryDir = LibraryStorageManager(this).libraryDir
        relativePath = intent.getStringExtra(EXTRA_RELATIVE_PATH).orEmpty()
        openPage = intent.getIntExtra(EXTRA_PAGE, 0)
        val file = runCatching { LibraryFileAccess.resolve(libraryDir, relativePath) }
            .getOrElse {
                TopToast.makeText(this, it.message ?: getString(R.string.library_file_unavailable), Toast.LENGTH_LONG).show()
                finish()
                return
            }
        if (file.length() <= 0L) {
            TopToast.makeText(this, R.string.library_pdf_empty, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        sourceFile = file
        buildScreen(file.name)
        openRenderer(file)
        lifecycleScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                DocumentIndexer.ensureIndexed(applicationContext, libraryDir, file, deferrable = false)
            }
        }
    }

    private fun buildScreen(fileName: String) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(32, 35, 34))
        }
        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        toolbar.addView(
            Button(this).apply {
                text = getString(R.string.btn_back_description)
                setOnClickListener { finish() }
            },
        )
        toolbar.addView(TextView(this).apply {
            text = fileName
            textSize = 16f
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6), 0, dp(6), 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val typedValue = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, typedValue, true)
        pageLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            setBackgroundResource(typedValue.resourceId)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setOnClickListener { showPageJump() }
        }
        toolbar.addView(pageLabel)
        toolbar.addView(Button(this).apply {
            text = "−"
            contentDescription = getString(R.string.library_zoom_out)
            setOnClickListener { changeZoom(-ZOOM_STEP) }
        })
        zoomLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            text = getString(R.string.pdf_zoom_percent, 100)
            textSize = 12f
            setPadding(dp(3), 0, dp(3), 0)
        }
        toolbar.addView(zoomLabel)
        toolbar.addView(Button(this).apply {
            text = "+"
            contentDescription = getString(R.string.library_zoom_in)
            setOnClickListener { changeZoom(ZOOM_STEP) }
        })
        root.addView(toolbar)
        // Full-width row below the toolbar (the toolbar itself is packed:
        // Back, title, page picker, zoom out/in) so Ask is never clipped.
        root.addView(Button(this).apply {
            text = getString(R.string.library_zim_ask)
            setOnClickListener { askAboutPage() }
        })

        pages = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@PdfReaderActivity)
            itemAnimator = null
            setBackgroundColor(Color.rgb(70, 73, 72))
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    updatePageLabel()
                }
            })
        }
        root.addView(pages, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f,
        ))
        val pinch = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    zoom = (zoom * detector.scaleFactor).coerceIn(MIN_ZOOM, MAX_ZOOM)
                    zoomLabel.text = getString(R.string.pdf_zoom_percent, (zoom * 100).toInt())
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    pageAdapter?.zoomChanged()
                }
            },
        )
        pages.setOnTouchListener { _, event ->
            pinch.onTouchEvent(event)
            false
        }
        setContentView(root)
        val settings = SettingsManager(this)
        ScreenDisplay.apply(window, settings, settings.isRedFilterActive, Color.rgb(32, 35, 34))
    }

    private fun openRenderer(file: File) {
        rendererWorker.execute {
            try {
                val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val opened = try {
                    PdfRenderer(descriptor)
                } catch (error: Throwable) {
                    runCatching { descriptor.close() }
                    throw error
                }
                renderer = opened
                val count = opened.pageCount
                if (count <= 0) {
                    opened.close()
                    renderer = null
                    error(getString(R.string.library_pdf_empty))
                }
                mainHandler.post {
                    if (closing || isFinishing || isDestroyed) return@post
                    pageCount = count
                    pageAdapter = PdfPageAdapter(
                        pageCount = count,
                        worker = rendererWorker,
                        renderer = { renderer },
                        widthPx = { max(dp(240), pages.width - dp(20)) },
                        zoom = { zoom },
                    ) { message ->
                        if (!closing) TopToast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                    pages.adapter = pageAdapter
                    val requested = openPage
                    if (requested in 1..count) {
                        pages.scrollToPosition(requested - 1)
                        pageLabel.text = getString(R.string.library_page_of, requested, count)
                    } else {
                        updatePageLabel()
                    }
                }
            } catch (error: Throwable) {
                mainHandler.post {
                    if (!closing && !isFinishing && !isDestroyed) {
                        TopToast.makeText(
                            this,
                            getString(R.string.library_pdf_open_failed, error.message ?: error.javaClass.simpleName),
                            Toast.LENGTH_LONG,
                        ).show()
                        finish()
                    }
                }
            }
        }
    }

    /** Ask Ark about the currently visible page, using its extracted text. */
    private fun askAboutPage() {
        val firstVisible = (pages.layoutManager as? LinearLayoutManager)
            ?.findFirstVisibleItemPosition()
            ?.takeIf { it != RecyclerView.NO_POSITION } ?: 0
        val pageNumber = firstVisible + 1
        lifecycleScope.launch {
            val excerpt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    DocumentIndexer.ensureIndexed(applicationContext, libraryDir, sourceFile, deferrable = false)
                    val indexed = DocumentIndexRepository(applicationContext, libraryDir).use { index ->
                        index.findByPath(relativePath)
                    } ?: return@runCatching null
                    if (indexed.extractionStatus != DocumentExtractionStatus.READY) return@runCatching null
                    val sidecar = LibraryFileAccess.resolve(
                        libraryDir,
                        "documents/extracted/by-id/${indexed.sidecarName}",
                    )
                    if (!sidecar.isFile) return@runCatching null
                    val full = sidecar.readText(Charsets.UTF_8)
                    val marker = "[Page $pageNumber - Page $pageNumber]"
                    val start = full.indexOf(marker)
                    if (start >= 0) {
                        full.substring(start).split("\n\n[", limit = 2)[0].take(4000)
                    } else {
                        full.take(4000)
                    }
                }.getOrNull()
            }
            if (isFinishing || isDestroyed || closing) return@launch
            if (excerpt.isNullOrBlank()) {
                TopToast.makeText(this@PdfReaderActivity, getString(R.string.library_zim_empty_article), Toast.LENGTH_LONG).show()
                return@launch
            }
            startActivity(
                AiChatActivity.createIntent(
                    this@PdfReaderActivity,
                    SettingsManager(this@PdfReaderActivity).isRedFilterActive,
                    zimExcerpt = excerpt,
                    zimSource = "${sourceFile.name} · Page $pageNumber",
                ),
            )
        }
    }

    private fun changeZoom(delta: Float) {
        zoom = (zoom + delta).coerceIn(MIN_ZOOM, MAX_ZOOM)
        zoomLabel.text = getString(R.string.pdf_zoom_percent, (zoom * 100).toInt())
        pageAdapter?.zoomChanged()
    }

    private fun showPageJump() {
        if (pageCount <= 0) return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.library_page_number_hint)
            setTextColor(ContextCompat.getColor(this@PdfReaderActivity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(this@PdfReaderActivity, R.color.text_secondary))
        }
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(getString(R.string.library_page_jump_title, pageCount))
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val requested = input.text.toString().toIntOrNull()
                if ((requested == null) || (requested !in (1..pageCount))) {
                    TopToast.makeText(this, R.string.library_page_number_invalid, Toast.LENGTH_SHORT).show()
                } else {
                    pages.scrollToPosition(requested - 1)
                    pageLabel.text = getString(R.string.library_page_of, requested, pageCount)
                }
            }
            .create()

        dialog.setOnShowListener {
            val ink = ContextCompat.getColor(this, R.color.text_primary)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(ink)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(ink)
        }
        dialog.show()
    }

    private fun updatePageLabel() {
        val first = (pages.layoutManager as? LinearLayoutManager)
            ?.findFirstVisibleItemPosition()
            ?.takeIf { it != RecyclerView.NO_POSITION }
            ?: 0
        if (pageCount > 0) {
            pageLabel.text = getString(R.string.library_page_of, first + 1, pageCount)
            pageLabel.contentDescription = getString(R.string.library_page_jump_title, pageCount)
        } else {
            pageLabel.text = ""
            pageLabel.contentDescription = null
        }
    }

    override fun onDestroy() {
        closing = true
        pageAdapter?.close()
        pages.adapter = null
        rendererWorker.execute {
            runCatching { renderer?.close() }
            renderer = null
        }
        rendererWorker.shutdown()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val EXTRA_RELATIVE_PATH = "library_relative_path"
        private const val EXTRA_PAGE = "library_pdf_page"
        private const val MIN_ZOOM = 0.75f
        private const val MAX_ZOOM = 2.5f
        private const val ZOOM_STEP = 0.25f
        private const val MAX_RENDER_PIXELS = 4_000_000L
        private const val MAX_CACHE_BYTES = 16 * 1024 * 1024

        fun createIntent(context: Context, relativePath: String, page: Int? = null): Intent =
            Intent(context, PdfReaderActivity::class.java).apply {
                putExtra(EXTRA_RELATIVE_PATH, relativePath)
                if (page != null && page > 0) putExtra(EXTRA_PAGE, page)
            }
    }

    private class PdfPageAdapter(
        private val pageCount: Int,
        private val worker: ExecutorService,
        private val renderer: () -> PdfRenderer?,
        private val widthPx: () -> Int,
        private val zoom: () -> Float,
        private val onRenderError: (String) -> Unit,
    ) : RecyclerView.Adapter<PdfPageAdapter.PageHolder>() {
        private val mainHandler = Handler(Looper.getMainLooper())
        private var closed = false
        private val bitmapCache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
        }

        init {
            setHasStableIds(true)
        }

        override fun getItemId(position: Int): Long = position.toLong()
        override fun getItemCount(): Int = pageCount

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val image = ImageView(parent.context).apply {
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.WHITE)
                contentDescription = parent.context.getString(R.string.library_pdf_page_content_description)
            }
            val scroll = HorizontalScrollView(parent.context).apply {
                isFillViewport = true
                setBackgroundColor(Color.rgb(70, 73, 72))
                addView(image, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
            return PageHolder(scroll, image)
        }

        override fun onBindViewHolder(holder: PageHolder, position: Int) {
            holder.future?.cancel(true)
            holder.requestToken += 1
            val token = holder.requestToken
            holder.pageIndex = position
            holder.image.setImageDrawable(null)
            val targetWidth = (widthPx() * zoom()).toInt().coerceAtLeast(1)
            val cacheKey = "$position:$targetWidth"
            val cached = bitmapCache[cacheKey]
            if (cached != null) {
                showBitmap(holder, cached)
                holder.future = null
                return
            }
            holder.scroll.contentDescription =
                holder.scroll.context.getString(R.string.library_pdf_page_content_description) + " ${position + 1}"
            holder.future = worker.submit {
                val bitmap = try {
                    renderPage(position, targetWidth).also { bitmapCache.put(cacheKey, it) }
                } catch (error: Throwable) {
                    mainHandler.post {
                        if (!closed && holder.requestToken == token) {
                            onRenderError(error.message ?: holder.scroll.context.getString(R.string.library_pdf_render_failed))
                        }
                    }
                    null
                }
                if (bitmap != null) {
                    mainHandler.post {
                        if (!closed && holder.requestToken == token && holder.pageIndex == position) {
                            showBitmap(holder, bitmap)
                        }
                    }
                }
            }
        }

        private fun renderPage(index: Int, targetWidth: Int): Bitmap {
            check(!closed) { "The PDF reader is closing." }
            val document = renderer() ?: error("The PDF is not ready.")
            val page = document.openPage(index)
            return page.use {
                val fitScale = targetWidth.toFloat() / page.width.toFloat()
                var width = max(1, (page.width * fitScale).toInt())
                var height = max(1, (page.height * fitScale).toInt())
                val pixels = width.toLong() * height.toLong()
                if (pixels > MAX_RENDER_PIXELS) {
                    val reduction = sqrt(MAX_RENDER_PIXELS.toDouble() / pixels).toFloat()
                    width = max(1, (width * reduction).toInt())
                    height = max(1, (height * reduction).toInt())
                }
                val bitmap = createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                } catch (error: Throwable) {
                    bitmap.recycle()
                    throw error
                }
            }
        }

        private fun showBitmap(holder: PageHolder, bitmap: Bitmap) {
            holder.image.setImageBitmap(bitmap)
            holder.image.layoutParams = FrameLayout.LayoutParams(bitmap.width, bitmap.height)
        }

        override fun onViewRecycled(holder: PageHolder) {
            holder.requestToken += 1
            holder.future?.cancel(true)
            holder.future = null
            holder.image.setImageDrawable(null)
            super.onViewRecycled(holder)
        }

        fun zoomChanged() {
            bitmapCache.evictAll()
            notifyItemRangeChanged(0, itemCount)
        }

        fun close() {
            closed = true
            // RecyclerView recycles visible holders after adapter replacement/activity teardown.
        }

        class PageHolder(
            val scroll: HorizontalScrollView,
            val image: ImageView,
        ) : RecyclerView.ViewHolder(scroll) {
            var requestToken: Int = 0
            var pageIndex: Int = RecyclerView.NO_POSITION
            var future: Future<*>? = null
        }
    }
}
