package com.example.arkmobile.calculator

import com.example.arkmobile.ArkActivity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold
import com.example.arkmobile.fieldtools.coords.CoordinateActivity
import com.example.arkmobile.fieldtools.flashlight.FlashlightActivity
import com.example.arkmobile.fieldtools.knots.KnotActivity
import com.example.arkmobile.fieldtools.magnifier.MagnifierActivity
import com.example.arkmobile.fieldtools.morse.MorseActivity
import com.example.arkmobile.fieldtools.power.PowerActivity
import com.example.arkmobile.fieldtools.sky.NightSkyActivity
import com.example.arkmobile.fieldtools.timer.TimerActivity
import com.example.arkmobile.fieldtools.unit.UnitConverterActivity
import com.example.arkmobile.ui.arkDarkColorScheme

@OptIn(ExperimentalMaterial3Api::class)
class ToolsActivity : ArkActivity() {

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
        setContent {
            MaterialTheme(colorScheme = arkDarkColorScheme()) {
                var showCalculator by remember { mutableStateOf(false) }
                BackHandler(enabled = showCalculator) { showCalculator = false }
                if (showCalculator) {
                    Scaffold(
                        topBar = {
                            TopAppBar(
                                title = { Text("Calculator") },
                                navigationIcon = {
                                    IconButton(onClick = { showCalculator = false }) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                                    }
                                },
                            )
                        },
                    ) { pad ->
                        Box(Modifier.padding(pad).background(colorResource(R.color.bg_dark))) {
                            AllInOneCalculatorScreen()
                        }
                    }
                } else {
                    FieldToolScaffold(
                        title = "Tools",
                        onBack = { finish() },
                    ) { pad ->
                        ToolsHomeScreen(
                            modifier = Modifier.padding(pad),
                            onCalculator = { showCalculator = true },
                            onFieldGauge = {
                                startActivity(
                                    com.example.arkmobile.fieldgauge.FieldGaugeActivity.createIntent(
                                        this@ToolsActivity, isRedFilterActive,
                                    ),
                                )
                            },
                            onNotepad = {
                                startActivity(
                                    com.example.arkmobile.notepad.NotepadActivity.createIntent(
                                        this@ToolsActivity, isRedFilterActive,
                                    ),
                                )
                            },
                            onFieldTool = { cls ->
                                startActivity(
                                    FieldToolActivity.intent(this@ToolsActivity, cls, isRedFilterActive),
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, ToolsActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }
    }
}

private const val BUTTON_HEIGHT_SCALE = 1.25f

private data class ToolPanelItem(
    val label: String,
    val imageRes: Int,
    val sourceWidth: Float,
    val sourceHeight: Float,
    val onClick: () -> Unit,
) {
    val aspectRatio: Float get() = sourceWidth / (sourceHeight * BUTTON_HEIGHT_SCALE)
}

@Composable
private fun ToolsHomeScreen(
    modifier: Modifier = Modifier,
    onCalculator: () -> Unit,
    onFieldGauge: () -> Unit,
    onNotepad: () -> Unit,
    onFieldTool: (Class<out FieldToolActivity>) -> Unit,
) {
    val items = listOf(
        ToolPanelItem(
            label = "Calculator",
            imageRes = R.drawable.tools_btn_row1_calculator,
            sourceWidth = 438f,
            sourceHeight = 199f,
            onClick = onCalculator,
        ),
        ToolPanelItem(
            label = "Notes",
            imageRes = R.drawable.tools_btn_row1_notes,
            sourceWidth = 438f,
            sourceHeight = 199f,
            onClick = onNotepad,
        ),
        ToolPanelItem(
            label = "Unit Converter",
            imageRes = R.drawable.tools_btn_row2_unit_converter,
            sourceWidth = 438f,
            sourceHeight = 199f,
            onClick = { onFieldTool(UnitConverterActivity::class.java) },
        ),
        ToolPanelItem(
            label = "Timer & Stopwatch",
            imageRes = R.drawable.tools_btn_row2_timer_stopwatch,
            sourceWidth = 438f,
            sourceHeight = 199f,
            onClick = { onFieldTool(TimerActivity::class.java) },
        ),
        ToolPanelItem(
            label = "Coordinates",
            imageRes = R.drawable.tools_btn_row3_coordinates,
            sourceWidth = 438f,
            sourceHeight = 198f,
            onClick = { onFieldTool(CoordinateActivity::class.java) },
        ),
        ToolPanelItem(
            label = "Battery & Power",
            imageRes = R.drawable.tools_btn_row3_battery_power,
            sourceWidth = 438f,
            sourceHeight = 198f,
            onClick = { onFieldTool(PowerActivity::class.java) },
        ),
        ToolPanelItem(
            label = "Flashlight",
            imageRes = R.drawable.tools_btn_row4_flashlight,
            sourceWidth = 438f,
            sourceHeight = 205f,
            onClick = { onFieldTool(FlashlightActivity::class.java) },
        ),
        ToolPanelItem(
            label = "Morse & Signal",
            imageRes = R.drawable.tools_btn_row4_morse_signal,
            sourceWidth = 438f,
            sourceHeight = 205f,
            onClick = { onFieldTool(MorseActivity::class.java) },
        ),
        ToolPanelItem(
            label = "Magnifier",
            imageRes = R.drawable.tools_btn_row5_magnifier,
            sourceWidth = 438f,
            sourceHeight = 207f,
            onClick = { onFieldTool(MagnifierActivity::class.java) },
        ),
        ToolPanelItem(
            label = "Level & Angle",
            imageRes = R.drawable.tools_btn_row5_level_angle,
            sourceWidth = 438f,
            sourceHeight = 207f,
            onClick = onFieldGauge,
        ),
        ToolPanelItem(
            label = "Knot Reference",
            imageRes = R.drawable.tools_btn_row6_knot_reference,
            sourceWidth = 438f,
            sourceHeight = 215f,
            onClick = { onFieldTool(KnotActivity::class.java) },
        ),
        ToolPanelItem(
            label = "Night Sky",
            imageRes = R.drawable.tools_btn_row6_night_sky,
            sourceWidth = 438f,
            sourceHeight = 215f,
            onClick = { onFieldTool(NightSkyActivity::class.java) },
        ),
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colorResource(R.color.bg_dark))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        items.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                rowItems.forEach { item ->
                    ToolArtButton(
                        item = item,
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(item.aspectRatio),
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolArtButton(
    item: ToolPanelItem,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.985f else 1f,
        animationSpec = tween(durationMillis = 70),
        label = "toolButtonScale",
    )
    val pressOffset by animateDpAsState(
        targetValue = if (isPressed) 1.5.dp else 0.dp,
        animationSpec = tween(durationMillis = 70),
        label = "toolButtonOffset",
    )
    val pressScrim by animateFloatAsState(
        targetValue = if (isPressed) 0.14f else 0f,
        animationSpec = tween(durationMillis = 70),
        label = "toolButtonPressScrim",
    )

    Box(
        modifier = modifier.graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
            translationY = pressOffset.toPx()
        },
    ) {
        Image(
            painter = painterResource(item.imageRes),
            contentDescription = item.label,
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClickLabel = "Open ${item.label}",
                    onClick = item.onClick,
                ),
            contentScale = ContentScale.FillBounds,
        )
        if (pressScrim > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = pressScrim)),
            )
        }
    }
}
