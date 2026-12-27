package com.example.arkmobile.library

import android.content.Context
import com.example.arkmobile.library.work.LibraryIndexWorker
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.io.Closeable
import java.io.File

/**
 * Indexes one batch of articles from an open archive into the passage store.
 *
 * The chat model and the embedding model stay unloaded. A batch that does
 * not reach the end of the archive returns [IndexJob.CONTINUE] so the next
 * run starts after the stored article path.
 */
internal object ZimArticleIndexer {

    fun indexBatch(
        source: ZimArticleSource,
        file: File,
        relativePath: String,
        passages: ZimPassageWriter,
        checkpoints: ZimCheckpointStore,
        articleLimit: Int,
        requiredEmbeddingVersion: Int,
        nowMillis: Long,
        contentHash: (File) -> String,
        shouldContinue: () -> Boolean = { true },
    ): ZimBatchOutcome {
        if (articleLimit <= 0) {
            return idle(IndexJob.PAUSED)
        }
        val archiveId = ZimArticlePlan.normalizeArchiveId(source.archiveId)
            ?: return idle(IndexJob.SKIP, ZimArticlePlan.Phase.FAILED)
        if (!file.isFile || file.length() <= 0L || relativePath.isBlank()) {
            return idle(IndexJob.SKIP, ZimArticlePlan.Phase.FAILED)
        }
        val size = file.length()
        val modified = file.lastModified()
        var row = checkpoints.findByPath(relativePath)
        if (row != null && row.archiveId != archiveId) {
            passages.removeArchive(row.archiveId)
            checkpoints.delete(row.archiveId)
            row = null
        }
        val other = if (row == null) checkpoints.findByArchive(archiveId) else null
        if (other != null && other.relativePath != relativePath) {
            val sameCopy = other.phase == ZimArticlePlan.Phase.COMPLETE &&
                other.sourceSizeBytes == size &&
                other.sourceModifiedMs == modified
            return outcomeOf(if (sameCopy) IndexJob.NONE else IndexJob.SKIP, other)
        }
        val stampChanged = row != null &&
            (row.sourceSizeBytes != size || row.sourceModifiedMs != modified)
        val hash = if (row == null || stampChanged) contentHash(file) else row.contentSha256
        if (row != null && (stampChanged || !row.contentSha256.equals(hash, ignoreCase = true))) {
            passages.removeArchive(archiveId)
            row = row.copy(
                contentSha256 = hash,
                phase = ZimArticlePlan.Phase.INDEXING,
                lastArticlePath = null,
                articlesProcessed = 0,
                failureCount = 0,
                passagesGenerated = 0,
                embeddingVersion = 0,
                embeddingPending = false,
                sourceSizeBytes = size,
                sourceModifiedMs = modified,
                language = row.language ?: ZimArticleText.cleanLanguage(source.language),
                indexNote = null,
                updatedAtMs = nowMillis,
            )
            checkpoints.save(row)
        }
        if (row == null) {
            row = newRow(archiveId, relativePath, hash, size, modified, source.language, nowMillis)
            if (!checkpoints.insertIfAbsent(row)) return idle(IndexJob.CONTINUE)
        }
        if (row.phase == ZimArticlePlan.Phase.COMPLETE) return outcomeOf(IndexJob.NONE, row)
        if (row.phase == ZimArticlePlan.Phase.FAILED) return outcomeOf(IndexJob.SKIP, row)
        val startedAt = row.lastArticlePath
        val batch = source.batch(startedAt, articleLimit)
        var batchArticles = 0
        var batchFailures = 0
        var batchPassages = 0
        var batchLast: String? = null
        var capped = false
        var interrupted = false
        var language = row.language ?: ZimArticleText.cleanLanguage(source.language)
        for (path in batch.paths) {
            // Stop between articles when power or thermal conditions turn
            // restrictive. The checkpoint below keeps the partial batch, so
            // the next run resumes from the last article actually read.
            if (!shouldContinue()) {
                interrupted = true
                break
            }
            batchLast = path
            batchArticles += 1
            if (!ZimArticlePlan.acceptsArticlePath(path)) continue
            val body = try {
                source.read(path)
            } catch (_: Exception) {
                batchFailures += 1
                continue
            }
            if (body == null || body.tooLarge) {
                batchFailures += 1
                continue
            }
            val rendered = ZimArticleText.render(body.mime, body.bytes, language)
            if (language == null) language = rendered.language
            val structured = rendered.text.trim()
            if (structured.isEmpty()) continue
            val title = body.title.trim()
                .ifBlank { rendered.title?.trim().orEmpty() }
                .ifBlank { path.substringAfterLast('/').trim('/') }
                .take(ZimArticlePlan.TITLE_LIMIT)
            val split = PassageText.splitResult(title, structured)
            if (!split.complete) capped = true
            val drafts = split.drafts.map { draft ->
                if (draft.fileName == title) draft else draft.copy(fileName = title)
            }
            if (drafts.isEmpty()) continue
            val key = ZimArticlePlan.articleKey(archiveId, path) ?: run {
                batchFailures += 1
                continue
            }
            passages.replace(key, title, drafts, size, modified)
            batchPassages += drafts.size
        }
        val current = checkpoints.findByPath(relativePath)
        val advanced = ZimArticlePlan.advance(
            storedLastPath = current?.lastArticlePath,
            expectedLastPath = startedAt,
            articlesProcessed = row.articlesProcessed,
            failureCount = row.failureCount,
            passagesGenerated = row.passagesGenerated,
            batchLastPath = batchLast,
            batchArticles = batchArticles,
            batchFailures = batchFailures,
            batchPassages = batchPassages,
            reachedEnd = batch.reachedEnd && !interrupted,
            capped = capped,
            storedEmbeddingVersion = row.embeddingVersion,
            requiredEmbeddingVersion = requiredEmbeddingVersion,
            previousNote = row.indexNote,
        ) ?: return outcomeOf(IndexJob.CONTINUE, row)
        val next = row.copy(
            contentSha256 = hash,
            phase = advanced.phase,
            lastArticlePath = advanced.lastArticlePath,
            articlesProcessed = advanced.articlesProcessed,
            failureCount = advanced.failureCount,
            passagesGenerated = advanced.passagesGenerated,
            embeddingPending = advanced.embeddingPending,
            sourceSizeBytes = size,
            sourceModifiedMs = modified,
            language = language,
            indexNote = advanced.indexNote,
            updatedAtMs = nowMillis,
        )
        if (!checkpoints.compareAndSet(startedAt, next)) return outcomeOf(IndexJob.CONTINUE, row)
        val job = if (next.phase == ZimArticlePlan.Phase.COMPLETE) IndexJob.NONE else IndexJob.CONTINUE
        return outcomeOf(job, next)
    }

    /**
     * Opens the archive, runs one batch, and closes it. A missing native
     * library or a corrupt archive is [IndexJob.SKIP] and does not delete
     * the file.
     */
    fun openAndIndex(
        context: Context,
        libraryDir: File,
        file: File,
        relativePath: String,
        articleLimit: Int,
        requiredEmbeddingVersion: Int = KnowledgeInventory.EMBEDDING_VERSION,
        shouldContinue: () -> Boolean = { true },
    ): IndexJob {
        if (articleLimit <= 0) return IndexJob.PAUSED
        val source = try {
            LibzimArticleSource.open(context, file)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (link: UnsatisfiedLinkError) {
            Timber.w(link, "zim library is unavailable")
            return IndexJob.SKIP
        } catch (error: Exception) {
            Timber.w(error, "zim archive did not open: %s", file.name)
            return IndexJob.SKIP
        }
        source.use { opened ->
            val passages = PassageIndexRepository(context.applicationContext, libraryDir)
            val store = ZimArticleCheckpointStore(context.applicationContext, libraryDir)
            try {
                return indexBatch(
                    source = opened,
                    file = file,
                    relativePath = relativePath,
                    passages = SqliteZimPassages(passages),
                    checkpoints = store,
                    articleLimit = articleLimit,
                    requiredEmbeddingVersion = requiredEmbeddingVersion,
                    nowMillis = System.currentTimeMillis(),
                    contentHash = { hashed -> LibraryIndexUpkeep.contentKey(hashed) },
                    shouldContinue = shouldContinue,
                ).job
            } finally {
                passages.close()
                store.close()
            }
        }
    }

    /**
     * Drops checkpoints whose files are gone, queues incomplete archives,
     * and indexes one batch. Article keys are not library files, so this
     * is the only place that removes them, and only for a missing archive.
     */
    suspend fun maintain(
        context: Context,
        libraryDir: File,
        present: List<Pair<String, File>>,
        charging: Boolean,
        archiveLimit: Int,
        decision: com.example.arkmobile.ai.resource.PowerDecision? = null,
    ) {
        if (archiveLimit <= 0) return
        if (!com.example.arkmobile.ai.resource.PowerResourceManager
                .decision(context).backgroundIndexingAllowed
        ) {
            return
        }
        val articleLimit = decision?.batchLimits?.zimArticles
            ?: ZimArticlePlan.articleLimit(charging)
        val passageLimit = decision?.batchLimits?.embeddingPassages
            ?: com.example.arkmobile.library.PassageEmbeddingPlan.batchLimit(charging)
        if (articleLimit <= 0) return
        val chosen = try {
            prepare(context, libraryDir, present, archiveLimit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "zim checkpoint scan failed")
            return
        } ?: return
        IndexCoordinator.withBackgroundSlot(context) {
            val live = com.example.arkmobile.ai.resource.PowerResourceManager.decision(context)
            if (!live.backgroundIndexingAllowed) return@withBackgroundSlot
            val liveArticleLimit = live.batchLimits.zimArticles
            if (liveArticleLimit <= 0) return@withBackgroundSlot
            val stillAllowed = {
                com.example.arkmobile.ai.resource.PowerResourceManager
                    .decision(context).backgroundIndexingAllowed
            }
            val articles = openAndIndex(
                context,
                libraryDir,
                chosen.second,
                chosen.first,
                liveArticleLimit,
                shouldContinue = stillAllowed,
            )
            val after = com.example.arkmobile.ai.resource.PowerResourceManager.decision(context)
            if (articles == IndexJob.NONE &&
                after.backgroundIndexingAllowed &&
                after.batchLimits.embeddingPassages > 0
            ) {
                PassageEmbeddingIndexer.embedLibrarySource(
                    context,
                    libraryDir,
                    chosen.first,
                    charging,
                    after.batchLimits.embeddingPassages,
                )
            }
        }
    }

    private fun prepare(
        context: Context,
        libraryDir: File,
        present: List<Pair<String, File>>,
        archiveLimit: Int,
    ): Pair<String, File>? {
        val app = context.applicationContext
        val passages = PassageIndexRepository(app, libraryDir)
        val store = ZimArticleCheckpointStore(app, libraryDir)
        try {
            val presentPaths = present.map { it.first }.toHashSet()
            for (row in store.listRows()) {
                if (row.relativePath in presentPaths) continue
                passages.removeByArchive(row.archiveId)
                store.delete(row.archiveId)
            }
            val rows = store.listRows().associateBy { it.relativePath }
            val zims = present.filter { it.second.extension.equals("zim", ignoreCase = true) }
            val candidates = zims.map { (path, file) ->
                ZimArchiveCandidate(path, file.length(), file.lastModified(), rows[path])
            }
            var enqueued = 0
            for (candidate in candidates.sortedBy { it.relativePath }) {
                if (!ZimArticlePlan.needsWork(
                        candidate.checkpoint,
                        candidate.sizeBytes,
                        candidate.modifiedMs,
                    )
                ) {
                    continue
                }
                if (enqueued >= archiveLimit) break
                LibraryIndexWorker.enqueue(app, candidate.relativePath)
                enqueued += 1
            }
            val chosen = ZimArticlePlan.chooseArchive(candidates) ?: return null
            val file = zims.firstOrNull { it.first == chosen }?.second ?: return null
            return chosen to file
        } finally {
            passages.close()
            store.close()
        }
    }

    private fun newRow(
        archiveId: String,
        relativePath: String,
        hash: String,
        size: Long,
        modified: Long,
        language: String?,
        nowMillis: Long,
    ): ZimCheckpoint = ZimCheckpoint(
        archiveId = archiveId,
        relativePath = relativePath,
        contentSha256 = hash,
        phase = ZimArticlePlan.Phase.INDEXING,
        lastArticlePath = null,
        articlesProcessed = 0,
        failureCount = 0,
        passagesGenerated = 0,
        embeddingVersion = 0,
        embeddingPending = false,
        sourceSizeBytes = size,
        sourceModifiedMs = modified,
        language = ZimArticleText.cleanLanguage(language),
        indexNote = null,
        updatedAtMs = nowMillis,
    )

    private fun idle(job: IndexJob, phase: ZimArticlePlan.Phase = ZimArticlePlan.Phase.INDEXING) =
        ZimBatchOutcome(job, 0, 0, 0, phase, embeddingPending = false)

    private fun outcomeOf(job: IndexJob, row: ZimCheckpoint) = ZimBatchOutcome(
        job = job,
        articlesProcessed = row.articlesProcessed,
        failureCount = row.failureCount,
        passagesGenerated = row.passagesGenerated,
        phase = row.phase,
        embeddingPending = row.embeddingPending,
    )
}

internal data class ZimBatchOutcome(
    val job: IndexJob,
    val articlesProcessed: Int,
    val failureCount: Int,
    val passagesGenerated: Int,
    val phase: ZimArticlePlan.Phase,
    val embeddingPending: Boolean,
)

internal class ZimArticleBody(
    val path: String,
    val title: String,
    val mime: String,
    val bytes: ByteArray,
    val tooLarge: Boolean,
)

internal interface ZimArticleSource : Closeable {
    val archiveId: String
    val language: String?
    fun batch(afterPath: String?, limit: Int): ZimPathBatch
    fun read(path: String): ZimArticleBody?
}

internal interface ZimPassageWriter {
    fun replace(
        articleKey: String,
        title: String,
        drafts: List<PassageText.Draft>,
        sizeBytes: Long,
        modifiedMs: Long,
    )

    fun removeArchive(archiveId: String)
}

internal interface ZimCheckpointStore {
    fun findByPath(relativePath: String): ZimCheckpoint?
    fun findByArchive(archiveId: String): ZimCheckpoint?
    fun insertIfAbsent(row: ZimCheckpoint): Boolean
    fun save(row: ZimCheckpoint)
    fun compareAndSet(expectedLastPath: String?, row: ZimCheckpoint): Boolean
    fun delete(archiveId: String)
    fun listRows(): List<ZimCheckpoint>
}

private class SqliteZimPassages(
    private val passages: PassageIndexRepository,
) : ZimPassageWriter {
    override fun replace(
        articleKey: String,
        title: String,
        drafts: List<PassageText.Draft>,
        sizeBytes: Long,
        modifiedMs: Long,
    ) {
        passages.replace(articleKey, title, drafts, sizeBytes, modifiedMs)
    }

    override fun removeArchive(archiveId: String) {
        passages.removeByArchive(archiveId)
    }
}

private class LibzimArticleSource private constructor(
    private val archive: ZimArchive,
    override val archiveId: String,
    override val language: String?,
) : ZimArticleSource {
    override fun batch(afterPath: String?, limit: Int): ZimPathBatch {
        val raw = archive.articleBatch(afterPath.orEmpty(), limit)
        return ZimPathBatch(raw.paths, raw.reachedEnd)
    }

    override fun read(path: String): ZimArticleBody? {
        val item = archive.get(path) ?: return null
        return ZimArticleBody(
            path = item.path.ifBlank { path },
            title = item.title,
            mime = item.mime,
            bytes = item.bytes,
            tooLarge = item.tooLarge,
        )
    }

    override fun close() {
        archive.close()
    }

    companion object {
        fun open(context: Context, file: File): LibzimArticleSource {
            val archive = ZimArchive.open(context, file)
            return try {
                LibzimArticleSource(
                    archive,
                    archive.archiveUuid(),
                    ZimArticleText.cleanLanguage(archive.archiveLanguage()),
                )
            } catch (error: Throwable) {
                archive.close()
                throw error
            }
        }
    }
}
