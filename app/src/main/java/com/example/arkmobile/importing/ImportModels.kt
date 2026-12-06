package com.example.arkmobile.importing

enum class ImportKind {
    DOCUMENT,
    MAP,
    ARCHIVE,
}

enum class ImportStatus {
    WAITING,
    WORKING,
    SUCCESS,
    FAILED,
    SKIPPED,
}

data class ImportJob(
    val index: Int,
    val displayName: String,
    val status: ImportStatus,
    val progress: Int,
    val stage: String,
    val error: String? = null,
    val kind: ImportKind? = null,
    val outputPath: String? = null,
    val summary: String = "",
    val preview: String = "",
)
