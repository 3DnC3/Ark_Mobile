package com.example.arkmobile.map

import java.io.ByteArrayOutputStream

/**
 * Mapbox Vector Tile protobuf reader for the layers Ark routes and searches.
 * Geometry is tile pixels. Y grows south from the north edge of the tile.
 */
internal object MvtDecoder {
    const val POINT = 1
    const val LINE = 2
    const val POLYGON = 3

    data class Feature(
        val layer: String,
        val type: Int,
        val extent: Int,
        val properties: Map<String, String>,
        val rings: List<List<Pixel>>,
        val id: Long = 0,
    )

    data class Pixel(val x: Int, val y: Int)

    fun decode(bytes: ByteArray, onlyLayer: String? = null): List<Feature> {
        if (bytes.isEmpty()) return emptyList()
        val tile = Proto(bytes)
        val features = ArrayList<Feature>()
        while (!tile.done) {
            val (field, wire) = tile.readTag() ?: break
            if (field == 3 && wire == 2) {
                features += decodeLayer(tile.readBytes(), onlyLayer)
            } else {
                tile.skip(wire)
            }
        }
        return features
    }

    /** One tile containing the given point layers. Values are strings or integers. */
    fun encodeTile(layers: List<Pair<String, List<MvtPoint>>>, extent: Int = 4096): ByteArray {
        val out = ProtoWriter()
        for ((name, points) in layers) out.writeBytes(3, encodeLayer(name, points, extent))
        return out.toByteArray()
    }

    fun project(extent: Int, pixel: Pixel, bounds: BoundingBoxData): LonLat {
        val span = extent.coerceAtLeast(1).toDouble()
        val lon = bounds.minLongitude + (pixel.x / span) * (bounds.maxLongitude - bounds.minLongitude)
        val lat = bounds.maxLatitude - (pixel.y / span) * (bounds.maxLatitude - bounds.minLatitude)
        return LonLat(lon, lat)
    }

    private fun decodeLayer(bytes: ByteArray, onlyLayer: String?): List<Feature> {
        val reader = Proto(bytes)
        var name = ""
        var extent = 4096
        val keys = ArrayList<String>()
        val values = ArrayList<String>()
        val rawFeatures = ArrayList<ByteArray>()
        var skipRest = false
        while (!reader.done) {
            val (field, wire) = reader.readTag() ?: break
            if (skipRest) {
                reader.skip(wire)
                continue
            }
            when {
                field == 1 && wire == 2 -> {
                    name = reader.readBytes().toString(Charsets.UTF_8)
                    if (onlyLayer != null && name != onlyLayer) skipRest = true
                }
                field == 2 && wire == 2 -> rawFeatures += reader.readBytes()
                field == 3 && wire == 2 -> keys += reader.readBytes().toString(Charsets.UTF_8)
                field == 4 && wire == 2 -> values += decodeValue(reader.readBytes())
                field == 5 && wire == 0 -> extent = reader.readVarint().toInt().coerceAtLeast(1)
                else -> reader.skip(wire)
            }
        }
        if (onlyLayer != null && name != onlyLayer) return emptyList()
        return rawFeatures.mapNotNull { decodeFeature(it, name, extent, keys, values) }
    }

    private fun decodeFeature(
        bytes: ByteArray,
        layer: String,
        extent: Int,
        keys: List<String>,
        values: List<String>,
    ): Feature? {
        val reader = Proto(bytes)
        var id = 0L
        var type = 0
        var tags = IntArray(0)
        var geometry = IntArray(0)
        while (!reader.done) {
            val (field, wire) = reader.readTag() ?: break
            when {
                field == 1 && wire == 0 -> id = reader.readVarint()
                field == 2 && wire == 2 -> tags = packedInts(reader.readBytes())
                field == 3 && wire == 0 -> type = reader.readVarint().toInt()
                field == 4 && wire == 2 -> geometry = packedInts(reader.readBytes())
                else -> reader.skip(wire)
            }
        }
        if (type == 0 || geometry.isEmpty()) return null
        val props = LinkedHashMap<String, String>()
        var index = 0
        while (index + 1 < tags.size) {
            val keyIndex = tags[index]
            val valueIndex = tags[index + 1]
            index += 2
            val key = keys.getOrNull(keyIndex) ?: continue
            val value = values.getOrNull(valueIndex) ?: continue
            props[key] = value
        }
        val rings = decodeGeometry(geometry)
        if (rings.isEmpty()) return null
        return Feature(layer, type, extent, props, rings, id)
    }

    private fun encodeLayer(name: String, points: List<MvtPoint>, extent: Int): ByteArray {
        val keys = LinkedHashMap<String, Int>()
        val values = ArrayList<MvtValue>()
        val valueIndex = HashMap<MvtValue, Int>()
        val features = ArrayList<ByteArray>(points.size)
        for (point in points) {
            val tags = ArrayList<Int>(point.properties.size * 2)
            for ((key, value) in point.properties) {
                tags += keys.getOrPut(key) { keys.size }
                tags += valueIndex.getOrPut(value) {
                    values += value
                    values.lastIndex
                }
            }
            features += encodeFeature(point, tags)
        }
        val out = ProtoWriter()
        // MapLibre rejects a vector tile layer without its required version field.
        out.writeVarintField(15, LAYER_VERSION.toLong())
        out.writeString(1, name)
        for (feature in features) out.writeBytes(2, feature)
        for (key in keys.keys) out.writeString(3, key)
        for (value in values) out.writeBytes(4, encodeValue(value))
        out.writeVarintField(5, extent.toLong())
        return out.toByteArray()
    }

    const val LAYER_VERSION = 2

    private fun encodeFeature(point: MvtPoint, tags: List<Int>): ByteArray {
        val out = ProtoWriter()
        if (point.id != 0L) out.writeVarintField(1, point.id)
        out.writeBytes(2, packVarints(tags.map { it.toLong() }))
        out.writeVarintField(3, POINT.toLong())
        val command = 1L or (1L shl 3)
        out.writeBytes(4, packVarints(listOf(command, zigzagEncode(point.x).toLong(), zigzagEncode(point.y).toLong())))
        return out.toByteArray()
    }

    private fun encodeValue(value: MvtValue): ByteArray {
        val out = ProtoWriter()
        when (value) {
            is MvtValue.Text -> out.writeString(1, value.value)
            is MvtValue.Number -> out.writeVarintField(4, value.value)
        }
        return out.toByteArray()
    }

    private fun packVarints(values: List<Long>): ByteArray {
        val out = ProtoWriter()
        for (value in values) out.writeRawVarint(value)
        return out.toByteArray()
    }

    private fun zigzagEncode(value: Int): Int = (value shl 1) xor (value shr 31)

    private fun decodeGeometry(commands: IntArray): List<List<Pixel>> {
        val rings = ArrayList<List<Pixel>>()
        var cursor = 0
        var x = 0
        var y = 0
        var current = ArrayList<Pixel>()
        while (cursor < commands.size) {
            val command = commands[cursor]
            cursor += 1
            val id = command and 7
            val count = command ushr 3
            if (count < 0 || cursor + count * (if (id == 7) 0 else 2) > commands.size + 4) break
            when (id) {
                1 -> {
                    if (current.isNotEmpty()) rings += current
                    current = ArrayList()
                    repeat(count) {
                        if (cursor + 1 >= commands.size) return rings
                        x += zigzag(commands[cursor])
                        y += zigzag(commands[cursor + 1])
                        cursor += 2
                        current += Pixel(x, y)
                    }
                }
                2 -> {
                    repeat(count) {
                        if (cursor + 1 >= commands.size) return rings
                        x += zigzag(commands[cursor])
                        y += zigzag(commands[cursor + 1])
                        cursor += 2
                        current += Pixel(x, y)
                    }
                }
                7 -> Unit
                else -> return rings
            }
        }
        if (current.isNotEmpty()) rings += current
        return rings
    }

    private fun decodeValue(bytes: ByteArray): String {
        val reader = Proto(bytes)
        while (!reader.done) {
            val (field, wire) = reader.readTag() ?: break
            when {
                field == 1 && wire == 2 -> return reader.readBytes().toString(Charsets.UTF_8)
                field == 2 && wire == 5 -> return reader.readFixed32().toString()
                field == 3 && wire == 1 -> return Double.fromBits(reader.readFixed64()).toString()
                field == 4 && wire == 0 -> return reader.readVarint().toString()
                field == 5 && wire == 0 -> return reader.readVarint().toString()
                field == 6 && wire == 0 -> return zigzag(reader.readVarint().toInt()).toString()
                field == 7 && wire == 0 -> return if (reader.readVarint() != 0L) "true" else "false"
                else -> reader.skip(wire)
            }
        }
        return ""
    }

    private fun packedInts(bytes: ByteArray): IntArray {
        val reader = Proto(bytes)
        val out = ArrayList<Int>()
        while (!reader.done) out += reader.readVarint().toInt()
        return out.toIntArray()
    }

    private fun zigzag(value: Int): Int = (value ushr 1) xor -(value and 1)

    private class Proto(private val bytes: ByteArray) {
        private var pos = 0
        val done: Boolean get() = pos >= bytes.size

        fun readTag(): Pair<Int, Int>? {
            if (done) return null
            val tag = readVarint().toInt()
            return (tag ushr 3) to (tag and 7)
        }

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (pos < bytes.size && shift <= 63) {
                val bite = bytes[pos].toInt() and 0xFF
                pos += 1
                result = result or ((bite and 0x7F).toLong() shl shift)
                if (bite and 0x80 == 0) return result
                shift += 7
            }
            error("Truncated vector tile.")
        }

        fun readBytes(): ByteArray {
            val length = readVarint().toInt()
            if (length < 0 || pos + length > bytes.size) error("Truncated vector tile.")
            val slice = bytes.copyOfRange(pos, pos + length)
            pos += length
            return slice
        }

        fun readFixed32(): Int {
            if (pos + 4 > bytes.size) error("Truncated vector tile.")
            val value = (bytes[pos].toInt() and 0xFF) or
                ((bytes[pos + 1].toInt() and 0xFF) shl 8) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return value
        }

        fun readFixed64(): Long {
            if (pos + 8 > bytes.size) error("Truncated vector tile.")
            var value = 0L
            for (offset in 0 until 8) {
                value = value or ((bytes[pos + offset].toLong() and 0xFF) shl (8 * offset))
            }
            pos += 8
            return value
        }

        fun skip(wire: Int) {
            when (wire) {
                0 -> readVarint()
                1 -> pos += 8
                2 -> {
                    val length = readVarint().toInt()
                    if (length < 0 || pos + length > bytes.size) error("Truncated vector tile.")
                    pos += length
                }
                5 -> pos += 4
                else -> error("Unsupported vector-tile field.")
            }
            if (pos > bytes.size) error("Truncated vector tile.")
        }
    }

    private class ProtoWriter {
        private val out = ByteArrayOutputStream()

        fun writeVarintField(field: Int, value: Long) {
            writeRawVarint((field shl 3).toLong())
            writeRawVarint(value)
        }

        fun writeBytes(field: Int, bytes: ByteArray) {
            writeRawVarint(((field shl 3) or 2).toLong())
            writeRawVarint(bytes.size.toLong())
            out.write(bytes)
        }

        fun writeString(field: Int, text: String) {
            writeBytes(field, text.toByteArray(Charsets.UTF_8))
        }

        fun writeRawVarint(value: Long) {
            var rest = value
            while (rest and 0x7FL.inv() != 0L) {
                out.write(((rest and 0x7F) or 0x80).toInt())
                rest = rest ushr 7
            }
            out.write((rest and 0x7F).toInt())
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }
}

/** One point written into a generated vector tile. */
internal data class MvtPoint(
    val x: Int,
    val y: Int,
    val id: Long = 0,
    val properties: Map<String, MvtValue> = emptyMap(),
)

internal sealed class MvtValue {
    data class Text(val value: String) : MvtValue()
    data class Number(val value: Long) : MvtValue()
}
