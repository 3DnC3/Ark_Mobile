package com.example.arkmobile.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.example.arkmobile.shared.identify.IosPlantPlatform
import com.example.arkmobile.shared.identify.PlantEngineState
import com.example.arkmobile.shared.library.ArkLibrary
import com.example.arkmobile.shared.library.LibraryFile
import com.example.arkmobile.shared.library.Passage
import com.example.arkmobile.shared.model.IosModelPlatform
import com.example.arkmobile.shared.model.ModelPlatform
import androidx.compose.ui.text.font.FontFamily

actual fun condensedFontFamily(): FontFamily = FontFamily.SansSerif

@Composable
actual fun rememberBatteryPercent(): Int = 0

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit

@Composable
actual fun rememberTextCopier(): (String) -> Unit = { }

@Composable
actual fun rememberShareText(): (String) -> Unit = { }

@Composable
actual fun rememberFreeStorage(): String = "Size unknown"

actual fun launchBackground(block: () -> Unit) {
    block()
}

actual fun onUi(block: () -> Unit) {
    block()
}

actual fun engineThreads(): Int = 1

@Composable
actual fun rememberModelPlatform(): ModelPlatform = remember { IosModelPlatform() }

private class IosLibrary : ArkLibrary {
    override val files: List<LibraryFile> = emptyList()
    override val notice: String = ""
    override fun search(question: String): List<Passage> = emptyList()
    override fun delete(id: String) = Unit
    override fun chooseFiles() = Unit
}

@Composable
actual fun rememberLibrary(): ArkLibrary = remember { IosLibrary() }

@Composable
actual fun rememberPlantEngine(): PlantEngineState = remember { PlantEngineState(IosPlantPlatform()) }

@Composable
actual fun PlantCameraScreen(onPhoto: (String) -> Unit, onCancel: () -> Unit) {
    Column {
        Text("The camera is not in this build.")
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}
