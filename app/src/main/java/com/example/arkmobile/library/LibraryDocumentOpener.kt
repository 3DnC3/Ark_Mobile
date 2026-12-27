package com.example.arkmobile.library


import com.example.arkmobile.TopToast
import android.content.ActivityNotFoundException
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.appcompat.app.AppCompatActivity
import com.example.arkmobile.ImageViewerActivity
import com.example.arkmobile.R
import com.example.arkmobile.map.MapViewerActivity
import java.io.File

/**
 * Routes library taps to a reader appropriate for the selected file type.
 */
object LibraryDocumentOpener {
    fun open(
        activity: AppCompatActivity,
        libraryDir: File,
        file: File,
        isRedFilterActive: Boolean,
        page: Int? = null,
    ) {
        val relativePath = runCatching { LibraryFileAccess.relativePath(libraryDir, file) }
            .getOrElse {
                TopToast.makeText(activity, it.message ?: activity.getString(R.string.library_file_unavailable), Toast.LENGTH_LONG).show()
                return
            }
        val extension = file.extension.lowercase()

        when {
            LibraryPaths.opensInMapViewer(extension) -> {
                activity.startActivity(
                    MapViewerActivity.createIntent(activity, isRedFilterActive, file.canonicalPath),
                )
            }
            extension == "pdf" -> activity.startActivity(
                PdfReaderActivity.createIntent(activity, relativePath, page),
            )
            extension == "html" || extension == "htm" -> activity.startActivity(
                HtmlReaderActivity.createIntent(activity, relativePath, isRedFilterActive),
            )
            extension == "csv" -> activity.startActivity(
                CsvReaderActivity.createIntent(activity, relativePath, isRedFilterActive),
            )
            extension in setOf("txt", "md", "markdown", "mdown", "docx", "doc", "rtf", "odt", "mobi",
                "json", "xml", "yaml", "yml", "xlsx", "xls", "ods", "pptx", "ppt") ->
                activity.startActivity(
                    TextDocumentReaderActivity.createIntent(
                        activity,
                        relativePath,
                        extractedDocx = extension in extractedTextExtensions,
                    ),
                )
            extension == "zim" -> activity.startActivity(
                ZimReaderActivity.createIntent(activity, relativePath, isRedFilterActive),
            )
            extension == "epub" -> activity.startActivity(
                EpubReaderActivity.createIntent(activity, relativePath, isRedFilterActive),
            )
            extension in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp") ->
                activity.startActivity(ImageViewerActivity.createIntent(activity, file.absolutePath))
            else -> openExternally(activity, file)
        }
    }

    /**
     * Open the best file under one title, or let the reader pick a format
     * when the title bundles several extensions (for example PDF + EPUB).
     */
    fun openGroup(
        activity: AppCompatActivity,
        libraryDir: File,
        group: LibraryFileGroup,
        isRedFilterActive: Boolean,
        page: Int? = null,
    ) {
        if (group.files.isEmpty()) return
        if (group.files.size == 1) {
            open(activity, libraryDir, group.primary, isRedFilterActive, page)
            return
        }
        val labels = group.files.map { file ->
            val kind = activity.getString(LibraryFileLabel.kindRes(file))
            val size = LibraryDownloadService.formatBytes(file.length())
            "$kind · $size · ${file.name}"
        }.toTypedArray()
        AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(group.title.ifBlank { group.primary.name })
            .setItems(labels) { _, which ->
                open(activity, libraryDir, group.files[which], isRedFilterActive, page)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private val extractedTextExtensions = setOf(
        "docx", "doc", "rtf", "odt", "mobi", "xlsx", "xls", "ods", "pptx", "ppt",
    )

    fun openExternally(activity: AppCompatActivity, file: File) {
        try {
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.storageprovider",
                file.canonicalFile,
            )
            val mime = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            TopToast.makeText(activity, R.string.library_no_external_viewer, Toast.LENGTH_LONG).show()
        } catch (_: IllegalArgumentException) {
            TopToast.makeText(activity, R.string.library_file_unavailable, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            TopToast.makeText(activity, R.string.library_file_unavailable, Toast.LENGTH_LONG).show()
        }
    }
}
