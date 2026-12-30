package com.example.arkmobile.fieldtools

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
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
import com.example.arkmobile.ArkActivity
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.ui.arkDarkColorScheme

/**
 * Shared chrome for the field tools opened from the Tools grid.
 * Applies the same display settings and dark/light ARK palette as Tools.
 */
abstract class FieldToolActivity : ArkActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ScreenDisplay.apply(
            window,
            SettingsManager(this),
            intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false),
            getColor(R.color.bg_dark),
        )
    }

    protected fun setToolContent(content: @Composable () -> Unit) {
        setContent {
            MaterialTheme(colorScheme = arkDarkColorScheme()) { content() }
        }
    }

    companion object {
        const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun intent(context: Context, cls: Class<*>, redFilter: Boolean): Intent {
            return Intent(context, cls).putExtra(EXTRA_RED_FILTER_ACTIVE, redFilter)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldToolScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = actions,
            )
        },
        content = content,
    )
}
