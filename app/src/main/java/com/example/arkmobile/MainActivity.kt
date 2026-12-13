package com.example.arkmobile

import android.content.res.ColorStateList
import android.graphics.Rect
import android.os.BatteryManager
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.comms.CommsActivity
import com.example.arkmobile.library.DownloadCenterActivity
import com.example.arkmobile.comms.MeshConnectionService
import com.example.arkmobile.comms.MeshPermissions
import com.example.arkmobile.library.work.LibraryMaintenanceWorker
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private var isRedFilterActive = false
    private lateinit var settingsManager: SettingsManager
    private lateinit var adapter: DashboardAdapter
    private val tileSpacing = TileSpacing()
    private var lastHomeSize: HomeSizeInputs? = null

    private val settingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val redFilterState = result.data?.getBooleanExtra(
                SettingsActivity.EXTRA_RED_FILTER_ACTIVE,
                isRedFilterActive,
            ) ?: isRedFilterActive
            if (redFilterState != isRedFilterActive) {
                applyRedFilterState(redFilterState)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        settingsManager = SettingsManager(this)
        isRedFilterActive = settingsManager.isRedFilterActive

        val menuItems = listOf(
            MenuItem("ai_chat", R.string.menu_ai_chat, R.drawable.tile_ai_chat, tintIcon = false),
            MenuItem("comms", R.string.menu_comms, R.drawable.tile_comms, tintIcon = false),
            MenuItem("offline_maps", R.string.menu_maps, R.drawable.tile_maps, tintIcon = false),
            MenuItem("identify", R.string.menu_identify, R.drawable.tile_identify, tintIcon = false),
            MenuItem("tools", R.string.menu_tools, R.drawable.tile_tools, tintIcon = false),
            MenuItem("red_filter", R.string.menu_red_filter, R.drawable.tile_red_filter, tintIcon = false),
            MenuItem("my_library", R.string.menu_my_library, R.drawable.tile_library, tintIcon = false),
            MenuItem("locker", R.string.menu_locker, R.drawable.tile_locker, tintIcon = false),
            MenuItem("settings", R.string.menu_settings, R.drawable.tile_settings, tintIcon = false),
            MenuItem("download_center", R.string.menu_download_center, R.drawable.tile_download, tintIcon = false),
        )

        adapter = DashboardAdapter(menuItems) { selectedItem ->
            when (selectedItem.id) {
                "ai_chat" -> {
                    startActivity(AiChatActivity.createIntent(this, isRedFilterActive))
                }
                "offline_maps" -> {
                    startActivity(com.example.arkmobile.map.MapViewerActivity.createIntent(this, isRedFilterActive))
                }
                "my_library" -> {
                    startActivity(LibraryActivity.createIntent(this, isRedFilterActive))
                }
                "download_center" -> {
                    openDownloadCenter()
                }
                "comms" -> {
                    startActivity(CommsActivity.createIntent(this, isRedFilterActive))
                }
                "identify" -> startActivity(
                    AiChatActivity.createIntent(this, isRedFilterActive, identifyMode = true),
                )
                "tools" -> startActivity(
                    com.example.arkmobile.calculator.ToolsActivity.createIntent(this, isRedFilterActive),
                )
                "locker" -> startActivity(
                    com.example.arkmobile.locker.ui.LockerActivity.createIntent(this, isRedFilterActive),
                )
                "red_filter" -> {
                    toggleRedFilter()
                }
                "settings" -> {
                    val intent = SettingsActivity.createIntent(this, isRedFilterActive)
                    settingsLauncher.launch(intent)
                }
                else -> {
                    val title = getString(selectedItem.titleResId)
                    Toast.makeText(this, "$title selected", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val recyclerView = findViewById<RecyclerView>(R.id.rv_dashboard_grid)
        recyclerView.layoutManager = object : GridLayoutManager(this, 2) {
            override fun canScrollVertically(): Boolean = false
            override fun canScrollHorizontally(): Boolean = false
        }
        recyclerView.adapter = adapter
        recyclerView.addItemDecoration(tileSpacing)
        recyclerView.itemAnimator = null

        // The ARK header mark opens the Bible.
        findViewById<ImageView>(R.id.iv_header_banner).setOnClickListener {
            startActivity(com.example.arkmobile.bible.BibleActivity.createIntent(this, isRedFilterActive))
        }

        val root = findViewById<View>(R.id.root_scroll_view)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            sizeHome()
        }

        updateBattery()
        if (MeshPermissions.bluetoothGranted(this)) {
            MeshConnectionService.start(this)
        }
        if (isRedFilterActive) {
            applyRedFilterState(active = true, showToast = false)
        } else {
            ScreenDisplay.apply(
                window,
                settingsManager,
                redFilterActive = false,
                barColorWhenOff = ContextCompat.getColor(this, R.color.bg_dark),
            )
        }

        // The AI engine loads lazily on first use (AiChatActivity); eagerly
        // loading up to 3 GB at launch slowed every start for users who never
        // opened AI.
        // Library ingestion and the plant index build are deferred to
        // WorkManager (charging, not low battery) instead of running at launch.
        LibraryMaintenanceWorker.enqueue(this)
    }

    override fun onResume() {
        super.onResume()
        updateBattery()
        val active = settingsManager.isRedFilterActive
        if (active != isRedFilterActive) {
            applyRedFilterState(active, showToast = false)
        } else {
            ScreenDisplay.apply(
                window,
                settingsManager,
                active,
                ContextCompat.getColor(this, R.color.bg_dark),
            )
        }
    }

    /**
     * Keeps the square home mark at the original header height and the home
     * tiles at the same aspect as the source graphic. Shrinks that column if the screen is short.
     */
    private fun sizeHome() {
        val root = findViewById<View>(R.id.root_scroll_view)
        val banner = findViewById<ImageView>(R.id.iv_header_banner)
        val recycler = findViewById<RecyclerView>(R.id.rv_dashboard_grid)
        val footer = findViewById<View>(R.id.footer_bar)
        val divider = findViewById<View>(R.id.home_divider)
        val availW = root.width - root.paddingLeft - root.paddingRight
        val availH = root.height - root.paddingTop - root.paddingBottom
        if ((availW <= 0) || (availH <= 0)) return

        val density = resources.displayMetrics.density
        // The layout-change listener calls this on every pass, and applying
        // new layout params triggers another pass. Skip when nothing that
        // feeds the metrics changed.
        val inputs = HomeSizeInputs(
            availW = availW,
            availH = availH,
            itemCount = adapter.itemCount,
            footerHeight = footer.height,
            dividerHeight = divider.height,
            density = density,
        )
        if (inputs == lastHomeSize) return
        lastHomeSize = inputs
        val topGap = (4 * density).roundToInt()
        val midGap = (8 * density).roundToInt()
        val chrome = footer.height.coerceAtLeast((40 * density).roundToInt()) +
            divider.height.coerceAtLeast((1 * density).roundToInt())

        fun metrics(width: Int): HomeMetrics {
            val bannerH = ((width * BANNER_H) / BANNER_W).roundToInt().coerceAtLeast(1)
            val cardW = ((width * CARD_W) / BANNER_W).roundToInt().coerceAtLeast(1)
            val cardH = (cardW * CARD_H / CARD_W).roundToInt().coerceAtLeast(1)
            val hGap = ((width * GUTTER / BANNER_W).roundToInt() / 2) * 2
            val vGap = (midGap / 2) * 2
            val rows = (adapter.itemCount + 1) / 2
            val gridH = cardH * rows + vGap * (rows - 1)
            val total = topGap + bannerH + midGap + gridH + chrome
            return HomeMetrics(bannerH, cardW, cardH, hGap, vGap, gridH, total)
        }

        var contentW = availW
        var sized = metrics(contentW)
        if (sized.total > availH) {
            contentW = (availW * (availH.toFloat() / sized.total)).roundToInt().coerceAtLeast(1)
            sized = metrics(contentW)
        }

        val bannerLp = banner.layoutParams as LinearLayout.LayoutParams
        val bannerW = sized.bannerH
        val bannerSide = ((availW - bannerW) / 2).coerceAtLeast(0)
        val bannerChanged = bannerLp.width != bannerW ||
            bannerLp.height != sized.bannerH ||
            bannerLp.topMargin != topGap ||
            bannerLp.marginStart != bannerSide
        if (bannerChanged) {
            bannerLp.width = bannerW
            bannerLp.height = sized.bannerH
            bannerLp.topMargin = topGap
            bannerLp.marginStart = bannerSide
            bannerLp.marginEnd = (availW - bannerW - bannerSide).coerceAtLeast(0)
            banner.layoutParams = bannerLp
        }

        val recW = sized.cardW * 2 + sized.hGap
        val recSide = ((availW - recW) / 2).coerceAtLeast(0)
        val recLp = recycler.layoutParams as LinearLayout.LayoutParams
        val recChanged = recLp.width != recW ||
            recLp.height != sized.gridH ||
            recLp.topMargin != midGap ||
            recLp.marginStart != recSide
        if (recChanged) {
            recLp.width = recW
            recLp.height = sized.gridH
            recLp.weight = 0f
            recLp.topMargin = midGap
            recLp.marginStart = recSide
            recLp.marginEnd = (availW - recW - recSide).coerceAtLeast(0)
            recycler.layoutParams = recLp
        }

        val gapsChanged = tileSpacing.hGap != sized.hGap || tileSpacing.vGap != sized.vGap
        if (gapsChanged) {
            tileSpacing.hGap = sized.hGap
            tileSpacing.vGap = sized.vGap
            recycler.invalidateItemDecorations()
        }
        adapter.setTileHeight(sized.cardH)
    }

    private fun updateBattery() {
        val level = (getSystemService(BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        findViewById<TextView>(R.id.tv_battery).text = getString(
            R.string.status_battery,
            level.coerceIn(0, 100),
        )
    }

    private fun openDownloadCenter() {
        startActivity(DownloadCenterActivity.createIntent(this, isRedFilterActive))
    }

    private fun toggleRedFilter() {
        applyRedFilterState(!isRedFilterActive, showToast = true)
    }

    private fun applyRedFilterState(active: Boolean, showToast: Boolean = true) {
        isRedFilterActive = active
        settingsManager.isRedFilterActive = active

        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val secondary = ContextCompat.getColor(this, R.color.text_secondary)
        findViewById<View>(R.id.root_scroll_view).setBackgroundColor(bgColor)
        findViewById<ImageView>(R.id.iv_header_banner).colorFilter = null
        findViewById<TextView>(R.id.tv_field_status).setTextColor(secondary)
        findViewById<TextView>(R.id.tv_battery).setTextColor(secondary)
        findViewById<ImageView>(R.id.iv_battery).imageTintList = ColorStateList.valueOf(secondary)
        findViewById<View>(R.id.view_status_dot).backgroundTintList = null

        ScreenDisplay.apply(window, settingsManager, active, bgColor)

        if (showToast) {
            val message = if (active) "Red Filter Enabled" else "Red Filter Disabled"
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    private class TileSpacing : RecyclerView.ItemDecoration() {
        var hGap = 0
        var vGap = 0

        override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
            val pos = parent.getChildAdapterPosition(view)
            if (pos == RecyclerView.NO_POSITION) return
            val col = pos % 2
            val row = pos / 2
            val rows = ((parent.adapter?.itemCount ?: 0) + 1) / 2
            outRect.left = if (col == 1) hGap / 2 else 0
            outRect.right = if (col == 0) hGap - hGap / 2 else 0
            outRect.top = if (row > 0) vGap / 2 else 0
            outRect.bottom = if (row < rows - 1) vGap - vGap / 2 else 0
        }
    }

    private data class HomeMetrics(
        val bannerH: Int,
        val cardW: Int,
        val cardH: Int,
        val hGap: Int,
        val vGap: Int,
        val gridH: Int,
        val total: Int,
    )

    /** Inputs that determine the home layout; used to skip redundant passes. */
    private data class HomeSizeInputs(
        val availW: Int,
        val availH: Int,
        val itemCount: Int,
        val footerHeight: Int,
        val dividerHeight: Int,
        val density: Float,
    )

    private companion object {
        const val BANNER_W = 851f
        const val BANNER_H = 403f
        const val CARD_W = 400f
        const val CARD_H = 240f
        const val GUTTER = 20f
    }
}
