package com.example.arkmobile.library.rag

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RagBibleGateTest {

    @Test
    fun generalQuestionDoesNotSearchTheBible() {
        assertFalse(RagRetriever.asksAboutBible("How do I purify water?"))
        assertFalse(RagRetriever.asksAboutBible("Who is John?"))
        assertFalse(RagRetriever.asksAboutBible("I need a job tomorrow"))
        assertFalse(RagRetriever.asksAboutBible(""))
    }

    @Test
    fun explicitBibleAskAndCitationsDo() {
        assertTrue(RagRetriever.asksAboutBible("What does the Bible say about fear?"))
        assertTrue(RagRetriever.asksAboutBible("Read Psalm 23"))
        assertTrue(RagRetriever.asksAboutBible("John 3:16"))
        assertTrue(RagRetriever.asksAboutBible("See 1 Corinthians 13:4"))
    }
}
