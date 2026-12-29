package com.example.arkmobile.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.colorResource
import com.example.arkmobile.R

/**
 * Shared ARK palette. The same color names resolve to the light or dark set
 * from Display & Visibility.
 */
@Composable
fun arkDarkColorScheme(): ColorScheme {
    return if (isSystemInDarkTheme()) darkColorScheme(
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
    ) else lightColorScheme(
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
    )
}
