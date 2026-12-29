package com.example.arkmobile

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlin.math.roundToInt

/**
 * Communications & Connectivity. Each row shows the radio Android reports.
 * A change opens one system page when Android does not allow a direct write.
 */
class PrivacyRadiosActivity : ArkActivity() {

    private lateinit var controller: PrivacySettingsController
    private val rows = mutableListOf<RadioRow>()
    private var syncing = false
    private var askedBluetooth = false

    private val radioReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refresh()
        }
    }

    private val bluetoothPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_privacy_radios)
        controller = PrivacySettingsController(this)
        askedBluetooth = savedInstanceState?.getBoolean(STATE_ASKED) == true

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<NestedScrollView>(R.id.root_privacy_scroll)
            .setBackgroundColor(ContextCompat.getColor(this, R.color.bg_dark))

        val holder = findViewById<LinearLayout>(R.id.radio_holder)
        val visible = controller.visibleRadios()
        visible.forEachIndexed { index, radio ->
            if (index > 0) holder.addView(divider())
            val row = addRow(holder, getString(titleFor(radio)), getString(detailFor(radio)))
            row.switch.contentDescription = getString(titleFor(radio))
            row.switch.setOnCheckedChangeListener { _, isChecked ->
                if (syncing) return@setOnCheckedChangeListener
                onRadioWanted(radio, isChecked)
            }
            row.root.setOnClickListener {
                if (syncing) return@setOnClickListener
                if (controller.linkState(radio) == WirelessShutdown.LinkState.UNKNOWN) {
                    onRadioWanted(radio, WirelessShutdown.desiredEnabled(radio))
                } else {
                    row.switch.toggle()
                }
            }
            rows += row.copy(radio = radio)
        }
        refresh()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                radioReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        if (!askedBluetooth && controller.needsBluetoothConnectPermission()) {
            askedBluetooth = true
            bluetoothPermission.launch(android.Manifest.permission.BLUETOOTH_CONNECT)
        }
        refresh()
    }

    override fun onStop() {
        runCatching { unregisterReceiver(radioReceiver) }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_ASKED, askedBluetooth)
    }

    private fun onRadioWanted(radio: PrivacySettingsController.Radio, enabled: Boolean) {
        when (val plan = controller.plan(radio, enabled)) {
            PrivacySettingsController.Plan.AlreadySet,
            PrivacySettingsController.Plan.Unavailable,
            -> refresh()
            is PrivacySettingsController.Plan.WriteAirplane -> {
                if (controller.writeAirplane(plan.enabled)) {
                    refresh()
                } else {
                    toast(plan.message)
                    if (!start(plan.fallback)) toast(R.string.privacy_open_failed)
                    refresh()
                }
            }
            is PrivacySettingsController.Plan.Open -> {
                toast(plan.message)
                if (!start(plan.intents)) toast(R.string.privacy_open_failed)
                refresh()
            }
        }
    }

    private fun refresh() {
        syncing = true
        try {
            rows.forEach { row ->
                val state = controller.linkState(row.radio)
                row.switch.isChecked = WirelessShutdown.presentsOn(state)
                row.subtitle.text = rowDetail(row.radio, state)
                row.switch.contentDescription = getString(
                    R.string.privacy_radio_content_description,
                    getString(titleFor(row.radio)),
                    stateWord(state),
                )
            }
        } finally {
            syncing = false
        }
        ScreenDisplay.apply(
            window,
            SettingsManager(this),
            SettingsManager(this).isRedFilterActive,
            ContextCompat.getColor(this, R.color.bg_dark),
        )
    }

    private fun rowDetail(
        radio: PrivacySettingsController.Radio,
        state: WirelessShutdown.LinkState,
    ): String {
        return stateWord(state) + ". " + getString(detailFor(radio, state))
    }

    private fun detailFor(
        radio: PrivacySettingsController.Radio,
        state: WirelessShutdown.LinkState = WirelessShutdown.LinkState.UNKNOWN,
    ): Int {
        return when (radio) {
            PrivacySettingsController.Radio.AIRPLANE -> if (controller.canWriteSecureSettings()) {
                R.string.privacy_airplane_subtitle_secure
            } else {
                R.string.privacy_airplane_subtitle
            }
            PrivacySettingsController.Radio.WIFI -> R.string.privacy_wifi_subtitle
            PrivacySettingsController.Radio.BLUETOOTH -> R.string.privacy_bluetooth_subtitle
            PrivacySettingsController.Radio.NFC -> R.string.privacy_nfc_subtitle
            PrivacySettingsController.Radio.LOCATION -> R.string.privacy_location_subtitle
            PrivacySettingsController.Radio.MOBILE_DATA -> when (state) {
                WirelessShutdown.LinkState.ON -> R.string.privacy_mobile_subtitle_on
                WirelessShutdown.LinkState.OFF -> R.string.privacy_mobile_subtitle_off
                WirelessShutdown.LinkState.UNKNOWN -> R.string.privacy_mobile_subtitle_unknown
            }
        }
    }

    private fun stateWord(state: WirelessShutdown.LinkState): String {
        return getString(
            when (state) {
                WirelessShutdown.LinkState.ON -> R.string.privacy_state_on
                WirelessShutdown.LinkState.OFF -> R.string.privacy_state_off
                WirelessShutdown.LinkState.UNKNOWN -> R.string.privacy_state_unknown
            },
        )
    }

    private fun start(intents: List<Intent>): Boolean {
        intents.forEach { intent ->
            try {
                startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return false
    }

    private fun addRow(parent: LinearLayout, title: String, subtitle: String): RadioRow {
        val row = layoutInflater.inflate(R.layout.item_privacy_radio, parent, false)
        val titleView = row.findViewById<TextView>(R.id.tv_radio_title)
        val subtitleView = row.findViewById<TextView>(R.id.tv_radio_subtitle)
        titleView.text = title
        subtitleView.text = subtitle
        val switch = row.findViewById<SwitchMaterial>(R.id.switch_radio)
        switch.id = View.generateViewId()
        switch.isUseMaterialThemeColors = false
        switch.thumbTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_thumb)
        switch.trackTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_track)
        row.setOnClickListener {
            if (!syncing) switch.toggle()
        }
        parent.addView(row)
        return RadioRow(
            radio = PrivacySettingsController.Radio.AIRPLANE,
            root = row,
            switch = switch,
            subtitle = subtitleView,
        )
    }

    private fun divider(): View {
        return View(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@PrivacyRadiosActivity, R.color.card_stroke))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1),
            ).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun toast(message: Int) {
        TopToast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private data class RadioRow(
        val radio: PrivacySettingsController.Radio,
        val root: View,
        val switch: SwitchMaterial,
        val subtitle: TextView,
    )

    companion object {
        private const val STATE_ASKED = "privacy_asked_bluetooth"

        fun createIntent(context: Context): Intent {
            return Intent(context, PrivacyRadiosActivity::class.java)
        }

        private fun titleFor(radio: PrivacySettingsController.Radio): Int {
            return when (radio) {
                PrivacySettingsController.Radio.AIRPLANE -> R.string.privacy_airplane_title
                PrivacySettingsController.Radio.WIFI -> R.string.privacy_wifi_title
                PrivacySettingsController.Radio.BLUETOOTH -> R.string.privacy_bluetooth_title
                PrivacySettingsController.Radio.NFC -> R.string.privacy_nfc_title
                PrivacySettingsController.Radio.LOCATION -> R.string.privacy_location_title
                PrivacySettingsController.Radio.MOBILE_DATA -> R.string.privacy_mobile_title
            }
        }
    }
}
