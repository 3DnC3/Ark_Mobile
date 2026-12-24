package com.example.arkmobile.importing

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.library.ZimReaderActivity
import com.example.arkmobile.map.MapViewerActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch

class ImportActivity : AppCompatActivity() {

    private val jobs = mutableListOf<ImportJob>()
    private lateinit var adapter: ImportJobAdapter
    private var isRedFilterActive = false
    private var importing = false
    private var categoryOverride: String? = null
    private var closeIfPickerEmpty = false

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) {
            if (closeIfPickerEmpty) finish()
            return@registerForActivityResult
        }
        closeIfPickerEmpty = false
        startImport(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_import)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)

        adapter = ImportJobAdapter(jobs, isRedFilterActive) { job -> openJob(job) }
        findViewById<RecyclerView>(R.id.rv_import_jobs).apply {
            layoutManager = LinearLayoutManager(this@ImportActivity)
            adapter = this@ImportActivity.adapter
        }
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btn_choose_files).setOnClickListener {
            if (!importing) chooseFiles()
        }
        applyThemeColors()
        updateBatchLabel()
        val queued = if (savedInstanceState == null) initialUris() else emptyList()
        if (queued.isNotEmpty()) {
            startImport(queued)
        } else if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_OPEN_FILES, false)) {
            closeIfPickerEmpty = true
            categoryOverride = null
            picker.launch(arrayOf("*/*"))
        }
    }

    @Suppress("DEPRECATION")
    private fun initialUris(): List<Uri> {
        return intent.getParcelableArrayListExtra<Uri>(EXTRA_INITIAL_URIS).orEmpty()
    }

    private fun startImport(uris: List<Uri>) {
        importing = true
        findViewById<MaterialButton>(R.id.btn_choose_files).isEnabled = false
        val start = jobs.size
        uris.forEachIndexed { offset, _ ->
            jobs += ImportJob(
                index = start + offset,
                displayName = "File ${start + offset + 1}",
                status = ImportStatus.WAITING,
                progress = 0,
                stage = "Waiting",
            )
        }
        adapter.notifyItemRangeInserted(start, uris.size)
        updateBatchLabel()
        val manager = FileImportManager(this)
        lifecycleScope.launch {
            manager.importAll(uris, categoryOverride) { job ->
                val position = start + job.index
                if (position in jobs.indices) {
                    jobs[position] = job.copy(index = position)
                    adapter.notifyItemChanged(position)
                    findViewById<RecyclerView>(R.id.rv_import_jobs).scrollToPosition(position)
                    updateBatchLabel()
                }
            }
            importing = false
            findViewById<MaterialButton>(R.id.btn_choose_files).isEnabled = true
            updateBatchLabel()
            val only = jobs.singleOrNull()
            if (SettingsManager(this@ImportActivity).importOpenSingle &&
                (only?.status == ImportStatus.SUCCESS)
            ) {
                openJob(only)
            }
        }
    }

    private fun chooseFiles() {
        val settings = SettingsManager(this)
        if (!settings.importAskCategory) {
            categoryOverride = null
            picker.launch(arrayOf("*/*"))
            return
        }
        val ids = listOf("") + LibraryPaths.categoryLabels.map { it.first }
        val labels = listOf(getString(R.string.import_category_legacy)) +
            LibraryPaths.categoryLabels.map { it.second }
        val checked = ids.indexOf(settings.importCategoryId).coerceAtLeast(0)
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.import_choose_folder_title)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { pickerDialog, which ->
                categoryOverride = ids[which]
                pickerDialog.dismiss()
                picker.launch(arrayOf("*/*"))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { styleDialog(dialog) }
        dialog.show()
    }

    private fun styleDialog(dialog: AlertDialog) {
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val ink = ContextCompat.getColor(this, R.color.text_primary)
        dialog.window?.setBackgroundDrawable(bg.toDrawable())
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(ink)
        dialog.listView?.let { list ->
            for (index in 0 until list.childCount) {
                (list.getChildAt(index) as? TextView)?.setTextColor(ink)
            }
        }
    }

    private fun openJob(job: ImportJob) {
        val path = job.outputPath ?: return
        if (job.kind == ImportKind.MAP) {
            startActivity(MapViewerActivity.createIntent(this, isRedFilterActive, path))
            return
        }
        if (job.kind == ImportKind.ARCHIVE) {
            startActivity(ZimReaderActivity.createAbsoluteIntent(this, path, isRedFilterActive))
            return
        }
        val message = job.preview.ifBlank { job.summary }.ifBlank { "Text was extracted." }
        AlertDialog.Builder(this)
            .setTitle(job.displayName)
            .setMessage(job.summary + "\n\n" + message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun updateBatchLabel() {
        val label = findViewById<TextView>(R.id.tv_import_batch)
        if (jobs.isEmpty()) {
            label.text = getString(R.string.import_empty)
            return
        }
        val done = jobs.count {
            it.status == ImportStatus.SUCCESS ||
                it.status == ImportStatus.FAILED ||
                it.status == ImportStatus.SKIPPED
        }
        val failed = jobs.count { it.status == ImportStatus.FAILED }
        label.text = resources.getQuantityString(R.plurals.import_batch_status, jobs.size, done, jobs.size, failed)
    }

    private fun applyThemeColors() {
        val accent = ContextCompat.getColor(this, R.color.amber_accent)
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBg = ContextCompat.getColor(this, R.color.card_bg)
        val stroke = ContextCompat.getColor(this, R.color.card_stroke)
        findViewById<LinearLayout>(R.id.root_import_layout).setBackgroundColor(bg)
        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accent)
        findViewById<TextView>(R.id.tv_import_header).setTextColor(accent)
        findViewById<TextView>(R.id.tv_import_batch).setTextColor(accent)
        val card = findViewById<MaterialCardView>(R.id.card_import_info)
        card.setCardBackgroundColor(cardBg)
        card.strokeColor = stroke
        val choose = findViewById<MaterialButton>(R.id.btn_choose_files)
        choose.setBackgroundColor(cardBg)
        choose.setTextColor(accent)
        choose.iconTint = ColorStateList.valueOf(accent)
        choose.strokeColor = ColorStateList.valueOf(accent)
        adapter.setRedFilterActive(isRedFilterActive)
        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bg)
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_OPEN_FILES = "extra_open_files"
        private const val EXTRA_INITIAL_URIS = "extra_initial_uris"

        fun createIntent(
            context: Context,
            isRedFilterActive: Boolean,
            openFiles: Boolean = false,
            uris: List<Uri> = emptyList(),
        ): Intent {
            return Intent(context, ImportActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
                putExtra(EXTRA_OPEN_FILES, openFiles)
                if (uris.isNotEmpty()) {
                    putParcelableArrayListExtra(EXTRA_INITIAL_URIS, ArrayList(uris))
                    val clip = ClipData.newRawUri("import", uris.first())
                    uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                    clipData = clip
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }
    }
}
