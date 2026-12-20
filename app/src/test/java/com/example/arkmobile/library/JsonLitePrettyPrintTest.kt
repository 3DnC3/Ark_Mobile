package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JsonLitePrettyPrintTest {

    @Test
    fun indentsObjectsAndArrays() {
        val pretty = JsonLite.prettyPrint("""{"title":"AKpan","tags":["a","b"],"year":1999,"ok":true,"empty":[]}""")
        assertEquals(
            """
            {
              "title": "AKpan",
              "tags": [
                "a",
                "b"
              ],
              "year": 1999,
              "ok": true,
              "empty": []
            }
            """.trimIndent(),
            pretty,
        )
    }

    @Test
    fun returnsNullForInvalidJson() {
        assertNull(JsonLite.prettyPrint("{not json"))
        assertNull(JsonLite.prettyPrint(""))
    }
}
