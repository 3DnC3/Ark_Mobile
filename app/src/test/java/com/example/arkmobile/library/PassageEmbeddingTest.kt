package com.example.arkmobile.library

import com.example.arkmobile.pack.PassageEmbedder
import com.example.arkmobile.pack.VectorMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PassageEmbeddingTest {
    @Test
    fun incrementalBatchesResumeWithoutDuplicatingVectors() {
        val catalog = MemoryCatalog(
            passage(1, "documents/water.txt", "Boil water before drinking."),
            passage(2, "documents/water.txt", "Store the cooled water in a clean jar."),
            passage(3, "documents/water.txt", "Label the jar with the date."),
        )
        val embedder = TokenEmbedder()
        val first = PassageEmbeddingIndexer.embedBatch(catalog, embedder, "documents/water.txt", 1, 10)
        assertEquals(IndexJob.CONTINUE, first.job)
        assertEquals(1, first.embedded)
        assertEquals(1, catalog.vectors.size)
        val second = PassageEmbeddingIndexer.embedBatch(catalog, embedder, "documents/water.txt", 1, 20)
        assertEquals(IndexJob.CONTINUE, second.job)
        assertEquals(2L, catalog.vectors.keys.last())
        val third = PassageEmbeddingIndexer.embedBatch(catalog, embedder, "documents/water.txt", 8, 30)
        assertEquals(IndexJob.NONE, third.job)
        assertEquals(0, third.remaining)
        assertEquals(3, catalog.vectors.size)
        assertEquals(3, embedder.calls)
        val again = PassageEmbeddingIndexer.embedBatch(catalog, embedder, "documents/water.txt", 8, 40)
        assertEquals(IndexJob.NONE, again.job)
        assertEquals(3, embedder.calls)
    }

    @Test
    fun powerPauseStopsBetweenPassagesAndKeepsAlreadyStoredVectors() {
        val catalog = MemoryCatalog(
            passage(1, "documents/water.txt", "Boil water before drinking."),
            passage(2, "documents/water.txt", "Store the cooled water in a clean jar."),
            passage(3, "documents/water.txt", "Label the jar with the date."),
        )
        val embedder = TokenEmbedder()
        var checks = 0
        val paused = PassageEmbeddingIndexer.embedBatch(
            catalog,
            embedder,
            "documents/water.txt",
            8,
            10,
            shouldContinue = { checks += 1; checks <= 1 },
        )
        assertEquals(IndexJob.PAUSED, paused.job)
        assertEquals(1, paused.embedded)
        assertEquals(2, paused.remaining)
        assertEquals(1, catalog.vectors.size)

        val resumed = PassageEmbeddingIndexer.embedBatch(catalog, embedder, "documents/water.txt", 8, 20)
        assertEquals(IndexJob.NONE, resumed.job)
        assertEquals(2, resumed.embedded)
        assertEquals(0, resumed.remaining)
        assertEquals(3, catalog.vectors.size)
    }

    @Test
    fun failedPassageRetriesAndThenStopsBlockingTheSource() {
        val catalog = MemoryCatalog(passage(7, "documents/note.txt", "A short note."))
        val embedder = TokenEmbedder(failUntilCall = 3)
        val first = PassageEmbeddingIndexer.embedBatch(catalog, embedder, "documents/note.txt", 4, 1)
        assertEquals(IndexJob.KEYWORD, first.job)
        assertTrue(catalog.vectors.isEmpty())
        assertEquals(1, catalog.attempts.getValue(7L))
        PassageEmbeddingIndexer.embedBatch(catalog, embedder, "documents/note.txt", 4, 2)
        val third = PassageEmbeddingIndexer.embedBatch(catalog, embedder, "documents/note.txt", 4, 3)
        assertEquals(IndexJob.NONE, third.job)
        assertEquals(3, catalog.attempts.getValue(7L))
        assertTrue(catalog.vectors.isEmpty())
    }

    @Test
    fun missingModelDoesNotMarkTheBatchComplete() {
        val catalog = MemoryCatalog(passage(1, "documents/note.txt", "Keep this."))
        val skipped = PassageEmbeddingIndexer.embedBatch(
            catalog,
            TokenEmbedder(installed = false),
            "documents/note.txt",
            4,
            1,
        )
        assertEquals(IndexJob.SKIP, skipped.job)
        assertEquals(1, skipped.remaining)
        assertTrue(catalog.vectors.isEmpty())
    }

    @Test
    fun zimPrefixDoesNotEmbedAnotherArchiveOrADocument() {
        val archive = "0123456789abcdef0123456789abcdef"
        val other = "fedcba9876543210fedcba9876543210"
        val left = ZimArticlePlan.articleKey(archive, "A/Cat")!!
        val right = ZimArticlePlan.articleKey(other, "A/Cat")!!
        val catalog = MemoryCatalog(
            passage(1, left, "Cats drink water."),
            passage(2, right, "Cats drink water."),
            passage(3, "documents/cat.txt", "Cats drink water."),
        )
        val scope = ZimArticlePlan.passagePrefix(archive)!!
        val done = PassageEmbeddingIndexer.embedBatch(catalog, TokenEmbedder(), scope, 10, 1)
        assertEquals(IndexJob.NONE, done.job)
        assertEquals(setOf(1L), catalog.vectors.keys)
    }

    @Test
    fun deletingASourceDropsItsVectors() {
        val catalog = MemoryCatalog(
            passage(1, "documents/keep.txt", "Boil water."),
            passage(2, "documents/drop.txt", "Boil water."),
        )
        PassageEmbeddingIndexer.embedBatch(catalog, TokenEmbedder(), "documents/keep.txt", 4, 1)
        PassageEmbeddingIndexer.embedBatch(catalog, TokenEmbedder(), "documents/drop.txt", 4, 1)
        catalog.remove("documents/drop.txt")
        assertEquals(setOf(1L), catalog.vectors.keys)
        val hits = PassageEmbeddingPlan.rank(catalog.vectors.getValue(1).values, catalog.vectors.values.toList(), 5)
        assertEquals(listOf(1L), hits.map { it.passageId })
    }

    @Test
    fun relatedWordingOutranksAnUnrelatedPassage() {
        val embedder = TokenEmbedder()
        val water = embedder.embedPassage("Boil water until it is safe to drink.")!!
        val radio = embedder.embedPassage("Tighten the antenna mast before the storm.")!!
        val query = embedder.embedQuery("how to purify water so it is potable")!!
        val hits = PassageEmbeddingPlan.rank(
            query,
            listOf(
                stored(1, "documents/water.txt", water),
                stored(2, "documents/radio.txt", radio),
            ),
            limit = 2,
        )
        assertEquals(1L, hits.first().passageId)
        assertTrue(hits.first().score > hits.last().score)
    }

    @Test
    fun anotherModelIsNotCompared() {
        val values = TokenEmbedder().embedPassage("Boil water before drinking.")!!
        val hits = PassageEmbeddingPlan.rank(
            values,
            listOf(
                StoredVector(1, "documents/old.txt", "other/model", "9", values, PassageEmbeddingPlan.bucket(values)),
                stored(2, "documents/new.txt", values),
            ),
            limit = 5,
        )
        assertEquals(listOf(2L), hits.map { it.passageId })
    }

    @Test
    fun largeCollectionsProbeBucketsInsteadOfScoringEveryVector() {
        val query = FloatArray(PassageEmbeddingPlan.DIMENSION) { if (it == 0) 1f else 0f }
        val accepted = PassageEmbeddingPlan.accept(query)!!
        val home = PassageEmbeddingPlan.bucket(accepted)
        var outsider = 0
        while (outsider in PassageEmbeddingPlan.probe(home).toSet()) outsider += 1
        val rows = ArrayList<StoredVector>()
        rows += stored(1, "documents/match.txt", accepted)
        val filler = FloatArray(PassageEmbeddingPlan.DIMENSION) { if (it == 1) 1f else 0f }
        val far = PassageEmbeddingPlan.accept(filler)!!
        repeat(20) { index ->
            rows += StoredVector(
                index + 2L,
                "documents/far.txt",
                PassageEmbeddingPlan.MODEL_NAME,
                PassageEmbeddingPlan.MODEL_VERSION,
                far,
                outsider,
            )
        }
        val hits = PassageEmbeddingPlan.rank(accepted, rows, limit = 5, exactCeiling = 0)
        assertEquals(listOf(1L), hits.map { it.passageId })
    }

    @Test
    fun vectorBytesRoundTripAndRejectAZeroVector() {
        val values = TokenEmbedder().embedPassage("Heat the drinking water.")!!
        val unpacked = PassageEmbeddingPlan.unpack(PassageEmbeddingPlan.pack(values))
        assertEquals(PassageEmbeddingPlan.DIMENSION, unpacked!!.size)
        assertEquals(1.0, VectorMath.dot(values, unpacked), 0.001)
        assertNull(PassageEmbeddingPlan.accept(FloatArray(PassageEmbeddingPlan.DIMENSION)))
        val started = System.nanoTime()
        val rows = ArrayList<StoredVector>(4_000)
        rows += stored(1, "documents/water.txt", values)
        for (index in 2..4_000) {
            val slanted = FloatArray(PassageEmbeddingPlan.DIMENSION) { slot ->
                if (slot == index % PassageEmbeddingPlan.DIMENSION) 1f else 0f
            }
            rows += stored(index.toLong(), "documents/other.txt", PassageEmbeddingPlan.accept(slanted)!!)
        }
        val hits = PassageEmbeddingPlan.rank(values, rows, 3)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(1L, hits.first().passageId)
        assertTrue("scored ${rows.size} vectors in ${elapsedMs}ms", elapsedMs < 2_000)
    }

    private fun passage(id: Long, path: String, text: String) =
        EmbeddingPassage(id, path, text, attempts = 0)

    private fun stored(id: Long, path: String, values: FloatArray) = StoredVector(
        passageId = id,
        relativePath = path,
        modelName = PassageEmbeddingPlan.MODEL_NAME,
        modelVersion = PassageEmbeddingPlan.MODEL_VERSION,
        values = values,
        bucket = PassageEmbeddingPlan.bucket(values),
    )

    private class MemoryCatalog(vararg rows: EmbeddingPassage) : EmbeddingCatalog {
        val passages = rows.toMutableList()
        val vectors = LinkedHashMap<Long, StoredVector>()
        val attempts = HashMap<Long, Int>()

        override fun next(scope: String, limit: Int): List<EmbeddingPassage> {
            if (limit <= 0) return emptyList()
            return passages.mapNotNull { passage ->
                if (!PassageEmbeddingPlan.inScope(scope, passage.relativePath)) return@mapNotNull null
                if (passage.passageId in vectors) return@mapNotNull null
                val used = attempts[passage.passageId] ?: passage.attempts
                if (used >= PassageEmbeddingPlan.MAX_ATTEMPTS) return@mapNotNull null
                passage.copy(attempts = used)
            }.take(limit)
        }

        override fun store(
            passageId: Long,
            relativePath: String,
            vector: FloatArray,
            bucket: Int,
            nowMillis: Long,
        ) {
            vectors[passageId] = StoredVector(
                passageId,
                relativePath,
                PassageEmbeddingPlan.MODEL_NAME,
                PassageEmbeddingPlan.MODEL_VERSION,
                vector,
                bucket,
            )
            attempts.remove(passageId)
        }

        override fun fail(
            passageId: Long,
            relativePath: String,
            attempts: Int,
            message: String,
            nowMillis: Long,
        ) {
            this.attempts[passageId] = attempts
        }

        override fun unfinished(scope: String): Int = next(scope, Int.MAX_VALUE).size

        fun remove(relativePath: String) {
            val ids = passages.filter { it.relativePath == relativePath }.map { it.passageId }
            passages.removeAll { it.relativePath == relativePath }
            ids.forEach {
                vectors.remove(it)
                attempts.remove(it)
            }
        }
    }

    private class TokenEmbedder(
        private val installed: Boolean = true,
        private val failUntilCall: Int = 0,
    ) : PassageEmbedder {
        var calls = 0

        override fun isInstalled(): Boolean = installed

        override fun embedQuery(text: String): FloatArray? = embed(text)

        override fun embedPassage(text: String): FloatArray? = embed(text)

        private fun embed(text: String): FloatArray? {
            calls += 1
            if (!installed || calls <= failUntilCall) return null
            val values = FloatArray(PassageEmbeddingPlan.DIMENSION)
            for (token in text.lowercase().split(Regex("[^a-z0-9]+"))) {
                if (token.length < 3) continue
                val folded = when (token) {
                    "purify", "boil", "sterilize" -> "water"
                    "potable", "drinking" -> "drink"
                    else -> token
                }
                val slot = when (folded) {
                    "water" -> 0
                    "drink" -> 1
                    "antenna" -> 2
                    "mast" -> 3
                    else -> 4 + folded.hashCode().mod(PassageEmbeddingPlan.DIMENSION - 4).let { if (it < 0) it + (PassageEmbeddingPlan.DIMENSION - 4) else it }
                }
                values[slot] += 1f
            }
            return VectorMath.l2Normalize(values)
        }
    }
}
