package com.example.arkmobile.ui.home

import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.example.arkmobile.MenuItem
import com.example.arkmobile.R
import com.example.arkmobile.ui.arkDarkColorScheme
import kotlin.math.roundToInt

/** State rendered by the home dashboard. */
data class MainUiState(
    val items: List<MenuItem>,
    val batteryLevel: Int,
)

private val CondensedFontFamily = FontFamily(Typeface.create("sans-serif-condensed", Typeface.NORMAL))

/**
 * Home dashboard: ARK banner, two-column tile grid, and the field/battery footer.
 *
 * The grid keeps the source graphic's proportions and shrinks as a whole when the
 * window is too short, matching the legacy `sizeHome()` behaviour.
 */
@Composable
fun MainScreen(
    state: MainUiState,
    onItemClick: (MenuItem) -> Unit,
    onBannerClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val background = colorResource(R.color.bg_dark)
    val items = state.items

    SubcomposeLayout(
        modifier = modifier
            .fillMaxSize()
            .background(background)
            .windowInsetsPadding(WindowInsets.systemBars),
    ) { constraints ->
        val availW = constraints.maxWidth
        val availH = constraints.maxHeight

        val footerPlaceable = subcompose("footer") {
            FooterBar(batteryLevel = state.batteryLevel)
        }.first().measure(Constraints(minWidth = availW, maxWidth = availW))
        val footerH = footerPlaceable.height

        val dividerPlaceable = subcompose("divider") {
            FooterDivider()
        }.first().measure(Constraints(minWidth = availW, maxWidth = availW))
        val dividerH = dividerPlaceable.height

        val chrome = footerH.coerceAtLeast((40 * density.density).roundToInt()) +
            dividerH.coerceAtLeast((1 * density.density).roundToInt())
        val metrics = computeHomeMetrics(
            availW = availW,
            availH = availH,
            itemCount = items.size,
            density = density.density,
            chrome = chrome,
        )

        val bannerPlaceable = subcompose("banner") {
            HeaderBanner(onClick = onBannerClick)
        }.first().measure(Constraints.fixed(metrics.bannerH, metrics.bannerH))

        val gridW = metrics.cardW * 2 + metrics.hGap
        val gridPlaceable = subcompose("grid") {
            DashboardGrid(items = items, metrics = metrics, onItemClick = onItemClick)
        }.first().measure(Constraints.fixed(gridW, metrics.gridH))

        layout(availW, availH) {
            val bannerX = ((availW - metrics.bannerH) / 2).coerceAtLeast(0)
            bannerPlaceable.place(bannerX, metrics.topGap)

            val gridX = ((availW - gridW) / 2).coerceAtLeast(0)
            gridPlaceable.place(gridX, metrics.topGap + metrics.bannerH + metrics.midGap)

            val footerY = availH - footerH
            dividerPlaceable.place(0, footerY - dividerH)
            footerPlaceable.place(0, footerY)
        }
    }
}

@Composable
fun HeaderBanner(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.home_banner),
        contentDescription = stringResource(R.string.logo_content_description),
        contentScale = ContentScale.Fit,
        modifier = modifier
            .fillMaxSize()
            .clickable(onClick = onClick),
    )
}

@Composable
fun DashboardGrid(
    items: List<MenuItem>,
    metrics: HomeMetrics,
    onItemClick: (MenuItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier,
        content = {
            items.forEach { item ->
                DashboardTileCard(item = item, onClick = { onItemClick(item) })
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { measurable ->
            measurable.measure(Constraints.fixed(metrics.cardW, metrics.cardH))
        }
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
fun DashboardTileCard(
    item: MenuItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(item.iconResId),
        contentDescription = stringResource(item.titleResId),
        contentScale = ContentScale.FillBounds,
        modifier = modifier
            .fillMaxSize()
            .clickable(onClick = onClick),
    )
}

@Composable
private fun FooterDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(1.dp)
            .background(colorResource(R.color.card_stroke)),
    )
}

@Composable
fun FooterBar(batteryLevel: Int, modifier: Modifier = Modifier) {
    val secondary = colorResource(R.color.text_secondary)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, top = 10.dp, end = 20.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(colorResource(R.color.field_green), CircleShape),
        )
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f)) {
            FooterLabel(
                text = stringResource(R.string.status_field_mode),
                color = secondary,
                letterSpacingEm = 0.08f,
            )
        }
        FooterLabel(
            text = stringResource(R.string.status_battery, batteryLevel.coerceIn(0, 100)),
            color = secondary,
            letterSpacingEm = 0.06f,
        )
        Spacer(Modifier.width(8.dp))
        Image(
            painter = painterResource(R.drawable.ic_status_battery),
            contentDescription = null,
            modifier = Modifier.size(22.dp, 12.dp),
        )
    }
}

@Composable
private fun FooterLabel(
    text: String,
    color: Color,
    letterSpacingEm: Float,
) {
    androidx.compose.material3.Text(
        text = text,
        color = color,
        fontSize = 12.sp,
        // Matches the line box TextView measured for 12sp sans-serif-condensed.
        lineHeight = 16.33.sp,
        fontFamily = CondensedFontFamily,
        letterSpacing = letterSpacingEm.em,
    )
}

data class HomeMetrics(
    val bannerH: Int,
    val cardW: Int,
    val cardH: Int,
    val hGap: Int,
    val vGap: Int,
    val gridH: Int,
    val total: Int,
    val topGap: Int,
    val midGap: Int,
)

/**
 * Mirrors the legacy `sizeHome()` math: proportional banner and tiles, with the
 * whole content column scaled down when the available height cannot hold it.
 */
internal fun computeHomeMetrics(
    availW: Int,
    availH: Int,
    itemCount: Int,
    density: Float,
    chrome: Int,
): HomeMetrics {
    val topGap = (4 * density).roundToInt()
    val midGap = (8 * density).roundToInt()
    if (availW <= 0 || availH <= 0) {
        return HomeMetrics(0, 0, 0, 0, 0, 0, 0, topGap, midGap)
    }

    fun metrics(width: Int): HomeMetrics {
        val bannerH = ((width * BANNER_H) / BANNER_W).roundToInt().coerceAtLeast(1)
        val cardW = ((width * CARD_W) / BANNER_W).roundToInt().coerceAtLeast(1)
        val cardH = (cardW * CARD_H / CARD_W).roundToInt().coerceAtLeast(1)
        val hGap = ((width * GUTTER / BANNER_W).roundToInt() / 2) * 2
        val vGap = (midGap / 2) * 2
        val rows = (itemCount + 1) / 2
        val gridH = (cardH * rows + vGap * (rows - 1)).coerceAtLeast(0)
        val total = topGap + bannerH + midGap + gridH + chrome
        return HomeMetrics(bannerH, cardW, cardH, hGap, vGap, gridH, total, topGap, midGap)
    }

    var contentW = availW
    var sized = metrics(contentW)
    var shrinks = 0
    while (sized.total > availH && contentW > 1 && shrinks < 6) {
        val next = (contentW * (availH.toFloat() / sized.total))
            .roundToInt()
            .coerceAtMost(contentW - 1)
            .coerceAtLeast(1)
        contentW = next
        sized = metrics(contentW)
        shrinks++
    }
    return sized
}

private val previewItems = listOf(
    MenuItem("ai_chat", R.string.menu_ai_chat, R.drawable.tile_ai_chat, tintIcon = false),
    MenuItem("comms", R.string.menu_comms, R.drawable.tile_comms, tintIcon = false),
    MenuItem("offline_maps", R.string.menu_maps, R.drawable.tile_maps, tintIcon = false),
    MenuItem("identify", R.string.menu_identify, R.drawable.tile_identify, tintIcon = false),
    MenuItem("tools", R.string.menu_tools, R.drawable.tile_tools, tintIcon = false),
    MenuItem("locker", R.string.menu_locker, R.drawable.tile_locker, tintIcon = false),
    MenuItem("my_library", R.string.menu_my_library, R.drawable.tile_library, tintIcon = false),
    MenuItem("download_center", R.string.menu_download_center, R.drawable.tile_download, tintIcon = false),
    MenuItem("settings", R.string.menu_settings, R.drawable.tile_settings, tintIcon = false),
    MenuItem("red_filter", R.string.menu_red_filter, R.drawable.tile_red_filter, tintIcon = false),
)

@Preview(name = "Home", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun MainScreenPreview() {
    MaterialTheme(colorScheme = arkDarkColorScheme()) {
        MainScreen(
            state = MainUiState(items = previewItems, batteryLevel = 78),
            onItemClick = {},
            onBannerClick = {},
        )
    }
}

@Preview(name = "Home Compact", showBackground = true, widthDp = 320, heightDp = 640)
@Composable
private fun MainScreenCompactPreview() {
    MaterialTheme(colorScheme = arkDarkColorScheme()) {
        MainScreen(
            state = MainUiState(items = previewItems, batteryLevel = 78),
            onItemClick = {},
            onBannerClick = {},
        )
    }
}

@Preview(name = "Dashboard Grid", showBackground = true, widthDp = 360, heightDp = 660)
@Composable
private fun DashboardGridPreview() {
    val density = LocalDensity.current
    val widthPx = with(density) { 336.dp.roundToPx() }
    val metrics = computeHomeMetrics(
        availW = widthPx,
        availH = widthPx * 3,
        itemCount = previewItems.size,
        density = density.density,
        chrome = (40 * density.density).roundToInt(),
    )
    Box(
        modifier = Modifier
            .background(colorResource(R.color.bg_dark))
            .padding(12.dp),
    ) {
        DashboardGrid(
            items = previewItems,
            metrics = metrics,
            onItemClick = {},
            modifier = with(density) {
                Modifier.size(
                    width = (metrics.cardW * 2 + metrics.hGap).toDp(),
                    height = metrics.gridH.toDp(),
                )
            },
        )
    }
}

@Preview(name = "Footer", showBackground = true, widthDp = 360, backgroundColor = 0xFF10120C)
@Composable
private fun FooterBarPreview() {
    Box(modifier = Modifier.background(colorResource(R.color.bg_dark))) {
        FooterBar(batteryLevel = 78)
    }
}

@Preview(name = "Home Red Filter", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun MainScreenRedFilterPreview() {
    MaterialTheme(colorScheme = arkDarkColorScheme()) {
        // The real filter grades the whole window; approximate it here for preview only.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    drawRect(color = Color.Red.copy(alpha = 0.55f), blendMode = BlendMode.Multiply)
                },
        ) {
            MainScreen(
                state = MainUiState(items = previewItems, batteryLevel = 78),
                onItemClick = {},
                onBannerClick = {},
            )
        }
    }
}

private const val BANNER_W = 851f
private const val BANNER_H = 403f
private const val CARD_W = 400f
private const val CARD_H = 240f
private const val GUTTER = 20f
