package com.example.arkmobile.pack

/**
 * BERT WordPiece used by bge-small-en-v1.5. Query and passage encoding both
 * go through [encode]. The caller adds the query prefix before that call.
 */
class BertWordPiece(vocabText: String) {
    private val vocab: Map<String, Int> = vocabText
        .split('\n')
        .map { it.trimEnd('\r') }
        .filter { it.isNotEmpty() }
        .withIndex()
        .associate { it.value to it.index }

    val clsId: Int = vocab["[CLS]"] ?: error("Vocab is missing [CLS]")
    val sepId: Int = vocab["[SEP]"] ?: error("Vocab is missing [SEP]")
    val unkId: Int = vocab["[UNK]"] ?: error("Vocab is missing [UNK]")

    data class Encoded(
        val ids: LongArray,
        val attentionMask: LongArray,
        val tokenTypeIds: LongArray,
    )

    fun encode(text: String, maxLength: Int): Encoded {
        val pieces = basicTokens(text).flatMap { wordpiece(it) }
        val room = (maxLength - 2).coerceAtLeast(0)
        val kept = pieces.take(room)
        val ids = LongArray(kept.size + 2)
        ids[0] = clsId.toLong()
        kept.forEachIndexed { index, piece ->
            ids[index + 1] = (vocab[piece] ?: unkId).toLong()
        }
        ids[ids.lastIndex] = sepId.toLong()
        return Encoded(
            ids = ids,
            attentionMask = LongArray(ids.size) { 1L },
            tokenTypeIds = LongArray(ids.size),
        )
    }

    private fun basicTokens(text: String): List<String> {
        val cleaned = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
            .filter { Character.getType(it.code) != Character.NON_SPACING_MARK.toInt() }
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                tokens += current.toString()
                current.clear()
            }
        }
        for (ch in cleaned) {
            when {
                ch.isWhitespace() -> flush()
                !ch.isLetterOrDigit() -> {
                    flush()
                    tokens += ch.toString()
                }
                else -> current.append(ch)
            }
        }
        flush()
        return tokens
    }

    private fun wordpiece(token: String): List<String> {
        if (token.length > 100) return listOf("[UNK]")
        val parts = mutableListOf<String>()
        var start = 0
        while (start < token.length) {
            var end = token.length
            var matched: String? = null
            while (end > start) {
                val slice = token.substring(start, end)
                val piece = if (start == 0) slice else "##$slice"
                if (vocab.containsKey(piece)) {
                    matched = piece
                    break
                }
                end--
            }
            if (matched == null) return listOf("[UNK]")
            parts += matched
            start = end
        }
        return parts
    }
}
