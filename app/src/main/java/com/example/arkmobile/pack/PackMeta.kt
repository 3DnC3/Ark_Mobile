package com.example.arkmobile.pack

/**
 * Pack identity read from pack_meta. [rejection] is a sentence for the user
 * when this pack does not match [EmbedderContract].
 */
data class PackMeta(
    val packVersion: String,
    val embeddingModelName: String,
    val embeddingModelVersion: String,
    val embeddingDimension: Int,
    val tokenizer: String,
    val pooling: String,
    val normalization: String,
    val queryPrefix: String,
    val maxSequenceLength: Int,
    val embeddingsReady: Boolean,
) {
    fun rejection(): String? {
        if (packVersion != EmbedderContract.PACK_VERSION) {
            return "This pack version is $packVersion. This app reads version ${EmbedderContract.PACK_VERSION}."
        }
        if (embeddingModelName != EmbedderContract.MODEL_NAME ||
            embeddingModelVersion != EmbedderContract.MODEL_VERSION
        ) {
            return "This pack was built for $embeddingModelName $embeddingModelVersion. " +
                "This app searches with ${EmbedderContract.MODEL_NAME} ${EmbedderContract.MODEL_VERSION}."
        }
        if (embeddingDimension != EmbedderContract.DIMENSION) {
            return "This pack uses $embeddingDimension-number vectors. " +
                "This app expects ${EmbedderContract.DIMENSION}."
        }
        if (tokenizer != EmbedderContract.TOKENIZER) {
            return "This pack uses the $tokenizer tokenizer. This app uses ${EmbedderContract.TOKENIZER}."
        }
        if (pooling != EmbedderContract.POOLING) {
            return "This pack pools embeddings with $pooling. This app uses ${EmbedderContract.POOLING}."
        }
        if (normalization != EmbedderContract.NORMALIZATION) {
            return "This pack normalizes embeddings with $normalization. " +
                "This app uses ${EmbedderContract.NORMALIZATION}."
        }
        if (queryPrefix != EmbedderContract.QUERY_PREFIX) {
            return "This pack uses a different query prefix than this app."
        }
        if (maxSequenceLength != EmbedderContract.MAX_SEQUENCE_LENGTH) {
            return "This pack encodes $maxSequenceLength tokens. " +
                "This app encodes ${EmbedderContract.MAX_SEQUENCE_LENGTH}."
        }
        return null
    }

    companion object {
        fun from(values: Map<String, String>): PackMeta? {
            val dimension = values["embedding_dimension"]?.toIntOrNull() ?: return null
            val maxTokens = values["max_sequence_length"]?.toIntOrNull() ?: return null
            val ready = when (values["embeddings_ready"]) {
                "1" -> true
                "0" -> false
                else -> return null
            }
            return PackMeta(
                packVersion = values["pack_version"] ?: return null,
                embeddingModelName = values["embedding_model_name"] ?: return null,
                embeddingModelVersion = values["embedding_model_version"] ?: return null,
                embeddingDimension = dimension,
                tokenizer = values["tokenizer"] ?: return null,
                pooling = values["pooling"] ?: return null,
                normalization = values["normalization"] ?: return null,
                queryPrefix = values["query_prefix"] ?: return null,
                maxSequenceLength = maxTokens,
                embeddingsReady = ready,
            )
        }
    }
}
