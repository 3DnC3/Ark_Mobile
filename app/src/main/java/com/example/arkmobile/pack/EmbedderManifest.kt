package com.example.arkmobile.pack

/**
 * Published embedder files. The weights are not in the APK and are not
 * committed. Each SHA-256 is the hash of the file bytes.
 *
 * model_uint8.onnx is Teradata/bge-small-en-v1.5 onnx/model_uint8.onnx.
 * The downloaded file was 33976453 bytes and matched that repo's Git LFS oid.
 * vocab.txt is the 30522-line BERT uncased WordPiece from the same repo,
 * 231508 bytes. It is the same git blob as BAAI/bge-small-en-v1.5 vocab.txt.
 * There is no download URL for a core manual pack.
 */
object EmbedderManifest {
    const val MODEL_URL =
        "https://huggingface.co/Teradata/bge-small-en-v1.5/resolve/main/onnx/model_uint8.onnx"
    const val MODEL_SHA256 = "f73cd6bfeb60c638311baf84937eb1e70b188335499cc3184cdf1e539b4721a8"
    const val MODEL_BYTES = 33_976_453L

    const val VOCAB_URL =
        "https://huggingface.co/Teradata/bge-small-en-v1.5/resolve/main/vocab.txt"
    const val VOCAB_SHA256 = "07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3"
    const val VOCAB_BYTES = 231_508L

    const val STAMP_FILE = "models/bge-small-en-v1.5/install.sha256"
}
