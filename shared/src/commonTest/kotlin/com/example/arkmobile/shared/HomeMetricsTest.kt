package com.example.arkmobile.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeMetricsTest {
    @Test
    fun zeroWindowHasNoBanner() {
        val metrics = computeHomeMetrics(0, 800, 10, density = 1f, chrome = 40)
        assertEquals(0, metrics.bannerH)
        assertEquals(0, metrics.cardW)
    }

    @Test
    fun tenTilesUseFiveRowsInsideTheWidth() {
        val metrics = computeHomeMetrics(851, 20000, 10, density = 1f, chrome = 40)
        assertEquals(metrics.cardH * 5 + metrics.vGap * 4, metrics.gridH)
        assertTrue(metrics.cardW * 2 + metrics.hGap <= 851)
        assertEquals(403, metrics.bannerH)
    }

    @Test
    fun shortWindowShrinksTheBanner() {
        val tall = computeHomeMetrics(851, 20000, 10, density = 1f, chrome = 40)
        val short = computeHomeMetrics(851, 500, 10, density = 1f, chrome = 40)
        assertTrue(short.bannerH < tall.bannerH)
    }
}
