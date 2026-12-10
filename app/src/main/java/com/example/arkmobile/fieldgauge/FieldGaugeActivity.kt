package com.example.arkmobile.fieldgauge

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager

enum class Tool(val title: String) {
    LEVEL("Digital level"), INCLINE("Inclinometer & slope"), ANGLE("Angle finder"),
    RELATIVE("Relative angle"), ALIGN("Alignment check"), VEHICLE("Pitch & roll / vehicle"),
    PLUMB("Plumb line"), FLAT("Surface flatness"), HEIGHT("Height & distance"),
    TRIPOD("Tripod / mast leveling"), LOG("Measurement log"), CALIBRATE("Calibrate")
}

class FieldGaugeActivity : ComponentActivity() {
    private lateinit var sensor: TiltSensor
    private var isRedFilterActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        ScreenDisplay.apply(
            window,
            SettingsManager(this),
            isRedFilterActive,
            getColor(R.color.bg_dark),
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sensor = TiltSensor(this)
        val log = LogStore(this)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = colorResource(R.color.amber_accent),
                    onPrimary = colorResource(R.color.bg_dark),
                    primaryContainer = colorResource(R.color.card_stroke),
                    onPrimaryContainer = colorResource(R.color.text_primary),
                    secondary = colorResource(R.color.amber_accent),
                    onSecondary = colorResource(R.color.bg_dark),
                    secondaryContainer = colorResource(R.color.card_stroke),
                    onSecondaryContainer = colorResource(R.color.text_primary),
                    tertiary = colorResource(R.color.amber_accent),
                    onTertiary = colorResource(R.color.bg_dark),
                    tertiaryContainer = colorResource(R.color.card_stroke),
                    onTertiaryContainer = colorResource(R.color.text_primary),
                    background = colorResource(R.color.bg_dark),
                    onBackground = colorResource(R.color.text_primary),
                    surface = colorResource(R.color.card_bg),
                    onSurface = colorResource(R.color.text_primary),
                    surfaceVariant = colorResource(R.color.card_bg),
                    onSurfaceVariant = colorResource(R.color.text_secondary),
                    surfaceContainer = colorResource(R.color.card_bg),
                    surfaceContainerLow = colorResource(R.color.card_bg),
                    surfaceContainerHigh = colorResource(R.color.card_stroke),
                    outline = colorResource(R.color.card_stroke),
                    error = colorResource(R.color.red_accent),
                ),
            ) {
                FieldGaugeApp(sensor, log) { finish() }
            }
        }
    }

    override fun onResume() { super.onResume(); sensor.start() }
    override fun onPause() { super.onPause(); sensor.stop() }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, FieldGaugeActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldGaugeApp(s: TiltSensor, log: LogStore, onBack: () -> Unit) {
    var tool by remember { mutableStateOf<Tool?>(null) }
    BackHandler(enabled = tool != null) { tool = null }
    val back = { tool = null }
    when (val t = tool) {
        null -> Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("FieldGauge") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                )
            },
        ) { p ->
            LazyColumn(Modifier.padding(p)) {
                items(Tool.entries) { item ->
                    ListItem(headlineContent = { Text(item.title) }, modifier = Modifier.clickable { tool = item })
                    HorizontalDivider()
                }
            }
        }
        Tool.LEVEL -> LevelScreen(s, log, back)
        Tool.INCLINE -> InclineScreen(s, log, back)
        Tool.ANGLE, Tool.RELATIVE, Tool.ALIGN -> CompareScreen(t, s, log, back)
        Tool.VEHICLE -> VehicleScreen(s, log, back)
        Tool.PLUMB -> PlumbScreen(s, log, back)
        Tool.FLAT -> FlatnessScreen(s, log, back)
        Tool.HEIGHT -> HeightScreen(s, log, back)
        Tool.TRIPOD -> TripodScreen(s, log, back)
        Tool.LOG -> LogScreen(log, back)
        Tool.CALIBRATE -> CalibrateScreen(s, back)
    }
}
