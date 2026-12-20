package com.example.arkmobile.pack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class PackRetrievalTest {

    @Test
    fun bothSignalsPreferTheStrongerChunk() {
        val ranked = PackRanker.rank(
            listOf(
                PackRanker.Candidate(1, bm25 = -2.0, cosine = 1.0),
                PackRanker.Candidate(2, bm25 = -1.0, cosine = 0.0),
            ),
        )
        assertEquals(listOf(1L, 2L), ranked.map { it.candidate.chunkId })
        assertEquals(1.0, ranked[0].score, 1e-9)
        assertEquals(0.5, ranked[1].score, 1e-9)
    }

    @Test
    fun lowerBm25RanksFirstWhenThereIsNoVector() {
        val ranked = PackRanker.rank(
            listOf(
                PackRanker.Candidate(4, bm25 = -1.0, cosine = null),
                PackRanker.Candidate(1, bm25 = -4.0, cosine = null),
            ),
        )
        assertEquals(listOf(1L, 4L), ranked.map { it.candidate.chunkId })
        assertEquals(1.0, ranked[0].score, 1e-9)
        assertEquals(0.25, ranked[1].score, 1e-9)
    }

    @Test
    fun cosineAloneUsesTheNormalizedDot() {
        val ranked = PackRanker.rank(
            listOf(
                PackRanker.Candidate(1, bm25 = null, cosine = -1.0),
                PackRanker.Candidate(2, bm25 = null, cosine = 1.0),
            ),
        )
        assertEquals(listOf(2L, 1L), ranked.map { it.candidate.chunkId })
        assertEquals(1.0, ranked[0].score, 1e-9)
        assertEquals(0.0, ranked[1].score, 1e-9)
    }

    @Test
    fun equalScoresBreakTowardTheSmallerChunkId() {
        val ranked = PackRanker.rank(
            listOf(
                PackRanker.Candidate(5, bm25 = -1.0, cosine = null),
                PackRanker.Candidate(3, bm25 = -1.0, cosine = null),
            ),
        )
        assertEquals(listOf(3L, 5L), ranked.map { it.candidate.chunkId })
    }

    @Test
    fun matchingPackIsAcceptedAndADifferentModelIsRefused() {
        val meta = PackMeta.from(identity())
        assertEquals(false, meta!!.embeddingsReady)
        assertNull(meta.rejection())

        val other = meta.copy(embeddingModelName = "other/model")
        assertTrue(other.rejection()!!.contains("other/model"))
        assertTrue(other.rejection()!!.contains(EmbedderContract.MODEL_NAME))
    }

    @Test
    fun missingIdentityOrBadReadyFlagIsNotAPack() {
        assertNull(PackMeta.from(identity() - "tokenizer"))
        assertNull(PackMeta.from(identity() + ("embeddings_ready" to "2")))
    }

    @Test
    fun embeddingsReadyDoesNotRefuseAKeywordPack() {
        val ready = PackMeta.from(identity() + ("embeddings_ready" to "1"))
        assertEquals(true, ready!!.embeddingsReady)
        assertNull(ready.rejection())
    }

    @Test
    fun queryTokensAreQuotedAndOrCombined() {
        assertEquals("\"alpha\" OR \"bravo\"", PackQuery.match("Alpha, bravo!"))
        assertNull(PackQuery.match("   "))
        assertEquals("\"can\" OR \"t\"", PackQuery.match("can't"))
    }

    @Test
    fun scanCountsWholeQueryWords() {
        val text = "PLACEHOLDER alpha signal is marked sample alpha."
        assertEquals(3, PackQuery.hitCount(text, listOf("placeholder", "alpha", "signal")))
        assertEquals(0, PackQuery.hitCount(text, listOf("weather")))
        assertEquals(0, PackQuery.hitCount("none", listOf("one")))
    }

    @Test
    fun highlightsAreInclusiveWordRanges() {
        val text = "PLACEHOLDER alpha signal"
        val ranges = PassageHighlight.ranges(text, "Alpha")
        assertEquals(1, ranges.size)
        assertEquals("alpha", text.substring(ranges[0].first, ranges[0].last + 1))
        assertTrue(PassageHighlight.ranges(text, "   ").isEmpty())
    }

    @Test
    fun wordPieceWrapsClsAndContinuesWithHashes() {
        val encoder = BertWordPiece(VOCAB)
        val encoded = encoder.encode("placeholder alpha.", 16)
        assertEquals(encoder.clsId.toLong(), encoded.ids.first())
        assertEquals(encoder.sepId.toLong(), encoded.ids.last())
        assertEquals(
            listOf("place", "##holder", "alpha", "."),
            encoded.ids.drop(1).dropLast(1).map { id -> VOCAB_WORDS[id.toInt()] },
        )
        assertTrue(encoded.attentionMask.all { it == 1L })
        assertTrue(encoded.tokenTypeIds.all { it == 0L })
    }

    @Test
    fun unknownAndLongTokensBecomeUnkAndThePrefixIsNotAddedHere() {
        val encoder = BertWordPiece(VOCAB)
        val unknown = encoder.encode("zzzz", 8)
        assertEquals(listOf(encoder.clsId.toLong(), encoder.unkId.toLong(), encoder.sepId.toLong()), unknown.ids.toList())
        val plain = encoder.encode("alpha", 8)
        assertEquals(listOf("alpha"), plain.ids.drop(1).dropLast(1).map { VOCAB_WORDS[it.toInt()] })
    }

    @Test
    fun encodeTruncatesToTheRequestedLength() {
        val encoder = BertWordPiece(VOCAB)
        val encoded = encoder.encode("placeholder alpha signal", 4)
        assertEquals(4, encoded.ids.size)
        assertEquals(encoder.clsId.toLong(), encoded.ids.first())
        assertEquals(encoder.sepId.toLong(), encoded.ids.last())
    }

    @Test
    fun vectorsUseADotProductAndUnitLength() {
        assertEquals(0.0, VectorMath.dot(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f)), 1e-9)
        val unit = VectorMath.l2Normalize(floatArrayOf(3f, 4f))
        assertEquals(0.6f, unit[0], 1e-5f)
        assertEquals(0.8f, unit[1], 1e-5f)
        val norm = sqrt(unit.sumOf { (it * it).toDouble() })
        assertTrue(abs(norm - 1.0) < 1e-5)
        assertEquals(0f, VectorMath.l2Normalize(floatArrayOf(0f, 0f))[0], 0f)
    }

    private fun identity(): Map<String, String> = mapOf(
        "pack_version" to EmbedderContract.PACK_VERSION,
        "embedding_model_name" to EmbedderContract.MODEL_NAME,
        "embedding_model_version" to EmbedderContract.MODEL_VERSION,
        "embedding_dimension" to EmbedderContract.DIMENSION.toString(),
        "tokenizer" to EmbedderContract.TOKENIZER,
        "pooling" to EmbedderContract.POOLING,
        "normalization" to EmbedderContract.NORMALIZATION,
        "query_prefix" to EmbedderContract.QUERY_PREFIX,
        "max_sequence_length" to EmbedderContract.MAX_SEQUENCE_LENGTH.toString(),
        "embeddings_ready" to "0",
    )

    private companion object {
        val VOCAB_WORDS = listOf("[CLS]", "[SEP]", "[UNK]", "place", "##holder", "alpha", "signal", ".")
        val VOCAB = VOCAB_WORDS.joinToString("\n")
    }
}
