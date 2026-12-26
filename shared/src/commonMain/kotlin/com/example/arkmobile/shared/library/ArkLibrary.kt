package com.example.arkmobile.shared.library

interface ArkLibrary {
    val files: List<LibraryFile>
    val notice: String
    fun search(question: String): List<Passage>
    fun delete(id: String)
    fun chooseFiles()
}

data class LibraryFile(
    val id: String,
    val name: String,
    val extension: String,
    val bytes: Long,
    val note: String,
)
