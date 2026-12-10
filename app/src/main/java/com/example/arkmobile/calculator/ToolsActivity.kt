package com.example.arkmobile.calculator

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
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
                            ToolsHomeScreen(onCalculator = { showCalculator = true })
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
private fun ToolsHomeScreen(onCalculator: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colorResource(R.color.card_bg), shape)
                .border(1.dp, colorResource(R.color.card_stroke), shape)
                .clickable { onCalculator() }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MiniCalculatorIcon()
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Calculator",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "Scientific calculator, unit converters, electrical, solar, fuel, " +
                        "construction, cooking, tanks & scale tools.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "›",
                fontSize = 28.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MiniCalculatorIcon() {
    val amber = colorResource(R.color.amber_accent)
    Box(
        Modifier
            .size(64.dp)
            .background(colorResource(R.color.card_bg), RoundedCornerShape(12.dp))
            .border(1.dp, colorResource(R.color.card_stroke), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .size(width = 36.dp, height = 44.dp)
                .border(2.dp, amber, RoundedCornerShape(5.dp))
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(9.dp)
                    .background(amber.copy(alpha = 0.5f), RoundedCornerShape(2.dp)),
            )
            repeat(3) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(3) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .background(amber.copy(alpha = 0.75f), RoundedCornerShape(1.dp)),
                        )
                    }
                }
            }
        }
    }
}
