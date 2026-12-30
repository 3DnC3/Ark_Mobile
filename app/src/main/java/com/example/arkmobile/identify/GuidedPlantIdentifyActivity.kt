package com.example.arkmobile.identify

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.location.LocationManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.ArkActivity
import com.example.arkmobile.PhotoBitmaps
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.TopToast
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Guided multi-photo capture sequence for plant identification.
 *
 * Uses the existing [IdentifyCameraActivity] for every photo capture (no
 * duplicate camera code), evaluates image quality immediately after each
 * shot, lets the user skip unavailable plant parts or retake/remove just
 * the weak photo, and optionally accepts offline location/habitat/season
 * context before returning all evidence together as one session.
 */
class GuidedPlantIdentifyActivity : ArkActivity() {

    private val steps = PlantViewType.entries
    private var currentStepIndex = 0
    private val capturedPaths = linkedMapOf<PlantViewType, String>()
    private val skippedSteps = mutableSetOf<PlantViewType>()
    private val qualityReports = mutableMapOf<PlantViewType, PhotoQualityReport>()
    private var activeCaptureTarget: PlantViewType = PlantViewType.WHOLE_PLANT

    private var isRedFilterActive = false
    private var contextExpanded = false
    private var gpsLatitude: Double? = null
    private var gpsLongitude: Double? = null
    private var submitted = false

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val path = result.data?.getStringExtra(IdentifyCameraActivity.EXTRA_PHOTO_PATH)
        if (result.resultCode != RESULT_OK || path.isNullOrBlank() ||
            !File(path).let { it.isFile && it.length() > 0L }
        ) {
            deleteUnusableCapture(path, filesDir, accepted = false)
            return@registerForActivityResult
        }
        val target = activeCaptureTarget
        val previous = capturedPaths.put(target, path)
        if (previous != null && previous != path) deleteTempIfOwned(previous)
        skippedSteps.remove(target)
        qualityReports.remove(target)
        renderCurrentStep()
        renderTabsAndReview()
        evaluateQualityAsync(target, path)
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            launchCameraFor(activeCaptureTarget)
        } else {
            TopToast.makeText(this, R.string.identify_no_camera, Toast.LENGTH_LONG).show()
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            readLastKnownLocation()
        } else {
            findViewById<TextView>(R.id.tv_context_gps_status)?.apply {
                visibility = View.VISIBLE
                text = getString(R.string.guided_context_gps_denied)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_guided_plant_identify)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)

        if (savedInstanceState != null) {
            currentStepIndex = savedInstanceState.getInt(STATE_STEP, 0).coerceIn(0, steps.lastIndex)
            activeCaptureTarget = PlantViewType.fromName(savedInstanceState.getString(STATE_CAPTURE_TARGET))
            contextExpanded = savedInstanceState.getBoolean(STATE_CONTEXT_EXPANDED, false)
            savedInstanceState.getStringArrayList(STATE_SKIPPED)?.forEach {
                skippedSteps += PlantViewType.fromName(it)
            }
            val keys = savedInstanceState.getStringArrayList(STATE_CAPTURED_KEYS).orEmpty()
            val vals = savedInstanceState.getStringArrayList(STATE_CAPTURED_VALS).orEmpty()
            keys.zip(vals).forEach { (k, v) ->
                if (File(v).isFile) {
                    val view = PlantViewType.fromName(k)
                    capturedPaths[view] = v
                    evaluateQualityAsync(view, v)
                }
            }
            if (savedInstanceState.getBoolean(STATE_HAS_GPS, false)) {
                gpsLatitude = savedInstanceState.getDouble(STATE_GPS_LAT)
                gpsLongitude = savedInstanceState.getDouble(STATE_GPS_LON)
            }
        }

        setupControls()
        setupContextCard()
        applyTheme()
        renderTabsAndReview()
        renderCurrentStep()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_STEP, currentStepIndex)
        outState.putString(STATE_CAPTURE_TARGET, activeCaptureTarget.name)
        outState.putBoolean(STATE_CONTEXT_EXPANDED, contextExpanded)
        outState.putStringArrayList(STATE_SKIPPED, ArrayList(skippedSteps.map { it.name }))
        outState.putStringArrayList(STATE_CAPTURED_KEYS, ArrayList(capturedPaths.keys.map { it.name }))
        outState.putStringArrayList(STATE_CAPTURED_VALS, ArrayList(capturedPaths.values))
        if (gpsLatitude != null && gpsLongitude != null) {
            outState.putBoolean(STATE_HAS_GPS, true)
            outState.putDouble(STATE_GPS_LAT, gpsLatitude!!)
            outState.putDouble(STATE_GPS_LON, gpsLongitude!!)
        }
    }

    override fun onDestroy() {
        // Delete unsubmitted temporary photos when cancelling so we don't store
        // unwanted images permanently on disk.
        if (!submitted && !isChangingConfigurations) {
            capturedPaths.values.forEach(::deleteTempIfOwned)
        }
        super.onDestroy()
    }

    private fun setupControls() {
        findViewById<ImageButton>(R.id.btn_guided_back)?.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        findViewById<MaterialButton>(R.id.btn_guided_cancel)?.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }
        findViewById<MaterialButton>(R.id.btn_step_capture)?.setOnClickListener {
            activeCaptureTarget = steps[currentStepIndex]
            launchCameraFor(activeCaptureTarget)
        }
        findViewById<MaterialButton>(R.id.btn_step_skip)?.setOnClickListener {
            val step = steps[currentStepIndex]
            capturedPaths.remove(step)?.let(::deleteTempIfOwned)
            qualityReports.remove(step)
            skippedSteps += step
            if (currentStepIndex < steps.lastIndex) {
                currentStepIndex++
            }
            renderTabsAndReview()
            renderCurrentStep()
        }
        findViewById<MaterialButton>(R.id.btn_step_remove)?.setOnClickListener {
            val step = steps[currentStepIndex]
            capturedPaths.remove(step)?.let(::deleteTempIfOwned)
            qualityReports.remove(step)
            renderTabsAndReview()
            renderCurrentStep()
        }
        findViewById<MaterialButton>(R.id.btn_step_prev)?.setOnClickListener {
            if (currentStepIndex > 0) {
                currentStepIndex--
                renderTabsAndReview()
                renderCurrentStep()
            }
        }
        findViewById<MaterialButton>(R.id.btn_step_next)?.setOnClickListener {
            if (currentStepIndex < steps.lastIndex) {
                currentStepIndex++
                renderTabsAndReview()
                renderCurrentStep()
            }
        }
        findViewById<MaterialButton>(R.id.btn_guided_submit)?.setOnClickListener {
            submitSession()
        }
    }

    private fun setupContextCard() {
        val body = findViewById<View>(R.id.layout_context_body) ?: return
        val chevron = findViewById<ImageView>(R.id.iv_context_chevron)
        body.visibility = if (contextExpanded) View.VISIBLE else View.GONE
        chevron?.rotation = if (contextExpanded) 180f else 0f
        findViewById<View>(R.id.layout_context_header)?.setOnClickListener {
            contextExpanded = !contextExpanded
            body.visibility = if (contextExpanded) View.VISIBLE else View.GONE
            chevron?.rotation = if (contextExpanded) 180f else 0f
        }

        val habitatLabels = listOf(getString(R.string.guided_context_none)) +
            PlantHabitat.entries.map { it.label }
        findViewById<Spinner>(R.id.spinner_context_habitat)?.adapter = ArrayAdapter(
            this,
            R.layout.item_category_spinner,
            habitatLabels,
        ).apply { setDropDownViewResource(R.layout.item_category_dropdown) }

        val seasonLabels = listOf(getString(R.string.guided_context_none)) +
            PlantSeason.entries.map { it.label }
        findViewById<Spinner>(R.id.spinner_context_season)?.adapter = ArrayAdapter(
            this,
            R.layout.item_category_spinner,
            seasonLabels,
        ).apply { setDropDownViewResource(R.layout.item_category_dropdown) }

        findViewById<MaterialButton>(R.id.btn_context_gps)?.setOnClickListener {
            val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (hasFine || hasCoarse) {
                readLastKnownLocation()
            } else {
                locationPermissionLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                )
            }
        }
        if (gpsLatitude != null && gpsLongitude != null) {
            showGpsCoordinates(gpsLatitude!!, gpsLongitude!!)
        }
    }

    private fun readLastKnownLocation() {
        val statusView = findViewById<TextView>(R.id.tv_context_gps_status)
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return
        val manager = getSystemService(LocationManager::class.java) ?: return
        val best = runCatching {
            val providers = listOfNotNull(
                if (hasFine) LocationManager.GPS_PROVIDER else null,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
            )
            providers.mapNotNull { provider ->
                runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
            }.maxByOrNull { it.time }
        }.getOrNull()
        if (best != null) {
            gpsLatitude = best.latitude
            gpsLongitude = best.longitude
            showGpsCoordinates(best.latitude, best.longitude)
        } else {
            statusView?.apply {
                visibility = View.VISIBLE
                text = getString(R.string.guided_context_gps_unavailable)
            }
        }
    }

    private fun showGpsCoordinates(lat: Double, lon: Double) {
        findViewById<TextView>(R.id.tv_context_gps_status)?.apply {
            visibility = View.VISIBLE
            text = String.format(Locale.US, "GPS attached (offline): %.3f, %.3f", lat, lon)
        }
    }

    private fun launchCameraFor(viewType: PlantViewType) {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        activeCaptureTarget = viewType
        try {
            cameraLauncher.launch(IdentifyCameraActivity.createIntent(this))
        } catch (_: Exception) {
            TopToast.makeText(this, R.string.identify_no_camera, Toast.LENGTH_LONG).show()
        }
    }

    private fun evaluateQualityAsync(viewType: PlantViewType, path: String) {
        lifecycleScope.launch {
            val report = PhotoQualityEvaluator.evaluate(path, viewType)
            if (isDestroyed || capturedPaths[viewType] != path) return@launch
            qualityReports[viewType] = report
            renderTabsAndReview()
            if (steps[currentStepIndex] == viewType) renderCurrentStep()
        }
    }

    private fun renderCurrentStep() {
        val step = steps[currentStepIndex]
        val path = capturedPaths[step]
        val skipped = step in skippedSteps && path == null
        val report = qualityReports[step]

        findViewById<TextView>(R.id.tv_step_name)?.text = "${currentStepIndex + 1}. ${step.displayName}"
        findViewById<TextView>(R.id.tv_step_requirement)?.text = step.requirementLabel
        findViewById<TextView>(R.id.tv_step_guidance)?.text = step.guidance
        findViewById<TextView>(R.id.tv_step_tip)?.text = step.shortTip

        val illustrationGroup = findViewById<View>(R.id.layout_step_illustration)
        val illustrationImg = findViewById<ImageView>(R.id.iv_step_illustration)
        val previewImg = findViewById<ImageView>(R.id.iv_step_preview)
        val skippedBadge = findViewById<TextView>(R.id.tv_step_skipped_badge)
        val qualityView = findViewById<TextView>(R.id.tv_step_quality)
        val captureBtn = findViewById<MaterialButton>(R.id.btn_step_capture)
        val skipBtn = findViewById<MaterialButton>(R.id.btn_step_skip)
        val removeBtn = findViewById<MaterialButton>(R.id.btn_step_remove)

        illustrationImg?.setImageResource(illustrationFor(step))

        if (path != null) {
            illustrationGroup?.visibility = View.GONE
            skippedBadge?.visibility = View.GONE
            previewImg?.visibility = View.VISIBLE
            loadThumbnailInto(path, previewImg, maxSide = 480)
            captureBtn?.text = getString(R.string.guided_identify_retake)
            skipBtn?.visibility = View.GONE
            removeBtn?.visibility = View.VISIBLE
            if (report != null) {
                qualityView?.visibility = View.VISIBLE
                if (report.needsRetake) {
                    qualityView?.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
                    qualityView?.text = "⚠ ${report.guidance ?: "Consider retaking this photo."}"
                } else {
                    qualityView?.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
                    qualityView?.text = "✓ Photo clarity looks good."
                }
            } else {
                qualityView?.visibility = View.VISIBLE
                qualityView?.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                qualityView?.text = getString(R.string.guided_identify_checking_quality)
            }
        } else if (skipped) {
            illustrationGroup?.visibility = View.GONE
            previewImg?.visibility = View.GONE
            skippedBadge?.visibility = View.VISIBLE
            qualityView?.visibility = View.GONE
            captureBtn?.text = getString(R.string.guided_identify_capture)
            skipBtn?.visibility = View.GONE
            removeBtn?.visibility = View.GONE
        } else {
            illustrationGroup?.visibility = View.VISIBLE
            previewImg?.visibility = View.GONE
            skippedBadge?.visibility = View.GONE
            qualityView?.visibility = View.GONE
            captureBtn?.text = getString(R.string.guided_identify_capture)
            skipBtn?.visibility = View.VISIBLE
            removeBtn?.visibility = View.GONE
        }

        findViewById<MaterialButton>(R.id.btn_step_prev)?.isEnabled = currentStepIndex > 0
        findViewById<MaterialButton>(R.id.btn_step_next)?.isEnabled = currentStepIndex < steps.lastIndex
    }

    private fun renderTabsAndReview() {
        val accent = accentColor()
        val cardBg = ContextCompat.getColor(this, R.color.card_bg)
        val stroke = ContextCompat.getColor(this, R.color.card_stroke)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)

        val capturedCount = capturedPaths.size
        val handledCount = capturedPaths.size + skippedSteps.count { it !in capturedPaths }
        findViewById<TextView>(R.id.tv_guided_progress)?.text =
            getString(R.string.guided_identify_progress, capturedCount, steps.size)
        findViewById<ProgressBar>(R.id.progress_guided_steps)?.progress = handledCount

        val submitBtn = findViewById<MaterialButton>(R.id.btn_guided_submit)
        submitBtn?.isEnabled = capturedCount > 0
        submitBtn?.text = if (capturedCount == 0) {
            getString(R.string.guided_identify_submit_empty)
        } else {
            resources.getQuantityString(
                R.plurals.guided_identify_submit_count,
                capturedCount,
                capturedCount,
            )
        }

        // Rebuild step tabs. Three columns keep Bark on screen at phone width.
        val tabRow = findViewById<GridLayout>(R.id.layout_step_tabs)
        tabRow?.removeAllViews()
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val bgDark = ContextCompat.getColor(this, R.color.bg_dark)
        steps.forEachIndexed { index, step ->
            val hasPhoto = step in capturedPaths
            val isSkipped = step in skippedSteps && !hasPhoto
            val hasIssue = qualityReports[step]?.needsRetake == true
            val labelPrefix = when {
                hasPhoto && hasIssue -> "⚠ "
                hasPhoto -> "✓ "
                isSkipped -> "— "
                else -> ""
            }
            val selected = index == currentStepIndex
            val chip = MaterialButton(this).apply {
                text = "$labelPrefix${step.displayName}"
                textSize = 12f
                maxLines = 2
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                minimumHeight = 0
                minHeight = 0
                insetTop = 0
                insetBottom = 0
                setPadding(dp(8), dp(6), dp(8), dp(6))
                cornerRadius = dp(16)
                val filled = selected && !isRedFilterActive
                strokeWidth = dp(if (selected) 2 else 1)
                strokeColor = ColorStateList.valueOf(if (selected) accent else stroke)
                setBackgroundColor(if (filled) accent else cardBg)
                setTextColor(
                    when {
                        filled -> bgDark
                        selected || hasPhoto -> textPrimary
                        else -> textSecondary
                    },
                )
                setOnClickListener {
                    currentStepIndex = index
                    renderTabsAndReview()
                    renderCurrentStep()
                }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = 0
                height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            tabRow?.addView(chip, lp)
        }

        // Rebuild thumbnail review strip.
        val reviewHeader = findViewById<TextView>(R.id.tv_review_header)
        val strip = findViewById<LinearLayout>(R.id.layout_review_strip)
        strip?.removeAllViews()
        if (capturedPaths.isEmpty()) {
            reviewHeader?.text = getString(R.string.guided_identify_review_empty)
        } else {
            reviewHeader?.text = getString(R.string.guided_identify_review_header)
            capturedPaths.forEach { (viewType, path) ->
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, 0, dp(8), 0)
                    setOnClickListener {
                        currentStepIndex = steps.indexOf(viewType)
                        renderTabsAndReview()
                        renderCurrentStep()
                    }
                }
                val thumb = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(cardBg)
                }
                loadThumbnailInto(path, thumb, maxSide = 160)
                val caption = TextView(this).apply {
                    val issueDot = if (qualityReports[viewType]?.needsRetake == true) " ⚠" else ""
                    text = shortTabLabel(viewType) + issueDot
                    textSize = 10f
                    setTextColor(
                        if (qualityReports[viewType]?.needsRetake == true) {
                            ContextCompat.getColor(this@GuidedPlantIdentifyActivity, R.color.text_primary)
                        } else {
                            textSecondary
                        },
                    )
                    gravity = Gravity.CENTER
                }
                item.addView(thumb)
                item.addView(caption)
                strip?.addView(item)
            }
        }
    }

    private fun loadThumbnailInto(path: String, view: ImageView?, maxSide: Int) {
        if (view == null) return
        view.tag = path
        lifecycleScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                PhotoBitmaps.decodeUpright(path, maxSide)
            }
            if (isDestroyed || view.tag != path) {
                bitmap?.recycle()
                return@launch
            }
            view.setImageBitmap(bitmap)
        }
    }

    private fun submitSession() {
        if (capturedPaths.isEmpty()) return
        submitted = true
        val paths = ArrayList<String>(capturedPaths.size)
        val views = ArrayList<String>(capturedPaths.size)
        capturedPaths.forEach { (viewType, path) ->
            paths += path
            views += viewType.name
        }
        val region = findViewById<EditText>(R.id.et_context_region)?.text?.toString()?.trim().orEmpty()
        val habitatIndex = findViewById<Spinner>(R.id.spinner_context_habitat)?.selectedItemPosition ?: 0
        val habitat = if (habitatIndex > 0) PlantHabitat.entries[habitatIndex - 1].name else ""
        val seasonIndex = findViewById<Spinner>(R.id.spinner_context_season)?.selectedItemPosition ?: 0
        val season = if (seasonIndex > 0) PlantSeason.entries[seasonIndex - 1].name else ""

        val data = Intent().apply {
            putStringArrayListExtra(EXTRA_PHOTO_PATHS, paths)
            putStringArrayListExtra(EXTRA_PHOTO_VIEWS, views)
            putExtra(EXTRA_CONTEXT_REGION, region)
            putExtra(EXTRA_CONTEXT_HABITAT, habitat)
            putExtra(EXTRA_CONTEXT_SEASON, season)
            if (gpsLatitude != null && gpsLongitude != null) {
                putExtra(EXTRA_CONTEXT_HAS_GPS, true)
                putExtra(EXTRA_CONTEXT_LAT, gpsLatitude!!)
                putExtra(EXTRA_CONTEXT_LON, gpsLongitude!!)
            }
        }
        setResult(RESULT_OK, data)
        finish()
    }

    private fun applyTheme() {
        val accent = accentColor()
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val card = ContextCompat.getColor(this, R.color.card_bg)
        val stroke = ContextCompat.getColor(this, R.color.card_stroke)
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)
        val textDisabled = ContextCompat.getColor(this, R.color.text_disabled)
        findViewById<ImageButton>(R.id.btn_guided_back)?.imageTintList = ColorStateList.valueOf(accent)
        findViewById<ProgressBar>(R.id.progress_guided_steps)?.progressTintList = ColorStateList.valueOf(accent)
        findViewById<MaterialButton>(R.id.btn_step_capture)?.apply {
            setTextColor(if (isRedFilterActive) textPrimary else accent)
            strokeColor = ColorStateList.valueOf(accent)
        }
        findViewById<MaterialButton>(R.id.btn_step_remove)?.setTextColor(textPrimary)
        findViewById<MaterialButton>(R.id.btn_step_skip)?.setTextColor(enabledColors(textSecondary, textDisabled))
        findViewById<MaterialButton>(R.id.btn_step_prev)?.setTextColor(enabledColors(textSecondary, textDisabled))
        findViewById<MaterialButton>(R.id.btn_guided_cancel)?.setTextColor(enabledColors(textSecondary, textDisabled))
        findViewById<MaterialButton>(R.id.btn_step_next)?.setTextColor(
            enabledColors(if (isRedFilterActive) textPrimary else accent, textDisabled),
        )
        findViewById<MaterialButton>(R.id.btn_context_gps)?.apply {
            setTextColor(if (isRedFilterActive) textPrimary else accent)
            strokeColor = ColorStateList.valueOf(accent)
        }
        findViewById<MaterialButton>(R.id.btn_guided_submit)?.apply {
            if (isRedFilterActive) {
                backgroundTintList = enabledColors(card, card)
                setTextColor(enabledColors(textPrimary, textDisabled))
                strokeWidth = dp(2)
                strokeColor = enabledColors(accent, stroke)
            } else {
                backgroundTintList = enabledColors(accent, stroke)
                setTextColor(enabledColors(bg, textSecondary))
                strokeWidth = dp(1)
                strokeColor = enabledColors(accent, stroke)
            }
        }
        findViewById<ImageView>(R.id.iv_context_chevron)?.imageTintList =
            ColorStateList.valueOf(accent)
        findViewById<MaterialCardView>(R.id.card_guided_step)?.strokeColor =
            ContextCompat.getColor(this, R.color.card_stroke)
        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bg)
    }

    private fun enabledColors(enabled: Int, disabled: Int): ColorStateList = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(disabled, enabled),
    )

    /** Amber stays the accent. The red filter grades the window; a low-luma red swatch would hide the label. */
    private fun accentColor(): Int = ContextCompat.getColor(this, R.color.amber_accent)

    private fun illustrationFor(viewType: PlantViewType): Int = when (viewType) {
        PlantViewType.WHOLE_PLANT -> R.drawable.ic_plant_whole
        PlantViewType.LEAVES -> R.drawable.ic_plant_leaf
        PlantViewType.FLOWERS -> R.drawable.ic_plant_flower
        PlantViewType.FRUIT_SEEDS -> R.drawable.ic_plant_fruit
        PlantViewType.STEM_BARK -> R.drawable.ic_plant_bark
    }

    private fun shortTabLabel(viewType: PlantViewType): String = when (viewType) {
        PlantViewType.WHOLE_PLANT -> "Whole"
        PlantViewType.LEAVES -> "Leaves"
        PlantViewType.FLOWERS -> "Flowers"
        PlantViewType.FRUIT_SEEDS -> "Fruit"
        PlantViewType.STEM_BARK -> "Bark"
    }

    private fun deleteTempIfOwned(path: String) {
        runCatching {
            val file = File(path)
            val identifyDir = File(filesDir, "identify")
            if (file.parentFile?.canonicalPath == identifyDir.canonicalPath) {
                file.delete()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        const val EXTRA_PHOTO_PATHS = "extra_photo_paths"
        const val EXTRA_PHOTO_VIEWS = "extra_photo_views"
        const val EXTRA_CONTEXT_REGION = "extra_context_region"
        const val EXTRA_CONTEXT_HABITAT = "extra_context_habitat"
        const val EXTRA_CONTEXT_SEASON = "extra_context_season"
        const val EXTRA_CONTEXT_HAS_GPS = "extra_context_has_gps"
        const val EXTRA_CONTEXT_LAT = "extra_context_lat"
        const val EXTRA_CONTEXT_LON = "extra_context_lon"

        private const val STATE_STEP = "state_step"
        private const val STATE_CAPTURE_TARGET = "state_capture_target"
        private const val STATE_CONTEXT_EXPANDED = "state_context_expanded"
        private const val STATE_SKIPPED = "state_skipped"
        private const val STATE_CAPTURED_KEYS = "state_captured_keys"
        private const val STATE_CAPTURED_VALS = "state_captured_vals"
        private const val STATE_HAS_GPS = "state_has_gps"
        private const val STATE_GPS_LAT = "state_gps_lat"
        private const val STATE_GPS_LON = "state_gps_lon"

        fun createIntent(context: Context, redFilterActive: Boolean = false): Intent =
            Intent(context, GuidedPlantIdentifyActivity::class.java)
                .putExtra(EXTRA_RED_FILTER_ACTIVE, redFilterActive)

        fun parsePhotos(data: Intent?): List<CapturedPlantPhoto> {
            val paths = data?.getStringArrayListExtra(EXTRA_PHOTO_PATHS).orEmpty()
            val views = data?.getStringArrayListExtra(EXTRA_PHOTO_VIEWS).orEmpty()
            return paths.mapIndexedNotNull { idx, path ->
                if (path.isBlank() || !File(path).isFile) return@mapIndexedNotNull null
                val viewType = PlantViewType.fromName(views.getOrNull(idx))
                CapturedPlantPhoto(viewType = viewType, path = path)
            }
        }

        fun parseContext(data: Intent?): PlantContext? {
            if (data == null) return null
            val region = data.getStringExtra(EXTRA_CONTEXT_REGION).orEmpty().trim()
            val habitat = PlantHabitat.fromName(data.getStringExtra(EXTRA_CONTEXT_HABITAT))
            val season = PlantSeason.fromName(data.getStringExtra(EXTRA_CONTEXT_SEASON))
            val hasGps = data.getBooleanExtra(EXTRA_CONTEXT_HAS_GPS, false)
            val lat = if (hasGps) data.getDoubleExtra(EXTRA_CONTEXT_LAT, 0.0) else null
            val lon = if (hasGps) data.getDoubleExtra(EXTRA_CONTEXT_LON, 0.0) else null
            val ctx = PlantContext(region, habitat, season, lat, lon)
            return if (ctx.isEmpty()) null else ctx
        }
    }
}
