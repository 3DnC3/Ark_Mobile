package com.example.arkmobile

import android.os.BatteryManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.example.arkmobile.comms.CommsActivity
import com.example.arkmobile.comms.MeshConnectionService
import com.example.arkmobile.comms.MeshPermissions
import com.example.arkmobile.library.DownloadCenterActivity
import com.example.arkmobile.ui.arkDarkColorScheme
import com.example.arkmobile.ui.home.MainScreen
import com.example.arkmobile.ui.home.MainUiState

class MainActivity : ArkActivity() {

    private var isRedFilterActive = false
    private lateinit var settingsManager: SettingsManager
    private var batteryLevel by mutableIntStateOf(0)

    private val menuItems = listOf(
        MenuItem("ai_chat", R.string.menu_ai_chat, R.drawable.tile_ai_chat, tintIcon = false),
        MenuItem("comms", R.string.menu_comms, R.drawable.tile_comms, tintIcon = false),
        MenuItem("offline_maps", R.string.menu_maps, R.drawable.tile_maps, tintIcon = false),
        MenuItem("identify", R.string.menu_identify, R.drawable.tile_identify, tintIcon = false),
        MenuItem("tools", R.string.menu_tools, R.drawable.tile_tools, tintIcon = false),
        MenuItem("locker", R.string.menu_locker, R.drawable.tile_locker, tintIcon = false),
        MenuItem("my_library", R.string.menu_my_library, R.drawable.tile_library, tintIcon = false),
        MenuItem("download_center", R.string.menu_download_center, R.drawable.tile_download, tintIcon = false),
        MenuItem("settings", R.string.menu_settings, R.drawable.tile_settings, tintIcon = false),
        MenuItem("red_filter", R.string.menu_red_filter, R.drawable.tile_red_filter, tintIcon = false),
    )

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

    private val agreementLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != RESULT_OK) {
            finishAffinity()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        settingsManager = SettingsManager(this)
        if (!settingsManager.isAgreementAccepted()) {
            val intent = LegalAgreementActivity.createIntent(this, reviewOnly = false)
            agreementLauncher.launch(intent)
        }

        isRedFilterActive = settingsManager.isRedFilterActive

        updateBattery()

        setContent {
            MaterialTheme(colorScheme = arkDarkColorScheme()) {
                MainScreen(
                    state = MainUiState(items = menuItems, batteryLevel = batteryLevel),
                    onItemClick = { selectedItem -> onTileClick(selectedItem) },
                    onBannerClick = {
                        // The ARK header mark opens the Bible.
                        startActivity(
                            com.example.arkmobile.bible.BibleActivity.createIntent(
                                this,
                                isRedFilterActive,
                            ),
                        )
                    },
                )
            }
        }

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

        // The chat model loads when AI Chat opens. The manual answer model
        // loads only from the button on manual search.
        // Library indexing is scheduled from ArkMobileApp.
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

    private fun onTileClick(selectedItem: MenuItem) {
        when (selectedItem.id) {
            "ai_chat" -> {
                startActivity(AiChatActivity.createIntent(this, isRedFilterActive))
            }
            "offline_maps" -> {
                startActivity(
                    com.example.arkmobile.map.MapViewerActivity.createIntent(this, isRedFilterActive),
                )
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
                TopToast.makeText(this, "$title selected", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateBattery() {
        val level = (getSystemService(BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        batteryLevel = level.coerceIn(0, 100)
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
        ScreenDisplay.apply(window, settingsManager, active, bgColor)

        if (showToast) {
            val message = if (active) "Red Filter Enabled" else "Red Filter Disabled"
            TopToast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }
}
