package com.example.arkmobile.map

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.arkmobile.R
import com.example.arkmobile.library.LibraryDownloadService

internal object MapCatalogDialogs {
    /** One basic map style switch shown above the catalog layers. */
    data class BaseLayerOption(val id: String, val label: String, val checked: Boolean)

    private val countryNames = mapOf(
        "US" to R.string.map_country_us,
        "CA" to R.string.map_country_ca,
        "MX" to R.string.map_country_mx,
    )

    fun showRegions(
        activity: AppCompatActivity,
        regions: List<MapRegion>,
        installedBytes: (MapRegion) -> Long,
        resumableBytes: (MapRegion) -> Long = { 0L },
        usableBytes: Long?,
        onDownload: (List<MapRegion>) -> Unit,
        onUpdate: (List<MapRegion>) -> Unit,
        onRemove: (List<MapRegion>) -> Unit,
        style: (AlertDialog) -> Unit,
    ) {
        val downloadable = MapRegionCatalog.downloadable(regions)
        val countries = MapRegionCatalog.COUNTRY_CODES.filter { code ->
            downloadable.any { it.countryCode == code }
        }
        val pad = (12 * activity.resources.displayMetrics.density).toInt()
        val ink = ContextCompat.getColor(activity, R.color.text_primary)
        val muted = ContextCompat.getColor(activity, R.color.text_secondary)
        val accent = ContextCompat.getColor(activity, R.color.amber_accent)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, 0)
        }
        val spinner = countrySpinner(
            activity,
            countries.map { activity.getString(countryNames.getValue(it)) },
            ink,
        )
        root.addView(spinner)
        val note = TextView(activity).apply {
            setTextColor(muted)
            textSize = 13f
            text = storageNote(activity, usableBytes)
            setPadding(0, pad / 2, 0, pad / 2)
        }
        root.addView(note)
        val search = android.widget.EditText(activity).apply {
            hint = activity.getString(R.string.map_search_hint)
            setTextColor(ink)
            setHintTextColor(muted)
        }
        root.addView(search)
        val selected = LinkedHashSet<String>()
        val count = TextView(activity).apply {
            setTextColor(muted)
            textSize = 13f
            text = activity.getString(R.string.map_region_selected, 0)
        }
        root.addView(count)
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            addView(rows)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (320 * activity.resources.displayMetrics.density).toInt(),
            )
        }
        root.addView(scroll)
        fun chosen(wantInstalled: Boolean): List<MapRegion> {
            return downloadable.filter { region ->
                region.id in selected && (installedBytes(region) > 0L) == wantInstalled
            }
        }
        fun render() {
            count.text = activity.getString(R.string.map_region_selected, selected.size)
            val country = countries.getOrElse(spinner.selectedItemPosition) { "US" }
            val query = search.text?.toString().orEmpty().trim()
            rows.removeAllViews()
            val shown = downloadable.filter { region ->
                region.countryCode == country &&
                    (query.isEmpty() || region.name.contains(query, ignoreCase = true) ||
                        region.id.contains(query, ignoreCase = true))
            }.sortedWith(compareByDescending<MapRegion> { it.poc }.thenBy { kindRank(it.kind) }.thenBy { it.name })
            if (shown.isEmpty()) {
                rows.addView(TextView(activity).apply {
                    setTextColor(muted)
                    text = activity.getString(R.string.map_region_none)
                })
                return
            }
            for (region in shown) {
                val bytes = installedBytes(region)
                val installedFile = bytes > 0L
                val box = CheckBox(activity).apply {
                    setTextColor(ink)
                    buttonTintList = ColorStateList.valueOf(accent)
                    text = regionLine(activity, region, installedFile, bytes, resumableBytes(region))
                    isChecked = region.id in selected
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selected += region.id else selected -= region.id
                        count.text = activity.getString(R.string.map_region_selected, selected.size)
                    }
                }
                rows.addView(box)
            }
        }
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = render()
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = render()
        })
        render()
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_download_title)
            .setView(root)
            .setPositiveButton(R.string.map_region_download, null)
            .setNeutralButton(R.string.map_region_update, null)
            .setNegativeButton(R.string.map_region_remove, null)
            .create()
        dialog.setOnShowListener {
            style(dialog)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val picked = chosen(wantInstalled = false)
                dialog.dismiss()
                onDownload(picked)
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val picked = chosen(wantInstalled = true)
                dialog.dismiss()
                onUpdate(picked)
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                val picked = chosen(wantInstalled = true)
                if (picked.isEmpty()) {
                    dialog.dismiss()
                    onRemove(picked)
                    return@setOnClickListener
                }
                confirmRemove(activity, picked, style) {
                    dialog.dismiss()
                    onRemove(picked)
                }
            }
        }
        dialog.show()
    }

    /**
     * One scrollable window with every map layer: the basic style switches
     * first, then the optional catalog layers grouped by subject.
     */
    fun showLayers(
        activity: AppCompatActivity,
        baseLayers: List<BaseLayerOption>,
        onBaseToggle: (Int, Boolean) -> Unit,
        installedRegionNames: List<String>,
        enabled: Set<String>,
        onToggle: (CatalogLayer, Boolean) -> Unit,
        onNeedBasicMap: (CatalogLayer) -> Unit,
        hasElevation: Boolean = false,
        onNeedElevation: (CatalogLayer) -> Unit = {},
        onDeleteElevation: () -> Unit = {},
        style: (AlertDialog) -> Unit,
    ) {
        val pad = (12 * activity.resources.displayMetrics.density).toInt()
        val ink = ContextCompat.getColor(activity, R.color.text_primary)
        val muted = ContextCompat.getColor(activity, R.color.text_secondary)
        val accent = ContextCompat.getColor(activity, R.color.amber_accent)
        val hasBasicMap = installedRegionNames.isNotEmpty()
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad)
        }
        column.addView(TextView(activity).apply {
            setTextColor(muted)
            textSize = 13f
            text = activity.getString(R.string.map_all_layers_note)
        })
        if (baseLayers.isNotEmpty()) {
            column.addView(TextView(activity).apply {
                setTextColor(accent)
                text = activity.getString(R.string.map_layer_category_basic)
                textSize = 15f
                setPadding(0, pad, 0, pad / 4)
            })
            baseLayers.forEachIndexed { index, layer ->
                column.addView(CheckBox(activity).apply {
                    text = iconLabel(activity, layer.label, layer.id)
                    setTextColor(ink)
                    buttonTintList = ColorStateList.valueOf(accent)
                    isChecked = layer.checked
                    setOnCheckedChangeListener { _, checked ->
                        onBaseToggle(index, checked)
                    }
                })
            }
        }
        var layersDialog: AlertDialog? = null
        for (category in MapDataCatalog.categories()) {
            column.addView(TextView(activity).apply {
                setTextColor(accent)
                text = category
                textSize = 15f
                setPadding(0, pad, 0, pad / 4)
            })
            for (layer in MapDataCatalog.layers.filter { it.category == category }) {
                val onPhone = MapDataCatalog.onPhone(layer, hasBasicMap, hasElevation)
                var suppress = false
                val box = CheckBox(activity).apply {
                    text = iconLabel(activity, layer.name, layer.id)
                    setTextColor(ink)
                    buttonTintList = ColorStateList.valueOf(accent)
                    isChecked = onPhone && layer.id in enabled
                    setOnCheckedChangeListener { _, checked ->
                        if (suppress) return@setOnCheckedChangeListener
                        if (onPhone) {
                            onToggle(layer, checked)
                            return@setOnCheckedChangeListener
                        }
                        if (!checked) return@setOnCheckedChangeListener
                        if (layer.id in MapDataCatalog.DEM_IDS) {
                            suppress = true
                            isChecked = false
                            suppress = false
                            // Close the static layer list before the elevation
                            // flow: after the tiles arrive its checked state
                            // and installed state would otherwise be stale.
                            layersDialog?.dismiss()
                            onNeedElevation(layer)
                            return@setOnCheckedChangeListener
                        }
                        promptDownload(activity, layer, style) { accepted ->
                            suppress = true
                            isChecked = false
                            suppress = false
                            if (accepted) onNeedBasicMap(layer)
                        }
                    }
                }
                column.addView(box)
                if (layer.id == MapDataCatalog.ELEVATION_ID && hasElevation) {
                    column.addView(TextView(activity).apply {
                        setTextColor(accent)
                        textSize = 13f
                        text = activity.getString(R.string.map_layer_delete_elevation)
                        setPadding(pad * 2, 0, 0, pad / 2)
                        setOnClickListener { onDeleteElevation() }
                    })
                }
            }
        }
        val scroll = ScrollView(activity).apply { addView(column) }
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_layers_title)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        layersDialog = dialog
        dialog.setOnShowListener { style(dialog) }
        dialog.show()
    }

    /** Layer name preceded by a colored icon; emergency layers reuse their map marker style. */
    private fun iconLabel(
        activity: AppCompatActivity,
        name: String,
        key: String,
    ): CharSequence {
        val drawable = MapLayerIcons.drawable(activity, key)
        val size = drawable.intrinsicWidth.coerceAtLeast(1)
        drawable.setBounds(0, 0, size, size)
        val label = SpannableStringBuilder()
        label.append(" ")
        label.setSpan(CenteredImageSpan(drawable), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        label.append("  ")
        label.append(name)
        return label
    }

    /** Centers ImageSpan drawables on the checkbox text line on every supported API level. */
    private class CenteredImageSpan(drawable: Drawable) : ImageSpan(drawable) {
        override fun draw(
            canvas: Canvas,
            text: CharSequence?,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint,
        ) {
            val image = drawable ?: return
            canvas.save()
            val transY = ((bottom - top) - image.bounds.height()) / 2
            canvas.translate(x, (top + transY).toFloat())
            image.draw(canvas)
            canvas.restore()
        }
    }

    private fun countrySpinner(activity: AppCompatActivity, labels: List<String>, ink: Int): Spinner {
        val themed = ContextThemeWrapper(activity, R.style.ThemeOverlay_Ark_MapSpinner)
        val background = ContextCompat.getColor(activity, R.color.bg_dark)
        val spinner = Spinner(themed)
        val adapter = object : ArrayAdapter<String>(themed, android.R.layout.simple_spinner_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                return paint(super.getView(position, convertView, parent))
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                return paint(super.getDropDownView(position, convertView, parent))
            }

            private fun paint(view: View): View {
                (view as? TextView)?.setTextColor(ink)
                view.setBackgroundColor(background)
                return view
            }
        }
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinner.adapter = adapter
        spinner.setPopupBackgroundDrawable(ColorDrawable(background))
        spinner.setBackgroundColor(background)
        return spinner
    }

    private fun promptDownload(
        activity: AppCompatActivity,
        layer: CatalogLayer,
        style: (AlertDialog) -> Unit,
        onResult: (Boolean) -> Unit,
    ) {
        val canBasic = layer.extraDownloadBytes == 0L &&
            layer.styleIds.isNotEmpty() &&
            layer.downloadUrl == null &&
            layer.availability != MapAvailability.UNAVAILABLE &&
            layer.availability != MapAvailability.TEMPORARY
        val message = if (canBasic) {
            activity.getString(R.string.map_layer_download_basic, layer.description)
        } else {
            activity.getString(R.string.map_layer_download_unavailable, layer.description)
        }
        var answered = false
        fun finish(accepted: Boolean) {
            if (answered) return
            answered = true
            onResult(accepted)
        }
        val builder = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(activity.getString(R.string.map_layer_download_title, layer.name))
            .setMessage(message)
            .setOnCancelListener { finish(false) }
        if (canBasic) {
            builder
                .setPositiveButton(R.string.map_layer_download_basic_button) { _, _ -> finish(true) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> finish(false) }
        } else {
            builder.setPositiveButton(android.R.string.ok) { _, _ -> finish(false) }
        }
        val dialog = builder.create()
        dialog.setOnShowListener { style(dialog) }
        dialog.show()
    }

    private fun confirmRemove(
        activity: AppCompatActivity,
        regions: List<MapRegion>,
        style: (AlertDialog) -> Unit,
        onYes: () -> Unit,
    ) {
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_remove_title)
            .setMessage(activity.getString(R.string.map_remove_regions, regions.joinToString { it.name }))
            .setPositiveButton(R.string.map_remove_confirm) { _, _ -> onYes() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { style(dialog) }
        dialog.show()
    }

    private fun regionLine(
        activity: AppCompatActivity,
        region: MapRegion,
        installed: Boolean,
        bytes: Long,
        resumable: Long,
    ): CharSequence {
        val green = ContextCompat.getColor(activity, R.color.field_green)
        val muted = ContextCompat.getColor(activity, R.color.text_secondary)
        val stateText = when {
            installed -> activity.getString(R.string.map_region_downloaded, LibraryDownloadService.formatBytes(bytes))
            resumable > 0L -> activity.getString(R.string.map_region_partial, LibraryDownloadService.formatBytes(resumable))
            else -> activity.getString(R.string.map_region_not_downloaded)
        }
        val sb = SpannableStringBuilder()
        sb.append(region.name)
        sb.append("\n")
        val start = sb.length
        sb.append(stateText)
        val end = sb.length
        if (installed) {
            sb.setSpan(ForegroundColorSpan(green), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            sb.setSpan(ForegroundColorSpan(muted), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun storageNote(activity: AppCompatActivity, usableBytes: Long?): String {
        val free = if (usableBytes == null) {
            activity.getString(R.string.map_storage_unknown)
        } else {
            activity.getString(R.string.map_storage_free, LibraryDownloadService.formatBytes(usableBytes))
        }
        return free + "\n" + activity.getString(R.string.map_download_size_note)
    }

    private fun kindRank(kind: String): Int = when (kind) {
        "state" -> 0
        "province" -> 1
        "territory" -> 2
        "district" -> 3
        "capital" -> 4
        else -> 9
    }
}
