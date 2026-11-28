package com.example.arkmobile.library

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadCenterActivity : AppCompatActivity() {

    private var redFilterActive = false
    private var archiveItem: ArchiveItem? = null
    private var selectedFile: ArchiveFile? = null
    private var fileRows: List<Pair<ArchiveFile, View>> = emptyList()
    private var lookupJob: Job? = null
    private var searchQuery = ""
    private var searchPage = 1
    private var searchTotal = 0
    private val shownHitIds = linkedSetOf<String>()
    private lateinit var storage: LibraryStorageManager

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { startSelectedDownload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_download_center)
        storage = LibraryStorageManager(this)
        redFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_lookup).setOnClickListener { lookup() }
        findViewById<View>(R.id.btn_load_more).setOnClickListener { loadMore() }
        findViewById<View>(R.id.btn_download).setOnClickListener { beginDownload() }
        findViewById<View>(R.id.btn_cancel_download).setOnClickListener {
            LibraryDownloadService.cancel(this)
        }
        findViewById<EditText>(R.id.et_archive_query).setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                lookup()
                true
            } else {
                false
            }
        }
        val choices = LibraryPaths.categoryLabels.map { (id, label) -> CategoryChoice(id, label) }
        val categories = ArrayAdapter(
            this,
            R.layout.item_category_spinner,
            R.id.tv_category_name,
            choices,
        )
        categories.setDropDownViewResource(R.layout.item_category_dropdown)
        val categorySpinner = findViewById<Spinner>(R.id.spinner_category)
        categorySpinner.adapter = categories
        categorySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                showCategoryFiles()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        updateDownloadButton(running = false)
        val root = findViewById<View>(R.id.root_download)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        applyWindow()
        lifecycleScope.launch {
            LibraryDownloads.ui.collect { renderProgress(it) }
        }
    }

    override fun onResume() {
        super.onResume()
        applyWindow()
        showCategoryFiles()
    }

    private fun lookup() {
        if (lookupJob?.isActive == true) return
        val queryField = findViewById<EditText>(R.id.et_archive_query)
        val query = queryField.text.toString()
        val lookupButton = findViewById<MaterialButton>(R.id.btn_lookup)
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(queryField.windowToken, 0)
        searchQuery = query.trim()
        setStatus(getString(R.string.download_lookup_busy), failed = false, succeeded = false)
        lookupButton.isEnabled = false
        lookupButton.text = getString(R.string.download_lookup_busy)
        findViewById<View>(R.id.btn_load_more).visibility = View.GONE
        lookupJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { InternetArchive.lookup(searchQuery) }
                if (isDestroyed) return@launch
                when (result) {
                    is LookupResult.Failed -> showLookupFailure(result.message)
                    is LookupResult.Hits -> showHits(result, append = false)
                    is LookupResult.Item -> showItem(result.item)
                }
            } finally {
                if (!isDestroyed) {
                    lookupButton.isEnabled = true
                    lookupButton.text = getString(R.string.download_lookup)
                }
            }
        }
    }

    private fun loadMore() {
        if (lookupJob?.isActive == true || searchQuery.isBlank()) return
        val nextPage = searchPage + 1
        val moreButton = findViewById<MaterialButton>(R.id.btn_load_more)
        moreButton.isEnabled = false
        moreButton.text = getString(R.string.download_load_more_busy)
        lookupJob = lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { InternetArchive.searchPage(searchQuery, nextPage) }
                if (isDestroyed) return@launch
                when (result) {
                    is LookupResult.Failed -> setStatus(result.message, failed = true, succeeded = false)
                    is LookupResult.Hits -> showHits(result, append = true)
                    is LookupResult.Item -> showItem(result.item)
                }
            } finally {
                if (!isDestroyed) {
                    moreButton.isEnabled = true
                    moreButton.text = getString(R.string.download_load_more)
                }
            }
        }
    }

    private fun showLookupFailure(message: String) {
        archiveItem = null
        selectedFile = null
        fileRows = emptyList()
        findViewById<LinearLayout>(R.id.download_rows).removeAllViews()
        findViewById<TextView>(R.id.tv_results_label).text = ""
        findViewById<View>(R.id.btn_load_more).visibility = View.GONE
        shownHitIds.clear()
        setStatus(message, failed = true, succeeded = false)
        renderSelection()
    }

    private fun showHits(result: LookupResult.Hits, append: Boolean) {
        archiveItem = null
        selectedFile = null
        fileRows = emptyList()
        searchPage = result.page
        searchTotal = result.numFound
        if (!append) shownHitIds.clear()
        setStatus("Choose an item.", failed = false, succeeded = false)
        val rows = findViewById<LinearLayout>(R.id.download_rows)
        if (!append) rows.removeAllViews()
        var added = 0
        result.hits.forEach { hit ->
            if (!shownHitIds.add(hit.identifier)) return@forEach
            added += 1
            val row = inflateRow(hit.title, hit.identifier)
            row.tag = hit.identifier
            row.setOnClickListener {
                val identifier = it.tag as? String ?: return@setOnClickListener
                loadItem(identifier)
            }
            rows.addView(row)
        }
        findViewById<TextView>(R.id.tv_results_label).text = getString(
            R.string.download_results_count,
            shownHitIds.size,
            result.numFound.coerceAtLeast(shownHitIds.size),
        )
        val more = findViewById<View>(R.id.btn_load_more)
        more.visibility = if (added > 0 && shownHitIds.size < result.numFound) View.VISIBLE else View.GONE
        renderSelection()
    }

    private fun loadItem(identifier: String) {
        setStatus("Reading files for $identifier…", failed = false, succeeded = false)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    LookupResult.Item(InternetArchive.fetchItem(identifier))
                } catch (e: Exception) {
                    LookupResult.Failed(e.message ?: "The item could not be read.")
                }
            }
            when (result) {
                is LookupResult.Item -> showItem(result.item)
                is LookupResult.Failed -> setStatus(result.message, failed = true, succeeded = false)
                is LookupResult.Hits -> Unit
            }
        }
    }

    private fun showItem(item: ArchiveItem) {
        archiveItem = item
        selectedFile = null
        findViewById<View>(R.id.btn_load_more).visibility = View.GONE
        setStatus(item.title, failed = false, succeeded = false)
        findViewById<TextView>(R.id.tv_results_label).text = getString(R.string.download_files)
        val rows = findViewById<LinearLayout>(R.id.download_rows)
        rows.removeAllViews()
        val storable = InternetArchive.downloadableFiles(item.files)
        if (storable.isEmpty()) {
            fileRows = emptyList()
            setStatus(
                "${item.title}\n${getString(R.string.download_no_storable_files)} ${LibraryPaths.SUPPORTED_SUMMARY}",
                failed = true,
                succeeded = false,
            )
            renderSelection()
            return
        }
        fileRows = storable.map { file ->
            val size = if (file.sizeBytes >= 0) {
                LibraryDownloadService.formatBytes(file.sizeBytes)
            } else {
                getString(R.string.download_size_unknown)
            }
            val extension = LibraryPaths.normalizeExtension(file.name.substringAfterLast('.', ""))
                .trimStart('.')
                .uppercase()
            val detail = listOf(extension, size).filter { it.isNotBlank() }.joinToString(" · ")
            val row = inflateRow(file.name, detail)
            row.setOnClickListener { selectFile(file) }
            rows.addView(row)
            file to row
        }
        renderSelection()
    }

    private fun selectFile(file: ArchiveFile) {
        val extension = file.name.substringAfterLast('.', "")
        if (!LibraryPaths.canStore(extension)) {
            selectedFile = null
            setStatus(LibraryPaths.SUPPORTED_SUMMARY, failed = true, succeeded = false)
            renderSelection()
            return
        }
        selectedFile = file
        renderSelection()
    }

    private fun renderSelection() {
        val file = selectedFile
        val item = archiveItem
        val label = findViewById<TextView>(R.id.tv_selected_file)
        if (file == null || item == null) {
            label.text = if (item != null) item.identifier else getString(R.string.download_choose_file)
            paintFileRows()
            updateDownloadButton(LibraryDownloads.ui.value.running)
            return
        }
        val extension = file.name.substringAfterLast('.', "")
        val size = if (file.sizeBytes >= 0) {
            LibraryDownloadService.formatBytes(file.sizeBytes)
        } else {
            getString(R.string.download_size_unknown)
        }
        val placed = LibraryPaths.place(storage.libraryDir, selectedCategory(), file.name, extension)
        val extra = when {
            !LibraryPaths.canStore(extension) -> LibraryPaths.SUPPORTED_SUMMARY
            extension.equals("zim", true) -> getString(R.string.download_zim_note)
            extension.equals("doc", true) -> getString(R.string.download_doc_note)
            placed?.destination?.exists() == true -> getString(R.string.download_already_saved)
            placed?.partial?.exists() == true -> getString(R.string.download_resume_note)
            else -> ""
        }
        val extensionLabel = LibraryPaths.normalizeExtension(extension).trimStart('.').uppercase()
        label.text = listOf("$extensionLabel · ${file.name} ($size)", extra).filter { it.isNotBlank() }.joinToString("\n")
        paintFileRows()
        updateDownloadButton(LibraryDownloads.ui.value.running)
    }

    private fun paintFileRows() {
        val selected = selectedFile
        val normal = ContextCompat.getColor(this, R.color.card_bg)
        val chosen = ContextCompat.getColor(this, R.color.card_stroke)
        fileRows.forEach { (file, row) ->
            row.setBackgroundColor(if (file == selected) chosen else normal)
        }
    }

    private fun updateDownloadButton(running: Boolean) {
        val file = selectedFile
        val extension = file?.name?.substringAfterLast('.', "").orEmpty()
        val ready = archiveItem != null && file != null && LibraryPaths.canStore(extension) && !running
        findViewById<View>(R.id.btn_download).isEnabled = ready
    }

    private fun beginDownload() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startSelectedDownload()
        }
    }

    private fun startSelectedDownload() {
        val item = archiveItem
        val file = selectedFile
        if (item == null || file == null) {
            setStatus(getString(R.string.download_choose_file), failed = true, succeeded = false)
            return
        }
        if (LibraryDownloads.ui.value.running) {
            setStatus("A download is already running.", failed = true, succeeded = false)
            return
        }
        val extension = file.name.substringAfterLast('.', "")
        if (!LibraryPaths.canStore(extension)) {
            setStatus(LibraryPaths.SUPPORTED_SUMMARY, failed = true, succeeded = false)
            return
        }
        val url = InternetArchive.directFileUrl(item.server, item.dir, file.name)
        if (url == null) {
            setStatus(getString(R.string.download_no_direct_url), failed = true, succeeded = false)
            return
        }
        val category = selectedCategory()
        if (LibraryPaths.place(storage.libraryDir, category, file.name, extension) == null) {
            setStatus("That file name cannot be saved.", failed = true, succeeded = false)
            return
        }
        LibraryDownloadService.start(
            context = this,
            identifier = item.identifier,
            fileName = file.name,
            extension = extension,
            category = category,
            url = url,
            expectedBytes = file.sizeBytes,
        )
    }

    private fun renderProgress(state: DownloadUi) {
        findViewById<TextView>(R.id.tv_download_status).text = state.message
        val color = when {
            state.succeeded -> R.color.field_green
            state.failed -> R.color.red_accent
            else -> R.color.amber_accent
        }
        findViewById<TextView>(R.id.tv_download_status).setTextColor(ContextCompat.getColor(this, color))
        val bar = findViewById<ProgressBar>(R.id.progress_download)
        bar.isIndeterminate = state.running && state.total <= 0L
        if (state.total > 0L) {
            bar.max = 1000
            bar.progress = ((state.written.coerceAtLeast(0L) * 1000L) / state.total).toInt().coerceIn(0, 1000)
        } else if (!state.running) {
            bar.progress = if (state.succeeded) 1000 else 0
        }
        findViewById<View>(R.id.btn_cancel_download).visibility = if (state.running) View.VISIBLE else View.GONE
        updateDownloadButton(state.running)
        if (state.succeeded) showCategoryFiles()
    }

    private fun showCategoryFiles() {
        val category = selectedCategory()
        val label = LibraryPaths.categoryLabels.firstOrNull { it.first == category }?.second ?: category
        findViewById<TextView>(R.id.tv_category_files_label).text =
            getString(R.string.download_category_files, label)
        val rows = findViewById<LinearLayout>(R.id.category_file_rows)
        rows.removeAllViews()
        val files = LibraryPaths.filesInCategory(storage.libraryDir, category)
        val pad = (16 * resources.displayMetrics.density).toInt()
        if (files.isEmpty()) {
            val empty = TextView(this)
            empty.text = getString(R.string.download_category_empty)
            empty.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            empty.textSize = 15f
            empty.setPadding(0, pad, 0, 0)
            rows.addView(empty)
            return
        }
        val grouped = files.groupBy { LibraryPaths.storageBranch(it) }
        LibraryPaths.storageBranches.forEach { branch ->
            val inBranch = grouped[branch].orEmpty()
            if (inBranch.isEmpty()) return@forEach
            val header = TextView(this)
            header.text = getString(LibraryPaths.branchTitleRes(branch))
            header.setTextColor(ContextCompat.getColor(this, R.color.amber_accent))
            header.textSize = 13f
            header.setPadding(0, pad, 0, 0)
            rows.addView(header)
            inBranch.forEach { file ->
                val extension = file.extension.uppercase().ifBlank { "FILE" }
                val detail = getString(
                    R.string.library_file_location,
                    extension,
                    LibraryDownloadService.formatBytes(file.length()),
                )
                val row = LayoutInflater.from(this).inflate(R.layout.item_download_row, rows, false)
                row.findViewById<TextView>(R.id.tv_row_title).text = file.name
                row.findViewById<TextView>(R.id.tv_row_detail).text = detail
                row.isClickable = false
                row.isFocusable = false
                rows.addView(row)
            }
        }
    }

    private fun setStatus(message: String, failed: Boolean, succeeded: Boolean) {
        LibraryDownloads.publish(
            LibraryDownloads.ui.value.copy(
                message = message,
                failed = failed,
                succeeded = succeeded,
                running = LibraryDownloads.ui.value.running,
            ),
        )
    }

    private fun inflateRow(title: String, detail: String): View {
        val row = LayoutInflater.from(this).inflate(R.layout.item_download_row, findViewById(R.id.download_rows), false)
        row.findViewById<TextView>(R.id.tv_row_title).text = title
        row.findViewById<TextView>(R.id.tv_row_detail).text = detail
        return row
    }

    private fun selectedCategory(): String {
        val spinner = findViewById<Spinner>(R.id.spinner_category)
        return (spinner.selectedItem as? CategoryChoice)?.id ?: LibraryPaths.categoryLabels.first().first
    }

    private fun applyWindow() {
        ScreenDisplay.apply(
            window,
            SettingsManager(this),
            redFilterActive,
            ContextCompat.getColor(this, R.color.bg_dark),
        )
    }

    private data class CategoryChoice(val id: String, val label: String) {
        override fun toString(): String = label
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, redFilterActive: Boolean): Intent {
            return Intent(context, DownloadCenterActivity::class.java)
                .putExtra(EXTRA_RED_FILTER_ACTIVE, redFilterActive)
        }
    }
}
