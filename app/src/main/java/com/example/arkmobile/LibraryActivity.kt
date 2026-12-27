package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.importing.ImportActivity
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.DownloadCenterActivity
import com.example.arkmobile.library.LibraryFileGroup
import com.example.arkmobile.library.LibraryFileIndex
import com.example.arkmobile.library.LibraryFileQuery
import com.example.arkmobile.library.LibraryFileVisibility
import com.example.arkmobile.library.LibraryDocumentOpener
import com.example.arkmobile.library.LibraryPaths
import com.google.android.material.button.MaterialButton
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class LibraryActivity : AppCompatActivity() {

    private lateinit var storageManager: LibraryStorageManager
    private var isRedFilterActive = false
    private var fileAdapter: RepositoryAdapter? = null
    private var ready = false
    private var loadGeneration = 0
    private var cachedFiles = emptyList<File>()
    private var submittedQuery = ""
    private var blockCategoryCallback = false

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        startActivity(ImportActivity.createIntent(this, isRedFilterActive, uris = uris))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)

        storageManager = LibraryStorageManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)

        applyThemeColors()

        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        btnBack.setOnClickListener { finish() }

        val btnDownloadCenter = findViewById<MaterialButton>(R.id.btn_open_download_center)
        btnDownloadCenter.setOnClickListener { openDownloadCenter() }

        val btnImportDoc = findViewById<MaterialButton>(R.id.btn_import_document)
        btnImportDoc.setOnClickListener {
            filePicker.launch(arrayOf("*/*"))
        }

        findViewById<EditText>(R.id.et_library_search).setOnEditorActionListener { _, actionId, event ->
            val searchAction = actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                actionId == EditorInfo.IME_ACTION_GO
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (!searchAction && !enter) return@setOnEditorActionListener false
            submitSearch()
            true
        }

        findViewById<MaterialButton>(R.id.btn_delete_files).setOnClickListener {
            val files = fileAdapter?.selectedFiles().orEmpty()
            if (files.isNotEmpty()) confirmDelete(files)
        }

        val choices = LibraryFileQuery.filterChoices().map { id ->
            LibraryCategoryOption(id, filterLabel(id))
        }
        val categories = ArrayAdapter(
            this,
            R.layout.item_category_spinner,
            R.id.tv_category_name,
            choices,
        )
        categories.setDropDownViewResource(R.layout.item_category_dropdown)
        val spinner = findViewById<Spinner>(R.id.spinner_library_category)
        spinner.adapter = categories
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (blockCategoryCallback || !ready) return
                if (submittedQuery.isNotEmpty()) {
                    submittedQuery = ""
                    findViewById<EditText>(R.id.et_library_search).setText("")
                }
                showRepositories()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun submitSearch() {
        val search = findViewById<EditText>(R.id.et_library_search)
        submittedQuery = search.text?.toString()?.trim().orEmpty()
        if (search.text?.toString() != submittedQuery) {
            search.setText(submittedQuery)
            search.setSelection(submittedQuery.length)
        }
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
        val spinner = findViewById<Spinner>(R.id.spinner_library_category)
        if (spinner.selectedItemPosition != 0) {
            blockCategoryCallback = true
            spinner.setSelection(0)
            blockCategoryCallback = false
        }
        if (ready) {
            showRepositories()
            findViewById<RecyclerView>(R.id.rv_repository_list).scrollToPosition(0)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::storageManager.isInitialized) loadRepositories()
    }

    private fun selectedFilter(): LibraryCategoryOption {
        val spinner = findViewById<Spinner>(R.id.spinner_library_category)
        return ((spinner.selectedItem as? LibraryCategoryOption)
            ?: LibraryCategoryOption(LibraryFileQuery.FILTER_ALL, getString(R.string.library_category_all)))
    }

    private fun loadRepositories() {
        val generation = ++loadGeneration
        // Listing walks the filesystem; keep that off the UI thread.
        lifecycleScope.launch {
            val listed = withContext(Dispatchers.IO) {
                LibraryFileQuery.listed(storageManager.getDownloadedFiles())
                    .filter { file ->
                        LibraryFileVisibility.isUserContent(storageManager.libraryDir, file)
                    }
            }
            if (generation != loadGeneration || isFinishing || isDestroyed) return@launch
            cachedFiles = listed
            ready = true
            showRepositories()
        }
    }

    private fun showRepositories() {
        val filter = if (submittedQuery.isEmpty()) {
            selectedFilter()
        } else {
            LibraryCategoryOption(LibraryFileQuery.FILTER_ALL, getString(R.string.library_category_all))
        }
        val query = submittedQuery
        val groups = LibraryFileQuery.applyGroups(
            libraryDir = storageManager.libraryDir,
            files = cachedFiles,
            query = query,
            filterId = filter.id,
            sort = LibraryFileQuery.Sort.NAME_ASC,
        )
        val emptyLayout = findViewById<LinearLayout>(R.id.layout_empty_state)
        val recyclerView = findViewById<RecyclerView>(R.id.rv_repository_list)
        val emptyTitle = findViewById<TextView>(R.id.tv_empty_title)
        val emptySubtitle = findViewById<TextView>(R.id.tv_empty_subtitle)
        val download = findViewById<MaterialButton>(R.id.btn_open_download_center)
        val noMatch = groups.isEmpty() && cachedFiles.isNotEmpty() && query.isNotBlank()
        if (noMatch) {
            emptyTitle.setText(R.string.library_files_no_match)
            emptySubtitle.text = ""
            emptySubtitle.visibility = View.GONE
            download.visibility = View.GONE
        } else if (filter.id.isEmpty()) {
            emptyTitle.setText(R.string.empty_library_title)
            emptySubtitle.setText(R.string.empty_library_subtitle)
            emptySubtitle.visibility = View.VISIBLE
            download.visibility = View.VISIBLE
        } else {
            emptyTitle.text = getString(R.string.library_empty_category, filter.label)
            emptySubtitle.setText(R.string.library_empty_category_subtitle)
            emptySubtitle.visibility = View.VISIBLE
            download.visibility = View.VISIBLE
        }

        if (groups.isEmpty()) {
            emptyLayout.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
            fileAdapter = null
            showSelection(emptyList())
            return
        }

        emptyLayout.visibility = View.GONE
        recyclerView.visibility = View.VISIBLE
        if (recyclerView.layoutManager == null) {
            recyclerView.layoutManager = LinearLayoutManager(this)
        }
        val kept = fileAdapter?.selectedFiles()?.map { it.absolutePath }?.toSet().orEmpty()
        val adapter = RepositoryAdapter(
            groups = groups,
            onOpen = ::openGroup,
            onSelectionChanged = ::showSelection,
            initialSelection = kept,
        )
        fileAdapter = adapter
        recyclerView.adapter = adapter
        showSelection(adapter.selectedFiles())
    }

    private fun showSelection(selected: List<File>) {
        val bar = findViewById<LinearLayout>(R.id.layout_file_actions)
        bar.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.tv_selection_count).text =
            resources.getQuantityString(R.plurals.library_selected_count, selected.size, selected.size)
    }

    private fun confirmDelete(files: List<File>) {
        val message = if (files.size == 1) {
            getString(R.string.library_delete_one, files.first().name)
        } else {
            resources.getQuantityString(R.plurals.library_delete_many, files.size, files.size)
        }
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.library_delete_title)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.library_delete_confirm) { _, _ ->
                deleteFiles(files)
            }
            .create()
        dialog.setOnShowListener { styleDeleteDialog(dialog) }
        dialog.show()
    }

    private fun styleDeleteDialog(dialog: AlertDialog) {
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val ink = ContextCompat.getColor(this, R.color.text_primary)
        dialog.window?.setBackgroundDrawable(bg.toDrawable())
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(ink)
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(
            ContextCompat.getColor(this, R.color.red_accent),
        )
    }

    private fun deleteFiles(files: List<File>) {
        val error = DocumentIndexRepository(this, storageManager.libraryDir).use { index ->
            LibraryFileIndex.delete(storageManager.libraryDir, files, index)
        }
        error?.let { TopToast.makeText(this, it, Toast.LENGTH_LONG).show() }
        loadRepositories()
    }

    private fun openGroup(group: LibraryFileGroup) {
        LibraryDocumentOpener.openGroup(this, storageManager.libraryDir, group, isRedFilterActive)
    }

    private fun openDownloadCenter() {
        startActivity(DownloadCenterActivity.createIntent(this, isRedFilterActive))
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)
        val secondaryColor = ContextCompat.getColor(this, R.color.text_secondary)
        val deleteColor = ContextCompat.getColor(this, R.color.red_accent)

        findViewById<LinearLayout>(R.id.root_library_layout).setBackgroundColor(bgColor)

        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_library_header).setTextColor(accentColor)
        findViewById<TextView>(R.id.tv_library_category_label).setTextColor(secondaryColor)
        findViewById<TextView>(R.id.tv_selection_count).setTextColor(secondaryColor)
        val search = findViewById<EditText>(R.id.et_library_search)
        search.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        search.setHintTextColor(secondaryColor)

        findViewById<ImageView>(R.id.iv_empty_icon).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_empty_title).setTextColor(accentColor)

        val btnDelete = findViewById<MaterialButton>(R.id.btn_delete_files)
        btnDelete.setBackgroundColor(cardBgColor)
        btnDelete.setTextColor(deleteColor)
        btnDelete.strokeColor = ColorStateList.valueOf(deleteColor)

        val btnOpenDl = findViewById<MaterialButton>(R.id.btn_open_download_center)
        btnOpenDl.setBackgroundColor(cardBgColor)
        btnOpenDl.setTextColor(accentColor)
        btnOpenDl.iconTint = ColorStateList.valueOf(accentColor)
        btnOpenDl.strokeColor = ColorStateList.valueOf(accentColor)

        val btnImportDoc = findViewById<MaterialButton>(R.id.btn_import_document)
        btnImportDoc.setBackgroundColor(cardBgColor)
        btnImportDoc.setTextColor(accentColor)
        btnImportDoc.iconTint = ColorStateList.valueOf(accentColor)
        btnImportDoc.strokeColor = ColorStateList.valueOf(accentColor)

        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bgColor)
    }

    private fun filterLabel(id: String): String {
        LibraryPaths.categoryLabels.firstOrNull { it.first == id }?.second?.let { return it }
        return getString(LibraryFileQuery.filterLabelRes(id))
    }

    private data class LibraryCategoryOption(val id: String, val label: String) {
        override fun toString(): String = label
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, LibraryActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }
    }
}
