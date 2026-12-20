package com.example.arkmobile.pack

import com.example.arkmobile.document.extractors.EpubBookParser

/**
 * Pulls HTML table cells out before [EpubBookParser] flattens tags.
 * A cell keeps its header. Prose is the chapter with those tables removed.
 */
object HtmlTables {
    data class Cell(val header: String, val text: String)

    private val tablePattern = Regex("(?is)<table\\b[^>]*>(.*?)</table>")
    private val rowPattern = Regex("(?is)<tr\\b[^>]*>(.*?)</tr>")
    private val cellPattern = Regex("(?is)<t[dh]\\b[^>]*>(.*?)</t[dh]>")

    fun cells(html: String): List<Cell> {
        val found = mutableListOf<Cell>()
        for (table in tablePattern.findAll(html)) {
            val rows = rowPattern.findAll(table.groupValues[1]).map { row ->
                cellPattern.findAll(row.groupValues[1]).map { cell ->
                    EpubBookParser.stripHtml(cell.groupValues[1])
                }.toList()
            }.filter { it.isNotEmpty() }.toList()
            if (rows.size < 2) continue
            val header = rows.first()
            for (row in rows.drop(1)) {
                for (index in row.indices) {
                    val text = row[index]
                    if (text.isBlank()) continue
                    val name = header.getOrElse(index) { "column ${index + 1}" }.ifBlank { "column ${index + 1}" }
                    found += Cell(name, text)
                }
            }
        }
        return found
    }

    fun withoutTables(html: String): String = tablePattern.replace(html, " ")
}
