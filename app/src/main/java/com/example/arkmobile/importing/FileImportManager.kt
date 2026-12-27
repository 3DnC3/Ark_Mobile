package com.example.arkmobile.importing

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.arkmobile.DocumentSidecarPaths
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.ai.resource.PowerResourceManager
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.DocumentIndexer
import com.example.arkmobile.library.IndexCoordinator
import com.example.arkmobile.library.LibraryAnalysisRepository
import com.example.arkmobile.library.LibraryAnalysisService
import com.example.arkmobile.library.LibraryFileAccess
import com.example.arkmobile.library.LibraryFileIndex
import com.example.arkmobile.library.LibraryIndexUpkeep
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.library.ZimArchive
import com.example.arkmobile.document.DocumentContent
import com.example.arkmobile.document.DocumentExtractionManager
import com.example.arkmobile.document.FileType
import com.example.arkmobile.document.FileTypeDetector
import com.example.arkmobile.document.SectionSink
import com.example.arkmobile.library.PassageText
import com.example.arkmobile.pack.OnnxPassageEmbedder
import com.example.arkmobile.pack.PackImporter
import com.example.arkmobile.pack.PackSearcher
import com.example.arkmobile.map.MapFileType
import com.example.arkmobile.map.OfflineMapManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext

/**
 * Imports many content:// or file:// URIs. Each file is copied in 8 KB chunks, then read by
 * the document or map subsystem. One failure does not stop the rest of the batch.
 */
class FileImportManager(
    context: Context,
    private val libraryOverride: File? = null,
) {

    private val appContext = context.applicationContext
    private val storage = LibraryStorageManager(appContext)
    private val libraryRoot: File
        get() = libraryOverride ?: storage.libraryDir
    private val names = FileTypeDetector(appContext)
    private val packExtensions = setOf("pdf", "txt", "md", "markdown", "epub")
    private val documents = DocumentExtractionManager(appContext)
    private val maps = OfflineMapManager(appContext)

    suspend fun importAll(
        uris: List<Uri>,
        categoryOverride: String? = null,
        onUpdate: (ImportJob) -> Unit,
    ) = coroutineScope {
        activeCategory = resolvedCategory(categoryOverride)
        val updates = Channel<ImportJob>(Channel.UNLIMITED)
        var repository: DocumentIndexRepository? = null
        var collector: kotlinx.coroutines.Job? = null
        val imported = Collections.synchronizedList(ArrayList<File>())
        try {
            val batchRepository = DocumentIndexRepository(appContext, libraryRoot)
            repository = batchRepository
            ImportCategorization.installAndroidLog()
            ImportCategorization.recoverPending(libraryRoot, RepositoryCategoryIndex(batchRepository))
            collector = launch(Dispatchers.Main.immediate) {
                for (job in updates) onUpdate(job)
            }
            val decision = PowerResourceManager.decision(appContext)
            val concurrency = decision.importConcurrency
                .coerceIn(1, uris.size.coerceAtLeast(1))
            fun record(job: ImportJob) {
                if (job.status == ImportStatus.SUCCESS && !job.outputPath.isNullOrBlank()) {
                    imported += File(job.outputPath)
                }
                updates.trySend(job)
            }
            if (concurrency <= 1) {
                for ((index, uri) in uris.withIndex()) {
                    ensureActive()
                    val job = importOne(index, uri, batchRepository) { updates.trySend(it) }
                    record(job)
                }
            } else {
                val next = AtomicInteger(0)
                coroutineScope {
                    repeat(concurrency) {
                        launch {
                            while (true) {
                                ensureActive()
                                val index = next.getAndIncrement()
                                if (index >= uris.size) break
                                val job = PowerResourceManager.withImportSlot(appContext) {
                                    importOne(index, uris[index], batchRepository) { updates.trySend(it) }
                                }
                                record(job)
                            }
                        }
                    }
                }
            }
        } finally {
            updates.close()
            try {
                collector?.join()
            } finally {
                repository?.close()
                indexImportedNow(imported)
            }
        }
    }

    /**
     * Writes the passage index after the import connection is closed.
     * Chat search reads that index, and this pass does not wait for a charger.
     */
    private suspend fun indexImportedNow(files: List<File>) {
        if (files.isEmpty()) return
        withContext(Dispatchers.IO) {
            for (file in files) {
                if (!file.isFile) continue
                try {
                    IndexCoordinator.indexVerifiedDownload(
                        appContext,
                        libraryRoot,
                        file,
                        expectedBytes = file.length(),
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The file is already in the library. Opening it retries the index.
                }
            }
        }
    }

    private suspend fun importOne(
        index: Int,
        uri: Uri,
        repository: DocumentIndexRepository,
        report: (ImportJob) -> Unit,
    ): ImportJob = withContext(Dispatchers.IO) {
        var displayName = uri.lastPathSegment ?: "File ${index + 1}"
        try {
            takePermission(uri)
            val info = names.queryUriInfo(uri)
            displayName = info.displayName.ifBlank { displayName }
            report(working(index, displayName, 5, "Reading $displayName"))
            val header = appContext.contentResolver.openInputStream(uri)?.use { FileStreams.readHeader(it) }
                ?: return@withContext failed(
                    index,
                    displayName,
                    "Unable to open this file. The content provider returned no data.",
                )
            coroutineContext.ensureActive()
            val job = when (val sniff = ImportSniffer.classify(displayName, header)) {
                else -> when (sniff.disposition) {
                    ImportDisposition.DOCUMENT ->
                        importDocument(index, uri, displayName, info.sizeBytes, sniff, repository, report)
                    ImportDisposition.MAP -> importMap(index, uri, displayName, sniff, report)
                    ImportDisposition.ARCHIVE ->
                        if (sniff.extension == "zip") {
                            importZip(index, uri, displayName, info.sizeBytes, repository, report)
                        } else {
                            importArchive(index, uri, displayName, info.sizeBytes, sniff, report)
                        }
                    ImportDisposition.CORRUPT, ImportDisposition.UNSUPPORTED ->
                        failed(index, displayName, sniff.message)
                }
            }
            job
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(index, displayName, e.message ?: "Import failed because the file could not be read.")
        }
    }

    private suspend fun importDocument(
        index: Int,
        uri: Uri,
        displayName: String,
        sizeBytes: Long,
        sniff: SniffResult,
        repository: DocumentIndexRepository,
        report: (ImportJob) -> Unit,
        relativeFolder: String = "",
    ): ImportJob {
        val extension = sniff.extension ?: return failed(index, displayName, "The file has no extension.")
        val safeName = FileStreams.withExtension(FileStreams.sanitizeFileName(displayName), extension)
        val base = ImportPlacement.directory(libraryRoot, activeCategory, extension)
            ?: return failed(index, safeName, "This file type cannot be stored.")
        val directory = libraryChild(base, relativeFolder)
            ?: return failed(index, safeName, "The archive path escapes the library folder.")
        if (skipDuplicates() && File(directory, safeName).isFile) {
            return skipped(index, safeName)
        }
        var dest = FileStreams.uniqueFile(directory, safeName)
        var ownsDestination = false
        var keepFile = false
        var registeredDocumentId: String? = null
        var temporarySidecar: File? = null
        var finalSidecar: File? = null
        var publishedSidecarByAttempt = false
        var extractionStarted = false
        var extractionReady = false
        var failureMessage: String? = null
        try {
            val staleIndexError = LibraryFileIndex.recoverStaleDocument(
                libraryRoot,
                dest,
                repository,
            )
            check(staleIndexError == null) {
                staleIndexError ?: "Could not recover stale document-index data."
            }
            while (!ownsDestination) {
                ownsDestination = dest.createNewFile()
                if (!ownsDestination) {
                    dest = FileStreams.uniqueFile(directory, safeName)
                }
            }
            report(working(index, safeName, 10, "Copying $safeName"))
            val copied = copyUri(uri, dest, sizeBytes) { percent ->
                report(working(index, safeName, percent, "Copying $safeName"))
            }
            if (copied <= 0L) {
                return failed(index, safeName, "$safeName is empty.")
            }
            val sourceHash = runCatching { LibraryIndexUpkeep.contentKey(dest) }.getOrNull()
            if (sourceHash != null && skipDuplicates()) {
                val relative = runCatching {
                    LibraryFileAccess.relativePath(libraryRoot, dest)
                }.getOrNull()
                if (relative != null) {
                    val match = LibraryIndexUpkeep.duplicatePath(
                        sourceHash,
                        repository.hashedCopies(),
                        relative,
                    )
                    if (match != null) {
                        if (dest.delete()) ownsDestination = false
                        return skipped(index, safeName)
                    }
                }
            }

            val indexedDocument = repository.registerDocument(dest, sniff.fileType?.mimeType)
            if (sourceHash != null) {
                repository.recordSourceHash(indexedDocument.documentId, sourceHash)
            }
            registeredDocumentId = indexedDocument.documentId
            finalSidecar = if (libraryOverride != null) {
                DocumentSidecarPaths.sidecarFile(libraryOverride, indexedDocument.documentId)
            } else {
                storage.extractedSidecarFile(indexedDocument.documentId)
            }
            temporarySidecar = File(
                finalSidecar.parentFile,
                "${indexedDocument.documentId}.txt.partial",
            )

            report(working(index, safeName, 90, "Extracting text"))
            if (!repository.markExtractionStarted(indexedDocument.documentId)) {
                error("Could not start text extraction for $safeName.")
            }
            extractionStarted = true

            val extracted = PowerResourceManager.withExtractionSlot(appContext) {
                documents.extractDocument(
                    Uri.fromFile(dest),
                    requireNotNull(temporarySidecar),
                )
            }
            val content = extracted.getOrElse { error ->
                val message = error.message ?: "Could not extract text from $safeName."
                failureMessage = message
                return failed(index, safeName, message)
            }

            val staged = requireNotNull(temporarySidecar)
            val published = requireNotNull(finalSidecar)
            check(staged.isFile && staged.length() > 0L) {
                "Extracted text for $safeName is empty or incomplete."
            }
            val expectedSize = staged.length()
            val contentWithFinalSidecar = content.copy(sidecarPath = published.absolutePath)
            val summary = documentSummary(contentWithFinalSidecar)
            val preview = previewText(contentWithFinalSidecar)

            // The existence check and rename are not atomic together on every Android filesystem.
            // The UUID-based name makes an unrelated collision exceptionally unlikely.
            check(!published.exists()) {
                "The extracted-text destination already exists for $safeName."
            }
            check(staged.renameTo(published)) {
                "Could not publish extracted text for $safeName."
            }
            publishedSidecarByAttempt = true
            check(published.exists() && published.isFile &&
                published.length() == expectedSize && expectedSize > 0L
            ) {
                "Published extracted text for $safeName failed verification."
            }
            check(repository.markExtractionReady(indexedDocument.documentId, expectedSize)) {
                "Could not mark extracted text ready for $safeName."
            }
            extractionReady = true
            keepFile = true
            val filing = try {
                ImportCategorization.categorizeImported(
                    library = libraryRoot,
                    documentId = indexedDocument.documentId,
                    source = dest,
                    extension = indexedDocument.extension,
                    fullText = LibraryAnalysisService.sampleSidecar(published),
                    explicitCategory = activeCategory,
                    index = RepositoryCategoryIndex(repository),
                )
            } catch (e: CancellationException) {
                throw e
            }
            val categoryLabel = if (filing.filed) {
                LibraryPaths.categoryLabels.firstOrNull { it.first == filing.categoryId }?.second
            } else {
                null
            }
            val packNote = manualSearchNote(
                extension = extension,
                documentId = indexedDocument.documentId,
                title = content.metadata.title.ifBlank { filing.file.name },
                file = filing.file,
                sidecar = published,
            )
            val filedSummary = buildString {
                if (packNote.isNotBlank()) {
                    append(packNote)
                    append("\n\n")
                }
                append(summary)
                if (categoryLabel != null) append(" · ").append(categoryLabel)
                if (!filing.filed && !filing.note.isNullOrBlank()) append(" · ").append(filing.note)
            }
            LibraryAnalysisService.analyzeFile(
                context = appContext,
                libraryDir = libraryRoot,
                file = filing.file,
                fileIntoCategory = false,
                sidecar = published,
            )
            val passagesIndexed = try {
                DocumentIndexer.indexReadyPassages(appContext, libraryRoot, filing.file)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (passagesIndexed) {
                val relative = runCatching {
                    LibraryFileAccess.relativePath(libraryRoot, filing.file)
                }.getOrNull()
                if (relative != null) {
                    runCatching {
                        LibraryAnalysisRepository(appContext, libraryRoot).use { analysis ->
                            analysis.markPassagesIndexed(relative)
                        }
                    }
                }
            }
            return success(
                index = index,
                name = filing.file.name,
                kind = ImportKind.DOCUMENT,
                outputPath = filing.file.absolutePath,
                summary = filedSummary,
                preview = preview,
            )
        } catch (e: CancellationException) {
            failureMessage = "Import cancelled."
            throw e
        } catch (e: Exception) {
            failureMessage = e.message ?: "Could not import $safeName."
            throw e
        } finally {
            if (!keepFile) {
                if (extractionStarted && !extractionReady) {
                    runCatching {
                        repository.markExtractionFailed(
                            registeredDocumentId ?: return@runCatching false,
                            failureMessage,
                        )
                    }
                }
                temporarySidecar?.let { runCatching { it.delete() } }
                if (publishedSidecarByAttempt) {
                    finalSidecar?.let { runCatching { it.delete() } }
                }
                if (ownsDestination) runCatching { dest.delete() }
                registeredDocumentId?.let { id ->
                    runCatching { repository.removeDocument(id) }
                }
            }
        }
    }

    private suspend fun importZip(
        index: Int,
        uri: Uri,
        displayName: String,
        sizeBytes: Long,
        repository: DocumentIndexRepository,
        report: (ImportJob) -> Unit,
    ): ImportJob {
        val safeName = FileStreams.sanitizeFileName(displayName).let { name ->
            if (name.endsWith(".zip", ignoreCase = true)) name else "$name.zip"
        }
        val temp = File(appContext.cacheDir, "zip-import-${UUID.randomUUID()}.zip")
        var ownsTemp = false
        return try {
            ownsTemp = temp.createNewFile()
            if (!ownsTemp) return failed(index, safeName, "Could not prepare $safeName.")
            report(working(index, safeName, 10, "Copying $safeName"))
            val copied = copyUri(uri, temp, sizeBytes) { percent ->
                report(working(index, safeName, percent, "Copying $safeName"))
            }
            if (copied <= 0L) return failed(index, safeName, "$safeName is empty.")
            coroutineContext.ensureActive()
            val inspection = ZipArchiveImport.inspect(temp)
            if (inspection.archiveError != null) return failed(index, safeName, inspection.archiveError)
            if (inspection.members.isEmpty()) {
                val ignored = if (inspection.ignored.isEmpty()) {
                    "No supported documents were found."
                } else {
                    "No supported documents were found. ${inspection.ignored.size} unsupported files were ignored."
                }
                return failed(index, safeName, ignored)
            }
            val imported = ArrayList<String>()
            val problems = ArrayList<String>()
            var firstPath: String? = null
            ZipFile(temp).use { zip ->
                inspection.members.forEachIndexed { memberIndex, member ->
                    coroutineContext.ensureActive()
                    val label = listOf(member.relativeFolder, member.fileName).filter { it.isNotBlank() }.joinToString("/")
                    report(working(index, safeName, 20 + (60 * memberIndex / inspection.members.size), "Importing $label"))
                    val extracted = File(appContext.cacheDir, "zip-member-${UUID.randomUUID()}.${member.extension}")
                    try {
                        extracted.outputStream().use { output ->
                            ZipArchiveImport.copyMember(zip, member.entryName, output)
                        }
                        val sniff = if (member.extension == "zim") {
                            SniffResult(
                                disposition = ImportDisposition.ARCHIVE,
                                fileType = FileType.ZIM,
                                extension = "zim",
                                message = "ZIM",
                            )
                        } else {
                            val type = FileType.fromExtension(member.extension)
                            SniffResult(
                                disposition = ImportDisposition.DOCUMENT,
                                fileType = type,
                                extension = member.extension,
                                message = type.displayName,
                            )
                        }
                        val job = if (member.extension == "zim") {
                            importArchive(index, Uri.fromFile(extracted), member.fileName, extracted.length(), sniff, report)
                        } else {
                            importDocument(
                                index,
                                Uri.fromFile(extracted),
                                member.fileName,
                                extracted.length(),
                                sniff,
                                repository,
                                report,
                                member.relativeFolder,
                            )
                        }
                        when (job.status) {
                            ImportStatus.SUCCESS -> {
                                imported += label
                                if (firstPath == null) firstPath = job.outputPath
                            }
                            ImportStatus.SKIPPED -> problems += "$label: already in the library"
                            else -> problems += "$label: ${job.error ?: "could not be read"}"
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        problems += "$label: ${e.message ?: "could not be read"}"
                    } finally {
                        extracted.delete()
                    }
                }
            }
            val ignoredNote = if (inspection.ignored.isEmpty()) {
                ""
            } else {
                " ${inspection.ignored.size} unsupported files were ignored."
            }
            val problemNote = if (problems.isEmpty()) "" else "\n" + problems.joinToString("\n")
            if (imported.isEmpty()) {
                failed(index, safeName, "No documents were imported from $safeName.$ignoredNote$problemNote")
            } else {
                success(
                    index = index,
                    name = safeName,
                    kind = ImportKind.DOCUMENT,
                    outputPath = firstPath.orEmpty(),
                    summary = "Imported ${imported.size} documents from $safeName.$ignoredNote",
                    preview = imported.joinToString("\n") + problemNote,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            failed(index, safeName, e.message ?: "Could not import $safeName.")
        } finally {
            if (ownsTemp) runCatching { temp.delete() }
        }
    }

    private fun libraryChild(base: File, relativeFolder: String): File? {
        if (relativeFolder.isBlank()) return base
        val parts = relativeFolder.split('/', '\\')
        if (parts.any { it.isBlank() || it == "." || it == ".." }) return null
        val root = runCatching { base.canonicalFile }.getOrNull() ?: return null
        val child = File(root, parts.joinToString("/"))
        val target = runCatching { child.canonicalFile }.getOrNull() ?: return null
        val rootPath = root.path + File.separator
        if (target != root && !target.path.startsWith(rootPath)) return null
        if (!child.isDirectory && !child.mkdirs()) return null
        return child
    }

    private suspend fun importArchive(
        index: Int,
        uri: Uri,
        displayName: String,
        sizeBytes: Long,
        sniff: SniffResult,
        report: (ImportJob) -> Unit,
    ): ImportJob {
        val extension = sniff.extension ?: return failed(index, displayName, "The file has no extension.")
        val safeName = FileStreams.withExtension(FileStreams.sanitizeFileName(displayName), extension)
        if (activeCategory.isNotEmpty() && activeCategory != LibraryPaths.AUTO_CATEGORY) {
            return finishArchive(copyArchive(index, uri, null, safeName, sizeBytes, extension, activeCategory, report))
        }
        val temp = File(appContext.cacheDir, "zim-import-${UUID.randomUUID()}.zim")
        var ownsTemp = false
        try {
            ownsTemp = temp.createNewFile()
            if (!ownsTemp) return failed(index, safeName, "Could not prepare $safeName.")
            report(working(index, safeName, 10, "Copying $safeName"))
            val copied = copyUri(uri, temp, sizeBytes) { percent ->
                report(working(index, safeName, percent, "Copying $safeName"))
            }
            if (copied <= 0L) return failed(index, safeName, "$safeName is empty.")
            coroutineContext.ensureActive()
            report(working(index, safeName, 85, "Reading $safeName"))
            val folderId = archiveFolder(temp, safeName)
            return finishArchive(copyArchive(index, null, temp, safeName, copied, extension, folderId, report))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return failed(index, safeName, e.message ?: "Could not import $safeName.")
        } finally {
            if (ownsTemp) runCatching { temp.delete() }
        }
    }

    /**
     * Copies into the category folder. [folderId] empty uses Other Interests.
     * The library file is created in its final folder. Nothing is renamed into place.
     */
    private suspend fun copyArchive(
        index: Int,
        uri: Uri?,
        source: File?,
        safeName: String,
        sizeBytes: Long,
        extension: String,
        folderId: String,
        report: (ImportJob) -> Unit,
    ): ImportJob {
        val directory = ImportPlacement.directory(libraryRoot, folderId, extension)
            ?: return failed(index, safeName, "This file type cannot be stored.")
        if (skipDuplicates() && File(directory, safeName).isFile) {
            return skipped(index, safeName)
        }
        var dest = FileStreams.uniqueFile(directory, safeName)
        var ownsDestination = false
        var keepFile = false
        return try {
            while (!ownsDestination) {
                ownsDestination = dest.createNewFile()
                if (!ownsDestination) {
                    dest = FileStreams.uniqueFile(directory, safeName)
                }
            }
            report(working(index, safeName, 90, "Storing $safeName"))
            val copied = when {
                uri != null -> copyUri(uri, dest, sizeBytes) { percent ->
                    report(working(index, safeName, percent, "Copying $safeName"))
                }
                source != null -> source.inputStream().use { input ->
                    dest.outputStream().use { output -> FileStreams.copy(input, output) }
                }
                else -> 0L
            }
            if (copied <= 0L) {
                failed(index, safeName, "$safeName is empty.")
            } else {
                keepFile = true
                success(
                    index = index,
                    name = dest.name,
                    kind = ImportKind.ARCHIVE,
                    outputPath = dest.absolutePath,
                    summary = archiveSummary(folderId),
                    preview = "",
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(index, safeName, e.message ?: "Could not import $safeName.")
        } finally {
            if (ownsDestination && !keepFile) {
                runCatching { dest.delete() }
            }
        }
    }

    private fun archiveFolder(file: File, fileName: String): String {
        return try {
            ZimArchive.open(appContext, file).use { archive ->
                ZimCategoryFiling.folderId("", fileName, ZimCategoryFiling.sample(archive))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        } catch (e: LinkageError) {
            ""
        }
    }

    private fun archiveSummary(folderId: String): String {
        if (folderId.isEmpty()) return "ZIM archive"
        val label = LibraryPaths.categoryLabels.firstOrNull { it.first == folderId }?.second
        return if (label == null) "ZIM archive" else "ZIM archive · $label"
    }

    /** Records the archive's content profile so AI search can describe it. */
    private suspend fun finishArchive(job: ImportJob): ImportJob {
        if (job.status == ImportStatus.SUCCESS) {
            job.outputPath?.let { path ->
                LibraryAnalysisService.analyzeFile(
                    context = appContext,
                    libraryDir = libraryRoot,
                    file = File(path),
                    fileIntoCategory = false,
                )
            }
        }
        return job
    }

    private suspend fun importMap(
        index: Int,
        uri: Uri,
        displayName: String,
        sniff: SniffResult,
        report: (ImportJob) -> Unit,
    ): ImportJob {
        val extension = sniff.extension ?: return failed(index, displayName, "The file has no extension.")
        val safeName = FileStreams.withExtension(FileStreams.sanitizeFileName(displayName), extension)
        val directory = ImportPlacement.directory(libraryRoot, activeCategory, extension)
            ?: return failed(index, safeName, "This file type cannot be stored.")
        if (skipDuplicates() && File(directory, safeName).isFile) {
            return skipped(index, safeName)
        }
        val imported = maps.importMap(uri, directory) { percent, stage ->
            report(working(index, displayName, percent, stage))
        }
        val metadata = imported.getOrElse { error ->
            return failed(index, displayName, error.message ?: "Could not open this map.")
        }
        val path = metadata.uri.path
            ?: return failed(index, metadata.fileName, "The map was copied but its local path is missing.")
        LibraryAnalysisService.analyzeFile(
            context = appContext,
            libraryDir = libraryRoot,
            file = File(path),
            fileIntoCategory = activeCategory.isEmpty() || activeCategory == LibraryPaths.AUTO_CATEGORY,
        )
        return success(
            index = index,
            name = metadata.fileName,
            kind = ImportKind.MAP,
            outputPath = path,
            summary = mapSummary(metadata.fileType, metadata.customAttributes),
            preview = "",
        )
    }

    private suspend fun copyUri(
        uri: Uri,
        dest: File,
        sizeBytes: Long,
        onPercent: (Int) -> Unit,
    ): Long {
        var lastPercent = 9
        val job = coroutineContext
        return appContext.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output ->
                FileStreams.copy(input, output) { copied ->
                    job.ensureActive()
                    val percent = if (sizeBytes > 0L) {
                        (10 + (70 * copied / sizeBytes)).toInt().coerceIn(10, 80)
                    } else {
                        -1
                    }
                    if (percent != lastPercent) {
                        lastPercent = percent
                        onPercent(percent)
                    }
                }
            }
        } ?: 0L
    }

    private fun manualSearchNote(
        extension: String,
        documentId: String,
        title: String,
        file: File,
        sidecar: File,
    ): String {
        if (libraryOverride != null) return ""
        if (extension.lowercase() !in packExtensions) return ""
        return try {
            val extracted = if (extension.equals("epub", ignoreCase = true)) {
                PackImporter.epubText(file) ?: readLimited(sidecar)
            } else {
                readLimited(sidecar)
            }
            PackImporter.index(
                packFile = PackSearcher.userPackFile(appContext),
                embedder = OnnxPassageEmbedder(appContext),
                documentId = documentId,
                title = title,
                sourceName = file.name,
                source = file.absolutePath,
                extracted = extracted,
            ).message
        } catch (e: Exception) {
            "Not added to manual search. ${e.message ?: "The pack could not be written."}"
        }
    }

    private fun readLimited(file: File): String {
        if (!file.isFile) return ""
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            val buffer = CharArray(PassageText.MAX_READ_CHARS)
            val count = reader.read(buffer)
            return if (count <= 0) "" else String(buffer, 0, count)
        }
    }

    private fun documentSummary(content: DocumentContent): String {
        val amount = when (content.metadata.fileType) {
            FileType.PDF -> "${content.sectionCount} pages"
            else -> "${content.sectionCount} sections"
        }
        return "${content.metadata.fileType.displayName} · $amount · ${content.totalWordCount} words"
    }

    private fun previewText(content: DocumentContent): String {
        val body = content.sections.joinToString("\n---\n") { SectionSink.formatSection(it) }
        val note = if (content.previewTruncated || content.sectionCount > content.sections.size) {
            "\n\nShowing ${content.sections.size} of ${content.sectionCount} sections.\nFull text: ${content.sidecarPath}"
        } else {
            ""
        }
        return (body + note).take(4_000)
    }

    private fun mapSummary(type: MapFileType, attributes: Map<String, String>): String {
        return when (type) {
            MapFileType.MBTILES -> {
                val format = attributes["format"] ?: "unknown"
                val tiles = attributes["tileCount"] ?: "?"
                val minZoom = attributes["minZoom"] ?: "?"
                val maxZoom = attributes["maxZoom"] ?: "?"
                val render = if (attributes["raster"] == "true") {
                    "raster tiles"
                } else {
                    "metadata only ($format is not drawn as a raster preview)"
                }
                "MBTiles · $format · zoom $minZoom-$maxZoom · $tiles tiles · $render"
            }
            MapFileType.GPX, MapFileType.KML -> {
                val points = attributes["waypointsCount"] ?: "0"
                val tracks = attributes["tracksCount"] ?: "0"
                val shortened = if (attributes["truncated"] == "true") " · simplified for memory" else ""
                "${type.displayName} · $points waypoints · $tracks tracks$shortened"
            }
            else -> type.displayName
        }
    }

    private fun takePermission(uri: Uri) {
        if (uri.scheme != "content") return
        try {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // The picker grant still covers this import. The bytes are copied before it expires.
        }
    }

    private fun working(index: Int, name: String, progress: Int, stage: String) = ImportJob(
        index = index,
        displayName = name,
        status = ImportStatus.WORKING,
        progress = progress,
        stage = stage,
    )

    private fun success(
        index: Int,
        name: String,
        kind: ImportKind,
        outputPath: String,
        summary: String,
        preview: String,
    ) = ImportJob(
        index = index,
        displayName = name,
        status = ImportStatus.SUCCESS,
        progress = 100,
        stage = summary,
        kind = kind,
        outputPath = outputPath,
        summary = summary,
        preview = preview,
    )

    private var activeCategory: String = ""

    private fun resolvedCategory(override: String?): String {
        val raw = override ?: SettingsManager(appContext).importCategoryId
        return raw.takeIf { it == LibraryPaths.AUTO_CATEGORY || it in LibraryPaths.categories }.orEmpty()
    }

    private fun skipDuplicates(): Boolean = SettingsManager(appContext).importSkipDuplicates

    private fun skipped(index: Int, name: String) = ImportJob(
        index = index,
        displayName = name,
        status = ImportStatus.SKIPPED,
        progress = 0,
        stage = "Skipped",
        error = "Already in the library.",
    )

    private fun failed(index: Int, name: String, message: String) = ImportJob(
        index = index,
        displayName = name,
        status = ImportStatus.FAILED,
        progress = 0,
        stage = "Failed",
        error = message,
    )

    private fun CoroutineScope.ensureActive() {
        coroutineContext.ensureActive()
    }
}
