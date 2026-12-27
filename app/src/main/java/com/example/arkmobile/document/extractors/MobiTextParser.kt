package com.example.arkmobile.document.extractors

import com.example.arkmobile.document.ExtractionException
import com.example.arkmobile.document.FileType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

internal object MobiTextParser {
    fun parse(file: File, writer: SectionWriter) {
        RandomAccessFile(file, "r").use { input ->
            if (input.length() < 86) fail("This file is too small to be a MOBI book.")
            val header = ByteArray(78)
            input.readFully(header)
            val identity = String(header, 60, 8, Charsets.ISO_8859_1)
            if (identity != "BOOKMOBI") fail("This file is not a MOBI book.")
            val recordCount = u16(header, 76)
            if (recordCount < 2 || recordCount > 100_000) fail("This MOBI book has an unreadable record list.")
            val offsets = IntArray(recordCount)
            val list = ByteArray(8)
            for (index in 0 until recordCount) {
                input.readFully(list)
                offsets[index] = u32(list, 0).toInt()
                if (offsets[index] < 0 || offsets[index] > input.length()) {
                    fail("This MOBI book has a record outside the file.")
                }
            }
            val firstEnd = if (recordCount > 1) offsets[1] else input.length().toInt()
            val record0 = read(input, offsets[0], firstEnd)
            if (record0.size < 16) fail("This MOBI book is missing its header.")
            val compression = u16(record0, 0)
            val textLength = u32(record0, 4).toInt()
            val textRecords = u16(record0, 8)
            val encryption = u16(record0, 12)
            if (encryption != 0) {
                fail("This MOBI book is encrypted. The original file was kept, and its text was not extracted.")
            }
            if (compression == 17480) {
                fail("This MOBI book uses Huffman compression. The original file was kept, and its text was not extracted.")
            }
            if (compression != 1 && compression != 2) {
                fail("This MOBI book uses an unsupported compression type. The original file was kept.")
            }
            val title = bookTitle(record0) ?: "MOBI"
            val utf8 = record0.size >= 32 && u32(record0, 28) == 65001L
            var remaining = if (textLength > 0) textLength else Int.MAX_VALUE
            val body = StringBuilder()
            var part = 1
            val count = textRecords.coerceIn(0, recordCount - 1)
            for (index in 1..count) {
                if (writer.stoppedEarly || remaining <= 0) break
                val end = if (index + 1 < offsets.size) offsets[index + 1] else input.length().toInt()
                val raw = read(input, offsets[index], end)
                val plain = if (compression == 2) palmDoc(raw) else raw
                val take = minOf(plain.size, remaining)
                val text = decode(plain, take, utf8)
                remaining -= take
                var cursor = 0
                while (cursor < text.length && !writer.stoppedEarly) {
                    val next = minOf(text.length, cursor + (4_000 - body.length).coerceAtLeast(1))
                    body.append(text, cursor, next)
                    cursor = next
                    if (body.length >= 4_000) {
                        writer.emit(if (part == 1) title else "$title · Part $part", body.toString().trim())
                        body.setLength(0)
                        part++
                    }
                }
            }
            if (body.isNotBlank()) {
                writer.emit(if (part == 1) title else "$title · Part $part", body.toString().trim())
            }
        }
    }

    private fun bookTitle(record0: ByteArray): String? {
        if (record0.size < 20 || String(record0, 16, 4, Charsets.ISO_8859_1) != "MOBI") return null
        val headerLength = u32(record0, 20).toInt()
        if (headerLength < 0x5C || record0.size < 16 + 0x5C) return null
        val offset = u32(record0, 16 + 0x54).toInt()
        val length = u32(record0, 16 + 0x58).toInt()
        if (length <= 0 || length > 2_000 || offset < 0 || offset + length > record0.size) return null
        return String(record0, offset, length, Charsets.UTF_8).trim().ifBlank { null }
    }

    private fun decode(bytes: ByteArray, length: Int, utf8: Boolean): String {
        if (utf8) return String(bytes, 0, length, Charsets.UTF_8)
        val text = StringBuilder(length)
        for (index in 0 until length) text.append(cp1252(bytes[index].toInt() and 0xFF))
        return text.toString()
    }

    private fun palmDoc(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var index = 0
        while (index < data.size) {
            val value = data[index].toInt() and 0xFF
            index++
            when {
                value == 0 || value in 0x09..0x7F -> out.write(value)
                value in 1..8 -> repeat(value) {
                    if (index < data.size) out.write(data[index++].toInt() and 0xFF)
                }
                value in 0x80..0xBF -> {
                    if (index >= data.size) break
                    val second = data[index++].toInt() and 0xFF
                    val distance = (((value shl 8) or second) shr 3) and 0x7FF
                    val length = (second and 0x07) + 3
                    if (distance <= 0 || distance > out.size()) break
                    val written = out.toByteArray()
                    val start = written.size - distance
                    repeat(length) { copy -> out.write(written[start + (copy % distance)].toInt() and 0xFF) }
                }
                else -> {
                    out.write(' '.code)
                    out.write(value xor 0x80)
                }
            }
        }
        return out.toByteArray()
    }

    private fun read(input: RandomAccessFile, start: Int, end: Int): ByteArray {
        if (end < start) return ByteArray(0)
        val length = (end - start).coerceAtMost(ExtractBudgets.MAX_OLE_RECORD_BYTES)
        val bytes = ByteArray(length)
        input.seek(start.toLong())
        input.readFully(bytes)
        return bytes
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    private fun u32(bytes: ByteArray, offset: Int): Long =
        ((bytes[offset].toLong() and 0xFF) shl 24) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 8) or
            (bytes[offset + 3].toLong() and 0xFF)

    private fun fail(message: String): Nothing =
        throw ExtractionException(message, FileType.MOBI)
}
