package com.example.arkmobile.calculator

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.ui.arkDarkColorScheme
import com.example.arkmobile.SettingsManager

@OptIn(ExperimentalMaterial3Api::class)
class ToolsActivity : ComponentActivity() {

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
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text(if (showCalculator) "Calculator" else "Tools") },
                            navigationIcon = {
                                IconButton(
                                    onClick = {
                                        if (showCalculator) showCalculator = false else finish()
                                    },
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                                }
                            },
                        )
                    },
                ) { pad ->
                    Box(Modifier.padding(pad)) {
                        if (showCalculator) {
                            AllInOneCalculatorScreen()
                        } else {
                            ToolsHomeScreen(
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
                            )
                        }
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

@Composable
private fun ToolsHomeScreen(onCalculator: () -> Unit, onFieldGauge: () -> Unit, onNotepad: () -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(116.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { ToolsIconTile("Calculators", onCalculator) { MiniCalculatorIcon() } }
        item { ToolsIconTile("FieldGauge", onFieldGauge) { MiniLevelIcon() } }
        item { ToolsIconTile("Notepad", onNotepad) { MiniNotepadIcon() } }
    }
}

@Composable
private fun ToolsIconTile(title: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        Text(
            title,
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun MiniCalculatorIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    val dark = colorResource(R.color.bg_dark)
    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(84.dp)) {
            val bodyW = size.width * 0.62f
            val bodyH = size.height * 0.94f
            val left = (size.width - bodyW) / 2
            val top = (size.height - bodyH) / 2
            // Body
            drawRoundRect(
                color = amber,
                topLeft = Offset(left, top),
                size = androidx.compose.ui.geometry.Size(bodyW, bodyH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f),
                style = Stroke(4f),
            )
            // Screen with digits
            val screenW = bodyW * 0.78f
            val screenH = bodyH * 0.20f
            val screenLeft = left + (bodyW - screenW) / 2
            val screenTop = top + bodyH * 0.08f
            drawRoundRect(
                color = amber.copy(alpha = 0.35f),
                topLeft = Offset(screenLeft, screenTop),
                size = androidx.compose.ui.geometry.Size(screenW, screenH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f),
            )
            drawRoundRect(
                color = amber,
                topLeft = Offset(screenLeft, screenTop),
                size = androidx.compose.ui.geometry.Size(screenW, screenH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f),
                style = Stroke(2.5f),
            )
            val digitY = screenTop + screenH * 0.55f
            for (i in 0 until 4) {
                drawLine(
                    dark.copy(alpha = 0.85f),
                    Offset(screenLeft + screenW * (0.52f + i * 0.11f), digitY - screenH * 0.18f),
                    Offset(screenLeft + screenW * (0.52f + i * 0.11f), digitY + screenH * 0.18f),
                    strokeWidth = 3.5f,
                )
            }
            // Keypad buttons
            val padTop = screenTop + screenH + bodyH * 0.07f
            val cols = 3
            val rows = 3
            val btnGap = bodyW * 0.09f
            val btnW = (bodyW * 0.78f - btnGap * (cols - 1)) / cols
            val btnH = bodyH * 0.115f
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val x = screenLeft + c * (btnW + btnGap)
                    val y = padTop + r * (btnH + btnGap)
                    drawRoundRect(
                        color = amber.copy(alpha = 0.75f),
                        topLeft = Offset(x, y),
                        size = androidx.compose.ui.geometry.Size(btnW, btnH),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f),
                    )
                }
            }
            // Wide equals key
            val eqY = padTop + rows * (btnH + btnGap)
            drawRoundRect(
                color = green.copy(alpha = 0.85f),
                topLeft = Offset(screenLeft, eqY),
                size = androidx.compose.ui.geometry.Size(screenW, btnH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f),
            )
        }
    }
}

@Composable
private fun MiniLevelIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(88.dp)) {
            val bodyW = size.width * 0.94f
            val bodyH = size.height * 0.36f
            val left = (size.width - bodyW) / 2
            val top = (size.height - bodyH) / 2
            // Level body
            drawRoundRect(
                color = amber,
                topLeft = Offset(left, top),
                size = androidx.compose.ui.geometry.Size(bodyW, bodyH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(12f, 12f),
                style = Stroke(4f),
            )
            // Center circular vial with bubble
            val center = Offset(size.width / 2, size.height / 2)
            val vialR = bodyH * 0.42f
            drawCircle(amber, vialR, center, style = Stroke(3.5f))
            drawCircle(amber.copy(alpha = 0.25f), vialR, center)
            drawCircle(green.copy(alpha = 0.9f), vialR * 0.42f, Offset(center.x - vialR * 0.18f, center.y - vialR * 0.10f))
            // Vial tick marks
            for (dx in listOf(-1.35f, 1.35f)) {
                val x = center.x + dx * vialR
                drawLine(amber, Offset(x, center.y - vialR * 0.55f), Offset(x, center.y + vialR * 0.55f), strokeWidth = 3f)
            }
            // End vials
            for (endX in listOf(left + bodyW * 0.16f, left + bodyW * 0.84f)) {
                val vialW = bodyW * 0.13f
                val vialH = bodyH * 0.42f
                drawRoundRect(
                    color = amber.copy(alpha = 0.85f),
                    topLeft = Offset(endX - vialW / 2, center.y - vialH / 2),
                    size = androidx.compose.ui.geometry.Size(vialW, vialH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f, 6f),
                    style = Stroke(3f),
                )
                drawCircle(green.copy(alpha = 0.85f), vialW * 0.22f, Offset(endX, center.y - vialH * 0.12f))
            }
            // Base line
            drawLine(
                amber.copy(alpha = 0.5f),
                Offset(left, top + bodyH + size.height * 0.10f),
                Offset(left + bodyW, top + bodyH + size.height * 0.10f),
                strokeWidth = 3f,
            )
        }
    }
}

@Composable
private fun MiniNotepadIcon() {
    val amber = colorResource(R.color.amber_accent)
    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(84.dp)) {
            val pageW = size.width * 0.58f
            val pageH = size.height * 0.88f
            val left = (size.width - pageW) / 2 - size.width * 0.06f
            val top = (size.height - pageH) / 2
            // Page
            drawRoundRect(
                color = amber,
                topLeft = Offset(left, top),
                size = androidx.compose.ui.geometry.Size(pageW, pageH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f),
                style = Stroke(4f),
            )
            // Spiral rings along the top edge
            val rings = 4
            for (i in 0 until rings) {
                val x = left + pageW * (0.18f + i * 0.22f)
                drawCircle(amber, size.minDimension * 0.045f, Offset(x, top), style = Stroke(3f))
            }
            // Writing lines
            val lineStart = left + pageW * 0.16f
            for (row in 0 until 4) {
                val y = top + pageH * (0.28f + row * 0.17f)
                val endFraction = when (row) {
                    0 -> 0.72f
                    1 -> 0.84f
                    2 -> 0.62f
                    else -> 0.78f
                }
                drawLine(
                    amber.copy(alpha = 0.65f),
                    Offset(lineStart, y),
                    Offset(lineStart + pageW * endFraction, y),
                    strokeWidth = 3.5f,
                )
            }
            // Pencil diagonal at the lower right
            val pencilStart = Offset(left + pageW * 0.72f, top + pageH * 1.02f)
            val pencilEnd = Offset(left + pageW * 1.18f, top + pageH * 0.52f)
            drawLine(amber.copy(alpha = 0.9f), pencilStart, pencilEnd, strokeWidth = 7f)
            val tip = androidx.compose.ui.graphics.Path().apply {
                moveTo(pencilStart.x, pencilStart.y)
                lineTo(pencilStart.x - size.minDimension * 0.055f, pencilStart.y + size.minDimension * 0.02f)
                lineTo(pencilStart.x + size.minDimension * 0.02f, pencilStart.y - size.minDimension * 0.06f)
                close()
            }
            drawPath(tip, amber.copy(alpha = 0.9f))
        }
    }
}

