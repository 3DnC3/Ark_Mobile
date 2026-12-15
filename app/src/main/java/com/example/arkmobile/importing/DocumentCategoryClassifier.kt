package com.example.arkmobile.importing

import com.example.arkmobile.library.LibraryContentAnalyzer

/**
 * Compatibility entry point for the shared offline content analyzer.
 *
 * The analyzer owns the vocabulary, thresholds, and the Other Interests
 * fallback; this object keeps the older import-side call shape for tests and
 * for code that only needs the confidently detected subject.
 */
internal object DocumentCategoryClassifier {

    /** The confidently detected subject, or null when the text does not prove one. */
    fun classify(fileName: String, fullText: String): String? =
        LibraryContentAnalyzer.analyze(
            fileName,
            fullText,
            fileName.substringAfterLast('.', ""),
        ).detectedCategoryId

    internal fun tokenize(raw: String): List<String> = LibraryContentAnalyzer.tokenize(raw)
}
