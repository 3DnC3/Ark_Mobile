package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZimArticleBudgetTest {

    @Test
    fun articlesAtTheHeapCapAreReadWhole() {
        assertEquals(ZimArticleBudget.Plan.Full, ZimArticleBudget.planFor(1024))
        assertEquals(
            ZimArticleBudget.Plan.Full,
            ZimArticleBudget.planFor(ZimArticleBudget.FULL_BYTES.toLong()),
        )
    }

    @Test
    fun articlesAboveTheHeapCapUseABoundedPrefix() {
        val plan = ZimArticleBudget.planFor(ZimArticleBudget.FULL_BYTES.toLong() + 1)
        val prefix = plan as ZimArticleBudget.Plan.Prefix
        assertEquals(ZimArticleBudget.PREFIX_BYTES, prefix.bytes)
        assertTrue(prefix.bytes < ZimArticleBudget.FULL_BYTES)
        assertEquals(ZimArticleBudget.Plan.Unavailable, ZimArticleBudget.planFor(0))
    }

    @Test
    fun prefixRequestNeverAsksForTheWholeLargeArticle() {
        assertEquals(ZimArticleBudget.PREFIX_BYTES, ZimArticleBudget.prefixRequest(ZimArticleBudget.FULL_BYTES))
        assertEquals(1024, ZimArticleBudget.prefixRequest(1024))
        assertEquals(0, ZimArticleBudget.prefixRequest(-1))
    }
}
