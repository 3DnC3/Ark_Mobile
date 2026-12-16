package com.example.arkmobile.pack

/**
 * Identity of the embedder this app can run. A pack that names anything else
 * is refused. The model file itself is not in the APK.
 */
object EmbedderContract {
    const val PACK_VERSION = "1"
    const val MODEL_NAME = "BAAI/bge-small-en-v1.5"
    const val MODEL_VERSION = "1.5"
    const val DIMENSION = 384
    const val TOKENIZER = "bert-wordpiece-uncased"
    const val POOLING = "cls"
    const val NORMALIZATION = "l2"
    const val QUERY_PREFIX = "Represent this sentence for searching relevant passages: "
    const val MAX_SEQUENCE_LENGTH = 512

    const val PACK_FILE = "packs/core.sqlite"
    const val USER_PACK_FILE = "packs/user.sqlite"
    const val MODEL_FILE = "models/bge-small-en-v1.5/model_uint8.onnx"
    const val VOCAB_FILE = "models/bge-small-en-v1.5/vocab.txt"
}
