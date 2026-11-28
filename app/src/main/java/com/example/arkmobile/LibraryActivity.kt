package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.importing.ImportActivity
import com.example.arkmobile.library.DownloadCenterActivity
import com.example.arkmobile.library.LibraryFileIndex
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.map.MapViewerActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.io.File

class LibraryActivity : AppCompatActivity() {

    private lateinit var storageManager: LibraryStorageManager
    private var isRedFilterActive = false
    private var fileAdapter: RepositoryAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)

        storageManager = LibraryStorageManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)

        applyThemeColors()

        val tvRepositoryPath = findViewById<TextView>(R.id.tv_repository_path)
        tvRepositoryPath.text = storageManager.documentsDir.absolutePath

        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        btnBack.setOnClickListener { finish() }

        val btnDownloadCenter = findViewById<MaterialButton>(R.id.btn_open_download_center)
        btnDownloadCenter.setOnClickListener { openDownloadCenter() }

        val btnImportDoc = findViewById<MaterialButton>(R.id.btn_import_document)
        btnImportDoc.setOnClickListener {
            startActivity(ImportActivity.createIntent(this, isRedFilterActive))
        }

        findViewById<MaterialButton>(R.id.btn_delete_files).setOnClickListener {
            val files = fileAdapter?.selectedFiles().orEmpty()
            if (files.isNotEmpty()) confirmDelete(files)
        }

        val choices = listOf(LibraryCategoryOption("", getString(R.string.library_category_all))) +
            LibraryPaths.categoryLabels.map { (id, label) -> LibraryCategoryOption(id, label) }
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
                loadRepositories()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    override fun onResume() {
        super.onResume()
        if (::storageManager.isInitialized) loadRepositories()
    }

    private fun selectedCategoryId(): String {
        val spinner = findViewById<Spinner>(R.id.spinner_library_category)
        return (spinner.selectedItem as? LibraryCategoryOption)?.id.orEmpty()
    }

    private fun loadRepositories() {
        val categoryId = selectedCategoryId()
        val allFiles = if (categoryId.isBlank()) {
            storageManager.getDownloadedFiles().filter { file ->
                !file.name.endsWith(".partial") &&
                    !file.name.endsWith(".extracted.txt") &&
                    file.parentFile?.name != "extracted"
            }
        } else {
            LibraryPaths.filesInCategory(storageManager.libraryDir, categoryId)
        }.sortedBy { it.name.lowercase() }
        val emptyLayout = findViewById<LinearLayout>(R.id.layout_empty_state)
        val recyclerView = findViewById<RecyclerView>(R.id.rv_repository_list)
        val emptyTitle = findViewById<TextView>(R.id.tv_empty_title)
        val emptySubtitle = findViewById<TextView>(R.id.tv_empty_subtitle)
        if (categoryId.isBlank()) {
            emptyTitle.setText(R.string.empty_library_title)
            emptySubtitle.setText(R.string.empty_library_subtitle)
        } else {
            val label = LibraryPaths.categoryLabels.firstOrNull { it.first == categoryId }?.second ?: categoryId
            emptyTitle.text = getString(R.string.library_empty_category, label)
            emptySubtitle.setText(R.string.library_empty_category_subtitle)
        }

        if (allFiles.isEmpty()) {
            emptyLayout.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
            fileAdapter = null
            showSelection(emptyList())
        } else {
            emptyLayout.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
            if (recyclerView.layoutManager == null) {
                recyclerView.layoutManager = LinearLayoutManager(this)
            }
            val adapter = RepositoryAdapter(
                files = allFiles,
                onOpen = ::openFile,
                onSelectionChanged = ::showSelection,
            )
            fileAdapter = adapter
            recyclerView.adapter = adapter
            showSelection(emptyList())
        }
    }

    private fun showSelection(selected: List<File>) {
        val bar = findViewById<LinearLayout>(R.id.layout_file_actions)
        bar.visibility = if (selected.isEmpty()) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.tv_selection_count).text =
            getString(R.string.library_selected_count, selected.size)
    }

    private fun confirmDelete(files: List<File>) {
        val message = if (files.size == 1) {
            getString(R.string.library_delete_one, files.first().name)
        } else {
            getString(R.string.library_delete_many, files.size)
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
        val error = LibraryFileIndex.delete(storageManager.libraryDir, files)
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        }
        loadRepositories()
    }

    private fun openFile(file: File) {
        if (LibraryPaths.opensInMapViewer(file.extension)) {
            startActivity(MapViewerActivity.createIntent(this, isRedFilterActive, file.absolutePath))
        } else {
            Toast.makeText(
                this,
                "Document: ${file.name} (${file.length() / 1024} KB)",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun openDownloadCenter() {
        startActivity(DownloadCenterActivity.createIntent(this, isRedFilterActive))
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)
        val cardStrokeColor = ContextCompat.getColor(this, R.color.card_stroke)
        val secondaryColor = ContextCompat.getColor(this, R.color.text_secondary)
        val deleteColor = ContextCompat.getColor(this, R.color.red_accent)

        findViewById<LinearLayout>(R.id.root_library_layout).setBackgroundColor(bgColor)

        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_library_header).setTextColor(accentColor)
        findViewById<TextView>(R.id.tv_repository_path).setTextColor(accentColor)
        findViewById<TextView>(R.id.tv_library_category_label).setTextColor(secondaryColor)
        findViewById<TextView>(R.id.tv_selection_count).setTextColor(secondaryColor)

        val cardPath = findViewById<MaterialCardView>(R.id.card_path_info)
        cardPath.setCardBackgroundColor(cardBgColor)
        cardPath.strokeColor = cardStrokeColor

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
