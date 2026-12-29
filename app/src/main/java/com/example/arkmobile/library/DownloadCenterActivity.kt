package com.example.arkmobile.library

import com.example.arkmobile.ArkActivity

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import com.example.arkmobile.importing.ImportActivity
import com.example.arkmobile.storage.FileSizeLabels
import com.example.arkmobile.storage.StorageCapacity
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadCenterActivity : ArkActivity() {

    enum class ProviderMode {
        KIWIX_CATALOG,
        FIELD_MANUAL_VAULT,
        GUTENBERG_EPUB,
        SURVIVAL_CODEX,
        READINESS_LIBRARY,
        SURVIVAL_UNIVERSITY,
    }

    private var currentMode = ProviderMode.KIWIX_CATALOG
    private var redFilterActive = false
    private var suppressProviderCallback = false
    private var usableCached = Long.MAX_VALUE
    private var usableCheckedAt = 0L

    /**
     * While an inline expansion opens, collapses, or fills, the tapped row
     * must stay exactly where the user left it on screen. Without this lock
     * the ScrollView scrolls to reveal newly inserted content (notably when
     * a focused button is replaced during reuse), shifting the tapped row
     * up; and collapsing a previous expansion *above* the tapped row would
     * also pull it up. The lock therefore anchors on the tapped row's
     * screen Y when one is supplied, falling back to the numeric scrollY.
     */
    private var lockedScrollY: Int? = null
    private var lockedRow: View? = null
    private var lockedRowScreenY: Int? = null
    private var scrollRoot: android.widget.ScrollView? = null

    // Field Manual Vault state (categories -> manuals -> PDF download)
    private var vaultCountsLoaded = false
    private var vaultCountsJob: Job? = null
    private var vaultCountsGeneration = 0
    private var vaultCounts: Map<String, Int> = emptyMap()
    private val vaultPage1Cache = mutableMapOf<String, VaultSearchPage>()
    private val vaultCategoryDetails = mutableMapOf<String, TextView>()
    private var vaultSublistContainer: LinearLayout? = null
    private var vaultSublistHeader: TextView? = null
    private var vaultSublistCategory: String? = null
    private var vaultSublistPage = 0
    private var vaultSublistShown = 0
    private var vaultSublistTotal = 0
    private var vaultManualContainer: LinearLayout? = null
    private var vaultManualRow: View? = null
    private var vaultMoreRow: View? = null
    private var vaultCurrentDetail: VaultPublicationDetail? = null
    private var vaultLoadingCount = 0
    private var vaultInstalledIds: Set<String> = emptySet()
    private var vaultInstalledFileNames: Set<String> = emptySet()

    // Gutenberg EPUB list: sheet categories, then one download button per book.
    private var gutenbergSublistContainer: LinearLayout? = null
    private var gutenbergSublistCategory: String? = null
    private var gutenbergBookContainer: LinearLayout? = null
    private var gutenbergBookRow: View? = null
    private var gutenbergCurrentBook: GutenbergBook? = null
    private var gutenbergProgressBar: ProgressBar? = null
    private var gutenbergActionButton: MaterialButton? = null
    private var gutenbergInlineNote: TextView? = null

    // Topic catalogs: Survival Codex, The Readiness Library, Survival University.
    private var topicCatalog: TopicCatalog = TopicCatalog.EMPTY
    private var topicJob: Job? = null
    private var topicGeneration = 0
    private var topicLoading = false
    private var topicResolving = false
    private var topicOpen: String? = null
    private var topicShown = 0
    private var topicSublist: LinearLayout? = null
    private var topicMoreRow: View? = null
    private var topicFileRow: View? = null
    private var topicFileContainer: LinearLayout? = null
    private var topicCurrent: TopicFile? = null
    private var topicProgressBar: ProgressBar? = null
    private var topicActionButton: MaterialButton? = null
    private var topicInlineNote: TextView? = null

    // Curated ZIM library state (replaces generic catalog search in Kiwix mode)
    private var curatedResolved: List<ResolvedCurated> = emptyList()
    private var curatedCards: List<CuratedCard> = emptyList()
    private var curatedOpenCategory: String? = null
    private var selectedCurated: CuratedZim? = null
    // Multi-select for the curated ZIM list: each checked entry is downloaded.
    private val curatedSelection = LinkedHashSet<CuratedZim>()
    private var curatedLoaded = false
    private var curatedJob: Job? = null
    private var catalogGeneration = 0

    // Library-loading indicator for Kiwix. Vault uses its own counter.
    private var kiwixCuratedLoading = false

    /**
     * A curation job runs on the IO dispatcher and is cancelled when the
     * screen closes. View updates from that job have to hop back to the main
     * thread, and they must not run after the activity is gone.
     */
    private fun onMainIfAlive(block: () -> Unit) {
        if (isDestroyed) return
        runOnUiThread {
            if (!isDestroyed) block()
        }
    }

    private fun updateLoadingIndicator() {
        val bar = findViewById<View>(R.id.progress_loading) ?: return
        val loading = when (currentMode) {
            ProviderMode.KIWIX_CATALOG -> kiwixCuratedLoading
            ProviderMode.FIELD_MANUAL_VAULT -> vaultLoadingCount > 0
            ProviderMode.GUTENBERG_EPUB -> false
            ProviderMode.SURVIVAL_CODEX,
            ProviderMode.READINESS_LIBRARY,
            ProviderMode.SURVIVAL_UNIVERSITY -> topicLoading
        }
        // The loading label sits with the bar at the top of the screen for
        // Kiwix, so any main-screen load is visible
        // without hunting for it below the list being loaded. In Field
        // Manual Vault mode the same indicator instead sits directly above
        // the "Visit T.REX ARMS" banner. Both hide as soon as loading ends.
        val vaultMode = currentMode == ProviderMode.FIELD_MANUAL_VAULT
        bar.visibility = if (loading && !vaultMode) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.tv_loading_label)?.visibility =
            if (loading && !vaultMode) View.VISIBLE else View.GONE
        val vaultVisible = if (loading && vaultMode) View.VISIBLE else View.GONE
        findViewById<View>(R.id.progress_vault_loading)?.visibility = vaultVisible
        findViewById<TextView>(R.id.tv_vault_loading_label)?.visibility = vaultVisible
    }

    private fun beginExpansionScrollLock(row: View? = null) {
        val root = scrollRoot ?: findViewById<android.widget.ScrollView>(R.id.root_download) ?: return
        if (row != null && row.isAttachedToWindow) {
            val location = IntArray(2)
            row.getLocationOnScreen(location)
            lockedRow = row
            lockedRowScreenY = location[1]
            lockedScrollY = root.scrollY
        } else if (lockedRow == null) {
            lockedScrollY = root.scrollY
        }
    }

    private fun restoreExpansionScrollLock() {
        val root = scrollRoot ?: findViewById<android.widget.ScrollView>(R.id.root_download)
        val row = lockedRow
        val screenY = lockedRowScreenY
        val y = lockedScrollY
        if (root == null) return
        if (row != null && screenY != null && row.isAttachedToWindow) {
            val location = IntArray(2)
            row.getLocationOnScreen(location)
            val target = (root.scrollY + (location[1] - screenY)).coerceAtLeast(0)
            if (target != root.scrollY) root.scrollTo(0, target)
        } else if (y != null && root.scrollY != y) {
            root.scrollTo(0, y)
        }
    }

    private fun endExpansionScrollLock() {
        val root = scrollRoot ?: findViewById<android.widget.ScrollView>(R.id.root_download)
        val row = lockedRow
        val screenY = lockedRowScreenY
        val y = lockedScrollY
        if (root == null) {
            lockedRow = null
            lockedRowScreenY = null
            lockedScrollY = null
            return
        }
        root.post {
            if (lockedRow === row && lockedRowScreenY == screenY) {
                restoreExpansionScrollLock()
                lockedRow = null
                lockedRowScreenY = null
                lockedScrollY = null
            } else if (row == null && y != null && root.scrollY != y) {
                root.scrollTo(0, y)
            }
        }
    }

    private lateinit var storage: LibraryStorageManager

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { startSelectedDownload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_download_center)
        scrollRoot = findViewById<android.widget.ScrollView>(R.id.root_download)
        // Instant (non-animated) scroll adjustments only, so the expansion
        // scroll lock below always wins within the same frame. The listener
        // sits on the content child: its height changes whenever an
        // expansion opens, collapses, or fills.
        scrollRoot?.isSmoothScrollingEnabled = false
        scrollRoot?.getChildAt(0)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            restoreExpansionScrollLock()
        }
        storage = LibraryStorageManager(this)
        WikipediaDownloadQueue.init(java.io.File(storage.libraryDir, "04_CATALOG/wikipedia_downloads.json"))
        redFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)

        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_download).setOnClickListener { beginDownload() }
        findViewById<View>(R.id.btn_cancel_download).setOnClickListener {
            LibraryDownloadService.cancel(this)
        }
        findViewById<View>(R.id.btn_import).setOnClickListener {
            startActivity(ImportActivity.createIntent(this, redFilterActive, openFiles = true))
        }
        findViewById<View>(R.id.btn_guidelines).setOnClickListener {
            val body = findViewById<View>(R.id.tv_guidelines_body)
            body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        setupProviderSpinner()
        findViewById<View>(R.id.download_rows).visibility = View.GONE
        findViewById<View>(R.id.tv_results_label).visibility = View.GONE
        // Initialize the screen for the default provider (Kiwix). The
        // spinner's initial selection does not fire a mode change, so the
        // IA list used to render first regardless of the selected provider.
        onProviderChanged()
        listOf<View?>(
            findViewById(R.id.layout_vault_banner),
            findViewById(R.id.tv_vault_visit),
        ).forEach { bannerView ->
            bannerView?.setOnClickListener { openVaultLink() }
        }
        updateStorageInfoDisplay()

        updateDownloadButton(running = false)
        ViewCompat.setOnApplyWindowInsetsListener(scrollRoot!!) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        applyWindow()
        lifecycleScope.launch {
            LibraryDownloads.ui.collect { ui ->
                renderProgress(ui)
                if (ui.running) {
                    curatedBatchWaiting = false
                } else if (pendingCurated.isNotEmpty() &&
                    (!curatedBatchWaiting || ui.failed || ui.succeeded)
                ) {
                    // Previous transfer finished (or failed): start the next
                    // selected ZIM so the whole batch downloads one by one.
                    curatedBatchWaiting = false
                    startNextCurated()
                }
            }
        }
        lifecycleScope.launch {
            WikipediaDownloadQueue.records.collect {
                renderCuratedCatalog()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyWindow()
        showCategoryFiles()
        updateStorageInfoDisplay()
        renderCuratedCatalog()
        refreshGutenbergInstalledLabels()
        refreshTopicInstalledLabels()
        updateLoadingIndicator()
    }

    private fun providerModes(): List<ProviderMode> = listOf(
        ProviderMode.KIWIX_CATALOG,
        ProviderMode.FIELD_MANUAL_VAULT,
        ProviderMode.GUTENBERG_EPUB,
        ProviderMode.SURVIVAL_CODEX,
        ProviderMode.READINESS_LIBRARY,
        ProviderMode.SURVIVAL_UNIVERSITY,
    )

    private fun isTopicProvider(mode: ProviderMode = currentMode): Boolean = when (mode) {
        ProviderMode.SURVIVAL_CODEX,
        ProviderMode.READINESS_LIBRARY,
        ProviderMode.SURVIVAL_UNIVERSITY -> true
        else -> false
    }

    private fun providerLabel(mode: ProviderMode): String = getString(
        when (mode) {
            ProviderMode.KIWIX_CATALOG -> R.string.download_provider_kiwix
            ProviderMode.FIELD_MANUAL_VAULT -> R.string.download_provider_vault
            ProviderMode.GUTENBERG_EPUB -> R.string.download_provider_gutenberg
            ProviderMode.SURVIVAL_CODEX -> R.string.download_provider_survival_codex
            ProviderMode.READINESS_LIBRARY -> R.string.download_provider_readiness
            ProviderMode.SURVIVAL_UNIVERSITY -> R.string.download_provider_survival_university
        },
    )

    private fun topicNote(mode: ProviderMode): String = getString(
        when (mode) {
            ProviderMode.READINESS_LIBRARY -> R.string.topic_note_readiness
            ProviderMode.SURVIVAL_UNIVERSITY -> R.string.topic_note_university
            else -> R.string.topic_note_codex
        },
    )

    private fun setupProviderSpinner() {
        val modes = providerModes()
        val providers = modes.map { providerLabel(it) } + getString(R.string.download_refresh_catalog)
        val adapter = ArrayAdapter(this, R.layout.item_category_spinner, R.id.tv_category_name, providers)
        adapter.setDropDownViewResource(R.layout.item_category_dropdown)
        val spinner = findViewById<Spinner>(R.id.spinner_provider)
        spinner.adapter = adapter
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressProviderCallback) return
                if (position == providers.lastIndex) {
                    val restore = modes.indexOf(currentMode).coerceAtLeast(0)
                    suppressProviderCallback = true
                    spinner.setSelection(restore)
                    spinner.post { suppressProviderCallback = false }
                    refreshCatalog()
                    return
                }
                val newMode = modes.getOrNull(position) ?: return
                if (newMode != currentMode) {
                    lockedScrollY = null
                    lockedRow = null
                    lockedRowScreenY = null
                    currentMode = newMode
                    onProviderChanged()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun refreshCatalog() {
        when (currentMode) {
            ProviderMode.KIWIX_CATALOG -> loadCuratedCatalog(forceRefresh = true)
            ProviderMode.FIELD_MANUAL_VAULT -> loadVaultCounts(force = true)
            ProviderMode.GUTENBERG_EPUB -> renderGutenbergCategories()
            ProviderMode.SURVIVAL_CODEX,
            ProviderMode.READINESS_LIBRARY,
            ProviderMode.SURVIVAL_UNIVERSITY -> loadTopicCatalog(force = true)
        }
    }

    /**
     * The Review-files listing and the global Download button belong to the
     * Kiwix provider. Field Manual Vault uses per-manual buttons instead.
     */
    private fun setReviewAndDownloadVisible(visible: Boolean) {
        val value = if (visible) View.VISIBLE else View.GONE
        findViewById<View>(R.id.tv_category_files_label)?.visibility = View.GONE
        if (!visible) findViewById<View>(R.id.category_file_rows)?.visibility = View.GONE
        findViewById<View>(R.id.btn_download)?.visibility = value
    }

    private fun openVaultLink() {
        val intent = Intent(Intent.ACTION_VIEW, "https://www.trex-arms.com/field-manual-vault".toUri())
        try {
            startActivity(intent)
        } catch (e: Exception) {
            setStatus(getString(R.string.vault_no_browser), failed = true, succeeded = false)
        }
    }

    private fun onProviderChanged() {
        selectedCurated = null
        curatedSelection.clear()
        topicJob?.cancel()
        topicGeneration++
        topicCatalog = TopicCatalog.EMPTY
        topicLoading = false
        topicResolving = false
        collapseVaultSublist()
        collapseGutenbergSublist()
        collapseTopicSublist()
        findViewById<LinearLayout>(R.id.download_rows).removeAllViews()
        findViewById<TextView>(R.id.tv_results_label).text = ""

        findViewById<View>(R.id.layout_wikipedia_tiers).visibility =
            if (currentMode == ProviderMode.KIWIX_CATALOG) View.VISIBLE else View.GONE
        findViewById<View>(R.id.layout_field_manual_vault).visibility = View.GONE
        findViewById<View>(R.id.layout_gutenberg).visibility = View.GONE
        findViewById<View>(R.id.layout_topic_catalog).visibility = View.GONE
        findViewById<View>(R.id.download_rows).visibility = View.GONE
        findViewById<View>(R.id.tv_results_label).visibility = View.GONE
        when (currentMode) {
            ProviderMode.KIWIX_CATALOG -> {
                setReviewAndDownloadVisible(true)
                setStatus(getString(R.string.curated_title), failed = false, succeeded = false)
                loadCuratedCatalog(forceRefresh = false)
                renderCuratedCatalog()
            }
            ProviderMode.FIELD_MANUAL_VAULT -> {
                findViewById<View>(R.id.layout_field_manual_vault).visibility = View.VISIBLE
                setReviewAndDownloadVisible(false)
                setStatus(getString(R.string.download_provider_vault), failed = false, succeeded = false)
                renderVaultCategories()
                loadVaultCounts()
            }
            ProviderMode.GUTENBERG_EPUB -> {
                findViewById<View>(R.id.layout_gutenberg).visibility = View.VISIBLE
                setReviewAndDownloadVisible(false)
                setStatus(getString(R.string.download_provider_gutenberg), failed = false, succeeded = false)
                renderGutenbergCategories()
            }
            ProviderMode.SURVIVAL_CODEX,
            ProviderMode.READINESS_LIBRARY,
            ProviderMode.SURVIVAL_UNIVERSITY -> {
                findViewById<View>(R.id.layout_topic_catalog).visibility = View.VISIBLE
                findViewById<TextView>(R.id.tv_topic_note)?.text = topicNote(currentMode)
                setReviewAndDownloadVisible(false)
                setStatus(providerLabel(currentMode), failed = false, succeeded = false)
                loadTopicCatalog(force = false)
            }
        }
        updateLoadingIndicator()
        renderSelection()
        renderProgress(LibraryDownloads.ui.value)
        showCategoryFiles()
    }

    private fun installedZimFileNames(): List<String> {
        val zimRoot = java.io.File(storage.libraryDir, LibraryPaths.topFolder("zim"))
        if (!zimRoot.isDirectory) return emptyList()
        return zimRoot.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".zim", ignoreCase = true) }
            .map { it.name }
            .toList()
    }

    /**
     * Resolves every curated entry to the newest edition on its collection
     * folder index, then HEAD-verifies size and `.sha256` availability —
     * the same pre-download checking tier downloads get, applied again in
     * the service immediately before transfer.
     */
    private fun loadCuratedCatalog(forceRefresh: Boolean) {
        if (forceRefresh) {
            curatedJob?.cancel()
            catalogGeneration++
        } else if (curatedJob?.isActive == true) {
            return
        }
        if (curatedLoaded && !forceRefresh) {
            renderCuratedCatalog()
            return
        }

        if (!forceRefresh) {
            val cached = CuratedCatalogRepository.loadCached(storage.libraryDir)
            if (cached != null && cached.isNotEmpty()) {
                curatedResolved = cached
                curatedLoaded = true
                setStatus(getString(R.string.curated_title), failed = false, succeeded = false)
                renderCuratedCatalog()
                kiwixCuratedLoading = false
                updateLoadingIndicator()

                if (CuratedCatalogRepository.isCacheExpired(storage.libraryDir)) {
                    val generation = catalogGeneration
                    curatedJob = lifecycleScope.launch(Dispatchers.IO) {
                        val refreshed = CuratedCatalogRepository.getOrCurate(storage.libraryDir, forceRefresh = false)
                        if (isDestroyed || generation != catalogGeneration) return@launch
                        withContext(Dispatchers.Main) {
                            if (isDestroyed || generation != catalogGeneration || refreshed.isEmpty()) return@withContext
                            curatedResolved = refreshed
                            renderCuratedCatalog()
                        }
                    }
                }
                return
            }
        }

        val generation = catalogGeneration
        kiwixCuratedLoading = true
        updateLoadingIndicator()
        curatedJob = lifecycleScope.launch(Dispatchers.IO) {
            try {
                val resolved = CuratedCatalogRepository.getOrCurate(storage.libraryDir, forceRefresh = forceRefresh)
                if (isDestroyed || generation != catalogGeneration) return@launch
                withContext(Dispatchers.Main) {
                    if (isDestroyed || generation != catalogGeneration) return@withContext
                    curatedResolved = resolved
                    curatedLoaded = true
                    setStatus(getString(R.string.curated_title), failed = false, succeeded = false)
                    renderCuratedCatalog()
                }
            } finally {
                if (generation == catalogGeneration) {
                    kiwixCuratedLoading = false
                    onMainIfAlive { updateLoadingIndicator() }
                }
            }
        }
    }

    private fun renderCuratedCatalog() {
        if (!this::storage.isInitialized) return
        val rows = findViewById<LinearLayout>(R.id.curated_rows) ?: return
        val capacity = StorageCapacity.forDirectory(storage.libraryDir)
        val installedNames = installedZimFileNames()
        val byTitle = curatedResolved.associateBy { it.entry.title }
        val cards = CuratedZimCatalog.zimEntries.map { entry ->
            CuratedZimCatalog.evaluate(
                entry = entry,
                resolved = byTitle[entry.title],
                installedFileNames = installedNames,
                capacity = capacity,
                partialBytesForFile = { name ->
                    val placed = LibraryPaths.place(
                        storage.libraryDir,
                        CuratedZimCatalog.folderId(entry.category),
                        name,
                        "zim",
                    )
                    placed?.partial?.takeIf { it.isFile }?.length() ?: 0L
                },
                downloadStateForFile = { fileName ->
                    WikipediaDownloadQueue.uiStateFor(fileName)
                        ?: if (LibraryDownloads.ui.value.running &&
                            LibraryDownloads.ui.value.title == fileName.substringAfterLast('/')
                        ) {
                            WikipediaTierState.DOWNLOADING
                        } else {
                            null
                        }
                },
            )
        }
        curatedCards = cards
        // Keep the selection while the list is still curating. A finished
        // file leaves the selection so the next download does not send it again.
        curatedSelection.retainAll { entry -> cards.any { it.entry == entry } }
        val stillSelected = CuratedZimCatalog.withoutInstalled(curatedSelection, cards)
            .filter { entry ->
                val card = cards.first { it.entry == entry }
                !downloadExceedsUsable(card.requiredNowBytes, card.entry.sizeLabel, card.state)
            }
        curatedSelection.clear()
        curatedSelection.addAll(stillSelected)
        val currentCurated = selectedCurated
        if (currentCurated != null && currentCurated !in curatedSelection) {
            selectedCurated = curatedSelection.lastOrNull()
        }
        rows.removeAllViews()
        renderSurvivorLibraryWindow(cards)
        for (category in CuratedZimCatalog.categories) {
            val inCategory = cards.filter {
                it.entry.category == category &&
                    it.entry.title != CuratedZimCatalog.SURVIVOR_LIBRARY_TITLE
            }
            if (inCategory.isEmpty()) continue
            val header = inflateRow(
                category,
                resources.getQuantityString(R.plurals.curated_zim_count, inCategory.size, inCategory.size),
            )
            header.setOnClickListener {
                beginExpansionScrollLock(header)
                curatedOpenCategory = if (curatedOpenCategory == category) null else category
                renderCuratedCatalog()
                endExpansionScrollLock()
            }
            rows.addView(header)
            if (curatedOpenCategory == category) {
                for (card in inCategory) {
                    rows.addView(curatedRow(card, rows))
                }
            }
        }
        findViewById<TextView>(R.id.tv_curated_selected_summary)?.apply {
            text = ""
            visibility = View.GONE
        }
        updateDownloadButton(LibraryDownloads.ui.value.running)
    }

    /** Survivor Library sits in its own panel above the category list. */
    private fun renderSurvivorLibraryWindow(cards: List<CuratedCard>) {
        val window = findViewById<View>(R.id.survivor_library_window) ?: return
        val rows = findViewById<LinearLayout>(R.id.survivor_library_rows) ?: return
        val card = cards.firstOrNull { it.entry.title == CuratedZimCatalog.SURVIVOR_LIBRARY_TITLE }
        rows.removeAllViews()
        if (card == null) {
            window.visibility = View.GONE
            return
        }
        window.visibility = View.VISIBLE
        rows.addView(curatedRow(card, rows))
    }

    /** Known sizes larger than usable storage cannot be selected. Unknown sizes stay available. */
    private fun catalogUsableBytes(): Long {
        if (!this::storage.isInitialized) return Long.MAX_VALUE
        val now = android.os.SystemClock.elapsedRealtime()
        if (usableCheckedAt != 0L && now - usableCheckedAt < 1_500L) return usableCached
        usableCached = StorageCapacity.forDirectory(storage.libraryDir)?.usableBytes ?: 0L
        usableCheckedAt = now
        return usableCached
    }

    private fun downloadExceedsUsable(
        requiredNowBytes: Long,
        sizeLabel: String,
        state: WikipediaTierState,
    ): Boolean {
        if (state == WikipediaTierState.ALREADY_INSTALLED || state == WikipediaTierState.DOWNLOADING) {
            return false
        }
        if (state == WikipediaTierState.INSUFFICIENT_STORAGE) return true
        val needed = when {
            requiredNowBytes in 1 until Long.MAX_VALUE -> requiredNowBytes
            else -> FileSizeLabels.upperBoundBytes(sizeLabel)
        }
        if (needed <= 0L) return false
        return needed > catalogUsableBytes()
    }

    private fun labelExceedsUsable(sizeLabel: String, partialBytes: Long): Boolean {
        val full = FileSizeLabels.upperBoundBytes(sizeLabel)
        if (full <= 0L) return false
        return StorageCapacity.requiredNow(full, partialBytes) > catalogUsableBytes()
    }

    private fun topicExceedsUsable(file: TopicFile, partialBytes: Long): Boolean {
        val full = if (file.exactSizeBytes > 0L) {
            file.exactSizeBytes
        } else {
            FileSizeLabels.upperBoundBytes(file.sizeLabel)
        }
        if (full <= 0L) return false
        return StorageCapacity.requiredNow(full, partialBytes) > catalogUsableBytes()
    }

    private fun curatedSizeText(sizeLabel: String, exactBytes: Long): String {
        if (exactBytes > 0L && sizeLabel.equals("unknown", ignoreCase = true)) {
            return LibraryDownloadService.formatBytes(exactBytes)
        }
        if (sizeLabel.equals("unknown", ignoreCase = true) || sizeLabel.isBlank()) {
            return getString(R.string.download_size_unknown)
        }
        return sizeLabel
    }

    private fun curatedRow(card: CuratedCard, parent: android.view.ViewGroup): View {
        val row = LayoutInflater.from(this).inflate(R.layout.item_wikipedia_tier, parent, false)
        val title = row.findViewById<TextView>(R.id.tv_wiki_tier_title)
        val detail = row.findViewById<TextView>(R.id.tv_wiki_tier_detail)
        val state = row.findViewById<TextView>(R.id.tv_wiki_tier_state)
        val checkbox = row.findViewById<CheckBox>(R.id.cb_wiki_tier)
        val resolved = card.resolved
        val sizeText = curatedSizeText(card.entry.sizeLabel, resolved?.sizeBytes ?: 0L)
        val dateText = resolved?.let { WikipediaTiers.dateOfFileName(it.resolvedFileName) }.orEmpty()
        title.text = listOf(card.entry.title, sizeText, dateText)
            .filter { it.isNotBlank() }.joinToString(" · ")
        detail.text = listOf(
            resolved?.resolvedFileName ?: card.entry.fileName,
            card.reason,
        ).joinToString("\n")
        val tooBig = downloadExceedsUsable(card.requiredNowBytes, card.entry.sizeLabel, card.state)
        val selectable = card.state != WikipediaTierState.ALREADY_INSTALLED &&
            card.state != WikipediaTierState.DOWNLOADING &&
            !tooBig
        val stateLabel = getString(wikiStateLabelRes(card.state)).replace("%%", "%")
        state.text = if (card.entry in curatedSelection && selectable) {
            "$stateLabel · ${getString(R.string.wiki_state_selected)}"
        } else {
            stateLabel
        }
        val greyed = !selectable && card.state != WikipediaTierState.ALREADY_INSTALLED &&
            card.state != WikipediaTierState.DOWNLOADING
        val alpha = if (greyed) 0.45f else 1f
        title.alpha = alpha
        detail.alpha = alpha
        state.setTextColor(
            ContextCompat.getColor(
                this,
                when (card.state) {
                    WikipediaTierState.FAILED -> R.color.red_accent
                    WikipediaTierState.ALREADY_INSTALLED -> R.color.field_green
                    WikipediaTierState.INSUFFICIENT_STORAGE, WikipediaTierState.NOT_IN_CATALOG -> R.color.text_secondary
                    else -> R.color.amber_accent
                },
            ),
        )
        bindZimCheckbox(
            checkbox = checkbox,
            installed = card.state == WikipediaTierState.ALREADY_INSTALLED,
            selected = card.entry in curatedSelection,
            enabled = selectable,
        ) { checked -> onCuratedChecked(card.entry, checked) }
        row.isEnabled = selectable
        row.setOnClickListener {
            if (selectable) onCuratedChecked(card.entry, card.entry !in curatedSelection)
        }
        return row
    }

    private fun onCuratedChecked(entry: CuratedZim, checked: Boolean) {
        beginExpansionScrollLock()
        if (checked) {
            curatedSelection += entry
            renderSelection()
        } else {
            curatedSelection -= entry
        }
        selectedCurated = curatedSelection.lastOrNull()
        renderCuratedCatalog()
        endExpansionScrollLock()
    }

    private fun selectedCuratedCard(): CuratedCard? =
        selectedCurated?.let { entry -> curatedCards.firstOrNull { it.entry == entry } }

    /** One queued curated download in the current multi-select batch. */
    private data class CuratedSpec(
        val entry: CuratedZim,
        val fileName: String,
        val url: String,
        val sizeBytes: Long,
        val sha256Url: String,
        val category: String,
    )

    private val pendingCurated = ArrayDeque<CuratedSpec>()
    private var curatedBatchWaiting = false

    /** Starts the next selected ZIM; the download ui collector chains the rest. */
    private fun startNextCurated() {
        val spec = pendingCurated.removeFirstOrNull() ?: return
        curatedBatchWaiting = true
        WikipediaDownloadQueue.enqueue(
            WikipediaDownloadQueue.Record(
                tierKey = "curated:${spec.entry.prefix}",
                catalogId = spec.entry.prefix.removeSuffix("_"),
                fileName = spec.fileName,
                url = spec.url,
                expectedBytes = spec.sizeBytes,
                sha256Url = spec.sha256Url,
            ),
        )
        LibraryDownloadService.start(
            context = this,
            identifier = spec.entry.prefix.removeSuffix("_"),
            fileName = spec.fileName,
            extension = "zim",
            category = spec.category,
            url = spec.url,
            expectedBytes = spec.sizeBytes,
            sha256Url = spec.sha256Url,
            queueTier = "curated:${spec.entry.prefix}",
            replacePrefix = spec.entry.prefix,
            validateZim = true,
        )
    }

    private fun vaultLoadingStarted() {
        vaultLoadingCount += 1
        updateLoadingIndicator()
    }

    private fun vaultLoadingFinished() {
        vaultLoadingCount = (vaultLoadingCount - 1).coerceAtLeast(0)
        updateLoadingIndicator()
    }

    private fun renderVaultCategories() {
        val rows = findViewById<LinearLayout>(R.id.vault_category_rows) ?: return
        collapseVaultSublist()
        rows.removeAllViews()
        vaultCategoryDetails.clear()
        for (category in FieldManualVault.categories) {
            val row = LayoutInflater.from(this).inflate(R.layout.item_download_row, rows, false)
            row.findViewById<TextView>(R.id.tv_row_title).text = category
            val detail = row.findViewById<TextView>(R.id.tv_row_detail)
            val count = vaultCounts[category]
            if (count != null) {
                detail.text = resources.getQuantityString(
                    R.plurals.vault_publications_count, count, count,
                )
            }
            vaultCategoryDetails[category] = detail
            row.setOnClickListener { onVaultCategoryTapped(category, row) }
            rows.addView(row)
        }
    }

    private fun loadVaultCounts(force: Boolean = false) {
        if (force) {
            vaultCountsJob?.cancel()
            vaultCountsLoaded = false
            vaultPage1Cache.clear()
            vaultCountsGeneration++
        } else if (vaultCountsLoaded) {
            return
        }
        val generation = vaultCountsGeneration
        vaultLoadingStarted()
        vaultCountsJob = lifecycleScope.launch {
            try {
                val results = withContext(Dispatchers.IO) {
                    FieldManualVault.categories.map { category ->
                        category to runCatching {
                            FieldManualVault.searchCategory(category, 1)
                        }.getOrNull()
                    }
                }
                if (isDestroyed || generation != vaultCountsGeneration) return@launch
                val counts = mutableMapOf<String, Int>()
                for ((category, page) in results) {
                    if (page != null) {
                        counts[category] = page.total
                        vaultPage1Cache[category] = page
                    }
                }
                if (counts.isNotEmpty()) {
                    vaultCounts = counts
                    vaultCountsLoaded = true
                    for ((category, count) in counts) {
                        vaultCategoryDetails[category]?.text = resources.getQuantityString(
                            R.plurals.vault_publications_count, count, count,
                        )
                    }
                }
            } finally {
                onMainIfAlive { vaultLoadingFinished() }
            }
        }
    }

    private fun vaultSectionHeader(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(ContextCompat.getColor(this@DownloadCenterActivity, R.color.amber_accent))
    }

    private fun onVaultCategoryTapped(category: String, row: View) {
        beginExpansionScrollLock(row)
        if (vaultSublistCategory == category && vaultSublistContainer != null) {
            collapseVaultSublist()
            endExpansionScrollLock()
            return
        }
        collapseVaultSublist()
        vaultSublistCategory = category
        val parent = row.parent as? android.view.ViewGroup
        if (parent == null) {
            endExpansionScrollLock()
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 4, 0, 4)
        }
        val header = vaultSectionHeader(category)
        val loading = TextView(this).apply {
            text = getString(R.string.download_lookup_busy)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@DownloadCenterActivity, R.color.text_secondary))
        }
        container.addView(header)
        container.addView(loading)
        parent.addView(container, parent.indexOfChild(row) + 1)
        vaultSublistContainer = container
        vaultSublistHeader = header
        val cached = vaultPage1Cache[category]
        if (cached != null) {
            vaultSublistPage = 1
            populateVaultSublist(category, cached, container, append = false)
            endExpansionScrollLock()
            return
        }
        vaultLoadingStarted()
        lifecycleScope.launch {
            val page = withContext(Dispatchers.IO) {
                runCatching { FieldManualVault.searchCategory(category, 1) }.getOrNull()
            }
            vaultLoadingFinished()
            if (isDestroyed || vaultSublistCategory != category) return@launch
            if (page == null) {
                loading.text = getString(R.string.vault_unreachable)
                setStatus("The Field Manual Vault could not be reached.", failed = true, succeeded = false)
                return@launch
            }
            vaultPage1Cache[category] = page
            vaultSublistPage = 1
            populateVaultSublist(category, page, container, append = false)
        }
        endExpansionScrollLock()
    }

    private fun populateVaultSublist(
        category: String,
        page: VaultSearchPage,
        container: LinearLayout,
        append: Boolean,
    ) {
        beginExpansionScrollLock()
        vaultMoreRow?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        vaultMoreRow = null
        if (!append) {
            container.removeAllViews()
            val header = vaultSectionHeader(category)
            container.addView(header)
            vaultSublistHeader = header
            vaultSublistShown = 0
        }
        vaultSublistTotal = page.total
        reloadVaultInstalledIndex()
        for (manual in page.manuals) {
            container.addView(vaultManualRowView(manual, container))
            vaultSublistShown += 1
        }
        vaultSublistHeader?.text = getString(
            R.string.vault_count_format, category, vaultSublistShown, vaultSublistTotal,
        )
        if (vaultSublistShown < vaultSublistTotal && vaultSublistPage < FieldManualVault.MAX_PAGE) {
            val moreRow = inflateRow(getString(R.string.vault_load_more), "")
            moreRow.setOnClickListener { onVaultLoadMore() }
            container.addView(moreRow)
            vaultMoreRow = moreRow
        }
        endExpansionScrollLock()
    }

    private fun onVaultLoadMore() {
        val category = vaultSublistCategory ?: return
        val container = vaultSublistContainer ?: return
        val nextPage = vaultSublistPage + 1
        vaultLoadingStarted()
        lifecycleScope.launch {
            val page = withContext(Dispatchers.IO) {
                runCatching { FieldManualVault.searchCategory(category, nextPage) }.getOrNull()
            }
            vaultLoadingFinished()
            if (isDestroyed || vaultSublistCategory != category) return@launch
            if (page == null) {
                setStatus("The Field Manual Vault could not be reached.", failed = true, succeeded = false)
                return@launch
            }
            vaultSublistPage = nextPage
            populateVaultSublist(category, page, container, append = true)
        }
    }

    private fun vaultManualRowView(manual: VaultManual, parent: android.view.ViewGroup): View {
        val installed = vaultManualInstalled(manual.id, manual.slug, "")
        val detail = if (installed) getString(R.string.ia_installed_detail) else manual.metadata
        val row = inflateRow(manual.heading, detail)
        row.tag = manual
        if (installed) markRowInstalled(row, manual.slug)
        row.setOnClickListener { onVaultManualTapped(manual, row) }
        return row
    }

    private fun onVaultManualTapped(manual: VaultManual, row: View) {
        beginExpansionScrollLock(row)
        if (vaultManualRow == row && vaultManualContainer != null) {
            collapseVaultManual()
            endExpansionScrollLock()
            return
        }
        collapseVaultManual()
        vaultManualRow = row
        vaultCurrentDetail = null
        val parent = row.parent as? android.view.ViewGroup
        if (parent == null) {
            endExpansionScrollLock()
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 4, 0, 4)
        }
        container.addView(vaultSectionHeader(getString(R.string.download_files)))
        val loadingButton = vaultDownloadButton(getString(R.string.ia_loading_files), enabled = false) {}
        container.addView(loadingButton)
        parent.addView(container, parent.indexOfChild(row) + 1)
        vaultManualContainer = container
        vaultLoadingStarted()
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val detail = FieldManualVault.getPublication(manual.id)
                    val size = runCatching { KiwixCatalog.headCheck(detail.epubUrl) }
                        .getOrNull()?.sizeBytes ?: 0L
                    val sha = if (runCatching {
                            KiwixCatalog.headCheck(detail.epubUrl + ".sha256")
                        }.isSuccess) {
                        detail.epubUrl + ".sha256"
                    } else {
                        ""
                    }
                    detail.copy(epubSizeBytes = size, sha256Url = sha)
                }.getOrNull()
            }
            vaultLoadingFinished()
            if (isDestroyed || vaultManualRow != row) return@launch
            if (loaded == null) {
                setStatus("The Field Manual Vault could not be reached.", failed = true, succeeded = false)
                collapseVaultManual()
                return@launch
            }
            vaultCurrentDetail = loaded
            renderVaultManualExpansion(loaded)
        }
        endExpansionScrollLock()
    }

    private fun vaultDownloadButton(label: String, enabled: Boolean, onClick: () -> Unit): View =
        com.google.android.material.button.MaterialButton(this).apply {
            text = label
            isEnabled = enabled
            isFocusable = false
            isAllCaps = false
            minHeight = (48 * resources.displayMetrics.density).toInt()
            setTextColor(ContextCompat.getColor(context, R.color.amber_accent))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.card_bg),
            )
            setStrokeColorResource(R.color.amber_accent)
            setOnClickListener { onClick() }
        }

    private fun renderVaultManualExpansion(detail: VaultPublicationDetail) {
        val container = vaultManualContainer ?: return
        beginExpansionScrollLock()
        container.removeAllViews()
        container.addView(vaultSectionHeader(detail.heading.ifBlank { getString(R.string.download_files) }))
        val placed = LibraryPaths.place(
            storage.libraryDir, vaultCategory(detail), detail.epubFileName, "epub",
        )
        val destination = placed?.destination
        val installedCurrent = destination?.isFile == true &&
            detail.epubSizeBytes > 0L && destination.length() == detail.epubSizeBytes
        val installed = installedCurrent || vaultManualInstalled(
            detail.id,
            detail.slug,
            detail.epubFileName,
        )
        if (installed) {
            vaultManualRow?.let { markRowInstalled(it, detail.slug) }
            if (detail.epubFileName.isNotBlank()) {
                container.addView(TextView(this).apply {
                    text = detail.epubFileName
                    textSize = 14f
                    setTextColor(ContextCompat.getColor(this@DownloadCenterActivity, R.color.text_secondary))
                })
            }
        } else {
            val sizeText = if (detail.epubSizeBytes > 0L) {
                LibraryDownloadService.formatBytes(detail.epubSizeBytes)
            } else {
                getString(R.string.download_size_unknown)
            }
            val partialBytes = placed?.partial?.takeIf { it.isFile }?.length() ?: 0L
            val needed = if (detail.epubSizeBytes > 0L) {
                StorageCapacity.requiredNow(detail.epubSizeBytes, partialBytes)
            } else {
                0L
            }
            val tooBig = needed > 0L && needed > catalogUsableBytes()
            val button = vaultDownloadButton(
                getString(R.string.ia_download_button, sizeText),
                enabled = !tooBig,
            ) { startVaultDownload(detail) }
            button.alpha = if (tooBig) 0.45f else 1f
            container.addView(button)
        }
        endExpansionScrollLock()
    }

    private fun refreshVaultManualExpansion(detail: VaultPublicationDetail) {
        if (vaultManualContainer == null) return
        lifecycleScope.launch {
            val size = withContext(Dispatchers.IO) {
                runCatching { KiwixCatalog.headCheck(detail.epubUrl) }
                    .getOrNull()?.sizeBytes ?: detail.epubSizeBytes
            }
            if (isDestroyed) return@launch
            val refreshed = detail.copy(epubSizeBytes = size)
            vaultCurrentDetail = refreshed
            renderVaultManualExpansion(refreshed)
        }
    }

    private fun startVaultDownload(detail: VaultPublicationDetail) {
        if (LibraryDownloads.ui.value.running) {
            setStatus("A download is already running.", failed = true, succeeded = false)
            return
        }
        val category = vaultCategory(detail)
        val placed = LibraryPaths.place(
            storage.libraryDir, category, detail.epubFileName, "epub",
        )
        if (placed == null) {
            setStatus("That file name cannot be saved.", failed = true, succeeded = false)
            return
        }
        val partialBytes = placed.partial.takeIf { it.isFile }?.length() ?: 0L
        val requiredNow = StorageCapacity.requiredNow(detail.epubSizeBytes, partialBytes)
        val capacity = StorageCapacity.forDirectory(storage.libraryDir)
        if (detail.epubSizeBytes > 0L && (capacity == null || !capacity.canFit(requiredNow))) {
            setStatus(getString(R.string.wiki_state_insufficient), failed = true, succeeded = false)
            return
        }
        vaultCurrentDetail = detail
        LibraryDownloadService.start(
            context = this,
            identifier = detail.slug,
            fileName = detail.epubFileName,
            extension = "epub",
            category = category,
            url = detail.epubUrl,
            expectedBytes = detail.epubSizeBytes,
            sha256Url = detail.sha256Url,
            checkedDownload = true,
            validateZim = false,
        )
    }

    private fun collapseVaultManual() {
        beginExpansionScrollLock()
        vaultManualContainer?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        vaultManualContainer = null
        vaultManualRow = null
        vaultCurrentDetail = null
        endExpansionScrollLock()
    }

    private fun renderGutenbergCategories() {
        val rows = findViewById<LinearLayout>(R.id.gutenberg_category_rows) ?: return
        collapseGutenbergSublist()
        rows.removeAllViews()
        for (category in GutenbergEpubCatalog.categories) {
            val count = GutenbergEpubCatalog.booksIn(category).size
            val row = LayoutInflater.from(this).inflate(R.layout.item_download_row, rows, false)
            row.findViewById<TextView>(R.id.tv_row_title).text = category
            row.findViewById<TextView>(R.id.tv_row_detail).text = resources.getQuantityString(
                R.plurals.gutenberg_books_count, count, count,
            )
            row.setOnClickListener { onGutenbergCategoryTapped(category, row) }
            rows.addView(row)
        }
    }

    private fun onGutenbergCategoryTapped(category: String, row: View) {
        beginExpansionScrollLock(row)
        if (gutenbergSublistCategory == category && gutenbergSublistContainer != null) {
            collapseGutenbergSublist()
            endExpansionScrollLock()
            return
        }
        collapseGutenbergSublist()
        gutenbergSublistCategory = category
        val parent = row.parent as? android.view.ViewGroup
        if (parent == null) {
            endExpansionScrollLock()
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 4, 0, 4)
        }
        container.addView(vaultSectionHeader(category))
        for (book in GutenbergEpubCatalog.booksIn(category)) {
            container.addView(gutenbergBookRow(book))
        }
        parent.addView(container, parent.indexOfChild(row) + 1)
        gutenbergSublistContainer = container
        endExpansionScrollLock()
    }

    private fun gutenbergBookRow(book: GutenbergBook): View {
        val row = inflateRow(book.title, book.sizeLabel)
        row.tag = book
        paintGutenbergRow(row, book)
        if (row.isEnabled) {
            row.setOnClickListener { onGutenbergBookTapped(book, row) }
        }
        return row
    }

    private fun paintGutenbergRow(row: View, book: GutenbergBook) {
        val installed = gutenbergInstalled(book)
        val partialBytes = gutenbergPlaced(book)?.partial?.takeIf { it.isFile }?.length() ?: 0L
        val tooBig = !installed && labelExceedsUsable(book.sizeLabel, partialBytes)
        row.isEnabled = !tooBig
        row.alpha = if (tooBig) 0.45f else 1f
        if (tooBig) row.setOnClickListener(null)
        row.findViewById<TextView>(R.id.tv_row_detail)?.apply {
            text = if (installed) {
                "${getString(R.string.ia_installed_detail)} · ${book.sizeLabel}"
            } else {
                book.sizeLabel
            }
            setTextColor(
                ContextCompat.getColor(
                    this@DownloadCenterActivity,
                    if (installed) R.color.field_green else R.color.text_secondary,
                ),
            )
        }
    }

    private fun onGutenbergBookTapped(book: GutenbergBook, row: View) {
        beginExpansionScrollLock(row)
        if (gutenbergBookRow == row && gutenbergBookContainer != null) {
            collapseGutenbergBook()
            endExpansionScrollLock()
            return
        }
        collapseGutenbergBook()
        gutenbergBookRow = row
        gutenbergCurrentBook = book
        val parent = row.parent as? android.view.ViewGroup
        if (parent == null) {
            endExpansionScrollLock()
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 4, 0, 4)
        }
        parent.addView(container, parent.indexOfChild(row) + 1)
        gutenbergBookContainer = container
        renderGutenbergBookExpansion(book)
        endExpansionScrollLock()
    }

    private fun renderGutenbergBookExpansion(book: GutenbergBook) {
        val container = gutenbergBookContainer ?: return
        if (gutenbergCurrentBook?.ebookId != book.ebookId) return
        beginExpansionScrollLock()
        container.removeAllViews()
        clearGutenbergInlineViews()
        if (gutenbergInstalled(book)) {
            gutenbergBookRow?.let { paintGutenbergRow(it, book) }
            container.addView(TextView(this).apply {
                text = book.fileName
                textSize = 14f
                setTextColor(ContextCompat.getColor(this@DownloadCenterActivity, R.color.text_secondary))
            })
        } else {
            val note = TextView(this).apply {
                textSize = 14f
                visibility = View.GONE
            }
            val bar = gutenbergProgressBar()
            val partialBytes = gutenbergPlaced(book)?.partial?.takeIf { it.isFile }?.length() ?: 0L
            val tooBig = labelExceedsUsable(book.sizeLabel, partialBytes)
            val button = vaultDownloadButton("", enabled = !tooBig) {
                val state = LibraryDownloads.ui.value
                if (state.running && state.title == book.fileName) {
                    LibraryDownloadService.cancel(this@DownloadCenterActivity)
                } else {
                    startGutenbergDownload(book)
                }
            } as MaterialButton
            container.addView(note)
            container.addView(bar)
            button.alpha = if (tooBig) 0.45f else 1f
            container.addView(button)
            gutenbergInlineNote = note
            gutenbergProgressBar = bar
            gutenbergActionButton = button
            syncGutenbergInline(LibraryDownloads.ui.value)
        }
        endExpansionScrollLock()
    }

    private fun gutenbergProgressBar(): ProgressBar {
        val density = resources.displayMetrics.density
        return ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (8 * density).toInt()
                bottomMargin = (8 * density).toInt()
            }
            max = 1000
            minimumHeight = (8 * density).toInt()
            isIndeterminate = false
            val amber = ContextCompat.getColor(this@DownloadCenterActivity, R.color.amber_accent)
            val track = ContextCompat.getColor(this@DownloadCenterActivity, R.color.card_stroke)
            progressTintList = ColorStateList.valueOf(amber)
            progressBackgroundTintList = ColorStateList.valueOf(track)
            indeterminateTintList = ColorStateList.valueOf(amber)
        }
    }

    /** Progress for the open Gutenberg book. The screen-bottom bar stays hidden. */
    private fun syncGutenbergInline(state: DownloadUi) {
        val book = gutenbergCurrentBook ?: return
        val bar = gutenbergProgressBar ?: return
        val button = gutenbergActionButton ?: return
        val thisFile = state.title == book.fileName
        val runningThis = state.running && thisFile
        bar.isIndeterminate = runningThis && state.total <= 0L
        if (thisFile && state.total > 0L) {
            bar.max = 1000
            bar.progress = ((state.written.coerceAtLeast(0L) * 1000L) / state.total)
                .toInt()
                .coerceIn(0, 1000)
        } else if (!runningThis) {
            bar.isIndeterminate = false
            bar.progress = 0
        }
        val partialBytes = gutenbergPlaced(book)?.partial?.takeIf { it.isFile }?.length() ?: 0L
        val tooBig = labelExceedsUsable(book.sizeLabel, partialBytes)
        button.isEnabled = !tooBig && (runningThis || !state.running)
        button.alpha = if (tooBig) 0.45f else 1f
        button.text = when {
            runningThis -> getString(R.string.download_cancel)
            !state.running && partialBytes > 0L -> getString(R.string.download_resume)
            else -> getString(R.string.ia_download_button, book.sizeLabel)
        }
        val note = gutenbergInlineNote ?: return
        if (state.failed && !state.running && !state.succeeded && state.message.isNotBlank()) {
            note.visibility = View.VISIBLE
            note.text = state.message
            note.setTextColor(ContextCompat.getColor(this, R.color.red_accent))
        } else {
            note.visibility = View.GONE
        }
    }

    private fun clearGutenbergInlineViews() {
        gutenbergProgressBar = null
        gutenbergActionButton = null
        gutenbergInlineNote = null
    }

    private fun startGutenbergDownload(book: GutenbergBook) {
        if (LibraryDownloads.ui.value.running) {
            setStatus("A download is already running.", failed = true, succeeded = false)
            return
        }
        val category = GutenbergEpubCatalog.folderId(book.category)
        val placed = LibraryPaths.place(storage.libraryDir, category, book.fileName, "epub")
        if (placed == null) {
            setStatus("That file name cannot be saved.", failed = true, succeeded = false)
            return
        }
        if (placed.destination.isFile) {
            renderGutenbergBookExpansion(book)
            return
        }
        val capacity = StorageCapacity.forDirectory(storage.libraryDir)
        val labelBytes = FileSizeLabels.upperBoundBytes(book.sizeLabel)
        val partialBytes = placed.partial.takeIf { it.isFile }?.length() ?: 0L
        if (capacity == null || capacity.belowReserve ||
            (labelBytes > 0L && !capacity.canFit(StorageCapacity.requiredNow(labelBytes, partialBytes)))
        ) {
            setStatus(getString(R.string.wiki_state_insufficient), failed = true, succeeded = false)
            return
        }
        gutenbergCurrentBook = book
        LibraryDownloadService.start(
            context = this,
            identifier = book.ebookId,
            fileName = book.fileName,
            extension = "epub",
            category = category,
            url = book.url,
            expectedBytes = 0L,
            sha256Url = "",
            checkedDownload = false,
            validateZim = false,
        )
    }

    private fun gutenbergPlaced(book: GutenbergBook): LibraryPaths.Placed? {
        if (!this::storage.isInitialized) return null
        return LibraryPaths.place(
            storage.libraryDir,
            GutenbergEpubCatalog.folderId(book.category),
            book.fileName,
            "epub",
        )
    }

    private fun gutenbergInstalled(book: GutenbergBook): Boolean =
        gutenbergPlaced(book)?.destination?.isFile == true

    private fun refreshGutenbergInstalledLabels() {
        val container = gutenbergSublistContainer ?: return
        for (index in 0 until container.childCount) {
            val row = container.getChildAt(index)
            val book = row.tag as? GutenbergBook ?: continue
            if (gutenbergInstalled(book)) paintGutenbergRow(row, book)
        }
    }

    private fun collapseGutenbergBook() {
        beginExpansionScrollLock()
        gutenbergBookContainer?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        gutenbergBookContainer = null
        gutenbergBookRow = null
        gutenbergCurrentBook = null
        clearGutenbergInlineViews()
        endExpansionScrollLock()
    }

    private fun collapseGutenbergSublist() {
        beginExpansionScrollLock()
        collapseGutenbergBook()
        gutenbergSublistContainer?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        gutenbergSublistContainer = null
        gutenbergSublistCategory = null
        endExpansionScrollLock()
    }

    private fun collapseVaultSublist() {
        beginExpansionScrollLock()
        collapseVaultManual()
        vaultMoreRow = null
        vaultSublistContainer?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        vaultSublistContainer = null
        vaultSublistHeader = null
        vaultSublistCategory = null
        vaultSublistPage = 0
        vaultSublistShown = 0
        vaultSublistTotal = 0
        endExpansionScrollLock()
    }

    /**
     * An installed archive is unchecked and greyed so it cannot be selected
     * again. The next download then skips it.
     */
    private fun bindZimCheckbox(
        checkbox: CheckBox,
        installed: Boolean,
        selected: Boolean,
        enabled: Boolean,
        onChecked: (Boolean) -> Unit,
    ) {
        checkbox.setOnCheckedChangeListener(null)
        checkbox.isChecked = selected && !installed
        checkbox.isEnabled = enabled && !installed
        checkbox.alpha = if (installed) 0.45f else 1f
        checkbox.buttonTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, if (installed) R.color.text_secondary else R.color.amber_accent),
        )
        checkbox.setOnCheckedChangeListener { _, checked -> onChecked(checked) }
    }

    private fun wikiStateLabelRes(state: WikipediaTierState): Int = when (state) {
        WikipediaTierState.AVAILABLE -> R.string.wiki_state_available
        WikipediaTierState.INSUFFICIENT_STORAGE -> R.string.wiki_state_insufficient
        WikipediaTierState.ALREADY_INSTALLED -> R.string.wiki_state_installed
        WikipediaTierState.UPDATE_AVAILABLE -> R.string.wiki_state_update
        WikipediaTierState.DOWNLOADING -> R.string.wiki_state_downloading
        WikipediaTierState.FAILED -> R.string.wiki_state_failed
        WikipediaTierState.NOT_IN_CATALOG -> R.string.wiki_state_not_in_catalog
    }

    private fun reloadVaultInstalledIndex() {
        if (!this::storage.isInitialized) return
        val catalog = java.io.File(storage.libraryDir, "04_CATALOG/library_catalog.json")
        val entries = runCatching { LibraryCatalog.read(catalog) }.getOrDefault(emptyList())
        vaultInstalledIds = entries.mapNotNull { it.id.takeIf(String::isNotBlank) }.toSet()
        vaultInstalledFileNames = entries.mapNotNull { it.filename.takeIf(String::isNotBlank) }.toSet() +
            VaultInstalled.libraryFileNames(storage.libraryDir)
    }

    private fun vaultManualInstalled(publicationId: String, slug: String, epubFileName: String): Boolean =
        VaultInstalled.isInstalled(
            publicationId = publicationId,
            slug = slug,
            epubFileName = epubFileName,
            catalogIds = vaultInstalledIds,
            fileNames = vaultInstalledFileNames,
        )

    /** Puts Installed on each saved manual row. The dropdown no longer carries that word. */
    private fun refreshVaultInstalledLabels() {
        reloadVaultInstalledIndex()
        val container = vaultSublistContainer ?: return
        for (index in 0 until container.childCount) {
            val row = container.getChildAt(index)
            val manual = row.tag as? VaultManual ?: continue
            if (vaultManualInstalled(manual.id, manual.slug, "")) {
                markRowInstalled(row, manual.slug)
            }
        }
    }

    private fun markRowInstalled(row: View, identifier: String) {
        row.findViewById<TextView>(R.id.tv_row_detail)?.apply {
            text = getString(R.string.ia_installed_detail)
            setTextColor(ContextCompat.getColor(this@DownloadCenterActivity, R.color.field_green))
        }
    }

    private fun renderSelection() {
        val label = findViewById<TextView>(R.id.tv_selected_file)

        if (currentMode == ProviderMode.KIWIX_CATALOG) {
            val curatedCard = selectedCuratedCard()
            val curated = curatedCard?.resolved
            if (curated == null) {
                label.text = ""
                updateDownloadButton(LibraryDownloads.ui.value.running)
                return
            }
            val size = curatedSizeText(curated.entry.sizeLabel, curated.sizeBytes)
            val placed = LibraryPaths.place(
                storage.libraryDir,
                CuratedZimCatalog.folderId(curated.entry.category),
                curated.resolvedFileName,
                "zim",
            )
            val extra = when {
                placed?.partial?.exists() == true -> resumeText(placed.partial.length(), curated.sizeBytes)
                else -> getString(R.string.download_zim_note)
            }
            label.text = listOf(
                "${curated.entry.title} · ${curated.resolvedFileName} ($size)",
                extra,
            ).filter { it.isNotBlank() }.joinToString("\n")

            updateDownloadButton(LibraryDownloads.ui.value.running)
            return
        }

        label.text = ""
        updateDownloadButton(LibraryDownloads.ui.value.running)
    }

    private fun updateStorageInfoDisplay() {
        updateStorageInfoDisplay(StorageCapacity.forDirectory(storage.libraryDir))
    }

    private fun updateStorageInfoDisplay(capacity: com.example.arkmobile.storage.VolumeCapacity?) {
        val infoText = findViewById<TextView>(R.id.tv_storage_info) ?: return
        infoText.text = if (capacity == null) {
            getString(R.string.download_storage_info, "—")
        } else if (capacity.belowReserve) {
            getString(
                R.string.wiki_storage_below_reserve,
                LibraryDownloadService.formatBytes(capacity.totalBytes),
                LibraryDownloadService.formatBytes(capacity.availableBytes),
                LibraryDownloadService.formatBytes(capacity.reserveBytes),
            )
        } else {
            getString(
                R.string.wiki_storage_panel,
                LibraryDownloadService.formatBytes(capacity.totalBytes),
                LibraryDownloadService.formatBytes(capacity.availableBytes),
                LibraryDownloadService.formatBytes(capacity.reserveBytes),
                LibraryDownloadService.formatBytes(capacity.usableBytes),
            )
        }
    }

    private fun updateDownloadButton(running: Boolean) {
        val btn = findViewById<MaterialButton>(R.id.btn_download)
        if (currentMode == ProviderMode.KIWIX_CATALOG) {
            val curatedCard = selectedCuratedCard()
            val curatedReady = curatedCard?.state == WikipediaTierState.AVAILABLE ||
                curatedCard?.state == WikipediaTierState.UPDATE_AVAILABLE ||
                curatedCard?.state == WikipediaTierState.FAILED
            btn.isEnabled = curatedReady && !running
        } else {
            btn.isEnabled = false
        }
        btn.text = if (!running && selectedPartialBytes() > 0L) {
            getString(R.string.download_resume)
        } else {
            getString(R.string.download_start)
        }
    }

    private fun selectedPartialBytes(): Long {
        val placed = when (currentMode) {
            ProviderMode.KIWIX_CATALOG -> {
                val curated = selectedCuratedCard()
                val fileName = curated?.resolved?.resolvedFileName
                if (curated != null && fileName != null) {
                    LibraryPaths.place(
                        storage.libraryDir,
                        CuratedZimCatalog.folderId(curated.entry.category),
                        fileName,
                        "zim",
                    )
                } else {
                    null
                }
            }
            ProviderMode.FIELD_MANUAL_VAULT -> null
            ProviderMode.GUTENBERG_EPUB -> null
            ProviderMode.SURVIVAL_CODEX,
            ProviderMode.READINESS_LIBRARY,
            ProviderMode.SURVIVAL_UNIVERSITY -> null
        }
        return placed?.partial?.takeIf { it.isFile }?.length() ?: 0L
    }

    private fun resumeText(partialBytes: Long, totalBytes: Long): String {
        val total = if (totalBytes > 0L) {
            LibraryDownloadService.formatBytes(totalBytes)
        } else {
            getString(R.string.download_size_unknown)
        }
        return getString(
            R.string.download_resume_format,
            LibraryDownloadService.formatBytes(partialBytes),
            total,
        )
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
        if (currentMode != ProviderMode.KIWIX_CATALOG) return
        if (LibraryDownloads.ui.value.running) {
            setStatus("A download is already running.", failed = true, succeeded = false)
            return
        }

        if (currentMode == ProviderMode.KIWIX_CATALOG) {
            val curatedEntries = CuratedZimCatalog.withoutInstalled(
                curatedSelection.ifEmpty { listOfNotNull(selectedCurated) },
                curatedCards,
            )
            if (curatedEntries.isEmpty()) {
                setStatus("Nothing selected.", failed = true, succeeded = false)
                return
            }
            // The list is assumed accurate: download even if the background
            // size/SHA check has not resolved a row yet. The service does the
            // final HEAD, size and libzim validation.
            val specs = mutableListOf<CuratedSpec>()
            var totalRequired = 0L
            for (curatedEntry in curatedEntries) {
                val resolved = curatedResolved.firstOrNull { it.entry == curatedEntry }
                val fileName = resolved?.resolvedFileName ?: curatedEntry.fileName
                val url = resolved?.resolvedUrl ?: curatedEntry.url
                val sizeBytes = resolved?.sizeBytes ?: 0L
                val sha256Url = resolved?.sha256Url.orEmpty()
                val category = CuratedZimCatalog.folderId(curatedEntry.category)
                val placed = LibraryPaths.place(storage.libraryDir, category, fileName, "zim")
                if (placed == null) {
                    setStatus("That file name cannot be saved.", failed = true, succeeded = false)
                    return
                }
                totalRequired += StorageCapacity.requiredNow(
                    sizeBytes,
                    placed.partial.takeIf { it.isFile }?.length() ?: 0L,
                )
                specs += CuratedSpec(curatedEntry, fileName, url, sizeBytes, sha256Url, category)
            }
            val capacity = StorageCapacity.forDirectory(storage.libraryDir)
            if (specs.any { it.sizeBytes > 0L } && (capacity == null || !capacity.canFit(totalRequired))) {
                renderCuratedCatalog()
                setStatus(getString(R.string.wiki_state_insufficient), failed = true, succeeded = false)
                return
            }
            WikipediaDownloadQueue.init(
                java.io.File(storage.libraryDir, "04_CATALOG/wikipedia_downloads.json"),
            )
            // Queue the whole selection; each transfer starts when the
            // previous one finishes (see the download ui collector).
            pendingCurated.clear()
            pendingCurated.addAll(specs)
            startNextCurated()
            renderCuratedCatalog()
            return
        }
    }

    private fun renderProgress(state: DownloadUi) {
        val gutenberg = currentMode == ProviderMode.GUTENBERG_EPUB
        val topic = isTopicProvider()
        val inlineFile = gutenberg || topic
        val status = findViewById<TextView>(R.id.tv_download_status)
        status.text = state.message
        val color = when {
            state.succeeded -> R.color.field_green
            state.failed -> R.color.red_accent
            else -> R.color.amber_accent
        }
        status.setTextColor(ContextCompat.getColor(this, color))
        val bar = findViewById<ProgressBar>(R.id.progress_download)
        // Gutenberg and the topic providers keep progress on the open file.
        val inlineOpen = if (gutenberg) gutenbergBookContainer != null else topicFileContainer != null
        val showBottomStatus = !inlineFile ||
            (state.failed && !state.running && !inlineOpen)
        status.visibility = if (showBottomStatus) View.VISIBLE else View.GONE
        bar.visibility = if (inlineFile) View.GONE else View.VISIBLE
        if (!inlineFile) {
            bar.isIndeterminate = state.running && state.total <= 0L
            if (state.total > 0L) {
                bar.max = 1000
                bar.progress = ((state.written.coerceAtLeast(0L) * 1000L) / state.total).toInt().coerceIn(0, 1000)
            } else if (!state.running) {
                bar.progress = if (state.succeeded) 1000 else 0
            }
        }
        findViewById<View>(R.id.btn_cancel_download).visibility =
            if (state.running && !inlineFile) View.VISIBLE else View.GONE
        if (gutenberg) syncGutenbergInline(state)
        if (topic) syncTopicInline(state)
        updateDownloadButton(state.running)
        if (state.succeeded) {
            showCategoryFiles()
            updateStorageInfoDisplay()
            renderCuratedCatalog()
            refreshVaultInstalledLabels()
            vaultCurrentDetail?.let { refreshVaultManualExpansion(it) }
            refreshGutenbergInstalledLabels()
            gutenbergCurrentBook?.let { renderGutenbergBookExpansion(it) }
            refreshTopicInstalledLabels()
            topicCurrent?.let { renderTopicFileExpansion(it) }
        } else if (state.failed && !state.running) {
            renderCuratedCatalog()
            gutenbergCurrentBook?.let { renderGutenbergBookExpansion(it) }
            topicCurrent?.let { renderTopicFileExpansion(it) }
        }
    }

    private fun showCategoryFiles() {
        // Saved files live in My Library. This screen does not repeat a
        // "Files in Other Interests" or "nothing selected" caption.
        findViewById<TextView>(R.id.tv_category_files_label)?.apply {
            text = ""
            visibility = View.GONE
        }
        findViewById<LinearLayout>(R.id.category_file_rows)?.apply {
            removeAllViews()
            visibility = View.GONE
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

    private fun vaultCategory(detail: VaultPublicationDetail): String =
        categoryFor("${detail.heading} ${detail.slug}", detail.epubFileName)

    /** Title metadata is short, so use the lower-confidence metadata classifier. */
    private fun categoryFor(title: String, fileName: String): String =
        LibraryContentAnalyzer.classifyMetadata(fileName, title) ?: LibraryPaths.OTHER_INTERESTS

    private fun applyWindow() {
        ScreenDisplay.apply(
            window,
            SettingsManager(this),
            redFilterActive,
            ContextCompat.getColor(this, R.color.bg_dark),
        )
    }

    private fun loadTopicCatalog(force: Boolean) {
        val mode = currentMode
        if (!isTopicProvider(mode)) return
        if (force) {
            topicJob?.cancel()
            topicGeneration++
        } else if (topicJob?.isActive == true) {
            return
        }
        val generation = topicGeneration
        val libraryDir = storage.libraryDir
        topicLoading = true
        updateLoadingIndicator()
        topicJob = lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                when (mode) {
                    ProviderMode.SURVIVAL_CODEX -> SurvivalCodexCatalog.load(libraryDir, force)
                    ProviderMode.READINESS_LIBRARY -> ReadinessLibraryCatalog.load(libraryDir, force)
                    ProviderMode.SURVIVAL_UNIVERSITY -> SurvivalUniversityCatalog.load(libraryDir, force)
                    else -> TopicCatalog.EMPTY
                }
            }
            if (isDestroyed || generation != topicGeneration || currentMode != mode) return@launch
            topicCatalog = loaded
            topicLoading = false
            if (loaded.files.isEmpty()) {
                setStatus(getString(R.string.topic_catalog_empty), failed = true, succeeded = false)
            } else {
                setStatus(providerLabel(mode), failed = false, succeeded = false)
            }
            renderTopicCategories()
            updateLoadingIndicator()
        }
    }

    private fun renderTopicCategories() {
        val rows = findViewById<LinearLayout>(R.id.topic_category_rows) ?: return
        collapseTopicSublist()
        rows.removeAllViews()
        for (topic in topicCatalog.topics) {
            val count = topicCatalog.filesIn(topic).size
            val row = LayoutInflater.from(this).inflate(R.layout.item_download_row, rows, false)
            row.findViewById<TextView>(R.id.tv_row_title).text = topic
            row.findViewById<TextView>(R.id.tv_row_detail).text = resources.getQuantityString(
                R.plurals.topic_files_count, count, count,
            )
            row.setOnClickListener { onTopicTapped(topic, row) }
            rows.addView(row)
        }
    }

    private fun onTopicTapped(topic: String, row: View) {
        beginExpansionScrollLock(row)
        if (topicOpen == topic && topicSublist != null) {
            collapseTopicSublist()
            endExpansionScrollLock()
            return
        }
        collapseTopicSublist()
        topicOpen = topic
        val parent = row.parent as? android.view.ViewGroup
        if (parent == null) {
            endExpansionScrollLock()
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 4, 0, 4)
        }
        parent.addView(container, parent.indexOfChild(row) + 1)
        topicSublist = container
        populateTopicFiles(container, topic, append = false)
        endExpansionScrollLock()
    }

    private fun populateTopicFiles(container: LinearLayout, topic: String, append: Boolean) {
        val files = topicCatalog.filesIn(topic)
        if (!append) {
            container.removeAllViews()
            container.addView(vaultSectionHeader(topic))
            topicShown = 0
            topicMoreRow = null
        } else {
            topicMoreRow?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
            topicMoreRow = null
        }
        val end = (topicShown + TOPIC_PAGE).coerceAtMost(files.size)
        for (index in topicShown until end) {
            container.addView(topicFileRow(files[index]))
        }
        topicShown = end
        if (topicShown < files.size) {
            val more = inflateRow(getString(R.string.vault_load_more), "")
            more.setOnClickListener {
                if (topicOpen == topic) populateTopicFiles(container, topic, append = true)
            }
            container.addView(more)
            topicMoreRow = more
        }
    }

    private fun topicFileRow(file: TopicFile): View {
        val row = inflateRow(file.title, topicSizeText(file))
        row.tag = file
        paintTopicRow(row, file)
        if (row.isEnabled) {
            row.setOnClickListener { onTopicFileTapped(file, row) }
        }
        return row
    }

    private fun paintTopicRow(row: View, file: TopicFile) {
        val installed = topicInstalled(file)
        val partialBytes = topicPlaced(file)?.partial?.takeIf { it.isFile }?.length() ?: 0L
        val tooBig = !installed && topicExceedsUsable(file, partialBytes)
        row.isEnabled = !tooBig
        row.alpha = if (tooBig) 0.45f else 1f
        if (tooBig) row.setOnClickListener(null)
        val size = topicSizeText(file)
        row.findViewById<TextView>(R.id.tv_row_detail)?.apply {
            text = if (installed) {
                "${getString(R.string.ia_installed_detail)} · $size"
            } else {
                size
            }
            setTextColor(
                ContextCompat.getColor(
                    this@DownloadCenterActivity,
                    if (installed) R.color.field_green else R.color.text_secondary,
                ),
            )
        }
    }

    private fun topicSizeText(file: TopicFile): String =
        file.sizeLabel.ifBlank { file.extension.uppercase() }

    private fun onTopicFileTapped(file: TopicFile, row: View) {
        beginExpansionScrollLock(row)
        if (topicFileRow == row && topicFileContainer != null) {
            collapseTopicFile()
            endExpansionScrollLock()
            return
        }
        collapseTopicFile()
        topicFileRow = row
        topicCurrent = file
        val parent = row.parent as? android.view.ViewGroup
        if (parent == null) {
            endExpansionScrollLock()
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 4, 0, 4)
        }
        parent.addView(container, parent.indexOfChild(row) + 1)
        topicFileContainer = container
        renderTopicFileExpansion(file)
        endExpansionScrollLock()
    }

    private fun renderTopicFileExpansion(file: TopicFile) {
        val container = topicFileContainer ?: return
        if (topicCurrent?.id != file.id) return
        beginExpansionScrollLock()
        container.removeAllViews()
        clearTopicInlineViews()
        val shown = topicCurrent ?: file
        if (topicInstalled(shown)) {
            topicFileRow?.let { paintTopicRow(it, shown) }
            container.addView(TextView(this).apply {
                text = shown.fileName
                textSize = 14f
                setTextColor(ContextCompat.getColor(this@DownloadCenterActivity, R.color.text_secondary))
            })
        } else {
            val note = TextView(this).apply {
                textSize = 14f
                visibility = View.GONE
            }
            val bar = gutenbergProgressBar()
            val partialBytes = topicPlaced(shown)?.partial?.takeIf { it.isFile }?.length() ?: 0L
            val tooBig = topicExceedsUsable(shown, partialBytes)
            val button = vaultDownloadButton("", enabled = !tooBig && !topicResolving) {
                val state = LibraryDownloads.ui.value
                if (state.running && state.title == shown.fileName) {
                    LibraryDownloadService.cancel(this@DownloadCenterActivity)
                } else {
                    startTopicDownload(shown)
                }
            } as MaterialButton
            container.addView(note)
            container.addView(bar)
            button.alpha = if (tooBig) 0.45f else 1f
            container.addView(button)
            topicInlineNote = note
            topicProgressBar = bar
            topicActionButton = button
            syncTopicInline(LibraryDownloads.ui.value)
        }
        endExpansionScrollLock()
    }

    private fun syncTopicInline(state: DownloadUi) {
        val file = topicCurrent ?: return
        val bar = topicProgressBar ?: return
        val button = topicActionButton ?: return
        val thisFile = state.title == file.fileName
        val runningThis = state.running && thisFile
        bar.isIndeterminate = runningThis && state.total <= 0L
        if (thisFile && state.total > 0L) {
            bar.max = 1000
            bar.progress = ((state.written.coerceAtLeast(0L) * 1000L) / state.total)
                .toInt()
                .coerceIn(0, 1000)
        } else if (!runningThis) {
            bar.isIndeterminate = false
            bar.progress = 0
        }
        val partialBytes = topicPlaced(file)?.partial?.takeIf { it.isFile }?.length() ?: 0L
        val tooBig = topicExceedsUsable(file, partialBytes)
        button.isEnabled = !tooBig && !topicResolving && (runningThis || !state.running)
        button.alpha = if (tooBig) 0.45f else 1f
        button.text = when {
            topicResolving -> getString(R.string.topic_finding_file)
            runningThis -> getString(R.string.download_cancel)
            !state.running && partialBytes > 0L -> getString(R.string.download_resume)
            else -> getString(R.string.ia_download_button, topicSizeText(file))
        }
        val note = topicInlineNote ?: return
        if (state.failed && !state.running && !state.succeeded && state.message.isNotBlank()) {
            note.visibility = View.VISIBLE
            note.text = state.message
            note.setTextColor(ContextCompat.getColor(this, R.color.red_accent))
        } else {
            note.visibility = View.GONE
        }
    }

    private fun clearTopicInlineViews() {
        topicProgressBar = null
        topicActionButton = null
        topicInlineNote = null
    }

    private fun startTopicDownload(file: TopicFile) {
        if (LibraryDownloads.ui.value.running || topicResolving) {
            setStatus("A download is already running.", failed = true, succeeded = false)
            return
        }
        if (file.needsResolve) {
            topicResolving = true
            syncTopicInline(LibraryDownloads.ui.value)
            val generation = topicGeneration
            lifecycleScope.launch {
                val resolved = withContext(Dispatchers.IO) {
                    runCatching {
                        val page = TopicCatalogHttp.get(
                            file.url,
                            "text/html,application/xhtml+xml",
                        )
                        SurvivalCodexCatalog.fileFromDocument(page)
                    }.getOrNull()
                }
                topicResolving = false
                if (isDestroyed || generation != topicGeneration || topicCurrent?.id != file.id) return@launch
                if (resolved == null) {
                    setStatus(getString(R.string.topic_file_missing), failed = true, succeeded = false)
                    syncTopicInline(LibraryDownloads.ui.value)
                    return@launch
                }
                val ready = file.copy(
                    url = resolved.first,
                    extension = resolved.second,
                    needsResolve = false,
                )
                topicCurrent = ready
                launchTopicTransfer(ready)
            }
            return
        }
        launchTopicTransfer(file)
    }

    private fun launchTopicTransfer(file: TopicFile) {
        if (LibraryDownloads.ui.value.running) {
            setStatus("A download is already running.", failed = true, succeeded = false)
            return
        }
        val placed = LibraryPaths.place(storage.libraryDir, file.folderId, file.fileName, file.extension)
        if (placed == null) {
            setStatus("That file name cannot be saved.", failed = true, succeeded = false)
            return
        }
        if (placed.destination.isFile) {
            renderTopicFileExpansion(file)
            return
        }
        val capacity = StorageCapacity.forDirectory(storage.libraryDir)
        val full = if (file.exactSizeBytes > 0L) {
            file.exactSizeBytes
        } else {
            FileSizeLabels.upperBoundBytes(file.sizeLabel)
        }
        val partialBytes = placed.partial.takeIf { it.isFile }?.length() ?: 0L
        if (capacity == null || capacity.belowReserve ||
            (full > 0L && !capacity.canFit(StorageCapacity.requiredNow(full, partialBytes)))
        ) {
            setStatus(getString(R.string.wiki_state_insufficient), failed = true, succeeded = false)
            return
        }
        topicCurrent = file
        LibraryDownloadService.start(
            context = this,
            identifier = file.id,
            fileName = file.fileName,
            extension = file.extension,
            category = file.folderId,
            url = file.url,
            // 0 means the provider gave no exact byte count; ArchiveTransfer
            // then uses the HTTP Content-Length as the authoritative size.
            expectedBytes = file.exactSizeBytes,
            sha256Url = "",
            checkedDownload = false,
            validateZim = false,
        )
    }

    private fun topicPlaced(file: TopicFile): LibraryPaths.Placed? {
        if (!this::storage.isInitialized) return null
        return LibraryPaths.place(storage.libraryDir, file.folderId, file.fileName, file.extension)
    }

    private fun topicInstalled(file: TopicFile): Boolean =
        topicPlaced(file)?.destination?.isFile == true

    private fun refreshTopicInstalledLabels() {
        val container = topicSublist ?: return
        for (index in 0 until container.childCount) {
            val row = container.getChildAt(index)
            val file = row.tag as? TopicFile ?: continue
            if (topicInstalled(file)) paintTopicRow(row, file)
        }
    }

    private fun collapseTopicFile() {
        beginExpansionScrollLock()
        topicFileContainer?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        topicFileContainer = null
        topicFileRow = null
        topicCurrent = null
        topicResolving = false
        clearTopicInlineViews()
        endExpansionScrollLock()
    }

    private fun collapseTopicSublist() {
        beginExpansionScrollLock()
        collapseTopicFile()
        topicMoreRow = null
        topicSublist?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        topicSublist = null
        topicOpen = null
        topicShown = 0
        endExpansionScrollLock()
    }

    companion object {
        private const val TOPIC_PAGE = 40
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, redFilterActive: Boolean): Intent {
            return Intent(context, DownloadCenterActivity::class.java)
                .putExtra(EXTRA_RED_FILTER_ACTIVE, redFilterActive)
        }
    }
}
