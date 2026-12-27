package com.example.arkmobile.shared

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import com.example.arkmobile.shared.identify.PlantEngineState
import com.example.arkmobile.shared.library.ArkLibrary
import com.example.arkmobile.shared.model.ModelPlatform

expect fun condensedFontFamily(): FontFamily

@Composable
expect fun rememberBatteryPercent(): Int

@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

@Composable
expect fun rememberTextCopier(): (String) -> Unit

@Composable
expect fun rememberShareText(): (String) -> Unit

@Composable
expect fun rememberFreeStorage(): String


expect fun launchBackground(block: () -> Unit)

expect fun onUi(block: () -> Unit)

expect fun engineThreads(): Int

@Composable
expect fun rememberModelPlatform(): ModelPlatform

@Composable
expect fun rememberLibrary(): ArkLibrary

@Composable
expect fun rememberPlantEngine(): PlantEngineState

@Composable
expect fun PlantCameraScreen(onPhoto: (String) -> Unit, onCancel: () -> Unit)
