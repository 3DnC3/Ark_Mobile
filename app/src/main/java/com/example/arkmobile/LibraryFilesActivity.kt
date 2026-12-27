package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.LibraryDownloadService
import com.example.arkmobile.library.LibraryFileGroup
import com.example.arkmobile.library.LibraryFileIndex
import com.example.arkmobile.library.LibraryFileVisibility
import com.example.arkmobile.library.LibraryDocumentOpener
import com.example.arkmobile.library.LibraryFileQuery
import com.example.arkmobile.library.LibraryPaths
import com.google.android.material.button.MaterialButton
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Settings library list. Search, filter, and sort run on the files already loaded.
 * Delete goes through [LibraryFileIndex.delete].
 */
class LibraryFilesActivity : AppCompatActivity() {

    private lateinit var storage: LibraryStorageManager
    private lateinit var settings: SettingsManager
    private var isRedFilterActive = false
    private var ready = false
    private var cached = emptyList<File>()
    private var fileAdapter: RepositoryAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library_files)
        storage = LibraryStorageManager(this)
        settings = SettingsManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, settings.isRedFilterActive)

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btn_select_all).setOnClickListener { toggleSelectAll() }
        findViewById<MaterialButton>(R.id.btn_delete_files).setOnClickListener {
            val files = fileAdapter?.selectedFiles().orEmpty()
            if (files.isNotEmpty()) confirmDelete(files)
        }
        findViewById<EditText>(R.id.et_library_search).doAfterTextChanged {
            if (ready) render()
        }

        bindSpinner(
            spinner = findViewById(R.id.spinner_library_filter),
            options = filterOptions(),
            selectedId = settings.libraryListFilter,
        ) { option ->
            settings.libraryListFilter = option.id
        }
        bindSpinner(
            spinner = findViewById(R.id.spinner_library_sort),
            options = sortOptions(),
            selectedId = settings.libraryListSort.name,
        ) { option ->
            settings.libraryListSort = runCatching { LibraryFileQuery.Sort.valueOf(option.id) }
                .getOrDefault(LibraryFileQuery.Sort.NAME_ASC)
        }

        val recycler = findViewById<RecyclerView>(R.id.rv_library_files)
        recycler.layoutManager = LinearLayoutManager(this)
        applyThemeColors()
        ready = true
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (ready) reload()
    }

    private fun reload() {
        // Listing walks the filesystem; keep it off the UI thread.
        lifecycleScope.launch {
            val listed = withContext(Dispatchers.IO) {
                LibraryFileQuery.listed(storage.getDownloadedFiles())
                    .filter { LibraryFileVisibility.isUserContent(storage.libraryDir, it) }
            }
            if (isFinishing || isDestroyed) return@launch
            cached = listed
            render()
        }
    }

    private fun render() {
        val query = findViewById<EditText>(R.id.et_library_search).text?.toString().orEmpty()
        val filterId = (findViewById<Spinner>(R.id.spinner_library_filter).selectedItem as? ListOption)?.id
            ?: settings.libraryListFilter
        val sort = (findViewById<Spinner>(R.id.spinner_library_sort).selectedItem as? ListOption)
            ?.let { runCatching { LibraryFileQuery.Sort.valueOf(it.id) }.getOrNull() }
            ?: settings.libraryListSort
        val visibleGroups = LibraryFileQuery.applyGroups(
            libraryDir = storage.libraryDir,
            files = cached,
            query = query,
            filterId = filterId,
            sort = sort,
        )
        val visible = visibleGroups.flatMap { it.files }

        val shownLabel = resources.getQuantityString(R.plurals.library_file_count, visible.size, visible.size)
        val totalLabel = resources.getQuantityString(R.plurals.library_file_count, cached.size, cached.size)
        val summary = findViewById<TextView>(R.id.tv_library_summary)
        summary.text = if (visible.size == cached.size) {
            getString(
                R.string.library_summary,
                totalLabel,
                LibraryDownloadService.formatBytes(cached.sumOf { it.length() }),
            )
        } else {
            getString(
                R.string.library_summary_shown,
                shownLabel,
                totalLabel,
                LibraryDownloadService.formatBytes(visible.sumOf { it.length() }),
            )
        }

        val empty = findViewById<TextView>(R.id.tv_library_empty)
        val recycler = findViewById<RecyclerView>(R.id.rv_library_files)
        if (visibleGroups.isEmpty()) {
            empty.visibility = View.VISIBLE
            empty.setText(if (cached.isEmpty()) R.string.library_files_empty else R.string.library_files_no_match)
            recycler.adapter = null
            fileAdapter = null
            showSelection(emptyList())
            return
        }

        empty.visibility = View.GONE
        val kept = fileAdapter?.selectedFiles()?.asSequence()?.map { it.absolutePath }?.toSet().orEmpty()
        val adapter = RepositoryAdapter(
            groups = visibleGroups,
            onOpen = ::openGroup,
            onSelectionChanged = ::showSelection,
            initialSelection = kept,
        )
        fileAdapter = adapter
        recycler.adapter = adapter
        showSelection(adapter.selectedFiles())
    }

    private fun showSelection(selected: List<File>) {
        val bar = findViewById<LinearLayout>(R.id.layout_file_actions)
        bar.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.tv_selection_count).text =
            resources.getQuantityString(R.plurals.library_selected_count, selected.size, selected.size)
        val total = fileAdapter?.itemCount ?: 0
        val selectAll = findViewById<MaterialButton>(R.id.btn_select_all)
        selectAll.isEnabled = total > 0
        val allChosen = fileAdapter?.allSelected() == true
        selectAll.text = getString(
            if (allChosen) R.string.library_clear_selection else R.string.library_select_all,
        )
    }

    private fun toggleSelectAll() {
        val adapter = fileAdapter ?: return
        if (adapter.itemCount == 0) return
        if (adapter.allSelected()) {
            adapter.clearSelection()
        } else {
            adapter.selectAll()
        }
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
        val error = DocumentIndexRepository(this, storage.libraryDir).use { index ->
            LibraryFileIndex.delete(storage.libraryDir, files, index)
        }
        error?.let { TopToast.makeText(this, it, Toast.LENGTH_LONG).show() }
        reload()
    }

    private fun openGroup(group: LibraryFileGroup) {
        LibraryDocumentOpener.openGroup(this, storage.libraryDir, group, isRedFilterActive)
    }

    private fun bindSpinner(
        spinner: Spinner,
        options: List<ListOption>,
        selectedId: String,
        onPick: (ListOption) -> Unit,
    ) {
        val adapter = ArrayAdapter(this, R.layout.item_category_spinner, R.id.tv_category_name, options)
        adapter.setDropDownViewResource(R.layout.item_category_dropdown)
        spinner.adapter = adapter
        spinner.setSelection(options.indexOfFirst { it.id == selectedId }.coerceAtLeast(0))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!ready) return
                onPick(options[position])
                render()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun filterOptions(): List<ListOption> {
        return LibraryFileQuery.filterChoices().map { id -> ListOption(id, filterLabel(id)) }
    }

    private fun filterLabel(id: String): String {
        LibraryPaths.categoryLabels.firstOrNull { it.first == id }?.second?.let { return it }
        return getString(LibraryFileQuery.filterLabelRes(id))
    }

    private fun sortOptions(): List<ListOption> {
        return LibraryFileQuery.Sort.entries.map { sort ->
            ListOption(sort.name, getString(sortLabel(sort)))
        }
    }

    private fun applyThemeColors() {
        val accent = ContextCompat.getColor(this, R.color.amber_accent)
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val secondary = ContextCompat.getColor(this, R.color.text_secondary)
        val deleteColor = ContextCompat.getColor(this, R.color.red_accent)
        findViewById<LinearLayout>(R.id.root_library_files).setBackgroundColor(bg)
        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accent)
        findViewById<TextView>(R.id.tv_library_files_header).setTextColor(accent)
        findViewById<TextView>(R.id.tv_library_summary).setTextColor(secondary)
        findViewById<TextView>(R.id.tv_selection_count).setTextColor(secondary)
        findViewById<MaterialButton>(R.id.btn_select_all).setTextColor(accent)
        val delete = findViewById<MaterialButton>(R.id.btn_delete_files)
        delete.setTextColor(deleteColor)
        delete.strokeColor = ColorStateList.valueOf(deleteColor)
        ScreenDisplay.apply(window, settings, isRedFilterActive, bg)
    }

    private data class ListOption(val id: String, val label: String) {
        override fun toString(): String = label
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, LibraryFilesActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }

        private fun sortLabel(sort: LibraryFileQuery.Sort): Int = when (sort) {
            LibraryFileQuery.Sort.NAME_ASC -> R.string.library_sort_name_asc
            LibraryFileQuery.Sort.NAME_DESC -> R.string.library_sort_name_desc
            LibraryFileQuery.Sort.LARGEST -> R.string.library_sort_largest
            LibraryFileQuery.Sort.SMALLEST -> R.string.library_sort_smallest
            LibraryFileQuery.Sort.NEWEST -> R.string.library_sort_newest
            LibraryFileQuery.Sort.OLDEST -> R.string.library_sort_oldest
            LibraryFileQuery.Sort.TYPE -> R.string.library_sort_type
        }
    }
}
