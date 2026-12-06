package com.example.arkmobile.map

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/** Vector tiles in MBTiles are often gzip-compressed protocol buffers. */
object VectorTileBytes {

    fun inflate(bytes: ByteArray): ByteArray {
        if (bytes.size < 2 || bytes[0] != 0x1f.toByte() || bytes[1] != 0x8b.toByte()) return bytes
        return GZIPInputStream(ByteArrayInputStream(bytes)).use { gzip -> gzip.readBytes() }
    }
}
