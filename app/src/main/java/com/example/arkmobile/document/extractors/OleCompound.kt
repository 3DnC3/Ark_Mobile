package com.example.arkmobile.document.extractors

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * OLE compound-file reader for Word, Excel, and PowerPoint binary documents.
 * Sector chains are followed one sector at a time. A stream is not copied
 * into one array unless the caller asks for a bounded slice.
 */
internal class OleCompound private constructor(
    private val file: RandomAccessFile,
) : Closeable {
    private val sectorSize: Int
    private val miniSize: Int
    private val cutoff: Long
    private val fat: IntArray
    private val miniFat: IntArray
    private val entries: List<Entry>
    private val rootSectors: IntArray

    init {
        val header = ByteArray(512)
        file.readFully(header)
        if (header.size < 8 ||
            header[0] != 0xD0.toByte() || header[1] != 0xCF.toByte() ||
            header[2] != 0x11.toByte() || header[3] != 0xE0.toByte()
        ) {
            throw OleFormatException("This file is not an OLE document. The original file was kept.")
        }
        val shift = u16(header, 0x1E)
        val miniShift = u16(header, 0x20)
        if (shift !in 9..12 || miniShift !in 6..10) {
            throw OleFormatException("This OLE document has an unsupported sector size. The original file was kept.")
        }
        sectorSize = 1 shl shift
        miniSize = 1 shl miniShift
        cutoff = u32(header, 0x38)
        val dirStart = u32(header, 0x30).toInt()
        val miniFatStart = u32(header, 0x3C).toInt()
        val fatSectors = difatSectors(header)
        fat = readFat(fatSectors)
        val directory = chain(fat, dirStart, (file.length() / sectorSize).toInt().coerceAtLeast(1) + 2)
        entries = readDirectory(directory)
        val root = entries.firstOrNull { it.type == ROOT }
            ?: throw OleFormatException("This OLE document has no root entry. The original file was kept.")
        rootSectors = chain(fat, root.start, sectorBudget(root.size, sectorSize))
        miniFat = if (miniFatStart >= 0 && miniFatStart != END) {
            val sectors = chain(fat, miniFatStart, sectorBudget(file.length(), sectorSize))
            val bytes = readChain(sectors, sectorSize, 0, sectors.size * sectorSize)
            IntArray(bytes.size / 4) { index -> u32(bytes, index * 4).toInt() }
        } else {
            IntArray(0)
        }
    }

    fun openStream(name: String): OleStream? {
        val entry = entries.firstOrNull { it.type == STREAM && it.name.equals(name, ignoreCase = true) }
            ?: return null
        if (entry.size <= 0L) return OleStream(0L) { _, _, _, _ -> -1 }
        val useMini = entry.size < cutoff && miniFat.isNotEmpty()
        return if (useMini) {
            val sectors = chain(miniFat, entry.start, sectorBudget(entry.size, miniSize))
            OleStream(entry.size) { offset, dest, destOff, length ->
                readMini(sectors, offset, dest, destOff, length)
            }
        } else {
            val sectors = chain(fat, entry.start, sectorBudget(entry.size, sectorSize))
            OleStream(entry.size) { offset, dest, destOff, length ->
                readSectors(sectors, sectorSize, offset, dest, destOff, length)
            }
        }
    }

    override fun close() {
        file.close()
    }

    private fun difatSectors(header: ByteArray): IntArray {
        val listed = ArrayList<Int>()
        for (index in 0 until 109) {
            val sector = u32(header, 0x4C + index * 4).toInt()
            if (sector == FREE || sector == END) break
            listed += sector
        }
        var next = u32(header, 0x44).toInt()
        var guard = 0
        while (next != END && next != FREE && next >= 0 && guard++ < 1024) {
            val bytes = ByteArray(sectorSize)
            file.seek((next + 1L) * sectorSize)
            file.readFully(bytes)
            val count = sectorSize / 4
            for (index in 0 until count - 1) {
                val sector = u32(bytes, index * 4).toInt()
                if (sector == FREE || sector == END) continue
                listed += sector
            }
            next = u32(bytes, (count - 1) * 4).toInt()
        }
        return listed.toIntArray()
    }

    private fun readFat(sectors: IntArray): IntArray {
        if (sectors.isEmpty()) throw OleFormatException("This OLE document has no allocation table.")
        val values = ArrayList<Int>(sectors.size * (sectorSize / 4))
        val bytes = ByteArray(sectorSize)
        for (sector in sectors) {
            file.seek((sector + 1L) * sectorSize)
            file.readFully(bytes)
            var offset = 0
            while (offset < bytes.size) {
                values += u32(bytes, offset).toInt()
                offset += 4
            }
        }
        return values.toIntArray()
    }

    private fun readDirectory(sectors: IntArray): List<Entry> {
        val bytes = readChain(sectors, sectorSize, 0, sectors.size * sectorSize)
        val found = ArrayList<Entry>()
        var offset = 0
        while (offset + 128 <= bytes.size) {
            val nameChars = u16(bytes, offset + 64) / 2 - 1
            val type = bytes[offset + 66].toInt() and 0xFF
            if (type != 0 && nameChars > 0) {
                val name = String(bytes, offset, nameChars.coerceAtMost(31) * 2, Charsets.UTF_16LE)
                val start = u32(bytes, offset + 116).toInt()
                val size = u32(bytes, offset + 120)
                found += Entry(name.trimEnd('\u0000'), type, start, size)
            }
            offset += 128
        }
        return found
    }

    private fun chain(table: IntArray, start: Int, budget: Int): IntArray {
        if (start < 0 || start == END || start == FREE) return IntArray(0)
        val out = ArrayList<Int>()
        val seen = HashSet<Int>()
        var sector = start
        while (sector >= 0 && sector != END && sector != FREE && sector != FATSECT) {
            if (!seen.add(sector) || out.size > budget) {
                throw OleFormatException("This OLE document has a cyclic sector chain. The original file was kept.")
            }
            if (sector >= table.size && table !== fat) break
            out += sector
            sector = if (sector < table.size) table[sector] else END
        }
        return out.toIntArray()
    }

    private fun readMini(sectors: IntArray, offset: Long, dest: ByteArray, destOff: Int, length: Int): Int {
        var remaining = length
        var written = 0
        var position = offset
        var output = destOff
        while (remaining > 0) {
            val index = (position / miniSize).toInt()
            if (index >= sectors.size) break
            val within = (position % miniSize).toInt()
            val miniPos = sectors[index] * miniSize.toLong() + within
            val chunk = minOf(remaining, miniSize - within)
            val count = readSectors(rootSectors, sectorSize, miniPos, dest, output, chunk)
            if (count <= 0) break
            written += count
            output += count
            position += count
            remaining -= count
        }
        return if (written == 0 && length > 0) -1 else written
    }

    private fun readSectors(
        sectors: IntArray,
        size: Int,
        offset: Long,
        dest: ByteArray,
        destOff: Int,
        length: Int,
    ): Int {
        var remaining = length
        var written = 0
        var position = offset
        var output = destOff
        while (remaining > 0) {
            val index = (position / size).toInt()
            if (index < 0 || index >= sectors.size) break
            val within = (position % size).toInt()
            val chunk = minOf(remaining, size - within)
            file.seek((sectors[index] + 1L) * size + within)
            val count = file.read(dest, output, chunk)
            if (count <= 0) break
            written += count
            output += count
            position += count
            remaining -= count
        }
        return if (written == 0 && length > 0) -1 else written
    }

    private fun readChain(sectors: IntArray, size: Int, offset: Long, length: Int): ByteArray {
        val dest = ByteArray(length)
        val count = readSectors(sectors, size, offset, dest, 0, length)
        return if (count < 0) ByteArray(0) else if (count == length) dest else dest.copyOf(count)
    }

    private data class Entry(val name: String, val type: Int, val start: Int, val size: Long)

    companion object {
        private const val END = 0xFFFFFFFE.toInt()
        private const val FREE = 0xFFFFFFFF.toInt()
        private const val FATSECT = 0xFFFFFFFD.toInt()
        private const val STREAM = 2
        private const val ROOT = 5

        fun open(file: File): OleCompound = OleCompound(RandomAccessFile(file, "r"))

        fun u16(bytes: ByteArray, offset: Int): Int {
            if (offset + 1 >= bytes.size) return 0
            return (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
        }

        fun u32(bytes: ByteArray, offset: Int): Long {
            if (offset + 3 >= bytes.size) return 0L
            return (bytes[offset].toLong() and 0xFF) or
                ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
                ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
                ((bytes[offset + 3].toLong() and 0xFF) shl 24)
        }

        private fun sectorBudget(size: Long, sector: Int): Int {
            val needed = (size / sector).toInt() + 4
            return needed.coerceIn(8, 2_000_000)
        }
    }
}

internal class OleFormatException(message: String) : Exception(message)

internal class OleStream(
    val size: Long,
    private val readAt: (offset: Long, dest: ByteArray, destOff: Int, length: Int) -> Int,
) {
    fun read(offset: Long, dest: ByteArray, destOff: Int, length: Int): Int {
        if (offset >= size || length <= 0) return -1
        val allowed = minOf(length.toLong(), size - offset).toInt()
        return readAt(offset, dest, destOff, allowed)
    }

    fun readFully(offset: Long, length: Int): ByteArray {
        if (length < 0 || length > ExtractBudgets.MAX_OLE_RECORD_BYTES) {
            throw OleFormatException("An OLE stream is larger than the offline reader can copy. The original file was kept.")
        }
        val dest = ByteArray(length)
        var filled = 0
        while (filled < length) {
            val count = read(offset + filled, dest, filled, length - filled)
            if (count <= 0) break
            filled += count
        }
        return if (filled == length) dest else dest.copyOf(filled)
    }
}
