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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.R
import com.example.arkmobile.storage.StorageCapacity
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadCenterActivity : AppCompatActivity() {

    enum class ProviderMode {
        INTERNET_ARCHIVE,
        KIWIX_CATALOG,
        FIELD_MANUAL_VAULT,
    }

    private var currentMode = ProviderMode.KIWIX_CATALOG
    private var redFilterActive = false

    // Internet Archive state
    private var archiveItem: ArchiveItem? = null
    private var selectedFile: ArchiveFile? = null
    private var fileRows: List<Pair<ArchiveFile, View>> = emptyList()

    // IA inline dropdown expansion (hits under the tapped title, files under the tapped hit)
    private var iaExpandedEntry: CuratedInternetArchiveEntry? = null
    private var iaTargetRow: View? = null
    private var iaHitRow: View? = null
    private var iaHitsContainer: LinearLayout? = null
    private var iaHitsHeader: TextView? = null
    private var iaFilesContainer: LinearLayout? = null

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

    /** Prefetched IA item metadata, keyed by identifier (top hits first). */
    private val iaItemCache = java.util.concurrent.ConcurrentHashMap<String, LookupResult.Item>()

    // Sequential bulk download of every storable file of one IA item.
    private val iaBulkPending = ArrayDeque<Pair<ArchiveItem, ArchiveFile>>()
    private var iaBulkActive = false
    private var iaBulkDoneCount = 0

    // Field Manual Vault state (categories -> manuals -> PDF download)
    private var vaultCountsLoaded = false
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

    // Curated ZIM library state (replaces generic catalog search in Kiwix mode)
    private var curatedResolved: List<ResolvedCurated> = emptyList()
    private var curatedCards: List<CuratedCard> = emptyList()
    private var selectedCurated: CuratedZim? = null
    // Multi-select for the curated ZIM list: each checked entry is downloaded.
    private val curatedSelection = LinkedHashSet<CuratedZim>()
    private var curatedLoaded = false
    private var curatedJob: Job? = null

    // Offline Wikipedia (English) tier state
    private var wikiTierEntries: Map<WikipediaTier, KiwixEntry> = emptyMap()
    private var wikiTierCards: List<WikipediaTierCard> = emptyList()
    private var selectedTier: WikipediaTier? = null
    private var wikiLookupJob: Job? = null

    private var lookupJob: Job? = null

    // Unified library-loading indicator state for both providers.
    private var iaSearchLoading = false
    private var iaItemLoading = false
    private var kiwixCuratedLoading = false
    private var kiwixTierLoading = false

    private fun updateLoadingIndicator() {
        val bar = findViewById<View>(R.id.progress_loading) ?: return
        val loading = when (currentMode) {
            ProviderMode.KIWIX_CATALOG -> kiwixCuratedLoading || kiwixTierLoading
            ProviderMode.INTERNET_ARCHIVE -> iaSearchLoading || iaItemLoading
            ProviderMode.FIELD_MANUAL_VAULT -> vaultLoadingCount > 0
        }
        // The loading label sits with the bar at the top of the screen for
        // the Internet Archive and Kiwix, so any main-screen load is visible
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
        findViewById<View>(R.id.btn_lookup).setOnClickListener { lookup() }
        findViewById<View>(R.id.btn_download).setOnClickListener { beginDownload() }
        findViewById<View>(R.id.btn_cancel_download).setOnClickListener {
            LibraryDownloadService.cancel(this)
        }
        findViewById<View>(R.id.btn_refresh_catalog).setOnClickListener {
            if (currentMode == ProviderMode.KIWIX_CATALOG) {
                loadCuratedCatalog(forceRefresh = true)
                loadWikipediaTiers(forceRefresh = true)
            }
        }
        findViewById<EditText>(R.id.et_archive_query).setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                lookup()
                true
            } else {
                false
            }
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
                renderWikipediaTiers()
                renderCuratedCatalog()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyWindow()
        showCategoryFiles()
        updateStorageInfoDisplay()
        renderWikipediaTiers()
        renderCuratedCatalog()
        updateLoadingIndicator()
    }

    private fun setupProviderSpinner() {
        val providers = listOf(
            getString(R.string.download_provider_kiwix),
            getString(R.string.download_provider_vault),
            getString(R.string.download_provider_archive),
        )
        val adapter = ArrayAdapter(this, R.layout.item_category_spinner, R.id.tv_category_name, providers)
        adapter.setDropDownViewResource(R.layout.item_category_dropdown)
        val spinner = findViewById<Spinner>(R.id.spinner_provider)
        spinner.adapter = adapter
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val newMode = when (position) {
                    0 -> ProviderMode.KIWIX_CATALOG
                    1 -> ProviderMode.FIELD_MANUAL_VAULT
                    else -> ProviderMode.INTERNET_ARCHIVE
                }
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

    /**
     * The Review-files listing and the global Download button belong to the
     * Internet Archive and Kiwix providers only. Field Manual Vault (and any
     * future provider) does not show them; per-item/per-manual buttons are
     * used there instead.
     */
    private fun setReviewAndDownloadVisible(visible: Boolean) {
        val value = if (visible) View.VISIBLE else View.GONE
        findViewById<View>(R.id.tv_category_files_label)?.visibility = value
        findViewById<View>(R.id.category_file_rows)?.visibility = value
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
        val queryLabel = findViewById<TextView>(R.id.tv_query_label)
        val queryInput = findViewById<EditText>(R.id.et_archive_query)
        val lookupBtn = findViewById<View>(R.id.btn_lookup)
        val refreshBtn = findViewById<View>(R.id.btn_refresh_catalog)

        archiveItem = null
        selectedFile = null
        selectedCurated = null
        curatedSelection.clear()
        fileRows = emptyList()
        iaBulkPending.clear()
        iaBulkActive = false
        collapseIaExpansion()
        collapseVaultSublist()
        findViewById<LinearLayout>(R.id.download_rows).removeAllViews()
        findViewById<TextView>(R.id.tv_results_label).text = ""

        findViewById<View>(R.id.layout_wikipedia_tiers).visibility =
            if (currentMode == ProviderMode.KIWIX_CATALOG) View.VISIBLE else View.GONE
        if (currentMode == ProviderMode.KIWIX_CATALOG) {
            // No catalog search in Kiwix mode: the curated library replaces it.
            queryLabel.visibility = View.GONE
            queryInput.visibility = View.GONE
            lookupBtn.visibility = View.GONE
            findViewById<View>(R.id.layout_curated_ia).visibility = View.GONE
            findViewById<View>(R.id.layout_field_manual_vault).visibility = View.GONE
            findViewById<View>(R.id.download_rows).visibility = View.GONE
            findViewById<View>(R.id.tv_results_label).visibility = View.GONE
            refreshBtn.visibility = View.VISIBLE
            setReviewAndDownloadVisible(true)
            setStatus("Offline Wikipedia and the curated ZIM library.", failed = false, succeeded = false)
            loadCuratedCatalog(forceRefresh = false)
            loadWikipediaTiers(forceRefresh = false)
            renderWikipediaTiers()
            renderCuratedCatalog()
        } else if (currentMode == ProviderMode.FIELD_MANUAL_VAULT) {
            selectedTier = null
            queryLabel.visibility = View.GONE
            queryInput.visibility = View.GONE
            lookupBtn.visibility = View.GONE
            findViewById<View>(R.id.layout_curated_ia).visibility = View.GONE
            findViewById<View>(R.id.layout_field_manual_vault).visibility = View.VISIBLE
            findViewById<View>(R.id.download_rows).visibility = View.GONE
            findViewById<View>(R.id.tv_results_label).visibility = View.GONE
            refreshBtn.visibility = View.GONE
            setReviewAndDownloadVisible(false)
            setStatus(getString(R.string.download_provider_vault), failed = false, succeeded = false)
            renderVaultCategories()
            loadVaultCounts()
        } else {
            selectedTier = null
            // No free-form search in IA mode either: the curated list
            // (tapping an entry runs its search) replaces it.
            queryLabel.visibility = View.GONE
            queryInput.visibility = View.GONE
            lookupBtn.visibility = View.GONE
            findViewById<View>(R.id.layout_curated_ia).visibility = View.VISIBLE
            findViewById<View>(R.id.layout_field_manual_vault).visibility = View.GONE
            // IA results/files now expand inline under the tapped row.
            findViewById<View>(R.id.download_rows).visibility = View.GONE
            findViewById<View>(R.id.tv_results_label).visibility = View.GONE
            refreshBtn.visibility = View.GONE
            setReviewAndDownloadVisible(true)
            renderIaCuratedList()
                setStatus("Choose a title from the Internet Archive library.", failed = false, succeeded = false)
        }
        updateLoadingIndicator()
        renderSelection()
    }

    private fun lookup() {
        // Kiwix mode has no search tool; lookup serves Internet Archive only.
        lookupInternetArchive()
    }

    private fun lookupInternetArchive() {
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
        iaSearchLoading = true
        updateLoadingIndicator()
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
                iaSearchLoading = false
                if (!isDestroyed) {
                    lookupButton.isEnabled = true
                    lookupButton.text = getString(R.string.download_lookup)
                    updateLoadingIndicator()
                }
            }
        }
    }

    private fun loadWikipediaTiers(forceRefresh: Boolean) {
        if (wikiLookupJob?.isActive == true) return
        kiwixTierLoading = true
        updateLoadingIndicator()
        wikiLookupJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                KiwixCatalog.fetchEntries(
                    context = this@DownloadCenterActivity,
                    query = "",
                    category = WikipediaTiers.CATALOG_CATEGORY,
                    language = WikipediaTiers.LANGUAGE_ENG,
                    start = 0,
                    count = KiwixCatalog.DEFAULT_PAGE_SIZE * 2,
                    forceRefresh = forceRefresh,
                )
            }
            if (isDestroyed) return@launch
            if (result is KiwixResult.Success) {
                wikiTierEntries = WikipediaTiers.resolve(result.feed.entries)
            }
            renderWikipediaTiers()
            kiwixTierLoading = false
            updateLoadingIndicator()
        }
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
        if (curatedJob?.isActive == true) return
        if (curatedLoaded && !forceRefresh) {
            renderCuratedCatalog()
            return
        }
        setStatus(getString(R.string.curated_loading), failed = false, succeeded = false)
        kiwixCuratedLoading = true
        updateLoadingIndicator()
        curatedJob = lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                val indexes = CuratedZimCatalog.folders().associateWith { folder ->
                    runCatching { KiwixCatalog.httpGet(CuratedZimCatalog.indexUrl(folder)) }.getOrNull()
                }
                CuratedZimCatalog.zimEntries.map { entry ->
                    val url = CuratedZimCatalog.newestUrlFor(entry, indexes[entry.folder])
                    val fileName = url.substringAfterLast('/')
                    val size = runCatching { KiwixCatalog.headCheck(url) }
                        .getOrNull()?.sizeBytes ?: 0L
                    val sha = if (runCatching { KiwixCatalog.headCheck("$url.sha256") }.isSuccess) {
                        "$url.sha256"
                    } else {
                        ""
                    }
                    ResolvedCurated(entry, fileName, url, size, sha)
                }
            }
            if (isDestroyed) return@launch
            curatedResolved = resolved
            curatedLoaded = true
            setStatus("Offline Wikipedia and the curated ZIM library.", failed = false, succeeded = false)
            renderCuratedCatalog()
            kiwixCuratedLoading = false
            updateLoadingIndicator()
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
                partialBytesForFile = { partialBytesForTierFile(it) },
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
        // Keep the selection while the list is still curating; clear it only
        // when the entry disappeared from the catalog.
        curatedSelection.retainAll { entry -> cards.any { it.entry == entry } }
        if (selectedCurated != null && cards.none { it.entry == selectedCurated }) {
            selectedCurated = curatedSelection.lastOrNull()
        }
        rows.removeAllViews()
        for (card in cards) {
            rows.addView(curatedRow(card, rows))
        }
        val summary = findViewById<TextView>(R.id.tv_curated_selected_summary)
        val selectedCard = selectedCurated?.let { entry -> cards.firstOrNull { it.entry == entry } }
        summary.text = if (selectedCard == null || selectedCard.resolved == null) {
            getString(R.string.curated_no_selection)
        } else {
            val required = selectedCard.requiredNowBytes
            val remaining = when {
                required == Long.MAX_VALUE || capacity == null -> "—"
                else -> LibraryDownloadService.formatBytes((capacity.usableBytes - required).coerceAtLeast(0L))
            }
            getString(
                R.string.wiki_selected_summary,
                selectedCard.entry.title,
                if (selectedCard.resolved.sizeBytes > 0L) {
                    LibraryDownloadService.formatBytes(selectedCard.resolved.sizeBytes)
                } else {
                    getString(R.string.download_size_unknown)
                },
                remaining,
            )
        }
        updateDownloadButton(LibraryDownloads.ui.value.running)
    }

    private fun curatedRow(card: CuratedCard, parent: android.view.ViewGroup): View {
        val row = LayoutInflater.from(this).inflate(R.layout.item_wikipedia_tier, parent, false)
        val title = row.findViewById<TextView>(R.id.tv_wiki_tier_title)
        val detail = row.findViewById<TextView>(R.id.tv_wiki_tier_detail)
        val state = row.findViewById<TextView>(R.id.tv_wiki_tier_state)
        val checkbox = row.findViewById<CheckBox>(R.id.cb_wiki_tier)
        val resolved = card.resolved
        val sizeText = if (resolved != null && resolved.sizeBytes > 0L) {
            LibraryDownloadService.formatBytes(resolved.sizeBytes)
        } else {
            getString(R.string.download_size_unknown)
        }
        val dateText = resolved?.let { WikipediaTiers.dateOfFileName(it.resolvedFileName) }.orEmpty()
        title.text = listOf(card.entry.title, sizeText, dateText)
            .filter { it.isNotBlank() }.joinToString(" · ")
        detail.text = listOf(
            resolved?.resolvedFileName ?: card.entry.fileName,
            card.reason,
        ).joinToString("\n")
        // The curated list is trusted: a row is selectable as soon as it is
        // shown, even while the background size/SHA check is still running.
        val selectable = card.state != WikipediaTierState.ALREADY_INSTALLED &&
            card.state != WikipediaTierState.DOWNLOADING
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
        checkbox.setOnCheckedChangeListener(null)
        checkbox.isChecked = card.entry in curatedSelection
        checkbox.isEnabled = selectable
        checkbox.setOnCheckedChangeListener { _, checked -> onCuratedChecked(card.entry, checked) }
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
            selectedTier = null
            renderSelection()
        } else {
            curatedSelection -= entry
        }
        selectedCurated = curatedSelection.lastOrNull()
        renderCuratedCatalog()
        renderWikipediaTiers()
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

    private fun renderIaCuratedList() {
        val rows = findViewById<LinearLayout>(R.id.ia_curated_rows) ?: return
        collapseIaExpansion()
        rows.removeAllViews()
        for (entry in CuratedInternetArchiveCatalog.entries) {
            val row = LayoutInflater.from(this).inflate(R.layout.item_download_row, rows, false)
            row.findViewById<TextView>(R.id.tv_row_title).text = entry.title
            row.findViewById<TextView>(R.id.tv_row_detail).text = entry.query
            row.setOnClickListener { runIaCuratedSearch(entry, row) }
            rows.addView(row)
        }
    }

    private fun runIaCuratedSearch(entry: CuratedInternetArchiveEntry, row: View) {
        beginExpansionScrollLock(row)
        if (iaExpandedEntry == entry && iaHitsContainer != null) {
            collapseIaExpansion()
            endExpansionScrollLock()
            return
        }
        collapseIaExpansion()
        iaExpandedEntry = entry
        iaTargetRow = row
        // Instant feedback: the dropdown opens under the tapped title right
        // away with a Loading header instead of popping in seconds later.
        val parent = row.parent as? android.view.ViewGroup
        if (parent != null) {
            val created = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24, 4, 0, 4)
            }
            val header = TextView(this).apply {
                text = getString(R.string.download_lookup_busy)
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(this@DownloadCenterActivity, R.color.amber_accent),
                )
            }
            created.addView(header)
            iaHitsHeader = header
            parent.addView(created, parent.indexOfChild(row) + 1)
            iaHitsContainer = created
        }
        findViewById<EditText>(R.id.et_archive_query).setText(entry.query)
        lookupInternetArchive()
        endExpansionScrollLock()
    }

    private fun collapseFilesExpansion() {
        beginExpansionScrollLock()
        iaFilesContainer?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        iaFilesContainer = null
        endExpansionScrollLock()
    }

    private fun collapseIaExpansion() {
        beginExpansionScrollLock()
        collapseFilesExpansion()
        iaHitsContainer?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        iaHitsContainer = null
        iaHitsHeader = null
        iaHitRow = null
        iaTargetRow = null
        iaExpandedEntry = null
        endExpansionScrollLock()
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

    private fun loadVaultCounts() {
        if (vaultCountsLoaded) return
        vaultLoadingStarted()
        lifecycleScope.launch {
            val results = withContext(Dispatchers.IO) {
                FieldManualVault.categories.map { category ->
                    category to runCatching {
                        FieldManualVault.searchCategory(category, 1)
                    }.getOrNull()
                }
            }
            vaultLoadingFinished()
            if (isDestroyed) return@launch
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
            val button = vaultDownloadButton(
                getString(R.string.ia_download_button, sizeText),
                enabled = true,
            ) { startVaultDownload(detail) }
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

    private fun partialBytesForTierFile(fileName: String): Long {
        val placed = LibraryPaths.place(storage.libraryDir, tierCategory(), fileName, "zim")
        return placed?.partial?.takeIf { it.isFile }?.length() ?: 0L
    }

    private fun renderWikipediaTiers() {
        if (!this::storage.isInitialized) return
        val rows = findViewById<LinearLayout>(R.id.wiki_tier_rows) ?: return
        val capacity = StorageCapacity.forDirectory(storage.libraryDir)
        updateStorageInfoDisplay(capacity)
        val installedNames = installedZimFileNames()
        val installedFileName = WikipediaTiers.currentInstalled(installedNames)
        val cards = WikipediaTier.entries.map { tier ->
            WikipediaTiers.evaluate(
                tier = tier,
                entry = wikiTierEntries[tier],
                installedFileName = installedFileName,
                capacity = capacity,
                partialBytesForFile = { partialBytesForTierFile(it) },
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
        wikiTierCards = cards
        if (selectedTier != null && cards.firstOrNull { it.tier == selectedTier }
                ?.state !in listOf(
                    WikipediaTierState.AVAILABLE,
                    WikipediaTierState.UPDATE_AVAILABLE,
                    WikipediaTierState.FAILED,
                    WikipediaTierState.DOWNLOADING,
                )
        ) {
            selectedTier = null
        }
        rows.removeAllViews()
        for (card in cards) {
            rows.addView(wikipediaTierRow(card, rows))
        }
        val storageWarning = findViewById<TextView>(R.id.tv_wiki_storage)
        storageWarning.text = if (capacity?.belowReserve == true) {
            getString(
                R.string.wiki_storage_below_reserve,
                LibraryDownloadService.formatBytes(capacity.totalBytes),
                LibraryDownloadService.formatBytes(capacity.availableBytes),
                LibraryDownloadService.formatBytes(capacity.reserveBytes),
            )
        } else {
            ""
        }
        val summary = findViewById<TextView>(R.id.tv_wiki_selected_summary)
        val selectedCard = selectedTier?.let { tier -> cards.firstOrNull { it.tier == tier } }
        summary.text = if (selectedCard == null || selectedCard.entry == null) {
            getString(R.string.wiki_no_selection)
        } else {
            val required = selectedCard.requiredNowBytes
            val remaining = when {
                required == Long.MAX_VALUE || capacity == null -> "—"
                else -> LibraryDownloadService.formatBytes((capacity.usableBytes - required).coerceAtLeast(0L))
            }
            getString(
                R.string.wiki_selected_summary,
                getString(wikiTierNameRes(selectedCard.tier)),
                if (selectedCard.entry.sizeBytes > 0L) {
                    LibraryDownloadService.formatBytes(selectedCard.entry.sizeBytes)
                } else {
                    getString(R.string.download_size_unknown)
                },
                remaining,
            )
        }
        updateDownloadButton(LibraryDownloads.ui.value.running)
    }

    private fun wikipediaTierRow(card: WikipediaTierCard, parent: android.view.ViewGroup): View {
        val row = LayoutInflater.from(this).inflate(R.layout.item_wikipedia_tier, parent, false)
        val title = row.findViewById<TextView>(R.id.tv_wiki_tier_title)
        val detail = row.findViewById<TextView>(R.id.tv_wiki_tier_detail)
        val state = row.findViewById<TextView>(R.id.tv_wiki_tier_state)
        val checkbox = row.findViewById<CheckBox>(R.id.cb_wiki_tier)
        val entry = card.entry
        val sizeText = if (entry != null && entry.sizeBytes > 0L) {
            LibraryDownloadService.formatBytes(entry.sizeBytes)
        } else {
            getString(R.string.download_size_unknown)
        }
        val dateText = entry?.let { WikipediaTiers.dateOfFileName(WikipediaTiers.fileNameOf(it)) }.orEmpty()
        title.text = listOf(
            getString(wikiTierNameRes(card.tier)),
            sizeText,
            dateText,
        ).filter { it.isNotBlank() }.joinToString(" · ")
        detail.text = listOf(
            getString(wikiTierDescRes(card.tier)),
            entry?.let { WikipediaTiers.fileNameOf(it) }.orEmpty(),
            card.reason,
        ).filter { it.isNotBlank() }.joinToString("\n")
        val selectable = card.state == WikipediaTierState.AVAILABLE ||
            card.state == WikipediaTierState.UPDATE_AVAILABLE ||
            card.state == WikipediaTierState.FAILED
        // %% in the XML source is a literal percent once displayed.
        val stateLabel = getString(wikiStateLabelRes(card.state)).replace("%%", "%")
        state.text = if (selectedTier == card.tier && selectable) {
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
        checkbox.setOnCheckedChangeListener(null)
        checkbox.isChecked = selectedTier == card.tier
        checkbox.isEnabled = selectable
        checkbox.setOnCheckedChangeListener { _, checked -> onTierChecked(card.tier, checked) }
        row.isEnabled = selectable
        row.setOnClickListener {
            if (selectable) onTierChecked(card.tier, selectedTier != card.tier)
        }
        return row
    }

    private fun onTierChecked(tier: WikipediaTier, checked: Boolean) {
        beginExpansionScrollLock()
        if (checked) {
            selectedTier = tier
            selectedCurated = null
            renderSelection()
        } else if (selectedTier == tier) {
            selectedTier = null
        }
        renderWikipediaTiers()
        renderCuratedCatalog()
        endExpansionScrollLock()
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

    private fun wikiTierNameRes(tier: WikipediaTier): Int = when (tier) {
        WikipediaTier.ESSENTIAL -> R.string.wiki_tier_essential
        WikipediaTier.STANDARD -> R.string.wiki_tier_standard
        WikipediaTier.COMPREHENSIVE -> R.string.wiki_tier_comprehensive
    }

    private fun wikiTierDescRes(tier: WikipediaTier): Int = when (tier) {
        WikipediaTier.ESSENTIAL -> R.string.wiki_tier_essential_desc
        WikipediaTier.STANDARD -> R.string.wiki_tier_standard_desc
        WikipediaTier.COMPREHENSIVE -> R.string.wiki_tier_comprehensive_desc
    }

    private fun selectedTierCard(): WikipediaTierCard? =
        selectedTier?.let { tier -> wikiTierCards.firstOrNull { it.tier == tier } }

    private fun showLookupFailure(message: String) {
        archiveItem = null
        selectedFile = null
        fileRows = emptyList()
        collapseIaExpansion()
        findViewById<LinearLayout>(R.id.download_rows).removeAllViews()
        findViewById<TextView>(R.id.tv_results_label).text = ""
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
        val targetRow = iaTargetRow
        // Collapsed (or switched away) while the search was running: drop it.
        if (!append && targetRow == null && iaHitsContainer == null) return
        beginExpansionScrollLock()
        val inlineParent = targetRow?.parent as? android.view.ViewGroup
        val container: LinearLayout
        if (!append) {
            collapseFilesExpansion()
            if (inlineParent != null && targetRow != null) {
                // Reuse the placeholder container opened on tap.
                val existing = iaHitsContainer
                val created = if (existing != null && existing.parent == inlineParent) {
                    existing.apply { removeAllViews() }
                } else {
                    existing?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(24, 4, 0, 4)
                    }.also { inlineParent.addView(it, inlineParent.indexOfChild(targetRow) + 1) }
                }
                val header = TextView(this).apply {
                    textSize = 14f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(
                        ContextCompat.getColor(this@DownloadCenterActivity, R.color.amber_accent),
                    )
                }
                created.addView(header)
                iaHitsHeader = header
                iaHitsContainer = created
                container = created
            } else {
                val rows = findViewById<LinearLayout>(R.id.download_rows)
                rows.visibility = View.VISIBLE
                rows.removeAllViews()
                iaHitsContainer = null
                container = rows
            }
        } else {
            container = iaHitsContainer ?: findViewById<LinearLayout>(R.id.download_rows)
        }
        var added = 0
        val installedIds = iaInstalledIdentifiers()
        result.hits.forEach { hit ->
            if (!shownHitIds.add(hit.identifier)) return@forEach
            added += 1
            val row = inflateRow(hit.title, hit.identifier)
            row.tag = hit.identifier
            if (hit.identifier in installedIds) {
                markRowInstalled(row, hit.identifier)
            }
            row.setOnClickListener {
                val identifier = it.tag as? String ?: return@setOnClickListener
                loadItem(identifier, it)
            }
            container.addView(row)
        }
        val countText = getString(
            R.string.download_results_count,
            shownHitIds.size,
            result.numFound.coerceAtLeast(shownHitIds.size),
        )
        findViewById<TextView>(R.id.tv_results_label).text = countText
        iaHitsHeader?.text = countText
        renderSelection()
        if (!append) prefetchIaItems(result.hits)
        endExpansionScrollLock()
    }

    /**
     * Warms the item-metadata cache for the first few hits in the
     * background, so tapping the likeliest editions shows their Download
     * button immediately instead of after a metadata round-trip.
     */
    private fun prefetchIaItems(hits: List<ArchiveHit>) {
        val targets = hits
            .map { it.identifier }
            .distinct()
            .filter { !iaItemCache.containsKey(it) }
            .take(3)
        if (targets.isEmpty()) return
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                for (identifier in targets) {
                    if (iaItemCache.containsKey(identifier)) continue
                    runCatching { LookupResult.Item(InternetArchive.fetchItem(identifier)) }
                        .getOrNull()
                        ?.let { iaItemCache[identifier] = it }
                }
            }
        }
    }

    /** Identifiers already imported into the library (IA downloads store the item identifier as the catalog id). */
    private fun iaInstalledIdentifiers(): Set<String> {
        val catalog = java.io.File(storage.libraryDir, "04_CATALOG/library_catalog.json")
        return runCatching { LibraryCatalog.read(catalog) }
            .getOrDefault(emptyList())
            .mapNotNull { it.id.takeIf { id -> id.isNotBlank() } }
            .toSet()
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

    /** Re-marks open IA hit rows after a download lands in the library. */
    private fun refreshIaInstalledMarkers() {
        val container = iaHitsContainer ?: return
        val installedIds = iaInstalledIdentifiers()
        for (index in 0 until container.childCount) {
            val row = container.getChildAt(index)
            val identifier = row.tag as? String ?: continue
            if (identifier in installedIds) markRowInstalled(row, identifier)
        }
    }

    private fun loadItem(identifier: String, sourceRow: View? = null) {
        beginExpansionScrollLock(sourceRow)
        iaHitRow = sourceRow
        collapseFilesExpansion()
        setStatus("Reading files for $identifier\u2026", failed = false, succeeded = false)
        // Prefetched metadata: the real Download button appears instantly.
        iaItemCache[identifier]?.let { cached ->
            showItem(cached.item)
            endExpansionScrollLock()
            return
        }
        // Otherwise show a disabled Loading button under the tapped edition
        // right away, replaced by the real Download button when ready.
        showIaLoadingButton(sourceRow)
        iaItemLoading = true
        updateLoadingIndicator()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    LookupResult.Item(InternetArchive.fetchItem(identifier))
                } catch (e: Exception) {
                    LookupResult.Failed(e.message ?: "The item could not be read.")
                }
            }
            when (result) {
                is LookupResult.Item -> {
                    iaItemCache[identifier] = result
                    showItem(result.item)
                }
                is LookupResult.Failed -> setStatus(result.message, failed = true, succeeded = false)
                is LookupResult.Hits -> Unit
            }
            iaItemLoading = false
            updateLoadingIndicator()
        }
        endExpansionScrollLock()
    }

    private fun showIaLoadingButton(sourceRow: View?) {
        val parent = sourceRow?.parent as? android.view.ViewGroup ?: return
        val created = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 4, 0, 4)
        }
        val header = TextView(this).apply {
            text = getString(R.string.download_files)
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(
                ContextCompat.getColor(this@DownloadCenterActivity, R.color.amber_accent),
            )
        }
        val button = com.google.android.material.button.MaterialButton(this).apply {
            text = getString(R.string.ia_loading_files)
            isEnabled = false
            isFocusable = false
            isAllCaps = false
            minHeight = (48 * resources.displayMetrics.density).toInt()
            setTextColor(ContextCompat.getColor(context, R.color.amber_accent))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.card_bg),
            )
            setStrokeColorResource(R.color.amber_accent)
        }
        created.addView(header)
        created.addView(button)
        parent.addView(created, parent.indexOfChild(sourceRow) + 1)
        iaFilesContainer = created
    }

    private fun showItem(item: ArchiveItem) {
        beginExpansionScrollLock()
        archiveItem = item
        selectedFile = null
        setStatus(item.title, failed = false, succeeded = false)
        findViewById<TextView>(R.id.tv_results_label).text = getString(R.string.download_files)
        val hitRow = iaHitRow
        val inlineParent = hitRow?.parent as? android.view.ViewGroup
        val container: LinearLayout
        if (inlineParent != null && hitRow != null) {
            // Reuse the Loading-button placeholder opened on tap, if present.
            val existing = iaFilesContainer
            val created = if (existing != null && existing.parent == inlineParent) {
                existing.apply { removeAllViews() }
            } else {
                existing?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(24, 4, 0, 4)
                }.also { inlineParent.addView(it, inlineParent.indexOfChild(hitRow) + 1) }
            }
            val header = TextView(this).apply {
                text = getString(R.string.download_files)
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(this@DownloadCenterActivity, R.color.amber_accent),
                )
            }
            created.addView(header)
            iaFilesContainer = created
            container = created
        } else {
            val rows = findViewById<LinearLayout>(R.id.download_rows)
            rows.visibility = View.VISIBLE
            rows.removeAllViews()
            container = rows
        }
        val storable = InternetArchive.downloadableFiles(item.files)
        if (storable.isEmpty()) {
            fileRows = emptyList()
            setStatus(
                "${item.title}\n${getString(R.string.download_no_storable_files)} ${LibraryPaths.SUPPORTED_SUMMARY}",
                failed = true,
                succeeded = false,
            )
            renderSelection()
            endExpansionScrollLock()
            return
        }
        // The individual files are not listed: the Download button under
        // the tapped edition downloads and imports all of them.
        fileRows = emptyList()
        val totalBytes = StorageCapacity.totalRequired(storable.map { it.sizeBytes.coerceAtLeast(0L) })
        val detail = if (storable.size > 1) {
            resources.getQuantityString(
                R.plurals.ia_download_files_detail,
                storable.size,
                storable.size,
                LibraryDownloadService.formatBytes(totalBytes),
            )
        } else {
            LibraryDownloadService.formatBytes(totalBytes)
        }
        val downloadButton = com.google.android.material.button.MaterialButton(this).apply {
            text = getString(R.string.ia_download_button, detail)
            isAllCaps = false
            isFocusable = false
            minHeight = (48 * resources.displayMetrics.density).toInt()
            setTextColor(ContextCompat.getColor(context, R.color.amber_accent))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.card_bg),
            )
            setStrokeColorResource(R.color.amber_accent)
        }
        downloadButton.setOnClickListener { startIaItemDownload(item, storable) }
        container.addView(downloadButton)
        renderSelection()
        endExpansionScrollLock()
    }

    private fun startIaItemDownload(item: ArchiveItem, files: List<ArchiveFile>) {
        if (LibraryDownloads.ui.value.running) {
            setStatus("A download is already running.", failed = true, succeeded = false)
            return
        }
        // Combined pre-download check: every file must fit under the
        // mandatory 5% reserve (each is re-checked in the service too).
        val requiredTotal = StorageCapacity.totalRequired(
            files.map { file ->
                val placed = LibraryPaths.place(
                    storage.libraryDir, categoryFor(item.title, file.name), file.name,
                    file.name.substringAfterLast('.', ""),
                )
                val partial = placed?.partial?.takeIf { it.isFile }?.length() ?: 0L
                StorageCapacity.requiredNow(file.sizeBytes, partial)
            },
        )
        val knownTotal = StorageCapacity.totalRequired(files.map { it.sizeBytes.coerceAtLeast(0L) })
        val capacity = StorageCapacity.forDirectory(storage.libraryDir)
        if (knownTotal > 0L && (capacity == null || !capacity.canFit(requiredTotal))) {
            setStatus(getString(R.string.wiki_state_insufficient), failed = true, succeeded = false)
            return
        }
        iaBulkPending.clear()
        iaBulkPending.addAll(files.map { item to it })
        iaBulkDoneCount = 0
        iaBulkActive = true
        startNextIaBulkFile()
    }

    private fun startNextIaBulkFile() {
        val next = if (iaBulkPending.isEmpty()) null else iaBulkPending.removeFirst()
        if (next == null) {
            iaBulkActive = false
            val title = archiveItem?.title ?: ""
            val message = if (iaBulkDoneCount == 1) {
                getString(R.string.ia_downloaded_one, title)
            } else {
                resources.getQuantityString(
                    R.plurals.ia_downloaded_many, iaBulkDoneCount, title, iaBulkDoneCount,
                )
            }
            setStatus(message, failed = false, succeeded = true)
            return
        }
        val (item, file) = next
        val extension = file.name.substringAfterLast('.', "")
        val url = InternetArchive.directFileUrl(item.server, item.dir, file.name)
        if (url == null) {
            iaBulkPending.clear()
            iaBulkActive = false
            setStatus(getString(R.string.download_no_direct_url), failed = true, succeeded = false)
            return
        }
        val category = categoryFor(item.title, file.name)
        if (LibraryPaths.place(storage.libraryDir, category, file.name, extension) == null) {
            iaBulkPending.clear()
            iaBulkActive = false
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
            checkedDownload = true,
            validateZim = extension.equals("zim", true),
        )
    }

    private fun renderSelection() {
        val label = findViewById<TextView>(R.id.tv_selected_file)

        if (currentMode == ProviderMode.KIWIX_CATALOG) {
            val tierEntry = selectedTier?.let { wikiTierEntries[it] }
            if (tierEntry != null && selectedTier != null) {
                val tierFileName = WikipediaTiers.fileNameOf(tierEntry)
                val tierSize = if (tierEntry.sizeBytes > 0L) {
                    LibraryDownloadService.formatBytes(tierEntry.sizeBytes)
                } else {
                    getString(R.string.download_size_unknown)
                }
                val placed = LibraryPaths.place(storage.libraryDir, tierCategory(), tierFileName, "zim")
                val extra = when {
                    placed?.partial?.exists() == true -> resumeText(placed.partial.length(), tierEntry.sizeBytes)
                    else -> getString(R.string.download_zim_note)
                }
                label.text = listOf(
                    "${getString(wikiTierNameRes(selectedTier!!))} · $tierFileName ($tierSize)",
                    extra,
                ).joinToString("\n")
                updateDownloadButton(LibraryDownloads.ui.value.running)
                return
            }
            val curatedCard = selectedCuratedCard()
            val curated = curatedCard?.resolved
            if (curated == null) {
                label.text = ""
                updateDownloadButton(LibraryDownloads.ui.value.running)
                return
            }
            val size = if (curated.sizeBytes > 0L) {
                LibraryDownloadService.formatBytes(curated.sizeBytes)
            } else {
                getString(R.string.download_size_unknown)
            }
            val placed = LibraryPaths.place(
                storage.libraryDir, categoryFor(curated.entry.title, curated.resolvedFileName), curated.resolvedFileName, "zim",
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

        // Internet Archive selection mode
        val file = selectedFile
        val item = archiveItem
        if (file == null || item == null) {
            label.text = item?.identifier.orEmpty()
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
        val placed = LibraryPaths.place(storage.libraryDir, categoryFor(item.title, file.name), file.name, extension)
        val extra = when {
            !LibraryPaths.canStore(extension) -> LibraryPaths.SUPPORTED_SUMMARY
            placed?.destination?.exists() == true -> getString(R.string.download_already_saved)
            placed?.partial?.exists() == true -> resumeText(placed.partial.length(), file.sizeBytes)
            extension.equals("zim", true) -> getString(R.string.download_zim_note)
            extension.equals("doc", true) -> getString(R.string.download_doc_note)
            else -> ""
        }
        val extensionLabel = LibraryPaths.normalizeExtension(extension).trimStart('.').uppercase()
        label.text = listOf("$extensionLabel · ${file.name} ($size)", extra).filter { it.isNotBlank() }.joinToString("\n")
        paintFileRows()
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

    private fun paintFileRows() {
        val selected = selectedFile
        val normal = ContextCompat.getColor(this, R.color.card_bg)
        val chosen = ContextCompat.getColor(this, R.color.card_stroke)
        fileRows.forEach { (file, row) ->
            row.setBackgroundColor(if (file == selected) chosen else normal)
        }
    }

    private fun updateDownloadButton(running: Boolean) {
        val btn = findViewById<MaterialButton>(R.id.btn_download)
        if (currentMode == ProviderMode.KIWIX_CATALOG) {
            val tierCard = selectedTierCard()
            val tierReady = tierCard?.state == WikipediaTierState.AVAILABLE ||
                tierCard?.state == WikipediaTierState.UPDATE_AVAILABLE ||
                tierCard?.state == WikipediaTierState.FAILED
            val curatedCard = selectedCuratedCard()
            val curatedReady = curatedCard?.state == WikipediaTierState.AVAILABLE ||
                curatedCard?.state == WikipediaTierState.UPDATE_AVAILABLE ||
                curatedCard?.state == WikipediaTierState.FAILED
            btn.isEnabled = (tierReady || curatedReady) && !running
        } else {
            val file = selectedFile
            val extension = file?.name?.substringAfterLast('.', "").orEmpty()
            val ready = archiveItem != null && file != null && LibraryPaths.canStore(extension) && !running
            btn.isEnabled = ready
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
                val tierEntry = selectedTier?.let { wikiTierEntries[it] }
                if (tierEntry != null) {
                    LibraryPaths.place(
                        storage.libraryDir, tierCategory(), WikipediaTiers.fileNameOf(tierEntry), "zim",
                    )
                } else {
                    val curated = selectedCuratedCard()
                    val fileName = curated?.resolved?.resolvedFileName
                    if (curated != null && fileName != null) {
                        LibraryPaths.place(
                            storage.libraryDir, categoryFor(curated.entry.title, fileName), fileName, "zim",
                        )
                    } else {
                        null
                    }
                }
            }
            ProviderMode.INTERNET_ARCHIVE -> selectedFile?.let { file ->
                LibraryPaths.place(
                    storage.libraryDir, categoryFor(archiveItem?.title.orEmpty(), file.name), file.name,
                    file.name.substringAfterLast('.', ""),
                )
            }
            ProviderMode.FIELD_MANUAL_VAULT -> null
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
        if (currentMode == ProviderMode.FIELD_MANUAL_VAULT) return
        if (LibraryDownloads.ui.value.running) {
            setStatus("A download is already running.", failed = true, succeeded = false)
            return
        }

        if (currentMode == ProviderMode.KIWIX_CATALOG) {
            val tier = selectedTier
            if (tier != null) {
                val tierEntry = wikiTierEntries[tier]
                if (tierEntry == null) {
                    setStatus(getString(R.string.wiki_state_not_in_catalog), failed = true, succeeded = false)
                    return
                }
                // Fresh reserve re-check immediately before enqueueing.
                val capacity = StorageCapacity.forDirectory(storage.libraryDir)
                val tierFileName = WikipediaTiers.fileNameOf(tierEntry)
                val requiredNow = StorageCapacity.requiredNow(
                    tierEntry.sizeBytes,
                    partialBytesForTierFile(tierFileName),
                )
                if (tierEntry.sizeBytes > 0L && (capacity == null || !capacity.canFit(requiredNow))) {
                    renderWikipediaTiers()
                    setStatus(getString(R.string.wiki_state_insufficient), failed = true, succeeded = false)
                    return
                }
                val tierFolder = tierCategory()
                if (LibraryPaths.place(storage.libraryDir, tierFolder, tierFileName, "zim") == null) {
                    setStatus("That file name cannot be saved.", failed = true, succeeded = false)
                    return
                }
                WikipediaDownloadQueue.init(
                    java.io.File(storage.libraryDir, "04_CATALOG/wikipedia_downloads.json"),
                )
                WikipediaDownloadQueue.enqueue(
                    WikipediaDownloadQueue.Record(
                        tierKey = tier.key,
                        catalogId = tierEntry.id,
                        fileName = tierFileName,
                        url = tierEntry.downloadUrl,
                        expectedBytes = tierEntry.sizeBytes,
                        sha256Url = tierEntry.sha256Url.orEmpty(),
                    ),
                )
                LibraryDownloadService.start(
                    context = this,
                    identifier = tierEntry.id,
                    fileName = tierFileName,
                    extension = "zim",
                    category = tierFolder,
                    url = tierEntry.downloadUrl,
                    expectedBytes = tierEntry.sizeBytes,
                    sha256Url = tierEntry.sha256Url.orEmpty(),
                    queueTier = tier.key,
                    validateZim = true,
                )
                renderWikipediaTiers()
                return
            }
            val curatedEntries = curatedSelection.ifEmpty { setOfNotNull(selectedCurated) }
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
                val category = categoryFor(curatedEntry.title, fileName)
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

        // Internet Archive mode
        val item = archiveItem
        val file = selectedFile
        if (item == null || file == null) {
            setStatus("Nothing selected.", failed = true, succeeded = false)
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
        val category = categoryFor(item.title, file.name)
        val placed = LibraryPaths.place(storage.libraryDir, category, file.name, extension)
        if (placed == null) {
            setStatus("That file name cannot be saved.", failed = true, succeeded = false)
            return
        }
        // Same pre-download checking as curated ZIMs: fresh 5%-reserve
        // re-check now; the service HEAD-verifies the latest size and
        // atomically replaces an updated edition of the same file.
        val capacity = StorageCapacity.forDirectory(storage.libraryDir)
        val partialBytes = placed.partial.takeIf { it.isFile }?.length() ?: 0L
        val requiredNow = StorageCapacity.requiredNow(file.sizeBytes, partialBytes)
        if (file.sizeBytes > 0L && (capacity == null || !capacity.canFit(requiredNow))) {
            setStatus(getString(R.string.wiki_state_insufficient), failed = true, succeeded = false)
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
            checkedDownload = true,
            validateZim = extension.equals("zim", true),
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
        if (state.succeeded) {
            showCategoryFiles()
            updateStorageInfoDisplay()
            renderWikipediaTiers()
            renderCuratedCatalog()
            refreshIaInstalledMarkers()
            refreshVaultInstalledLabels()
            vaultCurrentDetail?.let { refreshVaultManualExpansion(it) }
            if (iaBulkActive) {
                iaBulkDoneCount += 1
                startNextIaBulkFile()
            }
        } else if (state.failed && !state.running) {
            if (iaBulkActive) {
                iaBulkPending.clear()
                iaBulkActive = false
            }
            renderWikipediaTiers()
            renderCuratedCatalog()
        }
    }

    private fun showCategoryFiles() {
        val category = selectedCategory()
        val label = LibraryPaths.labelFor(category) ?: category
        findViewById<TextView>(R.id.tv_category_files_label).text =
            getString(R.string.download_category_files, label)
        val rows = findViewById<LinearLayout>(R.id.category_file_rows)
        rows.removeAllViews()
        // Only maps are listed here; downloaded documents and ZIM archives
        // live in My Library and are not repeated in this section.
        val files = LibraryPaths.filesInCategory(storage.libraryDir, category)
            .filter { LibraryPaths.storageBranch(it) == "04_MAPS" }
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

    /**
     * Folder chosen from the current selection's own metadata so a download
     * lands in its category folder from the first byte. Wikipedia tiers are
     * reference works; curated and Internet Archive titles are analyzed.
     */
    private fun selectedCategory(): String = when (currentMode) {
        ProviderMode.KIWIX_CATALOG -> {
            if (selectedTier != null) {
                tierCategory()
            } else {
                val curated = selectedCuratedCard()
                if (curated == null) {
                    LibraryPaths.OTHER_INTERESTS
                } else {
                    categoryFor(curated.entry.title, curated.resolved?.resolvedFileName ?: curated.entry.fileName)
                }
            }
        }
        ProviderMode.INTERNET_ARCHIVE -> {
            val item = archiveItem
            val file = selectedFile
            if (item == null || file == null) LibraryPaths.OTHER_INTERESTS else categoryFor(item.title, file.name)
        }
        ProviderMode.FIELD_MANUAL_VAULT -> {
            val detail = vaultCurrentDetail
            if (detail == null) LibraryPaths.OTHER_INTERESTS else vaultCategory(detail)
        }
    }

    private fun tierCategory(): String = "08_General_Reference"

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

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, redFilterActive: Boolean): Intent {
            return Intent(context, DownloadCenterActivity::class.java)
                .putExtra(EXTRA_RED_FILTER_ACTIVE, redFilterActive)
        }
    }
}
