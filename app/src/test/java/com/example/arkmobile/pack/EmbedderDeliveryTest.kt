package com.example.arkmobile.pack

import com.example.arkmobile.library.ArchiveTransfer
import com.example.arkmobile.library.TransferResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.charset.StandardCharsets

class EmbedderDeliveryTest {

    @Test
    fun manifestMatchesThePublishedFiles() {
        assertEquals(
            "f73cd6bfeb60c638311baf84937eb1e70b188335499cc3184cdf1e539b4721a8",
            EmbedderManifest.MODEL_SHA256,
        )
        assertEquals(33_976_453L, EmbedderManifest.MODEL_BYTES)
        assertEquals(
            "07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3",
            EmbedderManifest.VOCAB_SHA256,
        )
        assertEquals(231_508L, EmbedderManifest.VOCAB_BYTES)
        val dir = File(System.getProperty("java.io.tmpdir"), "ark-phase5")
        val model = File(dir, "model_uint8.onnx")
        val vocab = File(dir, "vocab.txt")
        if (model.isFile) {
            assertEquals(EmbedderManifest.MODEL_BYTES, model.length())
            assertEquals(EmbedderManifest.MODEL_SHA256, FileDigest.sha256(model))
        }
        if (vocab.isFile) {
            assertEquals(EmbedderManifest.VOCAB_BYTES, vocab.length())
            assertEquals(EmbedderManifest.VOCAB_SHA256, FileDigest.sha256(vocab))
        }
    }

    @Test
    fun aBadChecksumDoesNotReplaceTheInstalledFile() {
        val root = tempRoot()
        val spec = spec("model_uint8.onnx", "model-ok".toByteArray())
        val vocab = spec("vocab.txt", "vocab-ok!".toByteArray())
        val finalFile = EmbedderFiles.finalFile(root, spec)
        finalFile.parentFile!!.mkdirs()
        finalFile.writeBytes("OLD-MODEL".toByteArray())
        val bad = File(root, "bad-model.bin")
        bad.writeBytes("model-no".toByteArray())
        val message = EmbedderFiles.stage(root, spec, bad, Long.MAX_VALUE, spec, vocab)
        assertTrue(message, message.contains("checksum"))
        assertArrayEquals("OLD-MODEL".toByteArray(), finalFile.readBytes())
        assertFalse(EmbedderFiles.isActive(root, spec, vocab))
        assertFalse(CheckedReplace.keptFile(finalFile).exists())
    }

    @Test
    fun oneVerifiedFileDoesNotActivateOrReplaceTheOther() {
        val root = tempRoot()
        val model = spec("model_uint8.onnx", "model-ok".toByteArray())
        val vocab = spec("vocab.txt", "vocab-ok".toByteArray())
        val modelFile = EmbedderFiles.finalFile(root, model)
        val vocabFile = EmbedderFiles.finalFile(root, vocab)
        modelFile.parentFile!!.mkdirs()
        modelFile.writeBytes("OLD-MODEL".toByteArray())
        vocabFile.writeBytes("OLD-VOCAB".toByteArray())
        val source = File(root, "good-model.bin")
        source.writeBytes("model-ok".toByteArray())
        val message = EmbedderFiles.stage(root, model, source, Long.MAX_VALUE, model, vocab)
        assertTrue(message, message.contains("vocab"))
        assertArrayEquals("OLD-MODEL".toByteArray(), modelFile.readBytes())
        assertArrayEquals("OLD-VOCAB".toByteArray(), vocabFile.readBytes())
        assertFalse(EmbedderFiles.isActive(root, model, vocab))
        assertTrue(CheckedReplace.incomingFile(modelFile).isFile)
    }

    @Test
    fun lowSpaceLeavesBothInstalledFiles() {
        val root = tempRoot()
        val model = spec("model_uint8.onnx", "model-ok".toByteArray())
        val vocab = spec("vocab.txt", "vocab-ok".toByteArray())
        val modelFile = EmbedderFiles.finalFile(root, model)
        val vocabFile = EmbedderFiles.finalFile(root, vocab)
        modelFile.parentFile!!.mkdirs()
        modelFile.writeBytes("OLD-MODEL".toByteArray())
        vocabFile.writeBytes("OLD-VOCAB".toByteArray())
        CheckedReplace.incomingFile(modelFile).writeBytes("model-ok".toByteArray())
        CheckedReplace.incomingFile(vocabFile).writeBytes("vocab-ok".toByteArray())
        val message = EmbedderFiles.activate(root, 0L, model, vocab)
        assertTrue(message, message.contains("free space"))
        assertArrayEquals("OLD-MODEL".toByteArray(), modelFile.readBytes())
        assertArrayEquals("OLD-VOCAB".toByteArray(), vocabFile.readBytes())
        assertFalse(EmbedderFiles.isActive(root, model, vocab))
        assertFalse(CheckedReplace.keptFile(modelFile).exists())
    }

    @Test
    fun bothChecksumsActivateAndABrokenCopyRestoresTheBackup() {
        val root = tempRoot()
        val model = spec("model_uint8.onnx", "model-ok".toByteArray())
        val vocab = spec("vocab.txt", "vocab-ok".toByteArray())
        val modelFile = EmbedderFiles.finalFile(root, model)
        val vocabFile = EmbedderFiles.finalFile(root, vocab)
        modelFile.parentFile!!.mkdirs()
        modelFile.writeBytes("OLD-MODEL".toByteArray())
        vocabFile.writeBytes("OLD-VOCAB".toByteArray())
        CheckedReplace.incomingFile(modelFile).writeBytes("model-ok".toByteArray())
        CheckedReplace.incomingFile(vocabFile).writeBytes("vocab-ok".toByteArray())
        val message = EmbedderFiles.activate(root, Long.MAX_VALUE, model, vocab)
        assertTrue(message, message.contains("installed"))
        assertTrue(EmbedderFiles.isActive(root, model, vocab))
        assertArrayEquals("model-ok".toByteArray(), modelFile.readBytes())
        assertArrayEquals("vocab-ok".toByteArray(), vocabFile.readBytes())
        assertFalse(CheckedReplace.incomingFile(modelFile).exists())
        assertFalse(CheckedReplace.keptFile(modelFile).exists())

        val kept = CheckedReplace.keptFile(modelFile)
        kept.writeBytes("OLD-MODEL".toByteArray())
        modelFile.writeBytes("BROKEN!!".toByteArray())
        CheckedReplace.restoreIfBroken(modelFile) { FileDigest.matches(it, model.sha256, model.bytes) }
        assertArrayEquals("OLD-MODEL".toByteArray(), modelFile.readBytes())
    }

    @Test
    fun onnxBytesDownloadOnlyWhenTheTypeCheckIsSkipped() {
        val body = "ONNXBYTES".toByteArray()
        val root = tempRoot()
        val partial = File(root, "model.partial")
        OnceServer(body).use { server ->
            val rejected = ArchiveTransfer.download(
                url = server.url,
                partial = partial,
                expectedBytes = body.size.toLong(),
                extension = "onnx",
                onProgress = { _, _ -> },
                cancelled = { false },
            )
            assertTrue(rejected is TransferResult.Failure)
            assertFalse(partial.exists())
        }
        OnceServer(body).use { server ->
            val accepted = ArchiveTransfer.download(
                url = server.url,
                partial = partial,
                expectedBytes = body.size.toLong(),
                extension = "onnx",
                onProgress = { _, _ -> },
                cancelled = { false },
                skipFileTypeCheck = true,
            )
            assertTrue(accepted is TransferResult.Success)
            assertArrayEquals(body, partial.readBytes())
        }
    }

    private fun spec(name: String, bytes: ByteArray): EmbedderFiles.Spec {
        val file = File.createTempFile("ark-hash-", ".bin")
        file.writeBytes(bytes)
        val hashed = EmbedderFiles.Spec(
            fileName = name,
            sha256 = FileDigest.sha256(file),
            bytes = bytes.size.toLong(),
            label = name.substringBefore('.'),
        )
        file.delete()
        return hashed
    }

    private fun tempRoot(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "ark-embedder-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }

    private class OnceServer(private val body: ByteArray) : AutoCloseable {
        private val socket = ServerSocket(0)
        val url = "http://127.0.0.1:${socket.localPort}/file"
        private val thread = Thread {
            try {
                val client = socket.accept()
                client.soTimeout = 5_000
                client.use { connection ->
                    val reader = connection.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val header = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n" +
                        "Content-Type: application/octet-stream\r\nConnection: close\r\n\r\n"
                    val output = connection.getOutputStream()
                    output.write(header.toByteArray(StandardCharsets.US_ASCII))
                    output.write(body)
                    output.flush()
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        override fun close() {
            socket.close()
        }
    }
}
