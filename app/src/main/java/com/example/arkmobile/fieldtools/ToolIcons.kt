package com.example.arkmobile.fieldtools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import com.example.arkmobile.R

@Composable
fun ToolUnitsIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    IconBox {
        val left = size.width * 0.12f
        val top = size.height * 0.22f
        val width = size.width * 0.76f
        val height = size.height * 0.22f
        drawRoundRect(amber, Offset(left, top), Size(width, height), CornerRadius(8f, 8f), style = Stroke(4f))
        for (i in 1..5) {
            val x = left + width * i / 6f
            val tick = if (i % 2 == 0) height * 0.62f else height * 0.38f
            drawLine(amber, Offset(x, top + 6f), Offset(x, top + tick), strokeWidth = 3f)
        }
        val lower = size.height * 0.56f
        drawRoundRect(
            green.copy(alpha = 0.9f),
            Offset(left + width * 0.18f, lower),
            Size(width * 0.64f, height),
            CornerRadius(8f, 8f),
            style = Stroke(4f),
        )
    }
}

@Composable
fun ToolTimerIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    IconBox {
        val center = Offset(size.width / 2f, size.height * 0.56f)
        val radius = size.minDimension * 0.34f
        drawCircle(amber, radius, center, style = Stroke(4f))
        drawLine(amber, Offset(center.x, center.y - radius - size.height * 0.08f), Offset(center.x, center.y - radius + 2f), strokeWidth = 4f)
        drawLine(amber, center, Offset(center.x, center.y - radius * 0.62f), strokeWidth = 4f)
        drawLine(green, center, Offset(center.x + radius * 0.48f, center.y + radius * 0.18f), strokeWidth = 4f)
        drawCircle(green, radius * 0.12f, center)
    }
}

@Composable
fun ToolMorseIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    IconBox {
        val y = size.height * 0.5f
        val r = size.minDimension * 0.07f
        drawCircle(amber, r, Offset(size.width * 0.18f, y))
        drawCircle(amber, r, Offset(size.width * 0.36f, y))
        drawCircle(green, r, Offset(size.width * 0.54f, y))
        drawRoundRect(
            amber,
            Offset(size.width * 0.66f, y - r),
            Size(size.width * 0.2f, r * 2f),
            CornerRadius(r, r),
        )
    }
}

@Composable
fun ToolPowerIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    IconBox {
        val body = Size(size.width * 0.46f, size.height * 0.62f)
        val left = (size.width - body.width) / 2f
        val top = size.height * 0.24f
        drawRoundRect(amber, Offset(left, top), body, CornerRadius(10f, 10f), style = Stroke(4f))
        drawRoundRect(
            amber,
            Offset(left + body.width * 0.32f, top - size.height * 0.06f),
            Size(body.width * 0.36f, size.height * 0.07f),
            CornerRadius(3f, 3f),
        )
        drawRoundRect(
            green.copy(alpha = 0.9f),
            Offset(left + 8f, top + body.height * 0.42f),
            Size(body.width - 16f, body.height * 0.5f),
            CornerRadius(6f, 6f),
        )
    }
}

@Composable
fun ToolCoordinatesIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    IconBox {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension * 0.34f
        drawCircle(amber, radius, center, style = Stroke(4f))
        drawLine(amber, Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), strokeWidth = 3f)
        drawLine(amber, Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), strokeWidth = 3f)
        drawCircle(green, radius * 0.14f, Offset(center.x + radius * 0.28f, center.y - radius * 0.22f))
    }
}

@Composable
fun ToolKnotIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    IconBox {
        val center = Offset(size.width * 0.46f, size.height * 0.48f)
        val radius = size.minDimension * 0.22f
        drawCircle(amber, radius, center, style = Stroke(4f))
        drawLine(
            green,
            Offset(center.x - radius * 0.2f, center.y + radius * 1.35f),
            Offset(center.x + radius * 0.15f, center.y - radius * 0.15f),
            strokeWidth = 4f,
        )
        drawLine(
            amber,
            Offset(center.x + radius * 1.15f, center.y - radius * 0.9f),
            Offset(center.x - radius * 0.1f, center.y + radius * 0.35f),
            strokeWidth = 4f,
        )
    }
}

@Composable
fun ToolMagnifierIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    IconBox {
        val center = Offset(size.width * 0.4f, size.height * 0.4f)
        val radius = size.minDimension * 0.26f
        drawCircle(amber, radius, center, style = Stroke(4f))
        drawCircle(green, radius * 0.18f, center)
        drawLine(
            amber,
            Offset(center.x + radius * 0.7f, center.y + radius * 0.7f),
            Offset(size.width * 0.82f, size.height * 0.82f),
            strokeWidth = 6f,
        )
    }
}

@Composable
fun ToolFlashlightIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    IconBox {
        val startX = size.width * 0.18f
        val startY = size.height * 0.58f
        drawRoundRect(
            color = amber,
            topLeft = Offset(startX, startY - 10f),
            size = Size(size.width * 0.42f, 20f),
            cornerRadius = CornerRadius(6f, 6f),
            style = Stroke(3.5f)
        )
        val endX = startX + size.width * 0.42f
        val endY = startY - 2f
        drawRoundRect(
            color = amber,
            topLeft = Offset(endX, endY - 14f),
            size = Size(size.width * 0.18f, 28f),
            cornerRadius = CornerRadius(4f, 4f),
            style = Stroke(3.5f)
        )
        for (i in 1..3) {
            val beamX = endX + size.width * (0.18f + i * 0.09f)
            val beamY = endY + (i - 2) * 10f
            drawLine(
                color = green.copy(alpha = 0.85f),
                start = Offset(endX + size.width * 0.18f, endY),
                end = Offset(beamX, beamY),
                strokeWidth = 3f
            )
        }
    }
}

@Composable
fun ToolSkyIcon() {
    val amber = colorResource(R.color.amber_accent)
    val green = colorResource(R.color.field_green)
    IconBox {
        val path = Path().apply {
            moveTo(size.width * 0.12f, size.height * 0.72f)
            quadraticTo(size.width * 0.5f, size.height * 0.28f, size.width * 0.88f, size.height * 0.72f)
        }
        drawPath(path, amber, style = Stroke(4f))
        drawCircle(green, size.minDimension * 0.07f, Offset(size.width * 0.34f, size.height * 0.42f))
        drawCircle(amber, size.minDimension * 0.05f, Offset(size.width * 0.55f, size.height * 0.34f))
        drawCircle(amber, size.minDimension * 0.045f, Offset(size.width * 0.68f, size.height * 0.5f))
    }
}

@Composable
private fun IconBox(draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(84.dp), onDraw = draw)
    }
}
