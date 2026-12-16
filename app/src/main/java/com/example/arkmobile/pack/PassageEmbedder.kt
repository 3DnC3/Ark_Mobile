package com.example.arkmobile.pack

/**
 * Query and passage vectors share one implementation. The query path adds
 * [EmbedderContract.QUERY_PREFIX] and then calls the same encoder.
 */
interface PassageEmbedder {
    fun isInstalled(): Boolean
    fun embedQuery(text: String): FloatArray?
    fun embedPassage(text: String): FloatArray?
}
