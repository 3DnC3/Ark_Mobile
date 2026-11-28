package com.example.arkmobile.document

import android.content.Context
import android.net.Uri

/**
 * Interface for modular file format extractors.
 */
interface DocumentExtractor {

    /**
     * Returns true if this extractor supports the given FileType.
     */
    fun supports(fileType: FileType): Boolean

    /**
     * Extracts document content from the provided URI in a memory-efficient manner off the UI thread.
     */
    suspend fun extract(
        context: Context,
        uri: Uri,
        metadata: DocumentMetadata,
        sink: SectionSink? = null,
        onProgress: (percent: Int, stage: String) -> Unit = { _, _ -> },
    ): Result<DocumentContent>
}
