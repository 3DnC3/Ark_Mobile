package com.example.arkmobile.storage

import com.example.arkmobile.importing.MarkerDirectoryGuard
import com.example.arkmobile.importing.TreePlan
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.LibraryCatalog
import com.example.arkmobile.library.DocumentIndexRules
import com.example.arkmobile.library.LibraryDocumentIndex
import com.example.arkmobile.library.LibraryFileIndex
import com.example.arkmobile.library.LibraryPaths
import java.io.File
import kotlinx.coroutines.CancellationException

/**
 * Delete, move, and rename keep the library catalog in step when the item
 * lives in the app library. The catalog file itself stays put.
 */
object StorageMaintenance {

    const val KEPT_CATALOG = "kept-catalog"

    fun isCatalogFile(libraryDir: File, file: File): Boolean {
        val root = canonical(libraryDir) ?: return false
        val target = canonical(file) ?: return false
        if (target != root && !LibraryPaths.isInside(root, target)) return false
        return target.name == "library_catalog.json" || target.name.endsWith(".json.tmp")
    }

    fun catalogBlocks(libraryDir: File, files: List<File>): String? {
        val root = canonical(libraryDir) ?: return null
        val touches = files.any { file ->
            val target = canonical(file) ?: return@any false
            target == root || LibraryPaths.isInside(root, target)
        }
        if (!touches) return null
        val catalog = LibraryFileIndex.catalogFile(root)
        if (!catalog.isFile) return null
        return try {
            LibraryCatalog.read(catalog)
            null
        } catch (e: Exception) {
            "The library catalog could not be read. Nothing was changed."
        }
    }

    /**
     * Inspects every selected path before the caller deletes anything.
     * A directory includes its descendants. A non-directory includes its
     * `.partial` sibling. The first refusal wins, and the rest are still
     * inspected. Clear is not atomic with the later delete: getdents64 is not
     * a snapshot, and the later [File.delete] is a separate path lookup.
     */
    fun preflightDelete(libraryDir: File, files: List<File>): String? {
        var blocked: String? = null
        for (file in files) {
            val plan = MarkerDirectoryGuard.openPlan(libraryDir, file)
            val refusal = try {
                plan.refusal
            } finally {
                plan.close()
            }
            if (blocked == null) blocked = refusal
        }
        return blocked
    }

    fun deleteEntry(
        libraryDir: File,
        file: File,
        roots: List<File>,
        documentIndex: LibraryDocumentIndex,
    ): String? = deleteSelection(libraryDir, listOf(file), roots, documentIndex)

    /**
     * Preflights every selected entry and its descendants, including catalog
     * policy, before the first deletion. A refusal leaves the batch and the
     * catalog unchanged. The later deletes are still separate path lookups.
     * The extraction gate stays held from this preflight through the last mutation.
     */
    fun deleteSelection(
        libraryDir: File,
        files: List<File>,
        roots: List<File>,
        documentIndex: LibraryDocumentIndex,
    ): String? = DocumentIndexRepository.withExtractionDeletion {
        if (files.isEmpty()) return@withExtractionDeletion null
        var blocked: String? = null
        var kept = false
        val indexed = LinkedHashMap<String, File>()
        val snapshots = ArrayList<List<NodeSnapshot>>()
        val plans = ArrayList<TreePlan>()
        try {
            for (file in files) {
                if (isCatalogFile(libraryDir, file)) {
                    kept = true
                    continue
                }
                val gate = selectionGate(file, roots)
                if (blocked == null) blocked = gate
                val plan = MarkerDirectoryGuard.openPlan(libraryDir, file)
                plans += plan
                if (plan.refusal != null) {
                    if (blocked == null) blocked = plan.refusal
                    continue
                }
                val nodes = ArrayList<NodeSnapshot>(plan.entries.size)
                for (node in plan.entries) {
                    nodes += NodeSnapshot(node.file, node.directory, node.link, node.absent)
                    if (node.absent || node.directory || node.link) continue
                    if (isCatalogFile(libraryDir, node.file)) {
                        kept = true
                        continue
                    }
                    val recognized = try {
                        indexedDocument(libraryDir, node.file, documentIndex)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (blocked == null) blocked = "The document index could not be read."
                        continue
                    }
                    if (recognized) {
                        if (indexed.putIfAbsent(node.file.path, node.file) == null) {
                            val policy = LibraryFileIndex.deletionRefusal(
                                libraryDir,
                                listOf(node.file),
                                documentIndex,
                            )
                            if (blocked == null) blocked = policy
                        }
                        continue
                    }
                    if (isManagedExtractionPath(libraryDir, node.file)) {
                        if (blocked == null) {
                            blocked = "Extracted-text sidecars are removed together with their document."
                        }
                        continue
                    }
                    if (indexedLibraryFile(libraryDir, node.file)) {
                        if (indexed.putIfAbsent(node.file.path, node.file) == null) {
                            val policy = LibraryFileIndex.deletionRefusal(
                                libraryDir,
                                listOf(node.file),
                                documentIndex,
                            )
                            if (blocked == null) blocked = policy
                        }
                    }
                }
                snapshots += nodes
            }
            if (blocked != null) return@withExtractionDeletion blocked
        } finally {
            for (plan in plans) plan.close()
        }

        if (indexed.isNotEmpty()) {
            // Catalog rows are removed before these files. A failure after that
            // is returned as-is; nothing else in the batch is unlinked.
            val error = LibraryFileIndex.delete(libraryDir, indexed.values.toList(), documentIndex)
            if (error != null) return@withExtractionDeletion error
        }
        val skip = HashSet<String>()
        for (file in indexed.values) {
            skip.add(file.path)
            val parent = file.parentFile ?: continue
            skip.add(File(parent, file.name + ".partial").path)
        }
        for (nodes in snapshots) {
            var planKept = false
            for (node in nodes.asReversed()) {
                if (node.absent || node.file.path in skip) continue
                if (node.directory) {
                    if (planKept) continue
                    if (!node.file.delete()) return@withExtractionDeletion "Could not delete ${node.file.name}."
                    continue
                }
                if (node.link) {
                    if (!node.file.delete()) return@withExtractionDeletion "Could not delete ${node.file.name}."
                    continue
                }
                if (isCatalogFile(libraryDir, node.file)) {
                    planKept = true
                    continue
                }
                if (!node.file.delete()) return@withExtractionDeletion "Could not delete ${node.file.name}."
            }
        }
        return@withExtractionDeletion if (kept) KEPT_CATALOG else null
    }

    fun noteMove(libraryDir: File, from: File, to: File): String? {
        val blocked = MarkerDirectoryGuard.refusal(libraryDir, from)
            ?: MarkerDirectoryGuard.refusal(libraryDir, to)
        if (blocked != null) return blocked
        val root = canonical(libraryDir) ?: return null
        val source = canonical(from) ?: return null
        if (source != root && !LibraryPaths.isInside(root, source)) return null
        return LibraryCatalog.rewriteMoved(LibraryFileIndex.catalogFile(root), root, source, to)
    }

    private class NodeSnapshot(
        val file: File,
        val directory: Boolean,
        val link: Boolean,
        val absent: Boolean,
    )

    private fun selectionGate(file: File, roots: List<File>): String? {
        val canonical = try {
            file.canonicalFile
        } catch (e: Exception) {
            null
        } ?: return "Could not delete ${file.name}."
        if (roots.any { root ->
            val rootCanonical = try {
                root.canonicalFile
            } catch (e: Exception) {
                null
            }
            rootCanonical == canonical
        }) {
            return "Storage roots stay in place."
        }
        if (StorageBrowser.containingRoot(file, roots) == null) {
            return "That item is outside the open storage."
        }
        return null
    }

    private fun indexedDocument(
        libraryDir: File,
        file: File,
        documentIndex: LibraryDocumentIndex,
    ): Boolean {
        val root = canonical(libraryDir) ?: return false
        val target = canonical(file) ?: return false
        if (!target.isFile || !LibraryPaths.isInside(root, target)) return false
        val relativePath = runCatching {
            DocumentIndexRules.normalizeRelativePath(target.relativeTo(root).path)
        }.getOrNull() ?: return false
        return documentIndex.findByPath(relativePath) != null
    }

    private fun isManagedExtractionPath(libraryDir: File, file: File): Boolean {
        val root = canonical(libraryDir) ?: return false
        val target = canonical(file) ?: return false
        if (!LibraryPaths.isInside(root, target)) return false
        val extractionRoot = canonical(File(root, "documents/extracted")) ?: return false
        return target == extractionRoot || LibraryPaths.isInside(extractionRoot, target)
    }

    private fun indexedLibraryFile(libraryDir: File, file: File): Boolean {
        val root = canonical(libraryDir) ?: return false
        val target = canonical(file) ?: return false
        if (!target.isFile || !LibraryPaths.isInside(root, target)) return false
        val name = target.name
        return name != "library_catalog.json" &&
            !name.endsWith(".json.tmp") &&
            !name.endsWith(".partial") &&
            !name.endsWith(".extracted.txt")
    }

    private fun canonical(file: File): File? = try {
        file.canonicalFile
    } catch (e: Exception) {
        null
    }
}
