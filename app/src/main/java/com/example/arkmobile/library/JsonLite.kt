package com.example.arkmobile.library

/**
 * Small JSON reader and string escaper. Unit tests cannot use the Android org.json stubs.
 */
internal object JsonLite {

    fun parse(text: String): Any? = Parser(text).parseValue()

    /** Indented copy of a JSON document, or null when the text is not valid JSON. */
    fun prettyPrint(text: String): String? = runCatching {
        val value = parse(text)
        StringBuilder(text.length + 64).also { write(it, value, 0) }.toString()
    }.getOrNull()

    private fun write(out: StringBuilder, value: Any?, depth: Int) {
        when (value) {
            null -> out.append("null")
            is String -> out.append(quote(value))
            is Boolean, is Number -> out.append(value.toString())
            is List<*> -> writeList(out, value, depth)
            is Map<*, *> -> writeMap(out, value, depth)
            else -> out.append(quote(value.toString()))
        }
    }

    private fun writeList(out: StringBuilder, items: List<*>, depth: Int) {
        if (items.isEmpty()) {
            out.append("[]")
            return
        }
        out.append("[\n")
        val inner = "  ".repeat(depth + 1)
        items.forEachIndexed { index, item ->
            out.append(inner)
            write(out, item, depth + 1)
            if (index < items.lastIndex) out.append(',')
            out.append('\n')
        }
        out.append("  ".repeat(depth)).append(']')
    }

    private fun writeMap(out: StringBuilder, fields: Map<*, *>, depth: Int) {
        if (fields.isEmpty()) {
            out.append("{}")
            return
        }
        out.append("{\n")
        val inner = "  ".repeat(depth + 1)
        var remaining = fields.size
        for ((key, item) in fields) {
            out.append(inner).append(quote(key.toString())).append(": ")
            write(out, item, depth + 1)
            remaining -= 1
            if (remaining > 0) out.append(',')
            out.append('\n')
        }
        out.append("  ".repeat(depth)).append('}')
    }

    fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun parseValue(): Any? {
            skip()
            val value = value()
            skip()
            return value
        }

        private fun value(): Any? {
            skip()
            return when (peek()) {
                'n' -> literal("null", null)
                't' -> literal("true", true)
                'f' -> literal("false", false)
                '"' -> string()
                '[' -> array()
                '{' -> obj()
                else -> number()
            }
        }

        private fun array(): List<Any?> {
            expect('[')
            val items = mutableListOf<Any?>()
            skip()
            if (peek() == ']') {
                index += 1
                return items
            }
            while (true) {
                items += value()
                skip()
                when (peek()) {
                    ',' -> index += 1
                    ']' -> {
                        index += 1
                        return items
                    }
                    else -> error("Expected a list separator in JSON")
                }
            }
        }

        private fun obj(): Map<String, Any?> {
            expect('{')
            val fields = linkedMapOf<String, Any?>()
            skip()
            if (peek() == '}') {
                index += 1
                return fields
            }
            while (true) {
                skip()
                val key = string()
                skip()
                expect(':')
                fields[key] = value()
                skip()
                when (peek()) {
                    ',' -> index += 1
                    '}' -> {
                        index += 1
                        return fields
                    }
                    else -> error("Expected an object separator in JSON")
                }
            }
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (index < text.length) {
                val ch = text[index]
                index += 1
                when (ch) {
                    '"' -> return out.toString()
                    '\\' -> {
                        val escaped = text[index]
                        index += 1
                        out.append(
                            when (escaped) {
                                '"', '\\', '/' -> escaped
                                'b' -> '\b'
                                'f' -> '\u000C'
                                'n' -> '\n'
                                'r' -> '\r'
                                't' -> '\t'
                                'u' -> {
                                    val hex = text.substring(index, index + 4)
                                    index += 4
                                    hex.toInt(16).toChar()
                                }
                                else -> error("Unknown JSON escape")
                            },
                        )
                    }
                    else -> out.append(ch)
                }
            }
            error("Unclosed JSON string")
        }

        private fun number(): Number {
            val start = index
            if (peek() == '-') index += 1
            while (index < text.length && text[index].isDigit()) index += 1
            var decimal = false
            if (index < text.length && text[index] == '.') {
                decimal = true
                index += 1
                while (index < text.length && text[index].isDigit()) index += 1
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                decimal = true
                index += 1
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index += 1
                while (index < text.length && text[index].isDigit()) index += 1
            }
            val token = text.substring(start, index)
            return if (decimal) token.toDouble() else token.toLong()
        }

        private fun literal(token: String, value: Any?): Any? {
            expect(token)
            return value
        }

        private fun expect(token: String) {
            if (!text.startsWith(token, index)) error("Expected $token in JSON")
            index += token.length
        }

        private fun expect(char: Char) {
            if (peek() != char) error("Expected $char in JSON")
            index += 1
        }

        private fun skip() {
            while (index < text.length && text[index].isWhitespace()) index += 1
        }

        private fun peek(): Char = if (index < text.length) text[index] else '\u0000'
    }
}
