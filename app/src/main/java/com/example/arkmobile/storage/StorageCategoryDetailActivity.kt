package com.example.arkmobile.storage

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.TopToast
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.map.ProtomapsFiles
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

class StorageCategoryDetailActivity : AppCompatActivity() {

    private lateinit var settings: SettingsManager
    private var isRedFilterActive = false
    private lateinit var category: StorageCategory
    private var allItems = listOf<StorageItemDetail>()
    private var selectedItemIds = mutableSetOf<String>()
    private var adapter: CategoryItemsAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_storage_category_detail)

        settings = SettingsManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, settings.isRedFilterActive)
        val categoryId = intent.getStringExtra(EXTRA_CATEGORY_ID).orEmpty()
        category = StorageCategory.fromId(categoryId)

        findViewById<TextView>(R.id.tv_category_title).text = category.displayName.uppercase()
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }

        val btnSelectAll = findViewById<MaterialButton>(R.id.btn_select_all)
        val btnDeleteSelected = findViewById<MaterialButton>(R.id.btn_delete_selected)

        btnSelectAll.setOnClickListener { toggleSelectAll() }
        btnDeleteSelected.setOnClickListener { confirmDeleteSelected() }

        findViewById<EditText>(R.id.et_category_search).doAfterTextChanged {
            filterAndBind()
        }

        setupSortSpinner()
        findViewById<RecyclerView>(R.id.rv_category_items).layoutManager = LinearLayoutManager(this)

        ScreenDisplay.apply(window, settings, isRedFilterActive, ContextCompat.getColor(this, R.color.bg_dark))
        loadData()
    }

    private fun setupSortSpinner() {
        val spinner = findViewById<Spinner>(R.id.spinner_category_sort)
        val options = listOf("Size: Largest", "Size: Smallest", "Date: Newest", "Date: Oldest", "Name: A-Z")
        val adapter = ArrayAdapter(this, R.layout.item_category_spinner, R.id.tv_category_name, options)
        adapter.setDropDownViewResource(R.layout.item_category_dropdown)
        spinner.adapter = adapter
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                filterAndBind()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun loadData() {
        lifecycleScope.launch {
            allItems = ArkStorageCalculator.getCategoryDetails(this@StorageCategoryDetailActivity, category)
            filterAndBind()
        }
    }

    private fun filterAndBind() {
        val query = findViewById<EditText>(R.id.et_category_search).text?.toString().orEmpty().trim().lowercase()
        val sortPosition = findViewById<Spinner>(R.id.spinner_category_sort).selectedItemPosition

        var filtered = if (query.isBlank()) {
            allItems
        } else {
            allItems.filter { it.name.lowercase().contains(query) }
        }

        filtered = when (sortPosition) {
            0 -> filtered.sortedByDescending { it.sizeBytes }
            1 -> filtered.sortedBy { it.sizeBytes }
            2 -> filtered.sortedByDescending { it.lastModifiedMs }
            3 -> filtered.sortedBy { it.lastModifiedMs }
            4 -> filtered.sortedBy { it.name.lowercase() }
            else -> filtered
        }

        val emptyView = findViewById<TextView>(R.id.tv_category_empty)
        emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE

        val summaryView = findViewById<TextView>(R.id.tv_category_summary)
        val totalBytes = filtered.sumOf { it.sizeBytes }
        summaryView.text = "${filtered.size} items (${ArkStorageCalculator.formatBytes(totalBytes)})"

        adapter = CategoryItemsAdapter(
            items = filtered,
            selectedIds = selectedItemIds,
            onItemCheck = { item, isChecked ->
                if (isChecked) selectedItemIds.add(item.id) else selectedItemIds.remove(item.id)
                updateSelectionState(filtered.size)
            },
            onDeleteOne = { item -> confirmDelete(listOf(item)) }
        )
        findViewById<RecyclerView>(R.id.rv_category_items).adapter = adapter
        updateSelectionState(filtered.size)
    }

    private fun updateSelectionState(totalDisplayed: Int) {
        val btnSelectAll = findViewById<MaterialButton>(R.id.btn_select_all)
        val btnDeleteSelected = findViewById<MaterialButton>(R.id.btn_delete_selected)

        val selectedCount = selectedItemIds.size
        btnDeleteSelected.visibility = if (selectedCount > 0) View.VISIBLE else View.GONE
        btnDeleteSelected.text = "Delete ($selectedCount)"

        val allSelected = totalDisplayed > 0 && selectedCount >= totalDisplayed
        btnSelectAll.text = if (allSelected) "Clear All" else "Select All"
    }

    private fun toggleSelectAll() {
        val visibleItems = adapter?.currentItems.orEmpty()
        if (selectedItemIds.size >= visibleItems.size && visibleItems.isNotEmpty()) {
            selectedItemIds.clear()
        } else {
            selectedItemIds.addAll(visibleItems.map { it.id })
        }
        filterAndBind()
    }

    private fun confirmDeleteSelected() {
        val toDelete = allItems.filter { it.id in selectedItemIds }
        if (toDelete.isNotEmpty()) {
            confirmDelete(toDelete)
        }
    }

    private fun confirmDelete(items: List<StorageItemDetail>) {
        val inUseItems = items.filter { it.isInUse }
        if (inUseItems.isNotEmpty()) {
            val names = inUseItems.joinToString(", ") { it.name }
            AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
                .setTitle("Cannot Delete Active Item")
                .setMessage("The following items are currently loaded or in use by ARK and cannot be deleted:\n\n$names\n\nPlease unload or switch models/maps before deleting.")
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }

        val totalBytes = items.sumOf { it.sizeBytes }
        val formattedSize = ArkStorageCalculator.formatBytes(totalBytes)
        val message = if (items.size == 1) {
            "Are you sure you want to delete '${items.first().name}' ($formattedSize)?\n\nThis action cannot be undone."
        } else {
            "Are you sure you want to delete ${items.size} selected items ($formattedSize)?\n\nThis action cannot be undone."
        }

        AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle("Confirm Deletion")
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Delete") { _, _ ->
                performDeletion(items)
            }
            .show()
    }

    private fun performDeletion(items: List<StorageItemDetail>) {
        lifecycleScope.launch {
            val storageManager = LibraryStorageManager(applicationContext)
            val libraryDir = storageManager.libraryDir
            val roots = StorageLocations.roots(applicationContext)

            var deletedCount = 0
            var freedBytes = 0L

            withContext(Dispatchers.IO) {
                DocumentIndexRepository(applicationContext, libraryDir).use { docIndex ->
                    for (item in items) {
                        val file = item.file ?: continue
                        if (!file.exists()) continue

                        val bytes = file.length()
                        var success = false

                        when (item.category) {
                            StorageCategory.OFFLINE_MAPS -> {
                                if (file.name.endsWith(".pmtiles")) {
                                    ProtomapsFiles.deleteSidecars(file)
                                }
                                success = file.delete()
                            }
                            StorageCategory.KNOWLEDGE_INDEXES -> {
                                // Deleting a knowledge index does NOT delete original source document
                                success = file.delete()
                            }
                            StorageCategory.IMPORTED_DOCUMENTS, StorageCategory.SURVIVAL_ARCHIVES -> {
                                val err = StorageMaintenance.deleteSelection(libraryDir, listOf(file), roots, docIndex)
                                success = (err == null || err == StorageMaintenance.KEPT_CATALOG || !file.exists())
                                if (!success && file.exists()) {
                                    success = file.delete()
                                }
                            }
                            else -> {
                                success = file.deleteRecursively()
                            }
                        }

                        if (success) {
                            deletedCount++
                            freedBytes += bytes
                        }
                    }
                }
            }

            selectedItemIds.removeAll(items.map { it.id }.toSet())
            val formattedFreed = ArkStorageCalculator.formatBytes(freedBytes)
            TopToast.makeText(
                this@StorageCategoryDetailActivity,
                "Deleted $deletedCount items ($formattedFreed freed).",
                Toast.LENGTH_SHORT
            ).show()

            loadData()
        }
    }

    private class CategoryItemsAdapter(
        private val items: List<StorageItemDetail>,
        private val selectedIds: Set<String>,
        private val onItemCheck: (StorageItemDetail, Boolean) -> Unit,
        private val onDeleteOne: (StorageItemDetail) -> Unit,
    ) : RecyclerView.Adapter<CategoryItemsAdapter.ViewHolder>() {

        val currentItems: List<StorageItemDetail> get() = items
        private val dateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val checkBox: CheckBox = view.findViewById(R.id.cb_select_item)
            val tvName: TextView = view.findViewById(R.id.tv_item_name)
            val tvDetails: TextView = view.findViewById(R.id.tv_item_details)
            val tvInUseBadge: TextView = view.findViewById(R.id.tv_item_in_use_badge)
            val btnDelete: ImageButton = view.findViewById(R.id.btn_delete_item)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_storage_category_row, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.tvName.text = item.name

            val dateStr = if (item.lastModifiedMs > 0L) dateFormat.format(Date(item.lastModifiedMs)) else ""
            val sizeStr = ArkStorageCalculator.formatBytes(item.sizeBytes)
            holder.tvDetails.text = "$sizeStr · $dateStr · ${item.storageLocationText}"

            if (item.isInUse) {
                holder.tvInUseBadge.visibility = View.VISIBLE
                holder.tvInUseBadge.text = item.inUseReason ?: "IN USE BY ARK"
            } else {
                holder.tvInUseBadge.visibility = View.GONE
            }

            holder.checkBox.setOnCheckedChangeListener(null)
            holder.checkBox.isChecked = item.id in selectedIds
            holder.checkBox.setOnCheckedChangeListener { _, isChecked ->
                onItemCheck(item, isChecked)
            }

            holder.btnDelete.setOnClickListener {
                onDeleteOne(item)
            }
        }

        override fun getItemCount(): Int = items.size
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_CATEGORY_ID = "extra_category_id"

        fun createIntent(context: Context, isRedFilterActive: Boolean, category: StorageCategory): Intent {
            return Intent(context, StorageCategoryDetailActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
                putExtra(EXTRA_CATEGORY_ID, category.name)
            }
        }
    }
}
