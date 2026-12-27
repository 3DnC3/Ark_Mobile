package com.example.arkmobile.shared

import kotlin.math.roundToInt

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
 * Mirrors the legacy sizeHome math: proportional banner and tiles, with the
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

private const val BANNER_W = 851f
private const val BANNER_H = 403f
private const val CARD_W = 400f
private const val CARD_H = 240f
private const val GUTTER = 20f
