package com.example.arkmobile.map

import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.R
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

internal object MapRouteUi {
    fun open(
        activity: AppCompatActivity,
        pins: List<MapMemoryPin>,
        origin: LonLat?,
        archives: List<File>,
        formatDistance: (Double) -> String,
        style: (AlertDialog) -> Unit,
        onBearing: (MapMemoryPin) -> Unit,
        onPickOnMap: (TravelMode) -> Unit,
        onRoute: (RouteResult, TravelMode, String, LonLat) -> Unit,
    ) {
        val ink = ContextCompat.getColor(activity, R.color.text_primary)
        val accent = ContextCompat.getColor(activity, R.color.amber_accent)
        val pad = (12 * activity.resources.displayMetrics.density).toInt()
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val drive = modeBox(activity, activity.getString(R.string.map_route_drive), ink, accent, true)
        val walk = modeBox(activity, activity.getString(R.string.map_route_walk), ink, accent, false)
        val bike = modeBox(activity, activity.getString(R.string.map_route_bike), ink, accent, false)
        val boxes = listOf(drive, walk, bike)
        val modes = listOf(TravelMode.DRIVE, TravelMode.WALK, TravelMode.BICYCLE)
        var suppress = false
        boxes.forEachIndexed { index, box ->
            box.setOnCheckedChangeListener { _, checked ->
                if (suppress) return@setOnCheckedChangeListener
                if (!checked) {
                    if (boxes.none { it.isChecked }) {
                        suppress = true
                        box.isChecked = true
                        suppress = false
                    }
                    return@setOnCheckedChangeListener
                }
                suppress = true
                boxes.forEachIndexed { other, item -> item.isChecked = other == index }
                suppress = false
            }
        }
        val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        boxes.forEach { modeRow.addView(it) }
        column.addView(modeRow)
        fun mode(): TravelMode = modes[boxes.indexOfFirst { it.isChecked }.coerceAtLeast(0)]

        val listLayout = activity.layoutInflater.inflate(R.layout.dialog_map_list, null)
        val search = listLayout.findViewById<EditText>(R.id.edit_map_search)
        val list = listLayout.findViewById<ListView>(R.id.list_map_rows)
        val empty = listLayout.findViewById<TextView>(R.id.tv_map_list_empty)
        search.hint = activity.getString(R.string.map_route_search_hint)
        column.addView(listLayout)
        lateinit var dialog: AlertDialog
        val actions = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, pad / 2, 0, 0)
        }
        actions.addView(textButton(activity, activity.getString(R.string.map_route_nearby), ink) {
            dialog.dismiss()
            showNearby(activity, archives, origin, mode(), formatDistance, style, onRoute)
        })
        actions.addView(textButton(activity, activity.getString(R.string.map_route_pick), ink) {
            dialog.dismiss()
            onPickOnMap(mode())
        })
        if (pins.isNotEmpty()) {
            actions.addView(textButton(activity, activity.getString(R.string.map_route_bearing), ink) {
                dialog.dismiss()
                choosePin(activity, pins, style, onBearing)
            })
        }
        column.addView(actions)

        var hits = emptyList<PlaceHit>()
        var searchGeneration = 0
        fun showSearchHits(query: String, places: List<PlaceHit>) {
            val pinHits = pins.filter {
                query.isBlank() || it.title.contains(query, ignoreCase = true) || it.notes.contains(query, ignoreCase = true)
            }.map { pin ->
                val distance = if (origin == null) Double.POSITIVE_INFINITY else Geo.meters(origin, LonLat(pin.longitude, pin.latitude))
                val direction = if (origin == null) "" else MapNavigation.compassPoint(Geo.bearingDegrees(origin, LonLat(pin.longitude, pin.latitude)))
                PlaceHit(pin.title, "pin", pin.latitude, pin.longitude, pin.notes, "", distance, direction)
            }
            hits = (places + pinHits).sortedBy { it.distanceMeters }.take(40)
            val lines = hits.map { hit -> hitLine(activity, hit, formatDistance) }
            list.adapter = ArrayAdapter(activity, R.layout.item_map_line, android.R.id.text1, lines)
            empty.visibility = if (hits.isEmpty()) View.VISIBLE else View.GONE
            empty.text = activity.getString(R.string.map_route_source)
            list.visibility = if (hits.isEmpty()) View.GONE else View.VISIBLE
        }
        fun render(query: String) {
            val generation = ++searchGeneration
            activity.lifecycleScope.launch {
                val places = withContext(Dispatchers.IO) {
                    if (archives.any { RoadGraphs.isFresh(it) }) {
                        RoadGraphs.search(archives, query, origin, 30)
                    } else {
                        emptyList()
                    }
                }
                if (generation != searchGeneration) return@launch
                showSearchHits(query, places)
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = render(s?.toString().orEmpty())
        })
        render("")

        dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_route_title)
            .setMessage(R.string.map_route_intro)
            .setView(column)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        list.setOnItemClickListener { _, _, position, _ ->
            val hit = hits.getOrNull(position) ?: return@setOnItemClickListener
            val selected = mode()
            dialog.dismiss()
            if (hit.kind == "pin") {
                val pin = pins.firstOrNull { it.title == hit.name && it.latitude == hit.lat && it.longitude == hit.lon }
                if (pin != null && archives.isEmpty()) {
                    onBearing(pin)
                    return@setOnItemClickListener
                }
            }
            routeTo(activity, archives, origin, LonLat(hit.lon, hit.lat), hit.name, selected, style, onRoute)
        }
        dialog.setOnShowListener { style(dialog) }
        dialog.show()
    }

    fun routeTo(
        activity: AppCompatActivity,
        archives: List<File>,
        origin: LonLat?,
        destination: LonLat,
        name: String,
        mode: TravelMode,
        style: (AlertDialog) -> Unit,
        onRoute: (RouteResult, TravelMode, String, LonLat) -> Unit,
    ) {
        if (origin == null) {
            tell(activity, activity.getString(R.string.map_gps_unavailable), style)
            return
        }
        if (archives.isEmpty()) {
            tell(activity, activity.getString(R.string.map_route_need_map), style)
            return
        }
        ensureGraph(activity, archives, style) {
            val working = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
                .setMessage(R.string.map_route_working)
                .setCancelable(false)
                .create()
            working.setOnShowListener { style(working) }
            working.show()
            activity.lifecycleScope.launch {
                val route = withContext(Dispatchers.IO) {
                    runCatching { RoadGraphs.route(archives, origin, destination, mode) }.getOrNull()
                }
                runCatching { if (working.isShowing) working.dismiss() }
                if (route == null || route.points.size < 2) {
                    tell(activity, activity.getString(R.string.map_route_none), style)
                } else {
                    onRoute(route, mode, name, destination)
                }
            }
        }
    }

    private fun showNearby(
        activity: AppCompatActivity,
        archives: List<File>,
        origin: LonLat?,
        mode: TravelMode,
        formatDistance: (Double) -> String,
        style: (AlertDialog) -> Unit,
        onRoute: (RouteResult, TravelMode, String, LonLat) -> Unit,
    ) {
        if (origin == null) {
            tell(activity, activity.getString(R.string.map_gps_unavailable), style)
            return
        }
        val labels = listOf(
            activity.getString(R.string.map_route_kind_hospital) to setOf("hospital"),
            activity.getString(R.string.map_route_kind_pharmacy) to setOf("pharmacy"),
            activity.getString(R.string.map_route_kind_police) to setOf("police"),
            activity.getString(R.string.map_route_kind_fire) to setOf("fire_station", "fire"),
            activity.getString(R.string.map_route_kind_water) to setOf("drinking_water", "water_point", "spring"),
            activity.getString(R.string.map_route_kind_shelter) to setOf("shelter", "hut", "camp_site"),
            activity.getString(R.string.map_route_kind_fuel) to setOf("fuel"),
            activity.getString(R.string.map_route_kind_food) to setOf("supermarket", "grocery", "convenience"),
        )
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_route_nearby)
            .setItems(labels.map { it.first }.toTypedArray(), null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            style(dialog)
            dialog.listView.setOnItemClickListener { _, _, position, _ ->
                dialog.dismiss()
                val kinds = labels[position].second
                ensureGraph(activity, archives, style) {
                    activity.lifecycleScope.launch {
                        val hits = withContext(Dispatchers.IO) {
                            RoadGraphs.nearby(archives, origin, kinds, 30)
                        }
                        if (hits.isEmpty()) {
                            tell(activity, activity.getString(R.string.map_route_nearby_empty), style)
                        } else {
                            showHits(activity, hits, formatDistance, style) { hit ->
                                routeTo(activity, archives, origin, LonLat(hit.lon, hit.lat), hit.name, mode, style, onRoute)
                            }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showHits(
        activity: AppCompatActivity,
        hits: List<PlaceHit>,
        formatDistance: (Double) -> String,
        style: (AlertDialog) -> Unit,
        onPick: (PlaceHit) -> Unit,
    ) {
        val lines = hits.map { hitLine(activity, it, formatDistance) }
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_route_nearby)
            .setItems(lines.toTypedArray()) { _, which -> onPick(hits[which]) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { style(dialog) }
        dialog.show()
    }

    private fun choosePin(
        activity: AppCompatActivity,
        pins: List<MapMemoryPin>,
        style: (AlertDialog) -> Unit,
        onBearing: (MapMemoryPin) -> Unit,
    ) {
        val lines = pins.map { it.title }.toTypedArray()
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_bearing_title)
            .setMessage(R.string.map_navigate_intro)
            .setItems(lines) { _, which -> onBearing(pins[which]) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { style(dialog) }
        dialog.show()
    }

    private fun ensureGraph(
        activity: AppCompatActivity,
        archives: List<File>,
        style: (AlertDialog) -> Unit,
        next: () -> Unit,
    ) {
        val stale = archives.filter { it.isFile && !RoadGraphs.isFresh(it) }
        if (stale.isEmpty()) {
            next()
            return
        }
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_route_build_title)
            .setMessage(activity.getString(R.string.map_route_build_body, stale.size))
            .setPositiveButton(R.string.map_route_build_button, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            style(dialog)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                build(activity, stale, style, next)
            }
        }
        dialog.show()
    }

    private fun build(
        activity: AppCompatActivity,
        archives: List<File>,
        style: (AlertDialog) -> Unit,
        next: () -> Unit,
    ) {
        val stop = AtomicBoolean(false)
        val progress = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_route_build_title)
            .setMessage(R.string.map_route_build_working)
            .setNegativeButton(android.R.string.cancel) { _, _ -> stop.set(true) }
            .create()
        progress.setOnShowListener { style(progress) }
        progress.show()
        activity.lifecycleScope.launch {
            val failure = withContext(Dispatchers.IO) {
                runCatching {
                    for (archive in archives) {
                        if (stop.get()) return@runCatching
                        RoadGraphs.build(archive, { stop.get() }) { text ->
                            activity.runOnUiThread { progress.setMessage(text) }
                        }
                    }
                }.exceptionOrNull()
            }
            if (progress.isShowing) progress.dismiss()
            when {
                stop.get() -> Unit
                failure != null && !failure.message.orEmpty().contains("stopped", ignoreCase = true) ->
                    tell(activity, failure.message ?: activity.getString(R.string.map_route_build_failed), style)
                archives.all { RoadGraphs.isFresh(it) } -> next()
            }
        }
    }

    private fun hitLine(activity: AppCompatActivity, hit: PlaceHit, formatDistance: (Double) -> String): String {
        val kind = if (hit.kind == "pin") activity.getString(R.string.map_route_saved_pin) else hit.kind.ifBlank { activity.getString(R.string.map_route_place) }
        val where = if (hit.distanceMeters.isFinite()) {
            formatDistance(hit.distanceMeters) + " " + hit.direction
        } else {
            ""
        }
        val address = hit.address.ifBlank { "" }
        val phone = hit.phone.ifBlank { "" }
        return listOf(hit.name, kind, where, address, phone).filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun modeBox(activity: AppCompatActivity, label: String, ink: Int, accent: Int, checked: Boolean): CheckBox {
        return CheckBox(activity).apply {
            text = label
            setTextColor(ink)
            buttonTintList = android.content.res.ColorStateList.valueOf(accent)
            isChecked = checked
        }
    }

    private fun textButton(activity: AppCompatActivity, label: String, ink: Int, onClick: () -> Unit): MaterialButton {
        return MaterialButton(activity).apply {
            text = label
            setTextColor(ink)
            textSize = 12f
            setOnClickListener { onClick() }
        }
    }

    private fun tell(activity: AppCompatActivity, message: String, style: (AlertDialog) -> Unit) {
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener { style(dialog) }
        dialog.show()
    }
}
