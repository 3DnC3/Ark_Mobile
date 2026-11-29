package com.example.arkmobile

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlin.math.roundToInt

/**
 * Privacy & Data radios. Each radio switch matches the device.
 * Allow radios must be on before a radio can be turned on.
 * Turning Allow radios off turns every radio below off.
 * System pages open one at a time; the next opens when this screen resumes.
 */
class PrivacyRadiosActivity : AppCompatActivity() {

    private lateinit var controller: PrivacySettingsController
    private lateinit var settingsManager: SettingsManager
    private lateinit var masterSwitch: SwitchMaterial
    private val rows = linkedMapOf<PrivacySettingsController.Radio, SwitchMaterial>()
    private val queue = ArrayDeque<PrivacySettingsController.Radio>()
    private var syncing = false
    private var awaitingSystem = false
    private var goDarkActive = false
    private var askedBluetooth = false

    private val bluetoothPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_privacy_radios)
        controller = PrivacySettingsController(this)
        settingsManager = SettingsManager(this)
        askedBluetooth = savedInstanceState?.getBoolean(STATE_ASKED) == true

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<NestedScrollView>(R.id.root_privacy_scroll)
            .setBackgroundColor(ContextCompat.getColor(this, R.color.bg_dark))

        masterSwitch = addRow(
            findViewById(R.id.master_holder),
            getString(R.string.privacy_master_title),
            getString(R.string.privacy_master_subtitle),
        ).also { row ->
            row.setOnCheckedChangeListener { _, isChecked ->
                if (syncing) return@setOnCheckedChangeListener
                if (isChecked) {
                    queue.clear()
                    awaitingSystem = false
                    goDarkActive = false
                    return@setOnCheckedChangeListener
                }
                beginTurnAllOff()
            }
        }

        val holder = findViewById<LinearLayout>(R.id.radio_holder)
        val visible = controller.visibleRadios()
        visible.forEachIndexed { index, radio ->
            if (index > 0) holder.addView(divider())
            val subtitle = if (radio == PrivacySettingsController.Radio.AIRPLANE &&
                controller.canWriteSecureSettings()
            ) {
                getString(R.string.privacy_airplane_subtitle_secure)
            } else {
                getString(subtitleFor(radio))
            }
            val switch = addRow(holder, getString(titleFor(radio)), subtitle)
            switch.contentDescription = getString(titleFor(radio))
            switch.setOnCheckedChangeListener { _, isChecked ->
                if (syncing) return@setOnCheckedChangeListener
                onRadioWanted(radio, isChecked)
            }
            rows[radio] = switch
        }

        savedInstanceState?.getStringArrayList(STATE_QUEUE)?.forEach { name ->
            runCatching { PrivacySettingsController.Radio.valueOf(name) }.getOrNull()
                ?.takeIf { it in rows }
                ?.let { queue.add(it) }
        }
        awaitingSystem = savedInstanceState?.getBoolean(STATE_AWAITING) == true
        goDarkActive = savedInstanceState?.getBoolean(STATE_GO_DARK) == true
        syncing = true
        masterSwitch.isChecked = if (savedInstanceState != null) {
            savedInstanceState.getBoolean(STATE_MASTER)
        } else {
            rows.keys.any { controller.isEnabled(it) == true }
        }
        syncing = false
    }

    override fun onResume() {
        super.onResume()
        refresh()
        if (!askedBluetooth && controller.needsBluetoothConnectPermission()) {
            askedBluetooth = true
            bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (awaitingSystem) {
            awaitingSystem = false
            if (goDarkActive && queue.isNotEmpty()) {
                openNext()
            } else if (goDarkActive) {
                // The last system page returns here, with the queue already empty.
                goDarkActive = false
                refresh()
                announceAfterGoDark()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_QUEUE, ArrayList(queue.map { it.name }))
        outState.putBoolean(STATE_AWAITING, awaitingSystem)
        outState.putBoolean(STATE_GO_DARK, goDarkActive)
        outState.putBoolean(STATE_MASTER, masterSwitch.isChecked)
        outState.putBoolean(STATE_ASKED, askedBluetooth)
    }

    private fun beginTurnAllOff() {
        queue.clear()
        val states = rows.keys.associateWith { controller.isEnabled(it) }
        syncing = true
        rows.values.forEach { it.isChecked = false }
        syncing = false

        val pending = PrivacySettingsController.radiosToTurnOff(states)
        var wrote = false
        pending.forEach { radio ->
            when (val plan = controller.plan(radio, enabled = false)) {
                PrivacySettingsController.Plan.AlreadySet,
                PrivacySettingsController.Plan.Unavailable,
                -> Unit
                is PrivacySettingsController.Plan.WriteAirplane -> {
                    if (controller.writeAirplane(plan.enabled)) {
                        wrote = true
                    } else {
                        queue.add(radio)
                    }
                }
                is PrivacySettingsController.Plan.Open -> queue.add(radio)
            }
        }

        if (queue.isEmpty()) {
            goDarkActive = false
            refresh()
            if (wrote || pending.isEmpty() || radiosConfirmedOff()) {
                toast(R.string.privacy_go_dark_confirm)
            } else {
                toast(R.string.privacy_radios_still_on)
            }
            return
        }

        goDarkActive = true
        toast(R.string.privacy_go_dark_handoff)
        openNext()
    }

    private fun onRadioWanted(radio: PrivacySettingsController.Radio, enabled: Boolean) {
        if (enabled && !masterSwitch.isChecked) {
            toast(R.string.privacy_master_required)
            refresh()
            return
        }
        queue.clear()
        awaitingSystem = false
        goDarkActive = false
        when (val plan = controller.plan(radio, enabled)) {
            PrivacySettingsController.Plan.AlreadySet,
            PrivacySettingsController.Plan.Unavailable,
            -> refresh()
            is PrivacySettingsController.Plan.WriteAirplane -> {
                if (controller.writeAirplane(plan.enabled)) {
                    toast(R.string.privacy_airplane_changed)
                    refresh()
                } else {
                    toast(plan.message)
                    if (!start(plan.fallback)) {
                        toast(R.string.privacy_open_failed)
                        refresh()
                    }
                }
            }
            is PrivacySettingsController.Plan.Open -> {
                toast(plan.message)
                if (!start(plan.intents)) {
                    toast(R.string.privacy_open_failed)
                    refresh()
                }
            }
        }
    }

    /** Opens the next system page. One page at a time, because the rest would be hidden. */
    private fun openNext() {
        while (queue.isNotEmpty()) {
            val radio = queue.removeFirst()
            if (controller.isEnabled(radio) == false) continue
            when (val plan = controller.plan(radio, enabled = false)) {
                PrivacySettingsController.Plan.AlreadySet,
                PrivacySettingsController.Plan.Unavailable,
                -> continue
                is PrivacySettingsController.Plan.WriteAirplane -> {
                    if (!controller.writeAirplane(plan.enabled) && start(plan.fallback)) {
                        awaitingSystem = true
                        return
                    }
                }
                is PrivacySettingsController.Plan.Open -> {
                    if (start(plan.intents)) {
                        awaitingSystem = true
                        return
                    }
                }
            }
        }
        awaitingSystem = false
        goDarkActive = false
        refresh()
        announceAfterGoDark()
    }

    private fun announceAfterGoDark() {
        when {
            radiosConfirmedOff() -> toast(R.string.privacy_go_dark_confirm)
            rows.keys.any { controller.isEnabled(it) == true } -> toast(R.string.privacy_radios_still_on)
            else -> toast(R.string.privacy_radios_unconfirmed)
        }
    }

    private fun radiosConfirmedOff(): Boolean {
        val radios = rows.keys
        return radios.isNotEmpty() && radios.all { controller.isEnabled(it) == false }
    }

    private fun refresh() {
        syncing = true
        try {
            rows.forEach { (radio, switch) ->
                switch.isChecked = controller.isEnabled(radio) == true
            }
        } finally {
            syncing = false
        }
        ScreenDisplay.apply(
            window,
            settingsManager,
            settingsManager.isRedFilterActive,
            ContextCompat.getColor(this, R.color.bg_dark),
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

    private fun addRow(parent: LinearLayout, title: String, subtitle: String): SwitchMaterial {
        val row = layoutInflater.inflate(R.layout.item_privacy_radio, parent, false)
        row.findViewById<TextView>(R.id.tv_radio_title).text = title
        row.findViewById<TextView>(R.id.tv_radio_subtitle).text = subtitle
        val switch = row.findViewById<SwitchMaterial>(R.id.switch_radio)
        switch.id = View.generateViewId()
        switch.isUseMaterialThemeColors = false
        switch.thumbTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_thumb)
        switch.trackTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_track)
        row.setOnClickListener {
            if (!syncing) switch.toggle()
        }
        parent.addView(row)
        return switch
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
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val STATE_QUEUE = "privacy_queue"
        private const val STATE_AWAITING = "privacy_awaiting"
        private const val STATE_GO_DARK = "privacy_go_dark"
        private const val STATE_MASTER = "privacy_master"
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

        private fun subtitleFor(radio: PrivacySettingsController.Radio): Int {
            return when (radio) {
                PrivacySettingsController.Radio.AIRPLANE -> R.string.privacy_airplane_subtitle
                PrivacySettingsController.Radio.WIFI -> R.string.privacy_wifi_subtitle
                PrivacySettingsController.Radio.BLUETOOTH -> R.string.privacy_bluetooth_subtitle
                PrivacySettingsController.Radio.NFC -> R.string.privacy_nfc_subtitle
                PrivacySettingsController.Radio.LOCATION -> R.string.privacy_location_subtitle
                PrivacySettingsController.Radio.MOBILE_DATA -> R.string.privacy_mobile_subtitle
            }
        }
    }
}
