package com.example.arkmobile.importing

import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.DocumentIndexRules
import com.example.arkmobile.library.LibraryContentAnalyzer
import com.example.arkmobile.library.LibraryPaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal const val ERR_PERM = 1
internal const val ERR_NOENT = 2
internal const val ERR_IO = 5
internal const val ERR_AGAIN = 11
internal const val ERR_EXIST = 17
internal const val ERR_INVAL = 22

private const val NOTE_LEFT = "Left uncategorized"
private const val MAX_MARKER_BYTES = 8192
private const val EMPTY_HASH = "0000000000000000000000000000000000000000000000000000000000000000"
private val ELIGIBLE = setOf(
    "pdf", "txt", "md", "markdown", "mdown", "docx", "epub",
    "html", "htm", "csv", "json", "xml", "yaml", "yml",
)
private val MARKER_NAME = Regex(
    "^([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.g([1-9][0-9]{0,8})\\.txt$",
)
private val ACCEPTED = LibraryPaths.categoryLabels.asSequence().map { it.first }.toSet()

internal data class CategoryFiling(
    val file: File,
    val categoryId: String?,
    val filed: Boolean,
    val note: String? = null,
)

internal data class CategorySnapshot(
    val documentId: String,
    val relativePath: String,
    val extension: String,
    val ready: Boolean,
)

internal interface CategoryIndex {
    fun findById(documentId: String): CategorySnapshot?
    fun findByPath(relativePath: String): CategorySnapshot?
    fun updatePath(documentId: String, file: File): Boolean
}

internal class RepositoryCategoryIndex(
    private val repository: DocumentIndexRepository,
) : CategoryIndex {
    override fun findById(documentId: String): CategorySnapshot? {
        val row = repository.findById(documentId) ?: return null
        return CategorySnapshot(row.documentId, row.relativePath, row.extension, row.extractionStatus.name == "READY")
    }

    override fun findByPath(relativePath: String): CategorySnapshot? {
        val row = repository.findByPath(relativePath) ?: return null
        return CategorySnapshot(row.documentId, row.relativePath, row.extension, row.extractionStatus.name == "READY")
    }

    override fun updatePath(documentId: String, file: File): Boolean = repository.updatePath(documentId, file) != null
}

internal fun libraryRelative(library: File, file: File): String? {
    return try {
        val root = library.canonicalFile
        val canonical = file.canonicalFile
        if ((canonical == root) || (!LibraryPaths.isInside(root, canonical))) return null
        DocumentIndexRules.normalizeRelativePath(canonical.relativeTo(root).path)
    } catch (_: Exception) {
        null
    }
}

/**
 * Files one newly imported document after extraction is READY.
 * An explicit category is left where import already placed it.
 * Uncertain scores and a failed volume probe leave the file in documents/.
 * Publication creates the destination exclusively, writes and syncs the bytes
 * there, and records that file's device, inode, size, and SHA-256. An existing
 * name is left untouched. The original is removed only after the index points
 * at the destination and both hashes match.
 */
internal object ImportCategorization {
    internal var volume: CategoryVolume = LinuxCategoryVolume
    internal var log: (String) -> Unit = {}
    internal var probeDetail: String = ""

    private val mutex = Mutex()
    private val activeDocumentIds = HashSet<String>()

    fun installAndroidLog() {
        log = { message -> timber.log.Timber.tag("ImportCategorization").i(message) }
    }

    suspend fun recoverPending(library: File, index: CategoryIndex) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    recoverPendingLocked(library, index)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    log("Pending categorization recovery stopped: ${error.javaClass.simpleName}")
                }
            }
        }
    }

    suspend fun categorizeImported(
        library: File,
        documentId: String,
        source: File,
        extension: String,
        fullText: String,
        explicitCategory: String,
        index: CategoryIndex,
    ): CategoryFiling {
        if (explicitCategory.isNotEmpty() && explicitCategory != LibraryPaths.AUTO_CATEGORY) {
            return CategoryFiling(source, explicitCategory, filed = false)
        }
        val auto = explicitCategory == LibraryPaths.AUTO_CATEGORY
        val held = FilingHold(source)
        try {
            return withContext(Dispatchers.IO) {
                mutex.withLock {
                    activeDocumentIds.add(documentId)
                    try {
                        val filing = categorizeLocked(library, documentId, source, extension, fullText, auto, index)
                        held.file = filing.file
                        held.categoryId = filing.categoryId
                        held.filed = filing.filed
                        filing
                    } finally {
                        activeDocumentIds.remove(documentId)
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            val file = when {
                source.isFile -> source
                held.file.isFile -> held.file
                else -> source
            }
            return CategoryFiling(file, null, filed = false, note = NOTE_LEFT)
        }
    }

    private fun categorizeLocked(
        library: File,
        documentId: String,
        source: File,
        extension: String,
        fullText: String,
        auto: Boolean,
        index: CategoryIndex,
    ): CategoryFiling {
        val row = index.findById(documentId) ?: return stay(source)
        val relative = libraryRelative(library, source) ?: return stay(source)
        if (!row.ready || row.relativePath != relative || row.extension.lowercase() != extension.lowercase()) {
            return stay(source)
        }
        if (row.extension.lowercase() !in ELIGIBLE || !validSource(relative)) return stay(source)
        val analysis = LibraryContentAnalyzer.analyze(source.name, fullText, extension)
        val category = analysis.detectedCategoryId
            ?: if (auto) LibraryPaths.OTHER_INTERESTS else return stay(source)
        if (category !in ACCEPTED) return stay(source)
        if (!volume.publicationEnabled(library)) return stay(source, NOTE_LEFT)
        val root = library.canonicalFile
        val core = lockCore(root) ?: return stay(source, NOTE_LEFT)
        core.use {
            return publishNew(root, core, documentId, source, relative, category, index)
        }
    }

    private fun recoverPendingLocked(library: File, index: CategoryIndex) {
        if (!volume.publicationEnabled(library)) return
        val root = library.canonicalFile
        val core = lockCore(root) ?: return
        core.use { dirs ->
            val pendingFile = File(root, "databases/categorize-pending")
            val markers = readMarkers(dirs.pending, pendingFile)
            val ids = markers.asSequence().map { it.id }.distinct().toList()
            for (id in ids) {
                if (id in activeDocumentIds) continue
                try {
                    val best = markers.filter { it.id == id }.maxByOrNull { it.generation } ?: continue
                    recoverOne(root, dirs, best, index)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    log("Skipped pending marker $id: ${error.javaClass.simpleName}")
                }
            }
        }
    }

    private fun publishNew(
        root: File,
        core: LockedDirs,
        documentId: String,
        source: File,
        relative: String,
        category: String,
        index: CategoryIndex,
    ): CategoryFiling {
        val sourceName = source.name
        if (!singleComponent(sourceName) || relative != "documents/$sourceName") return stay(source)
        val documentsFile = File(root, "documents")
        val destFileDir = File(root, "02_DOCUMENTS/$category")
        if (!documentsFile.isDirectory) return stay(source, NOTE_LEFT)
        if (!destFileDir.isDirectory && !destFileDir.mkdirs()) return stay(source, NOTE_LEFT)
        if (!inside(root, destFileDir)) return stay(source, NOTE_LEFT)
        val documents = openLocked(documentsFile) ?: return stay(source, NOTE_LEFT)
        val destination = openLocked(destFileDir) ?: run {
            documents.close()
            return stay(source, NOTE_LEFT)
        }
        val state = AttemptState()
        try {
            val sourceIdentity = documents.identityAt(sourceName)
            if (sourceIdentity == null || !sourceIdentity.regular || sourceIdentity.size <= 0L) {
                return stay(source, NOTE_LEFT)
            }
            val existing = readMarkers(core.pending, File(root, "databases/categorize-pending"))
            var generation = (existing.filter { it.id == documentId }.maxOfOrNull { it.generation } ?: 0) + 1
            val stagingName = "$documentId.bin"
            val reserved = marker(
                documentId, generation, relative, "02_DOCUMENTS/$category/$sourceName",
                sourceIdentity.size, stagingName, sourceIdentity.device, sourceIdentity.inode,
                category,
            )
            if (!writeMarker(core.pending, reserved, state)) return stay(source, NOTE_LEFT)
            generation += 1
            var finalName: String? = null
            var finalIdentity: VolumeIdentity? = null
            var copiedHash: String? = null
            for (candidate in candidateNames(sourceName)) {
                if (!singleComponent(candidate)) continue
                if (destination.identityAt(candidate) != null) continue
                val created = destination.createNew(candidate)
                if (created.code == ERR_EXIST) continue
                if (created.code != 0 || created.file == null) {
                    discardUnpublished(state, core, destination)
                    return stay(source, NOTE_LEFT)
                }
                val createdFile = created.file
                val recorded = try {
                    if (createdFile.fsync() != 0) {
                        false
                    } else {
                        val identity = createdFile.identity()
                        identity.regular && identity.inode != 0L
                    }
                } catch (error: Exception) {
                    false
                }
                if (!recorded) {
                    createdFile.close()
                    return stay(source, NOTE_LEFT)
                }
                val destIdentity = createdFile.identity()
                state.destName = candidate
                state.stagingDev = destIdentity.device
                state.stagingIno = destIdentity.inode
                state.stagingRecorded = true
                val intended = reserved.copy(
                    generation = generation,
                    dest = "02_DOCUMENTS/$category/$candidate",
                    stagingDev = destIdentity.device,
                    stagingIno = destIdentity.inode,
                    phase = "staged",
                )
                if (!writeMarker(core.pending, intended, state)) {
                    createdFile.close()
                    discardUnpublished(state, core, destination)
                    return stay(source, NOTE_LEFT)
                }
                generation += 1
                val hash = copyToStaging(documents, sourceName, createdFile, sourceIdentity.size)
                createdFile.close()
                if (hash == null) {
                    discardUnpublished(state, core, destination)
                    return stay(source, NOTE_LEFT)
                }
                val after = documents.identityAt(sourceName)
                if (after == null || after.device != sourceIdentity.device || after.inode != sourceIdentity.inode || after.size != sourceIdentity.size) {
                    discardUnpublished(state, core, destination)
                    return stay(source, NOTE_LEFT)
                }
                val destHash = hashFile(destination, candidate)
                val sourceHash = hashFile(documents, sourceName)
                if (destHash == null || destHash != hash || sourceHash != hash) {
                    discardUnpublished(state, core, destination)
                    return stay(source, NOTE_LEFT)
                }
                if (destination.fsync() != 0) {
                    discardUnpublished(state, core, destination)
                    return stay(source, NOTE_LEFT)
                }
                if (!verifyOwned(
                        destination, candidate, destIdentity.device, destIdentity.inode, hash, sourceIdentity.size,
                    )
                ) {
                    discardUnpublished(state, core, destination)
                    return stay(source, NOTE_LEFT)
                }
                finalName = candidate
                finalIdentity = destIdentity
                copiedHash = hash
                break
            }
            val name = finalName
            val identity = finalIdentity
            val hash = copiedHash
            if (name == null || identity == null || hash == null) {
                discardUnpublished(state, core, destination)
                return stay(source, NOTE_LEFT)
            }
            val destRelative = "02_DOCUMENTS/$category/$name"
            val published = reserved.copy(
                generation = generation,
                dest = destRelative,
                sha256 = hash,
                stagingDev = identity.device,
                stagingIno = identity.inode,
                phase = "published",
            )
            if (!writeMarker(core.pending, published, state)) {
                discardUnpublished(state, core, destination)
                return stay(source, NOTE_LEFT)
            }
            state.renamed = true
            return finishPublication(
                documents = documents,
                destination = destination,
                pending = core.pending,
                pendingDirectory = File(root, "databases/categorize-pending"),
                source = source,
                sourceName = sourceName,
                sourceRelative = relative,
                sourceIdentity = sourceIdentity,
                destFile = File(root, destRelative),
                destName = name,
                destRelative = destRelative,
                documentId = documentId,
                category = category,
                destDevice = identity.device,
                destInode = identity.inode,
                hash = hash,
                index = index,
            )
        } finally {
            destination.close()
            documents.close()
        }
    }

    private fun recoverOne(root: File, core: LockedDirs, marker: CategoryMarker, index: CategoryIndex) {
        if (marker.category !in ACCEPTED || !validSource(marker.source) || !validDest(marker.dest, marker.category)) return
        val row = index.findById(marker.id) ?: return
        if (!row.ready) return
        val sourceName = marker.source.substringAfter('/')
        val destName = marker.dest.substringAfterLast('/')
        val documentsFile = File(root, "documents")
        val destDirFile = File(root, "02_DOCUMENTS/${marker.category}")
        if (!documentsFile.isDirectory || !destDirFile.isDirectory) return
        val documents = openLocked(documentsFile) ?: return
        val destination = openLocked(destDirFile) ?: run {
            documents.close()
            return
        }
        try {
            val sourceFile = File(root, marker.source)
            if (row.relativePath == marker.dest) {
                if (marker.sha256 == EMPTY_HASH) return
                if (!verifyOwned(
                        destination, destName, marker.stagingDev, marker.stagingIno, marker.sha256, marker.size,
                    )
                ) {
                    return
                }
                releaseSourceIfProven(
                    documents, sourceName, sourceFile, marker.source, marker.sourceDev, marker.sourceIno, marker.sha256,
                    destination, destName, index,
                )
                if (!sourceFile.exists()) {
                    removeValidMarkers(core.pending, File(root, "databases/categorize-pending"), marker.id)
                }
                return
            }
            if (row.relativePath != marker.source) return
            if (marker.phase == "reserved" || marker.stagingIno == 0L) return
            val destIdentity = destination.identityAt(destName)
            if (marker.sha256 == EMPTY_HASH) {
                if (destIdentity != null && destIdentity.regular &&
                    destIdentity.device == marker.stagingDev && destIdentity.inode == marker.stagingIno &&
                    destination.unlinkIfIdentity(destName, destIdentity) == 0
                ) {
                    destination.fsync()
                    removeValidMarkers(core.pending, File(root, "databases/categorize-pending"), marker.id)
                }
                return
            }
            if (destIdentity == null || !destIdentity.regular) return
            if (destIdentity.device != marker.stagingDev || destIdentity.inode != marker.stagingIno) return
            if (!verifyOwned(
                    destination, destName, marker.stagingDev, marker.stagingIno, marker.sha256, marker.size,
                )
            ) {
                return
            }
            if (destination.fsync() != 0) return
            val sourceIdentity = VolumeIdentity(marker.sourceDev, marker.sourceIno, marker.size, 0, 0, regular = true)
            finishPublication(
                documents, destination, core.pending, File(root, "databases/categorize-pending"),
                sourceFile, sourceName, marker.source, sourceIdentity, File(root, marker.dest), destName, marker.dest,
                marker.id, marker.category, marker.stagingDev, marker.stagingIno, marker.sha256, index,
            )
        } finally {
            destination.close()
            documents.close()
        }
    }

    private fun finishPublication(
        documents: VolumeDir,
        destination: VolumeDir,
        pending: VolumeDir,
        pendingDirectory: File,
        source: File,
        sourceName: String,
        sourceRelative: String,
        sourceIdentity: VolumeIdentity,
        destFile: File,
        destName: String,
        destRelative: String,
        documentId: String,
        category: String,
        destDevice: Long,
        destInode: Long,
        hash: String,
        index: CategoryIndex,
    ): CategoryFiling {
        val current = index.findById(documentId) ?: return stay(source, NOTE_LEFT)
        if (current.relativePath != destRelative) {
            if (current.relativePath != sourceRelative) return stay(if (source.isFile) source else destFile, NOTE_LEFT)
            if (!index.updatePath(documentId, destFile)) return stay(source, NOTE_LEFT)
        }
        val updated = index.findById(documentId)
        if (updated?.relativePath != destRelative) return stay(source, NOTE_LEFT)
        if (index.findByPath(sourceRelative) != null) return stay(source, NOTE_LEFT)
        if (!verifyOwned(destination, destName, destDevice, destInode, hash, sourceIdentity.size)) {
            return stay(source, NOTE_LEFT)
        }
        releaseSourceIfProven(
            documents, sourceName, source, sourceRelative, sourceIdentity.device, sourceIdentity.inode, hash, destination, destName, index,
        )
        if (source.exists()) return CategoryFiling(destFile, category, filed = false, note = NOTE_LEFT)
        removeValidMarkers(pending, pendingDirectory, documentId)
        log("Filed $documentId into $category")
        return CategoryFiling(destFile, category, filed = true)
    }

    private fun releaseSourceIfProven(
        documents: VolumeDir,
        sourceName: String,
        source: File,
        sourceRelative: String,
        sourceDev: Long,
        sourceIno: Long,
        hash: String,
        destination: VolumeDir,
        destName: String,
        index: CategoryIndex,
    ) {
        if (!source.isFile) return
        if (index.findByPath(sourceRelative) != null) return
        if (sourceDev == 0L || sourceIno == 0L) return
        val now = documents.identityAt(sourceName) ?: return
        if (!now.regular || now.device != sourceDev || now.inode != sourceIno) return
        val sourceHash = hashFile(documents, sourceName) ?: return
        val destHash = hashFile(destination, destName) ?: return
        if (sourceHash != hash || destHash != hash) return
        if (documents.unlinkIfIdentity(sourceName, now) != 0) return
        documents.fsync()
    }

    private fun discardUnpublished(
        state: AttemptState,
        core: LockedDirs,
        destination: VolumeDir,
    ) {
        if (state.renamed) return
        if (state.stagingRecorded && state.destName.isNotEmpty()) {
            val destIdentity = destination.identityAt(state.destName)
            if (destIdentity != null && destIdentity.regular &&
                destIdentity.inode == state.stagingIno && destIdentity.device == state.stagingDev
            ) {
                destination.unlinkIfIdentity(state.destName, destIdentity)
            }
            destination.fsync()
        }
        for ((name, identity) in state.markers) {
            val now = core.pending.identityAt(name) ?: continue
            if (now.regular && now.inode == identity.inode && now.device == identity.device) {
                core.pending.unlinkIfIdentity(name, now)
            }
        }
        core.pending.fsync()
    }

    private fun writeMarker(pending: VolumeDir, marker: CategoryMarker, state: AttemptState): Boolean {
        val finalName = "${marker.id}.g${marker.generation}.txt"
        if (!singleComponent(finalName)) return false
        val created = pending.createNew(finalName)
        if (created.code != 0 || created.file == null) return false
        val encoded = marker.encode()
        val file = created.file
        val written = file.writeFully(encoded) == 0 && file.fsync() == 0
        val identity = file.identity()
        file.close()
        if (!written || !identity.regular || identity.inode == 0L || identity.size != encoded.size.toLong()) {
            if (identity.regular && identity.inode != 0L) pending.unlinkIfIdentity(finalName, identity)
            return false
        }
        state.markers += finalName to identity
        return pending.fsync() == 0
    }

    private fun removeValidMarkers(pending: VolumeDir, directory: File, documentId: String) {
        val names = directory.list() ?: return
        for (name in names) {
            val marker = readOne(pending, name) ?: continue
            if (marker.id != documentId) continue
            val identity = pending.identityAt(name) ?: continue
            if (!identity.regular) continue
            pending.unlinkIfIdentity(name, identity)
        }
        pending.fsync()
    }

    private fun readMarkers(pending: VolumeDir, directory: File): List<CategoryMarker> {
        val names = directory.list() ?: return emptyList()
        return names.mapNotNull { readOne(pending, it) }
    }

    private fun readOne(pending: VolumeDir, name: String): CategoryMarker? {
        if (MARKER_NAME.matchEntire(name) == null) return null
        val identity = pending.identityAt(name) ?: return null
        if (!identity.regular || identity.size <= 0L || identity.size > MAX_MARKER_BYTES) return null
        val opened = pending.openRead(name)
        if (opened.code != 0 || opened.file == null) return null
        val bytes = opened.file.use { it.readAtMost(MAX_MARKER_BYTES) } ?: return null
        return CategoryMarker.parse(name, bytes)
    }

    private fun lockCore(root: File): LockedDirs? {
        val invalid = openLocked(File(root, "databases/categorize-invalid")) ?: return null
        val held = openLocked(File(root, "databases/categorize-held")) ?: run { invalid.close(); return null }
        val pending = openLocked(File(root, "databases/categorize-pending")) ?: run {
            held.close(); invalid.close(); return null
        }
        val staging = openLocked(File(root, "databases/categorize-staging")) ?: run {
            pending.close(); held.close(); invalid.close(); return null
        }
        return LockedDirs(invalid, held, pending, staging)
    }

    private fun openLocked(directory: File): VolumeDir? {
        if (!directory.isDirectory) return null
        val opened = volume.openDir(directory.canonicalPath) ?: return null
        if (opened.tryLock() != 0) {
            opened.close()
            return null
        }
        return opened
    }

    private fun stay(file: File, note: String? = null) = CategoryFiling(file, null, filed = false, note = note)

    private class FilingHold(var file: File) {
        var categoryId: String? = null
        var filed: Boolean = false
    }

    private class AttemptState(
        var renamed: Boolean = false,
        var destName: String = "",
        var stagingRecorded: Boolean = false,
        var stagingDev: Long = 0,
        var stagingIno: Long = 0,
        val markers: MutableList<Pair<String, VolumeIdentity>> = mutableListOf(),
    )

    private class LockedDirs(
        val invalid: VolumeDir,
        val held: VolumeDir,
        val pending: VolumeDir,
        val staging: VolumeDir,
    ) : java.io.Closeable {
        override fun close() {
            staging.close()
            pending.close()
            held.close()
            invalid.close()
        }
    }
}

private fun verifyOwned(
    dir: VolumeDir,
    name: String,
    device: Long,
    inode: Long,
    hash: String,
    size: Long,
): Boolean {
    if (inode == 0L) return false
    val opened = dir.openRead(name)
    return opened.code == 0 && (opened.file?.use { file ->
        val identity = file.identity()
        identity.regular &&
            identity.device == device &&
            identity.inode == inode &&
            identity.size == size &&
            hashReadable(file) == hash
    } == true)
}

private fun probeFailed(reason: String) {
    ImportCategorization.probeDetail = reason
}

internal fun enablePublication(volume: CategoryVolume, library: File): Boolean {
    ImportCategorization.probeDetail = ""
    val root = library.canonicalFile
    val databases = File(root, "databases")
    if (!databases.isDirectory && !databases.mkdir()) {
        probeFailed("databases mkdir")
        return false
    }
    if (!LibraryPaths.isInside(root, databases.canonicalFile)) {
        probeFailed("databases outside library")
        return false
    }
    val capability = File(databases, "categorize-capability")
    if (capability.exists() && !capability.isDirectory) {
        probeFailed("capability not a directory")
        return false
    }
    if (!capability.isDirectory && !capability.mkdir()) {
        probeFailed("capability mkdir")
        return false
    }
    if (!CapabilityProbe.passes(volume, capability)) return false
    for (name in listOf("categorize-pending", "categorize-held", "categorize-invalid", "categorize-staging")) {
        val dir = File(databases, name)
        if (dir.exists() && !dir.isDirectory) {
            probeFailed("$name not a directory")
            return false
        }
        if (!dir.isDirectory && !dir.mkdir()) {
            probeFailed("$name mkdir")
            return false
        }
        val opened = volume.openDir(dir.canonicalPath)
        if (opened == null) {
            probeFailed("$name open ${volume.openErrno}")
            return false
        }
        opened.close()
    }
    return true
}

internal object CapabilityProbe {
    fun passes(volume: CategoryVolume, directory: File): Boolean {
        val occupantName = "probe-${UUID.randomUUID()}.bin"
        val first = volume.openDir(directory.canonicalPath)
        if (first == null) {
            probeFailed("open capability ${volume.openErrno}")
            return false
        }
        var created: VolumeIdentity? = null
        var passed = false
        first.use { dir ->
            val lockCode = dir.tryLock()
            if (lockCode != 0) {
                probeFailed("lock $lockCode")
                return false
            }
            val second = volume.openDir(directory.canonicalPath)
            if (second == null) {
                probeFailed("open second ${volume.openErrno}")
                return false
            }
            second.use { other ->
                if (other.tryLock() == 0) {
                    probeFailed("lock second granted")
                    return false
                }
            }
            val unlockCode = dir.unlock()
            if (unlockCode != 0) {
                probeFailed("unlock $unlockCode")
                return false
            }
            val opened = dir.createNew(occupantName)
            if (opened.code != 0 || opened.file == null) {
                probeFailed("create ${opened.code}")
                return false
            }
            val staged = opened.file
            val writeCode = staged.writeFully("probe-a".toByteArray(Charsets.UTF_8))
            val syncCode = if (writeCode == 0) staged.fsync() else 0
            val after = staged.identity()
            val afterStat = staged.identityErrno
            staged.close()
            created = after
            if (writeCode != 0) {
                probeFailed("write $writeCode")
                return false
            }
            if (syncCode != 0) {
                probeFailed("fsync $syncCode")
                return false
            }
            if (!after.regular) {
                probeFailed(if (afterStat != 0) "fstat $afterStat" else "fstat not regular")
                return false
            }
            val again = dir.createNew(occupantName)
            again.file?.close()
            if (again.code != ERR_EXIST) {
                probeFailed("create same ${again.code}")
                return false
            }
            val reread = dir.openRead(occupantName)
            if (reread.code != 0 || reread.file == null) {
                probeFailed("open occupant ${reread.code}")
                return false
            }
            val occupant = reread.file
            val read = occupant.readProbe(32)
            val occupantIdentity = occupant.identity()
            val occupantStat = occupant.identityErrno
            occupant.close()
            val expected = "probe-a".toByteArray(Charsets.UTF_8)
            if (read.errno != 0) {
                probeFailed("read ${read.errno}")
                return false
            }
            if (read.tooLong || read.bytes == null) {
                probeFailed("content length")
                return false
            }
            if (!read.bytes.contentEquals(expected)) {
                probeFailed("content")
                return false
            }
            if (occupantIdentity.inode != after.inode || occupantIdentity.device != after.device) {
                val field = if (occupantIdentity.inode != after.inode) "inode" else "device"
                val stat = if (occupantStat != 0) " fstat $occupantStat" else ""
                probeFailed("identity $field$stat")
                return false
            }
            if (occupantIdentity.size != expected.size.toLong()) {
                probeFailed("identity size ${occupantIdentity.size}")
                return false
            }
            val unlinked = dir.unlinkIfIdentity(occupantName, occupantIdentity)
            if (unlinked != 0) {
                probeFailed("unlink $unlinked")
                return false
            }
            if (dir.identityAt(occupantName) != null) {
                probeFailed("name remains")
                return false
            }
            val synced = dir.fsync()
            passed = synced == 0
            if (passed) created = null else probeFailed("directory fsync $synced")
        }
        val identity = created
        if (!passed && identity != null) {
            first.use { dir ->
                val now = dir.identityAt(occupantName)
                if (now != null && now.inode == identity.inode && now.device == identity.device) {
                    dir.unlinkIfIdentity(occupantName, now)
                }
            }
        }
        return passed
    }
}

private class ProbeRead(val bytes: ByteArray?, val errno: Int, val tooLong: Boolean)

private fun VolumeFile.readProbe(max: Int): ProbeRead {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    var total = 0
    while (total <= max) {
        val count = read(buffer)
        if (count == 0) break
        if (count < 0) return ProbeRead(null, -count, tooLong = false)
        if (total + count > max) return ProbeRead(null, 0, true)
        out.write(buffer, 0, count)
        total += count
    }
    return ProbeRead(out.toByteArray(), 0, tooLong = false)
}

internal fun VolumeFile.readAtMost(max: Int): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    var total = 0
    while (total <= max) {
        val count = read(buffer)
        if (count == 0) break
        if (count < 0 || total + count > max) return null
        out.write(buffer, 0, count)
        total += count
    }
    return out.toByteArray()
}

internal fun hashFile(dir: VolumeDir, name: String): String? {
    val opened = dir.openRead(name)
    if (opened.code != 0 || opened.file == null) return null
    return opened.file.use { hashReadable(it) }
}

private fun hashReadable(file: VolumeFile): String? {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(8192)
    while (true) {
        val count = file.read(buffer)
        if (count == 0) break
        if (count < 0) return null
        digest.update(buffer, 0, count)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun copyToStaging(sourceDir: VolumeDir, sourceName: String, staging: VolumeFile, expectedSize: Long): String? {
    val opened = sourceDir.openRead(sourceName)
    if (opened.code != 0 || opened.file == null) return null
    val digest = MessageDigest.getInstance("SHA-256")
    var total = 0L
    val buffer = ByteArray(8192)
    opened.file.use { input ->
        while (true) {
            val count = input.read(buffer)
            if (count == 0) break
            if (count < 0) return null
            val slice = if (count == buffer.size) buffer else buffer.copyOf(count)
            if (staging.writeFully(slice) != 0) return null
            digest.update(buffer, 0, count)
            total += count
            if (total > expectedSize) return null
        }
    }
    if (total != expectedSize || staging.fsync() != 0) return null
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun candidateNames(preferred: String): Sequence<String> = sequence {
    yield(preferred)
    var occurrence = 1
    while (occurrence <= 50) {
        yield(collidedName(preferred, occurrence))
        occurrence += 1
    }
}

internal fun collidedName(fileName: String, occurrence: Int): String {
    val dot = fileName.lastIndexOf('.')
    val base = if (dot > 0) fileName.substring(0, dot) else fileName
    val extension = if (dot > 0) fileName.substring(dot) else ""
    return "$base ($occurrence)$extension"
}

private fun inside(root: File, child: File): Boolean {
    val canonical = child.canonicalFile
    return canonical != root.canonicalFile && LibraryPaths.isInside(root.canonicalFile, canonical)
}

private fun validSource(source: String): Boolean {
    val parts = source.split('/')
    return parts.size == 2 && parts[0] == "documents" && singleComponent(parts[1])
}

private fun validDest(dest: String, category: String): Boolean {
    val parts = dest.split('/')
    return parts.size == 3 && parts[0] == "02_DOCUMENTS" && parts[1] == category && singleComponent(parts[2])
}

private fun singleComponent(name: String): Boolean =
    name.isNotEmpty() && (name != ".") && (name != "..") &&
        !name.contains('/') && !name.contains('\\') && !name.contains('\u0000')

private fun marker(
    id: String,
    generation: Int,
    source: String,
    dest: String,
    size: Long,
    stagingName: String,
    sourceDev: Long,
    sourceIno: Long,
    category: String,
): CategoryMarker = CategoryMarker(
    id = id,
    generation = generation,
    source = source,
    dest = dest,
    size = size,
    sha256 = EMPTY_HASH,
    staging = "databases/categorize-staging/$stagingName",
    stagingDev = 0,
    stagingIno = 0,
    sourceDev = sourceDev,
    sourceIno = sourceIno,
    phase = "reserved",
    category = category,
)

internal data class CategoryMarker(
    val id: String,
    val generation: Int,
    val source: String,
    val dest: String,
    val size: Long,
    val sha256: String,
    val staging: String,
    val stagingDev: Long,
    val stagingIno: Long,
    val sourceDev: Long,
    val sourceIno: Long,
    val phase: String,
    val category: String,
) {
    fun encode(): ByteArray {
        val text = listOf(
            "v=1",
            "id=$id",
            "generation=$generation",
            "source=$source",
            "dest=$dest",
            "size=$size",
            "sha256=$sha256",
            "staging=$staging",
            "stagingDev=$stagingDev",
            "stagingIno=$stagingIno",
            "sourceDev=$sourceDev",
            "sourceIno=$sourceIno",
            "phase=$phase",
            "category=$category",
        ).joinToString("\n") + "\n"
        return text.toByteArray(Charsets.UTF_8)
    }

    companion object {
        private val keys = listOf(
            "v", "id", "generation", "source", "dest", "size", "sha256", "staging",
            "stagingDev", "stagingIno", "sourceDev", "sourceIno", "phase", "category",
        )

        fun parse(fileName: String, bytes: ByteArray): CategoryMarker? {
            val match = MARKER_NAME.matchEntire(fileName) ?: return null
            val text = bytes.toString(Charsets.UTF_8)
            if (text.length > MAX_MARKER_BYTES) return null
            val values = LinkedHashMap<String, String>()
            for (line in text.split('\n')) {
                if (line.isEmpty()) continue
                val eq = line.indexOf('=')
                if (eq <= 0) return null
                val key = line.substring(0, eq)
                val value = line.substring(eq + 1)
                if (key !in keys || key in values || value.contains('\u0000')) return null
                values[key] = value
            }
            if (values.keys.toList() != keys) return null
            if (values.getValue("v") != "1") return null
            val id = values.getValue("id")
            val generation = values.getValue("generation").toIntOrNull() ?: return null
            if (id != match.groupValues[1] || generation.toString() != match.groupValues[2]) return null
            if (generation <= 0) return null
            val source = values.getValue("source")
            val dest = values.getValue("dest")
            val category = values.getValue("category")
            val phase = values.getValue("phase")
            val hash = values.getValue("sha256")
            val size = values.getValue("size").toLongOrNull() ?: return null
            val stagingDev = values.getValue("stagingDev").toLongOrNull() ?: return null
            val stagingIno = values.getValue("stagingIno").toLongOrNull() ?: return null
            val sourceDev = values.getValue("sourceDev").toLongOrNull() ?: return null
            val sourceIno = values.getValue("sourceIno").toLongOrNull() ?: return null
            if (size < 0 || stagingDev < 0 || stagingIno < 0 || sourceDev < 0 || sourceIno < 0) return null
            if (!hash.matches(Regex("[0-9a-f]{64}"))) return null
            if (phase != "reserved" && phase != "staged" && phase != "published") return null
            if (category !in ACCEPTED) return null
            if (!validSource(source) || !validDest(dest, category)) return null
            if (values.getValue("staging") != "databases/categorize-staging/$id.bin") return null
            return CategoryMarker(
                id, generation, source, dest, size, hash, values.getValue("staging"),
                stagingDev, stagingIno, sourceDev, sourceIno, phase, category,
            )
        }
    }
}
