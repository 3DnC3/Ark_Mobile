package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isNotEmpty
import androidx.core.widget.NestedScrollView
import com.example.arkmobile.library.LibraryPaths
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlin.math.roundToInt

/**
 * Choices used by Import files. An empty folder keeps documents in the documents
 * folder and maps in the maps folder.
 */
class ImportSettingsActivity : AppCompatActivity() {

    private lateinit var settings: SettingsManager
    private var isRedFilterActive = false
    private var ready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_import_settings)
        settings = SettingsManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, settings.isRedFilterActive)

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        bindCategorySpinner()

        val holder = findViewById<LinearLayout>(R.id.import_option_holder)
        addOption(
            holder,
            getString(R.string.import_ask_category_title),
            getString(R.string.import_ask_category_subtitle),
            settings.importAskCategory,
        ) { settings.importAskCategory = it }
        addOption(
            holder,
            getString(R.string.import_skip_duplicates_title),
            getString(R.string.import_skip_duplicates_subtitle),
            settings.importSkipDuplicates,
        ) { settings.importSkipDuplicates = it }
        addOption(
            holder,
            getString(R.string.import_open_single_title),
            getString(R.string.import_open_single_subtitle),
            settings.importOpenSingle,
        ) { settings.importOpenSingle = it }

        applyThemeColors()
        ready = true
    }

    private fun bindCategorySpinner() {
        val options = listOf(
            FolderOption(LibraryPaths.AUTO_CATEGORY, getString(R.string.import_category_auto)),
            FolderOption("", getString(R.string.import_category_legacy)),
        ) + LibraryPaths.categoryLabels.map { (id, label) -> FolderOption(id, label) }
        val spinner = findViewById<Spinner>(R.id.spinner_import_category)
        val adapter = ArrayAdapter(this, R.layout.item_category_spinner, R.id.tv_category_name, options)
        adapter.setDropDownViewResource(R.layout.item_category_dropdown)
        spinner.adapter = adapter
        spinner.setSelection(options.indexOfFirst { it.id == settings.importCategoryId }.coerceAtLeast(0))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!ready) return
                settings.importCategoryId = options[position].id
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun addOption(
        parent: LinearLayout,
        title: String,
        subtitle: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ) {
        if (parent.isNotEmpty()) parent.addView(divider())
        val row = layoutInflater.inflate(R.layout.item_privacy_radio, parent, false)
        row.findViewById<TextView>(R.id.tv_radio_title).text = title
        row.findViewById<TextView>(R.id.tv_radio_subtitle).text = subtitle
        val switch = row.findViewById<SwitchMaterial>(R.id.switch_radio)
        switch.id = View.generateViewId()
        switch.isUseMaterialThemeColors = false
        switch.thumbTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_thumb)
        switch.trackTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_track)
        switch.contentDescription = title
        switch.isChecked = checked
        switch.setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        row.setOnClickListener { switch.toggle() }
        parent.addView(row)
    }

    private fun divider(): View {
        return View(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@ImportSettingsActivity, R.color.card_stroke))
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

    private fun applyThemeColors() {
        val accent = ContextCompat.getColor(this, R.color.amber_accent)
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBg = ContextCompat.getColor(this, R.color.card_bg)
        val stroke = ContextCompat.getColor(this, R.color.card_stroke)
        findViewById<NestedScrollView>(R.id.root_import_settings).setBackgroundColor(bg)
        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accent)
        findViewById<TextView>(R.id.tv_import_settings_header).setTextColor(accent)
        val card = findViewById<MaterialCardView>(R.id.card_import_options)
        card.setCardBackgroundColor(cardBg)
        card.strokeColor = stroke
        ScreenDisplay.apply(window, settings, isRedFilterActive, bg)
    }

    private data class FolderOption(val id: String, val label: String) {
        override fun toString(): String = label
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, ImportSettingsActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }
    }
}
