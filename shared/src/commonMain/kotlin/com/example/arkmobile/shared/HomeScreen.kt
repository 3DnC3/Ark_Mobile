package com.example.arkmobile.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.home_banner
import com.example.arkmobile.shared.generated.resources.tile_ai_chat
import com.example.arkmobile.shared.generated.resources.tile_comms
import com.example.arkmobile.shared.generated.resources.tile_download
import com.example.arkmobile.shared.generated.resources.tile_identify
import com.example.arkmobile.shared.generated.resources.tile_library
import com.example.arkmobile.shared.generated.resources.tile_locker
import com.example.arkmobile.shared.generated.resources.tile_maps
import com.example.arkmobile.shared.generated.resources.tile_red_filter
import com.example.arkmobile.shared.generated.resources.tile_settings
import com.example.arkmobile.shared.generated.resources.tile_tools
import com.example.arkmobile.shared.generated.resources.logo_content_description
import com.example.arkmobile.shared.generated.resources.menu_ai_chat
import com.example.arkmobile.shared.generated.resources.menu_comms
import com.example.arkmobile.shared.generated.resources.menu_download_center
import com.example.arkmobile.shared.generated.resources.menu_identify
import com.example.arkmobile.shared.generated.resources.menu_locker
import com.example.arkmobile.shared.generated.resources.menu_maps
import com.example.arkmobile.shared.generated.resources.menu_my_library
import com.example.arkmobile.shared.generated.resources.menu_red_filter
import com.example.arkmobile.shared.generated.resources.menu_settings
import com.example.arkmobile.shared.generated.resources.menu_tools
import com.example.arkmobile.shared.generated.resources.status_field_mode
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

internal val ArkBackground = Color(0xFF10120C)
internal val ArkStroke = Color(0xFF3E4236)
internal val ArkText = Color(0xFFD5D0C4)
internal val ArkMuted = Color(0xFF8E8A7E)
internal val ArkAccent = Color(0xFFC9C4B6)
internal val ArkFieldGreen = Color(0xFF3DDC5A)
internal val ArkCard = Color(0xFF1B1D15)

data class HomeTile(
    val id: String,
    val title: StringResource,
    val icon: DrawableResource,
)

fun homeTiles(): List<HomeTile> = listOf(
    HomeTile("ai_chat", Res.string.menu_ai_chat, Res.drawable.tile_ai_chat),
    HomeTile("comms", Res.string.menu_comms, Res.drawable.tile_comms),
    HomeTile("offline_maps", Res.string.menu_maps, Res.drawable.tile_maps),
    HomeTile("identify", Res.string.menu_identify, Res.drawable.tile_identify),
    HomeTile("tools", Res.string.menu_tools, Res.drawable.tile_tools),
    HomeTile("locker", Res.string.menu_locker, Res.drawable.tile_locker),
    HomeTile("my_library", Res.string.menu_my_library, Res.drawable.tile_library),
    HomeTile("download_center", Res.string.menu_download_center, Res.drawable.tile_download),
    HomeTile("settings", Res.string.menu_settings, Res.drawable.tile_settings),
    HomeTile("red_filter", Res.string.menu_red_filter, Res.drawable.tile_red_filter),
)

@Composable
fun HomeScreen(
    batteryLevel: Int,
    onTileClick: (HomeTile) -> Unit,
    onBannerClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val items = homeTiles()
    SubcomposeLayout(
        modifier = modifier
            .fillMaxSize()
            .background(ArkBackground),
    ) { constraints ->
        val availW = constraints.maxWidth
        val availH = constraints.maxHeight
        val footerPlaceable = subcompose("footer") {
            FooterBar(batteryLevel = batteryLevel)
        }.first().measure(Constraints(minWidth = availW, maxWidth = availW))
        val dividerPlaceable = subcompose("divider") {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .background(ArkStroke),
            )
        }.first().measure(Constraints(minWidth = availW, maxWidth = availW))
        val chrome = footerPlaceable.height.coerceAtLeast((40 * density.density).roundToInt()) +
            dividerPlaceable.height.coerceAtLeast((1 * density.density).roundToInt())
        val metrics = computeHomeMetrics(
            availW = availW,
            availH = availH,
            itemCount = items.size,
            density = density.density,
            chrome = chrome,
        )
        val bannerPlaceable = subcompose("banner") {
            Image(
                painter = painterResource(Res.drawable.home_banner),
                contentDescription = stringResource(Res.string.logo_content_description),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().clickable(onClick = onBannerClick),
            )
        }.first().measure(Constraints.fixed(metrics.bannerH, metrics.bannerH))
        val gridW = metrics.cardW * 2 + metrics.hGap
        val gridPlaceable = subcompose("grid") {
            DashboardGrid(items = items, metrics = metrics, onTileClick = onTileClick)
        }.first().measure(Constraints.fixed(gridW, metrics.gridH))
        layout(availW, availH) {
            bannerPlaceable.place(((availW - metrics.bannerH) / 2).coerceAtLeast(0), metrics.topGap)
            gridPlaceable.place(
                ((availW - gridW) / 2).coerceAtLeast(0),
                metrics.topGap + metrics.bannerH + metrics.midGap,
            )
            val footerY = availH - footerPlaceable.height
            dividerPlaceable.place(0, footerY - dividerPlaceable.height)
            footerPlaceable.place(0, footerY)
        }
    }
}

@Composable
private fun DashboardGrid(
    items: List<HomeTile>,
    metrics: HomeMetrics,
    onTileClick: (HomeTile) -> Unit,
) {
    Layout(
        content = {
            items.forEach { item ->
                Image(
                    painter = painterResource(item.icon),
                    contentDescription = stringResource(item.title),
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize().clickable { onTileClick(item) },
                )
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints.fixed(metrics.cardW, metrics.cardH)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEachIndexed { index, placeable ->
                val column = index % 2
                val row = index / 2
                val x = if (column == 0) 0 else metrics.cardW + metrics.hGap
                val y = row * (metrics.cardH + metrics.vGap)
                placeable.place(x, y)
            }
        }
    }
}

@Composable
private fun FooterBar(batteryLevel: Int) {
    val level = batteryLevel.coerceIn(0, 100)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 10.dp, end = 20.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(ArkFieldGreen, CircleShape))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            FooterLabel(stringResource(Res.string.status_field_mode), 0.08f)
        }
        FooterLabel("BATTERY $level%", 0.06f)
        Spacer(Modifier.width(8.dp))
        BatteryGlyph()
    }
}

@Composable
private fun FooterLabel(text: String, letterSpacingEm: Float) {
    Text(
        text = text,
        color = ArkMuted,
        fontSize = 12.sp,
        lineHeight = 16.33.sp,
        fontFamily = condensedFontFamily(),
        letterSpacing = letterSpacingEm.em,
    )
}

@Composable
private fun BatteryGlyph() {
    Canvas(Modifier.size(22.dp, 12.dp)) {
        drawRoundRect(
            color = ArkMuted,
            topLeft = Offset(0.6.dp.toPx(), 0.6.dp.toPx()),
            size = Size(16.4.dp.toPx(), 9.6.dp.toPx()),
            cornerRadius = CornerRadius(1.dp.toPx()),
            style = Stroke(width = 1.3.dp.toPx()),
        )
        drawRect(
            color = ArkMuted,
            topLeft = Offset(17.6.dp.toPx(), 3.2.dp.toPx()),
            size = Size(2.2.dp.toPx(), 4.dp.toPx()),
        )
        drawRect(
            color = ArkMuted,
            topLeft = Offset(2.4.dp.toPx(), 2.4.dp.toPx()),
            size = Size(10.dp.toPx(), 6.dp.toPx()),
        )
    }
}
