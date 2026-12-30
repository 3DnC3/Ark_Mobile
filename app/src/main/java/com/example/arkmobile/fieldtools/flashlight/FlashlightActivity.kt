package com.example.arkmobile.fieldtools.flashlight

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Bundle
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.R
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold

class FlashlightActivity : FieldToolActivity() {
    private var torchId: String? = null
    private var torchLit = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cameras = getSystemService(CameraManager::class.java)
        torchId = cameras?.let { manager ->
            runCatching {
                manager.cameraIdList.firstOrNull { id ->
                    manager.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }.getOrNull()
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setToolContent {
            var isOn by remember { mutableStateOf(false) }
            var screenLight by remember { mutableStateOf(false) }

            LaunchedEffect(screenLight) {
                val params = window.attributes
                params.screenBrightness = if (screenLight) 1.0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                window.attributes = params
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (screenLight) colorResource(R.color.text_primary) else colorResource(R.color.bg_dark))
            ) {
                FieldToolScaffold(
                    title = "Flashlight",
                    onBack = { finish() }
                ) { pad ->
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(pad)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (isOn || screenLight) "BEAM ACTIVE" else "STANDBY",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (screenLight) colorResource(R.color.bg_dark) else colorResource(R.color.amber_accent)
                        )
                        Spacer(Modifier.height(32.dp))
                        Button(
                            onClick = {
                                val next = !isOn
                                setTorch(next)
                                isOn = next
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isOn) colorResource(R.color.field_green) else colorResource(R.color.card_stroke),
                                contentColor = if (isOn) colorResource(R.color.bg_dark) else colorResource(R.color.text_primary)
                            ),
                            modifier = Modifier.size(160.dp)
                        ) {
                            Text(
                                text = if (isOn) "TORCH ON" else "TORCH OFF",
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        Spacer(Modifier.height(24.dp))
                        OutlinedButton(
                            onClick = { screenLight = !screenLight }
                        ) {
                            Text(if (screenLight) "Disable Screen Flood" else "Enable Screen Flood")
                        }
                    }
                }
            }
        }
    }

    override fun onPause() {
        setTorch(false)
        val params = window.attributes
        params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = params
        super.onPause()
    }

    private fun setTorch(on: Boolean) {
        val id = torchId ?: return
        val manager = getSystemService(CameraManager::class.java) ?: return
        if (torchLit == on) return
        val ok = runCatching { manager.setTorchMode(id, on) }.isSuccess
        torchLit = on && ok
    }
}
