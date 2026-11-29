package com.example.arkmobile.storage

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.webkit.MimeTypeMap
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toDrawable
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.LibraryDownloadService
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.map.MapViewerActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date
import kotlin.math.roundToInt

/**
 * Phone storage browser. Internal storage and SD cards open after the system
 * allows file access. App folders open without that permission.
 */
class StorageBrowserActivity : AppCompatActivity() {

    private lateinit var settings: SettingsManager
    private var isRedFilterActive = false
    private var ready = false
    private var busy = false
    private var loadGeneration = 0
    private val stack = ArrayDeque<File>()
    private var transfer: Transfer? = null
    private var fileAdapter: StorageEntryAdapter? = null
    private val dateFormat by lazy { android.text.format.DateFormat.getMediumDateFormat(this) }

    private val legacyAccess = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_storage_browser)
        settings = SettingsManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, settings.isRedFilterActive)
        savedInstanceState?.getStringArrayList(STATE_STACK)?.forEach { path ->
            val dir = File(path)
            if (dir.isDirectory) stack.add(dir)
        }
        savedInstanceState?.getStringArrayList(STATE_TRANSFER)?.map { File(it) }?.filter { it.exists() }
            ?.takeIf { it.isNotEmpty() }
            ?.let { files ->
                transfer = Transfer(files, savedInstanceState.getBoolean(STATE_MOVE))
            }

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { goBack() }
        findViewById<MaterialButton>(R.id.btn_select_all).setOnClickListener { toggleSelectAll() }
        findViewById<MaterialButton>(R.id.btn_new_folder).setOnClickListener { askNewFolder() }
        findViewById<MaterialButton>(R.id.btn_storage_access).setOnClickListener { requestAccess() }
        findViewById<MaterialButton>(R.id.btn_storage_delete).setOnClickListener { confirmDelete() }
        findViewById<MaterialButton>(R.id.btn_storage_move).setOnClickListener { beginTransfer(move = true) }
        findViewById<MaterialButton>(R.id.btn_storage_copy).setOnClickListener { beginTransfer(move = false) }
        findViewById<MaterialButton>(R.id.btn_storage_rename).setOnClickListener { askRename() }
        findViewById<MaterialButton>(R.id.btn_storage_details).setOnClickListener { showSelectionDetails() }
        findViewById<MaterialButton>(R.id.btn_transfer_cancel).setOnClickListener {
            transfer = null
            renderChrome(emptyList())
        }
        findViewById<MaterialButton>(R.id.btn_transfer_here).setOnClickListener { confirmTransfer() }
        findViewById<EditText>(R.id.et_storage_search).doAfterTextChanged {
            if (ready) reload()
        }
        findViewById<RecyclerView>(R.id.rv_storage).layoutManager = LinearLayoutManager(this)

        bindSpinner(
            findViewById(R.id.spinner_storage_filter),
            StorageBrowser.Kind.entries.map { ListOption(it.name, getString(kindLabel(it))) },
            settings.storageBrowserKind.name,
        ) { option ->
            settings.storageBrowserKind = runCatching { StorageBrowser.Kind.valueOf(option.id) }
                .getOrDefault(StorageBrowser.Kind.ALL)
        }
        bindSpinner(
            findViewById(R.id.spinner_storage_sort),
            StorageBrowser.Sort.entries.map { ListOption(it.name, getString(sortLabel(it))) },
            settings.storageBrowserSort.name,
        ) { option ->
            settings.storageBrowserSort = runCatching { StorageBrowser.Sort.valueOf(option.id) }
                .getOrDefault(StorageBrowser.Sort.NAME_ASC)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        applyThemeColors()
        ready = true
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (ready && !busy) reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_STACK, ArrayList(stack.map { it.absolutePath }))
        transfer?.let { pending ->
            outState.putStringArrayList(STATE_TRANSFER, ArrayList(pending.files.map { it.absolutePath }))
            outState.putBoolean(STATE_MOVE, pending.move)
        }
    }

    private fun reload() {
        if (busy) return
        val generation = ++loadGeneration
        val directory = stack.lastOrNull()
        val query = findViewById<EditText>(R.id.et_storage_search).text?.toString().orEmpty()
        val kind = selectedKind()
        val sort = selectedSort()
        lifecycleScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                if (directory == null) {
                    Snapshot(null, null, 0, StorageLocations.places(this@StorageBrowserActivity))
                } else {
                    val listed = StorageBrowser.entries(directory)
                    val applied = listed?.let { StorageBrowser.apply(it, query, kind, sort) }
                    Snapshot(directory, applied, listed?.size ?: 0, null)
                }
            }
            if (generation != loadGeneration || directory?.path != stack.lastOrNull()?.path) return@launch
            bind(snapshot, query)
        }
    }

    private fun bind(snapshot: Snapshot, query: String) {
        val kept = fileAdapter?.selectedRows()?.map { StorageEntryAdapter.keyOf(it) }?.toSet().orEmpty()
        val rows = if (snapshot.directory == null) {
            rootRows(snapshot.places.orEmpty(), query)
        } else {
            folderRows(snapshot.entries)
        }
        val empty = findViewById<TextView>(R.id.tv_storage_empty)
        val recycler = findViewById<RecyclerView>(R.id.rv_storage)
        if (snapshot.directory != null && snapshot.entries == null) {
            empty.visibility = View.VISIBLE
            empty.setText(R.string.storage_unreadable)
        } else if (rows.isEmpty()) {
            empty.visibility = View.VISIBLE
            empty.setText(
                if (query.isNotBlank() || (snapshot.entries != null && snapshot.entries.size != snapshot.total)) {
                    R.string.storage_no_match
                } else {
                    R.string.storage_empty
                },
            )
        } else {
            empty.visibility = View.GONE
        }
        val adapter = StorageEntryAdapter(rows, ::openRow, ::showSelection, kept)
        fileAdapter = adapter
        recycler.adapter = adapter
        updateSummary(snapshot, rows, query)
        renderChrome(adapter.selectedRows())
        showSelection(adapter.selectedRows())
    }

    private fun rootRows(places: List<StoragePlace>, query: String): List<StorageRow> {
        val needle = query.trim()
        return places.filter { place ->
            needle.isEmpty() || place.label.contains(needle, ignoreCase = true)
        }.map { place ->
            StorageRow(
                label = place.label,
                file = place.directory,
                directory = true,
                locked = place.locked,
                selectable = false,
                detail = place.detail,
            )
        }
    }

    private fun folderRows(entries: List<StorageBrowser.Entry>?): List<StorageRow> {
        return entries.orEmpty().map { entry ->
            val detail = if (entry.directory) {
                getString(R.string.storage_item_detail, getString(R.string.storage_folder), stamp(entry.modified))
            } else {
                getString(
                    R.string.storage_item_detail,
                    LibraryDownloadService.formatBytes(entry.size),
                    stamp(entry.modified),
                )
            }
            StorageRow(
                label = entry.file.name,
                file = entry.file,
                directory = entry.directory,
                locked = false,
                selectable = true,
                detail = detail,
            )
        }
    }

    private fun updateSummary(snapshot: Snapshot, rows: List<StorageRow>, query: String) {
        val summary = findViewById<TextView>(R.id.tv_storage_summary)
        if (snapshot.directory == null) {
            val shown = rows.size
            val total = snapshot.places?.size ?: shown
            summary.text = if (shown == total) {
                resources.getQuantityString(R.plurals.storage_location_count, total, total)
            } else {
                getString(
                    R.string.storage_summary_shown,
                    resources.getQuantityString(R.plurals.storage_location_count, shown, shown),
                    resources.getQuantityString(R.plurals.storage_location_count, total, total),
                )
            }
            return
        }
        val shown = rows.size
        val total = snapshot.total
        val bytes = rows.filter { !it.directory }.sumOf { it.file?.length() ?: 0L }
        val shownLabel = resources.getQuantityString(R.plurals.storage_item_count, shown, shown)
        val sizeLabel = LibraryDownloadService.formatBytes(bytes)
        summary.text = if (shown == total && query.isBlank()) {
            getString(R.string.library_summary, shownLabel, sizeLabel)
        } else {
            val totalLabel = resources.getQuantityString(R.plurals.storage_item_count, total, total)
            getString(R.string.library_summary_shown, shownLabel, totalLabel, sizeLabel)
        }
    }

    private fun renderChrome(selected: List<StorageRow>) {
        val directory = stack.lastOrNull()
        val header = findViewById<TextView>(R.id.tv_storage_header)
        val path = findViewById<TextView>(R.id.tv_storage_path)
        if (directory == null) {
            header.setText(R.string.storage_roots_title)
            path.visibility = View.GONE
        } else {
            header.text = placeLabel(directory)
            path.visibility = View.VISIBLE
            path.text = directory.absolutePath
        }
        findViewById<View>(R.id.btn_new_folder).visibility =
            if (directory != null && transfer == null) View.VISIBLE else View.GONE
        findViewById<MaterialCardView>(R.id.card_storage_access).visibility =
            if (directory == null && !StorageLocations.canReadShared(this)) View.VISIBLE else View.GONE
        val pending = transfer
        val transferBar = findViewById<LinearLayout>(R.id.layout_transfer)
        transferBar.visibility = if (pending == null) View.GONE else View.VISIBLE
        if (pending != null) {
            findViewById<TextView>(R.id.tv_transfer).text = resources.getQuantityString(
                if (pending.move) R.plurals.storage_moving else R.plurals.storage_copying,
                pending.files.size,
                pending.files.size,
            )
            val here = findViewById<MaterialButton>(R.id.btn_transfer_here)
            here.setText(if (pending.move) R.string.storage_move_here else R.string.storage_copy_here)
            here.isEnabled = directory != null
        }
        val actions = findViewById<LinearLayout>(R.id.layout_file_actions)
        actions.visibility = if (selected.isEmpty() || pending != null) View.GONE else View.VISIBLE
        val single = selected.size == 1
        findViewById<View>(R.id.btn_storage_details).isEnabled = single
        findViewById<View>(R.id.btn_storage_rename).isEnabled = single
    }

    private fun placeLabel(directory: File): String {
        val current = runCatching { directory.canonicalFile }.getOrDefault(directory)
        val match = StorageLocations.places(this).firstOrNull { place ->
            val root = place.directory ?: return@firstOrNull false
            runCatching { root.canonicalFile }.getOrDefault(root) == current
        }
        return match?.label ?: directory.name.ifBlank { directory.absolutePath }
    }

    private fun showSelection(selected: List<StorageRow>) {
        renderChrome(selected)
        findViewById<TextView>(R.id.tv_selection_count).text =
            getString(R.string.library_selected_count, selected.size)
        val selectAll = findViewById<MaterialButton>(R.id.btn_select_all)
        val total = fileAdapter?.selectableCount() ?: 0
        selectAll.isEnabled = total > 0 && transfer == null
        val allChosen = total > 0 && selected.size == total
        selectAll.text = getString(
            if (allChosen) R.string.library_clear_selection else R.string.library_select_all,
        )
    }

    private fun toggleSelectAll() {
        val adapter = fileAdapter ?: return
        if (adapter.selectableCount() == 0) return
        if (adapter.selectedRows().size == adapter.selectableCount()) adapter.clearSelection()
        else adapter.selectAll()
    }

    private fun openRow(row: StorageRow) {
        if (row.locked || row.file == null) {
            if (row.locked) requestAccess() else toast(R.string.storage_not_mounted)
            return
        }
        val file = row.file
        if (row.directory) {
            val canonical = runCatching { file.canonicalFile }.getOrNull()
            if (canonical == null || !canonical.isDirectory) {
                toast(R.string.storage_unreadable)
                return
            }
            if (StorageBrowser.containingRoot(canonical, StorageLocations.roots(this)) == null &&
                StorageLocations.roots(this).none { runCatching { it.canonicalFile }.getOrNull() == canonical }
            ) {
                toast(R.string.storage_outside)
                return
            }
            stack.add(canonical)
            fileAdapter?.clearSelection()
            reload()
            return
        }
        openFile(file)
    }

    private fun openFile(file: File) {
        if (LibraryPaths.opensInMapViewer(file.extension)) {
            startActivity(MapViewerActivity.createIntent(this, isRedFilterActive, file.absolutePath))
            return
        }
        try {
            val uri: Uri = FileProvider.getUriForFile(this, "$packageName.storageprovider", file)
            val mime = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.extension.lowercase())
                ?: "*/*"
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(view)
        } catch (e: Exception) {
            showDetails(file)
        }
    }

    private fun showSelectionDetails() {
        val file = fileAdapter?.selectedRows()?.singleOrNull()?.file ?: return
        showDetails(file)
    }

    private fun showDetails(file: File) {
        val kind = if (file.isDirectory) {
            getString(R.string.storage_folder)
        } else {
            LibraryDownloadService.formatBytes(file.length())
        }
        val message = "$kind\n${stamp(file.lastModified())}\n${file.absolutePath}"
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(file.name)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener { styleDialog(dialog, destructive = false) }
        dialog.show()
    }

    private fun askNewFolder() {
        val parent = stack.lastOrNull() ?: return
        askName(getString(R.string.storage_new_folder), "") { name ->
            runStorage {
                StorageBrowser.createFolder(parent, name, StorageLocations.roots(this))
            }
        }
    }

    private fun askRename() {
        val file = fileAdapter?.selectedRows()?.singleOrNull()?.file ?: return
        if (libraryDir()?.let { StorageMaintenance.isCatalogFile(it, file) } == true) {
            toast(R.string.storage_kept)
            return
        }
        askName(getString(R.string.storage_rename), file.name) { name ->
            runStorage {
                val library = libraryDir()
                val block = library?.let { StorageMaintenance.catalogBlocks(it, listOf(file)) }
                if (block != null) return@runStorage block
                val (dest, error) = StorageBrowser.rename(file, name, StorageLocations.roots(this))
                if (error != null) return@runStorage error
                if (library != null && dest != null) StorageMaintenance.noteMove(library, file, dest) else null
            }
        }
    }

    private fun beginTransfer(move: Boolean) {
        val files = fileAdapter?.selectedRows()?.mapNotNull { it.file }.orEmpty()
        if (files.isEmpty()) return
        val library = libraryDir()
        if (library != null && files.any { StorageMaintenance.isCatalogFile(library, it) }) {
            toast(R.string.storage_kept)
            return
        }
        transfer = Transfer(files, move)
        fileAdapter?.clearSelection()
        renderChrome(emptyList())
    }

    private fun confirmTransfer() {
        val pending = transfer ?: return
        val destDir = stack.lastOrNull() ?: return
        val message = resources.getQuantityString(
            if (pending.move) R.plurals.storage_move_confirm else R.plurals.storage_copy_confirm,
            pending.files.size,
            pending.files.size,
            destDir.name,
        )
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(if (pending.move) R.string.storage_move else R.string.storage_copy)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (pending.move) R.string.storage_move else R.string.storage_copy) { _, _ ->
                runTransfer(pending, destDir)
            }
            .create()
        dialog.setOnShowListener { styleDialog(dialog, destructive = false) }
        dialog.show()
    }

    private fun runTransfer(pending: Transfer, destDir: File) {
        runStorage {
            val roots = StorageLocations.roots(this)
            val library = libraryDir()
            val block = library?.let { StorageMaintenance.catalogBlocks(it, pending.files) }
            if (block != null) return@runStorage block
            for (source in pending.files) {
                val (dest, error) = StorageBrowser.transfer(source, destDir, roots, pending.move)
                if (error != null) return@runStorage error
                if (pending.move && library != null && dest != null) {
                    val noted = StorageMaintenance.noteMove(library, source, dest)
                    if (noted != null) return@runStorage noted
                }
            }
            null
        }
    }

    private fun confirmDelete() {
        val files = fileAdapter?.selectedRows()?.mapNotNull { it.file }.orEmpty()
        if (files.isEmpty()) return
        val message = if (files.size == 1) {
            getString(R.string.storage_delete_one, files.first().name)
        } else {
            resources.getQuantityString(R.plurals.storage_delete_many, files.size, files.size)
        }
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.storage_delete_title)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.library_delete_confirm) { _, _ ->
                runStorage {
                    val library = libraryDir()
                    val roots = StorageLocations.roots(this)
                    val block = library?.let { StorageMaintenance.catalogBlocks(it, files) }
                    if (block != null) return@runStorage block
                    val documentIndex = library?.let {
                        DocumentIndexRepository(applicationContext, it)
                    }
                    try {
                        var kept = false
                        for (file in files) {
                            val error = if (library == null) {
                                StorageBrowser.deleteTree(file, roots)
                            } else {
                                StorageMaintenance.deleteEntry(
                                    library,
                                    file,
                                    roots,
                                    requireNotNull(documentIndex),
                                )
                            }
                            when (error) {
                                null -> Unit
                                StorageMaintenance.KEPT_CATALOG -> kept = true
                                else -> return@runStorage error
                            }
                        }
                        if (kept) StorageMaintenance.KEPT_CATALOG else null
                    } finally {
                        documentIndex?.close()
                    }
                }
            }
            .create()
        dialog.setOnShowListener { styleDialog(dialog, destructive = true) }
        dialog.show()
    }

    private fun runStorage(work: () -> String?) {
        if (busy) return
        busy = true
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setMessage(R.string.storage_working)
            .setCancelable(false)
            .create()
        dialog.setOnShowListener { styleDialog(dialog, destructive = false) }
        dialog.show()
        lifecycleScope.launch {
            val message = try {
                withContext(Dispatchers.IO) { work() }
            } catch (e: Exception) {
                e.message ?: getString(R.string.storage_unreadable)
            }
            if (!isDestroyed) dialog.dismiss()
            busy = false
            transfer = null
            when (message) {
                null -> Unit
                StorageMaintenance.KEPT_CATALOG -> toast(R.string.storage_kept)
                else -> Toast.makeText(this@StorageBrowserActivity, message, Toast.LENGTH_LONG).show()
            }
            reload()
        }
    }

    private fun askName(title: String, initial: String, onName: (String) -> Unit) {
        val input = EditText(this)
        val pad = (16 * resources.displayMetrics.density).roundToInt()
        input.setPadding(pad, pad, pad, pad)
        input.setText(initial)
        input.setSelection(initial.length)
        input.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        input.setHintTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        input.setHint(R.string.storage_name_hint)
        input.background = ContextCompat.getDrawable(this, R.drawable.bg_input)
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(title)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                onName(input.text?.toString().orEmpty())
            }
            .create()
        dialog.setOnShowListener { styleDialog(dialog, destructive = false) }
        dialog.show()
    }

    private fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(StorageLocations.accessIntent(this))
            } catch (e: ActivityNotFoundException) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (e2: ActivityNotFoundException) {
                    toast(R.string.storage_grant_failed)
                }
            }
        } else {
            legacyAccess.launch(
                arrayOf(
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ),
            )
        }
    }

    private fun goBack() {
        if (transfer != null) {
            transfer = null
            renderChrome(fileAdapter?.selectedRows().orEmpty())
            return
        }
        if (stack.isNotEmpty()) {
            stack.removeAt(stack.lastIndex)
            fileAdapter?.clearSelection()
            reload()
            return
        }
        finish()
    }

    private fun libraryDir(): File? {
        val parent = getExternalFilesDir(null) ?: return null
        return File(parent, LibraryStorageManager.LIBRARY_FOLDER)
    }

    private fun selectedKind(): StorageBrowser.Kind {
        val id = (findViewById<Spinner>(R.id.spinner_storage_filter).selectedItem as? ListOption)?.id
        return runCatching { StorageBrowser.Kind.valueOf(id.orEmpty()) }.getOrDefault(settings.storageBrowserKind)
    }

    private fun selectedSort(): StorageBrowser.Sort {
        val id = (findViewById<Spinner>(R.id.spinner_storage_sort).selectedItem as? ListOption)?.id
        return runCatching { StorageBrowser.Sort.valueOf(id.orEmpty()) }.getOrDefault(settings.storageBrowserSort)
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
                reload()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun styleDialog(dialog: AlertDialog, destructive: Boolean) {
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val ink = ContextCompat.getColor(this, R.color.text_primary)
        dialog.window?.setBackgroundDrawable(bg.toDrawable())
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(ink)
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(
            ContextCompat.getColor(this, if (destructive) R.color.red_accent else R.color.text_primary),
        )
    }

    private fun applyThemeColors() {
        val accent = ContextCompat.getColor(this, R.color.amber_accent)
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val secondary = ContextCompat.getColor(this, R.color.text_secondary)
        findViewById<LinearLayout>(R.id.root_storage_browser).setBackgroundColor(bg)
        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accent)
        findViewById<TextView>(R.id.tv_storage_header).setTextColor(accent)
        findViewById<TextView>(R.id.tv_storage_summary).setTextColor(secondary)
        findViewById<TextView>(R.id.tv_selection_count).setTextColor(secondary)
        findViewById<MaterialButton>(R.id.btn_select_all).setTextColor(accent)
        findViewById<MaterialButton>(R.id.btn_new_folder).setTextColor(accent)
        findViewById<MaterialButton>(R.id.btn_storage_access).setTextColor(accent)
        val card = findViewById<MaterialCardView>(R.id.card_storage_access)
        card.setCardBackgroundColor(ContextCompat.getColor(this, R.color.card_bg))
        card.strokeColor = ContextCompat.getColor(this, R.color.card_stroke)
        ScreenDisplay.apply(window, settings, isRedFilterActive, bg)
    }

    private fun stamp(modified: Long): String = dateFormat.format(Date(modified))

    private fun toast(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private data class Transfer(val files: List<File>, val move: Boolean)

    private data class Snapshot(
        val directory: File?,
        val entries: List<StorageBrowser.Entry>?,
        val total: Int,
        val places: List<StoragePlace>?,
    )

    private data class ListOption(val id: String, val label: String) {
        override fun toString(): String = label
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val STATE_STACK = "storage_stack"
        private const val STATE_TRANSFER = "storage_transfer"
        private const val STATE_MOVE = "storage_move"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, StorageBrowserActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }

        private fun kindLabel(kind: StorageBrowser.Kind): Int = when (kind) {
            StorageBrowser.Kind.ALL -> R.string.storage_kind_all
            StorageBrowser.Kind.FOLDERS -> R.string.storage_kind_folders
            StorageBrowser.Kind.DOCUMENTS -> R.string.storage_kind_documents
            StorageBrowser.Kind.MAPS -> R.string.storage_kind_maps
            StorageBrowser.Kind.PICTURES -> R.string.storage_kind_pictures
            StorageBrowser.Kind.AUDIO -> R.string.storage_kind_audio
            StorageBrowser.Kind.VIDEO -> R.string.storage_kind_video
            StorageBrowser.Kind.OTHER -> R.string.storage_kind_other
        }

        private fun sortLabel(sort: StorageBrowser.Sort): Int = when (sort) {
            StorageBrowser.Sort.NAME_ASC -> R.string.library_sort_name_asc
            StorageBrowser.Sort.NAME_DESC -> R.string.library_sort_name_desc
            StorageBrowser.Sort.LARGEST -> R.string.library_sort_largest
            StorageBrowser.Sort.SMALLEST -> R.string.library_sort_smallest
            StorageBrowser.Sort.NEWEST -> R.string.library_sort_newest
            StorageBrowser.Sort.OLDEST -> R.string.library_sort_oldest
            StorageBrowser.Sort.TYPE -> R.string.library_sort_type
        }
    }
}
