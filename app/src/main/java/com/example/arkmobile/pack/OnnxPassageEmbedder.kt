package com.example.arkmobile.pack

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File

/**
 * bge-small-en-v1.5 INT8 through the ONNX Runtime already used for plant
 * identification. The model and vocab stay in app storage. They are not
 * assets.
 */
class OnnxPassageEmbedder(context: Context) : PassageEmbedder {
    private val root = context.getExternalFilesDir(null)
    private val modelFile = File(root, EmbedderContract.MODEL_FILE)
    private val vocabFile = File(root, EmbedderContract.VOCAB_FILE)
    private var session: OrtSession? = null
    private var tokenizer: BertWordPiece? = null

    override fun isInstalled(): Boolean = modelFile.isFile && vocabFile.isFile

    override fun embedQuery(text: String): FloatArray? =
        embed(EmbedderContract.QUERY_PREFIX + text)

    override fun embedPassage(text: String): FloatArray? = embed(text)

    private fun embed(text: String): FloatArray? {
        if (!isInstalled()) return null
        return runCatching {
            val encoded = wordPiece().encode(text, EmbedderContract.MAX_SEQUENCE_LENGTH)
            val env = OrtEnvironment.getEnvironment()
            val session = session() ?: return null
            OnnxTensor.createTensor(env, arrayOf(encoded.ids)).use { ids ->
                OnnxTensor.createTensor(env, arrayOf(encoded.attentionMask)).use { mask ->
                    OnnxTensor.createTensor(env, arrayOf(encoded.tokenTypeIds)).use { types ->
                        session.run(
                            mapOf(
                                "input_ids" to ids,
                                "attention_mask" to mask,
                                "token_type_ids" to types,
                            ),
                        ).use { result ->
                            val output = result[0] as OnnxTensor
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
            }
        }.getOrNull()
    }

    private fun wordPiece(): BertWordPiece {
        tokenizer?.let { return it }
        val loaded = BertWordPiece(vocabFile.readText())
        tokenizer = loaded
        return loaded
    }

    private fun session(): OrtSession? {
        session?.let { return it }
        val env = OrtEnvironment.getEnvironment()
        val opened = OrtSession.SessionOptions().use { options ->
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            env.createSession(modelFile.absolutePath, options)
        }
        session = opened
        return opened
    }
}
