package com.example.arkmobile.library

import java.io.File

/**
 * Resolves file-list entries through a library-relative path and rejects paths that escape the library.
 */
object LibraryFileAccess {
    fun relativePath(libraryDir: File, file: File): String {
        val root = libraryDir.canonicalFile
        val target = file.canonicalFile
        require(target.isFile && isInside(root, target)) { "The selected file is not inside the library." }
        return target.relativeTo(root).path.replace(File.separatorChar, '/')
    }

    fun resolve(libraryDir: File, relativePath: String): File {
        val cleanPath = relativePath.replace('\\', '/')
        require(cleanPath.isNotBlank() && !cleanPath.startsWith('/')) {
            "The document path must be library-relative."
        }
        val segments = cleanPath.split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." }) {
            "The document path is invalid."
        }

        val root = libraryDir.canonicalFile
        val resolved = segments.fold(root) { parent, segment -> File(parent, segment) }.canonicalFile
        require(resolved.isFile && isInside(root, resolved)) {
            "The document is missing or outside the library."
        }
        return resolved
    }

    private fun isInside(root: File, file: File): Boolean {
        val rootPath = root.path
        val filePath = file.path
        return filePath.startsWith(rootPath + File.separator) && file != root
    }
}
