package com.example.arkmobile

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    private var isRedFilterActive = false
    private lateinit var settingsManager: SettingsManager
    private lateinit var adapter: DashboardAdapter

    private val settingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val redFilterState = result.data?.getBooleanExtra(
                SettingsActivity.EXTRA_RED_FILTER_ACTIVE,
                isRedFilterActive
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
            MenuItem(
                id = "ai_chat",
                titleResId = R.string.menu_ai_chat,
                iconResId = R.drawable.ic_ai_chat,
            ),
            MenuItem(
                id = "meshtastic",
                titleResId = R.string.menu_meshtastic,
                iconResId = R.drawable.ic_meshtastic,
            ),
            MenuItem(
                id = "my_library",
                titleResId = R.string.menu_my_library,
                iconResId = R.drawable.ic_library,
            ),
            MenuItem(
                id = "download_center",
                titleResId = R.string.menu_download_center,
                iconResId = R.drawable.ic_download,
            ),
            MenuItem(
                id = "red_filter",
                titleResId = R.string.menu_red_filter,
                iconResId = R.drawable.ic_red_filter,
            ),
            MenuItem(
                id = "settings",
                titleResId = R.string.menu_settings,
                iconResId = R.drawable.ic_settings,
            ),
        )

        adapter = DashboardAdapter(menuItems, isRedFilterActive) { selectedItem ->
            when (selectedItem.id) {
                "ai_chat" -> {
                    startActivity(AiChatActivity.createIntent(this, isRedFilterActive))
                }
                "my_library" -> {
                    startActivity(LibraryActivity.createIntent(this, isRedFilterActive))
                }
                "download_center" -> {
                    openDownloadCenter()
                }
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
        recyclerView.layoutManager = GridLayoutManager(this, 2)
        recyclerView.adapter = adapter

        // Apply initial restored Red Filter state if saved
        if (isRedFilterActive) {
            applyRedFilterState(active = true, showToast = false)
        }
    }

    private fun openDownloadCenter() {
        val url = settingsManager.githubUrl
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Unable to open web browser: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleRedFilter() {
        applyRedFilterState(!isRedFilterActive, showToast = true)
    }

    private fun applyRedFilterState(active: Boolean, showToast: Boolean = true) {
        isRedFilterActive = active
        settingsManager.isRedFilterActive = active

        val accentColor = ContextCompat.getColor(
            this,
            if (isRedFilterActive) R.color.red_accent else R.color.amber_accent,
        )
        val bgColor = ContextCompat.getColor(
            this,
            if (isRedFilterActive) R.color.red_bg_dark else R.color.bg_dark,
        )

        // 1. Dim & change background and status bar
        val rootLayout = findViewById<NestedScrollView>(R.id.root_scroll_view)
        rootLayout.setBackgroundColor(bgColor)
        @Suppress("DEPRECATION")
        window.statusBarColor = bgColor

        // 2. Turn header logo & text red / amber
        val headerLogo = findViewById<ImageView>(R.id.iv_header_logo)
        headerLogo.imageTintList = ColorStateList.valueOf(accentColor)

        val headerTitle = findViewById<TextView>(R.id.tv_header_title)
        headerTitle.setTextColor(accentColor)

        // 3. Update all grid icons, text & cards
        adapter.setRedFilterActive(isRedFilterActive)

        // 4. Dim screen brightness for night vision mode
        val layoutParams = window.attributes
        layoutParams.screenBrightness = if (isRedFilterActive) {
            0.2f
        } else {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        window.attributes = layoutParams

        if (showToast) {
            val message = if (isRedFilterActive) "Red Filter Enabled" else "Red Filter Disabled"
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }
}
