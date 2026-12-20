package com.example.arkmobile.pack

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File

/**
 * bge-small-en-v1.5 UINT8 through the ONNX Runtime already used for plant
 * identification. The model and vocab stay in app storage. They are not assets.
 *
 * The published graph inputs are input_ids and attention_mask, both int64.
 * It has no token_type_ids input. token_embeddings is the last hidden state.
 * sentence_embedding is that tensor gathered at sequence index 0 and then
 * L2-normalized, which is CLS pooling. This class reads sentence_embedding
 * by name and L2-normalizes it again.
 */
class OnnxPassageEmbedder(private val root: File?) : PassageEmbedder {
    constructor(context: Context) : this(context.getExternalFilesDir(null))

    private val modelFile = root?.let { EmbedderFiles.finalFile(it, EmbedderFiles.model) }
    private val vocabFile = root?.let { EmbedderFiles.finalFile(it, EmbedderFiles.vocab) }
    private var session: OrtSession? = null
    private var tokenizer: BertWordPiece? = null

    override fun isInstalled(): Boolean {
        val directory = root ?: return false
        return EmbedderFiles.isActive(directory)
    }

    override fun embedQuery(text: String): FloatArray? =
        embed(EmbedderContract.QUERY_PREFIX + text)

    override fun embedPassage(text: String): FloatArray? = embed(text)

    /** Releases the ONNX session. The model file stays installed. */
    fun close() {
        runCatching { session?.close() }
        session = null
        tokenizer = null
    }

    private fun embed(text: String): FloatArray? {
        if (!isInstalled()) return null
        val model = modelFile ?: return null
        val vocab = vocabFile ?: return null
        return runCatching {
            val encoded = wordPiece(vocab).encode(text, EmbedderContract.MAX_SEQUENCE_LENGTH)
            val env = OrtEnvironment.getEnvironment()
            val session = session(model) ?: return null
            OnnxTensor.createTensor(env, arrayOf(encoded.ids)).use { ids ->
                OnnxTensor.createTensor(env, arrayOf(encoded.attentionMask)).use { mask ->
                    session.run(
                        mapOf(
                            "input_ids" to ids,
                            "attention_mask" to mask,
                        ),
                    ).use { result ->
                        val output = result.firstOrNull { it.key == "sentence_embedding" }?.value as? OnnxTensor
                            ?: return null
                        val buffer = output.floatBuffer
                        val dimension = EmbedderContract.DIMENSION
                        if (buffer.remaining() < dimension) return null
                        val cls = FloatArray(dimension)
                        buffer.position(0)
                        buffer.get(cls)
                        VectorMath.l2Normalize(cls)
                    }
                }
            }
        }.getOrNull()
    }

    private fun wordPiece(vocab: File): BertWordPiece {
        tokenizer?.let { return it }
        val loaded = BertWordPiece(vocab.readText())
        tokenizer = loaded
        return loaded
    }

    private fun session(model: File): OrtSession? {
        session?.let { return it }
        val env = OrtEnvironment.getEnvironment()
        val opened = OrtSession.SessionOptions().use { options ->
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            env.createSession(model.absolutePath, options)
        }
        session = opened
        return opened
    }
}
