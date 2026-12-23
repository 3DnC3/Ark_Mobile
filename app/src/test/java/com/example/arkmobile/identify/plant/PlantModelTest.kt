package com.example.arkmobile.identify.plant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

class PlantModelTest {

    @Test
    fun pinnedRevisionMatchesThePublishedPackage() {
        assertEquals("3b7b6f872f4fd59e29554a025c1d3d375cdbcae7", PlantModelManifest.REVISION)
        assertEquals(14_829, PlantModelManifest.LABEL_COUNT)
        val files = PlantModelManifest.pack.files.associateBy { it.name }
        assertEquals(90_751L, files.getValue("model.onnx").bytes)
        assertEquals(
            "6d53fef9071d72788726d7961330be062a0a9279e40ec96986e3838ca22f65db",
            files.getValue("model.onnx").sha256,
        )
        assertEquals(388_847_437L, files.getValue("model.onnx.data").bytes)
        assertEquals(
            "ccaa3083f40db470e125405870b19000609be26e805d2f312c5fdb07974d1483",
            files.getValue("model.onnx.data").sha256,
        )
        assertEquals(486_843L, files.getValue("labels.json").bytes)
        assertEquals(
            "829dcabfbecb9dd123d973fb56ce01a6362a96321e4a5daffbdb983cb9c31d59",
            files.getValue("labels.json").sha256,
        )
        val url = PlantModelManifest.fileUrl("model.onnx")
        assertTrue(url.startsWith("https://huggingface.co/"))
        assertTrue(url.contains(PlantModelManifest.REVISION))
    }

    @Test
    fun trustedHostsAreHuggingFaceAndLoopbackOnly() {
        assertTrue(PlantModelHosts.allows("https://huggingface.co/domai-tb/OpenPlants/resolve/rev/model.onnx"))
        assertTrue(PlantModelHosts.allows("https://cdn-lfs.huggingface.co/repos/aa/model.onnx"))
        assertTrue(PlantModelHosts.allows("https://hf.co/file"))
        assertTrue(PlantModelHosts.allows("https://cdn.hf.co/file"))
        assertTrue(PlantModelHosts.allows("http://127.0.0.1:9/model.onnx"))
        assertFalse(PlantModelHosts.allows("http://huggingface.co/file"))
        assertFalse(PlantModelHosts.allows("https://evil.example/file"))
        assertFalse(PlantModelHosts.allows("https://huggingface.co.evil.com/file"))
        assertFalse(PlantModelHosts.allows("http://evil.example/file"))
    }

    @Test
    fun aBadChecksumLeavesTheInstalledFile() {
        val root = tempRoot()
        try {
            val good = "model-ok".toByteArray()
            val bad = "model-no".toByteArray()
            val pack = packageOf(good)
            val destination = File(root, PlantModelManifest.MODEL_FILE)
            destination.parentFile!!.mkdirs()
            destination.writeBytes("OLD-MODEL".toByteArray())
            val fetch = MemoryFetch(mapOf(PlantModelManifest.MODEL_FILE to bad))
            val message = install(root, pack, fetch)
            assertTrue(message, message!!.contains("checksum"))
            assertEquals("OLD-MODEL", destination.readText())
            assertFalse(PlantModelStore.partialFile(destination).exists())
            assertFalse(PlantModelStore.isInstalled(root, pack))
            assertTrue(fetch.opened.isNotEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aTruncatedPartialIsKeptAndResumed() {
        val root = tempRoot()
        try {
            val body = "0123456789abcdef".toByteArray()
            val spec = fileSpec("model.onnx", body)
            val partial = PlantModelStore.partialFile(File(root, spec.name))
            val fetch = MemoryFetch(mapOf(spec.name to body))
            fetch.limit = 6
            val stopped = PlantModelDownloader.download(
                "http://127.0.0.1/files/${spec.name}",
                spec,
                partial,
                fetch,
                { false },
                {},
            )
            assertTrue(stopped, stopped!!.contains("ended early"))
            assertEquals(6, partial.length())
            fetch.limit = null
            val resumed = PlantModelDownloader.download(
                "http://127.0.0.1/files/${spec.name}",
                spec,
                partial,
                fetch,
                { false },
                {},
            )
            assertNull(resumed)
            assertTrue(PlantModelStore.matches(partial, spec))
            assertEquals(listOf(0L, 6L), fetch.opened.map { it.second })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun httpRangeResumeCompletesThePartial() {
        val body = "abcdefghijklmnopqrstuvwxyz012345".toByteArray()
        val spec = fileSpec("piece.bin", body)
        val root = tempRoot()
        RangeServer(body).use { server ->
            try {
                val partial = PlantModelStore.partialFile(File(root, spec.name))
                val first = PlantModelDownloader.download(
                    "http://127.0.0.1:${server.port}/piece.bin",
                    spec,
                    partial,
                    PlantHttpsFetch,
                    { false },
                    {},
                )
                assertTrue(first, first!!.contains("ended early"))
                assertEquals(5, partial.length())
                val second = PlantModelDownloader.download(
                    "http://127.0.0.1:${server.port}/piece.bin",
                    spec,
                    partial,
                    PlantHttpsFetch,
                    { false },
                    {},
                )
                assertNull(second)
                assertTrue(PlantModelStore.matches(partial, spec))
                assertTrue(server.sawRange)
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun aCompletePartialWithTheWrongHashIsRejected() {
        val root = tempRoot()
        try {
            val good = "model-ok".toByteArray()
            val bad = "model-no".toByteArray()
            val spec = fileSpec("model.onnx", good)
            val partial = PlantModelStore.partialFile(File(root, spec.name))
            partial.parentFile!!.mkdirs()
            partial.writeBytes(bad)
            val fetch = MemoryFetch(mapOf(spec.name to good))
            val message = PlantModelDownloader.download(
                "http://127.0.0.1/files/${spec.name}",
                spec,
                partial,
                fetch,
                { false },
                {},
            )
            assertTrue(message, message!!.contains("checksum"))
            assertFalse(partial.exists())
            assertEquals(listOf(bad.size.toLong()), fetch.opened.map { it.second })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun anUntrustedRedirectIsNotOpened() {
        val root = tempRoot()
        try {
            val spec = fileSpec("model.onnx", "model-ok".toByteArray())
            val opened = mutableListOf<String>()
            val fetch = PlantFetch { url, _ ->
                opened += url
                PlantHttpResult(302, 0, null, "http://evil.example/steal", null)
            }
            val message = PlantModelDownloader.download(
                "http://127.0.0.1/model.onnx",
                spec,
                PlantModelStore.partialFile(File(root, spec.name)),
                fetch,
                { false },
                {},
            )
            assertTrue(message, message!!.contains("refused"))
            assertEquals(listOf("http://127.0.0.1/model.onnx"), opened)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aMissingPackageIsNotInstalled() {
        val root = tempRoot()
        try {
            assertFalse(PlantModelStore.isInstalled(root))
            val pack = packageOf("model-ok".toByteArray())
            PlantModelStore.stampFile(root).writeText("not-the-stamp", Charsets.UTF_8)
            assertFalse(PlantModelStore.isInstalled(root, pack))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun lowSpaceDoesNotStartTheDownload() {
        val root = tempRoot()
        try {
            val fetch = MemoryFetch(emptyMap())
            val message = install(root, packageOf("model-ok".toByteArray()), fetch, usableBytes = 0)
            assertEquals(PlantModelInstaller.STORAGE_MESSAGE, message)
            assertTrue(fetch.opened.isEmpty())
            assertFalse(PlantModelStore.isInstalled(root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aFailedSessionDoesNotStampAndRestoresThePreviousInstall() {
        val root = tempRoot()
        try {
            val (first, firstBytes) = packaged("model-ok".toByteArray())
            val firstFetch = MemoryFetch(firstBytes)
            assertNull(install(root, first, firstFetch) { _ -> null })
            assertTrue(PlantModelStore.isInstalled(root, first))
            val installed = File(root, PlantModelManifest.MODEL_FILE).readBytes()
            val (second, secondBytes) = packaged("model-v2".toByteArray())
            val secondFetch = MemoryFetch(secondBytes)
            val message = install(root, second, secondFetch) { _ -> "The ONNX session did not open." }
            assertTrue(message, message!!.contains("ONNX session"))
            assertTrue(message.contains("left as it is"))
            assertTrue(installed.contentEquals(File(root, PlantModelManifest.MODEL_FILE).readBytes()))
            assertTrue(PlantModelStore.isInstalled(root, first))
            assertFalse(PlantModelStore.isInstalled(root, second))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun aFailedFirstSessionLeavesNoStamp() {
        val root = tempRoot()
        try {
            val (pack, bytes) = packaged("model-ok".toByteArray())
            val fetch = MemoryFetch(bytes)
            val message = install(root, pack, fetch) { _ -> "session failed" }
            assertTrue(message, message!!.contains("session failed"))
            assertFalse(PlantModelStore.stampFile(root).exists())
            assertFalse(PlantModelStore.isInstalled(root, pack))
            assertTrue(PlantModelStore.matches(File(root, PlantModelManifest.MODEL_FILE), pack.files.first()))
            fetch.opened.clear()
            assertNull(install(root, pack, fetch) { _ -> null })
            assertTrue(fetch.opened.isEmpty())
            assertTrue(PlantModelStore.isInstalled(root, pack))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun wrongLengthPixelsProduceNoTensor() {
        assertNull(PlantImageMath.tensor(IntArray(10), 224))
        assertNull(PlantImageMath.tensor(IntArray(0), 0))
        val red = 0xFFFF0000.toInt()
        val tensor = PlantImageMath.tensor(intArrayOf(red, red, red, red), 2)
        assertNotNull(tensor)
        assertEquals(12, tensor!!.size)
        assertEquals(1f, tensor[0])
        assertEquals(-1f, tensor[4])
        assertEquals(-1f, tensor[8])
        assertEquals(-1f, PlantImageMath.normalize(0))
        assertEquals(1f, PlantImageMath.normalize(255))
    }

    @Test
    fun topPredictionsFollowSoftmaxOrder() {
        val labels = listOf("a", "b", "c", "d")
        val ranked = PlantImageMath.topPredictions(floatArrayOf(0f, 3f, 1f, 2f), labels, 3)
        assertEquals(listOf("b", "d", "c"), ranked.map { it.name })
        assertTrue(ranked[0].probability > ranked[1].probability)
        assertTrue(ranked[1].probability > ranked[2].probability)
        val all = PlantImageMath.topPredictions(floatArrayOf(0f, 3f, 1f, 2f), labels, 4)
        val sum = all.sumOf { it.probability.toDouble() }
        assertEquals(1.0, sum, 1e-5)
        assertTrue(PlantImageMath.topPredictions(floatArrayOf(1f, 2f), labels, 2).isEmpty())
        val tied = PlantImageMath.softmax(floatArrayOf(1f, 1f))
        assertEquals(tied[0], tied[1])
    }

    @Test
    fun theSpeciesListMustBeThePublishedTable() {
        assertNull(PlantLabelTable.parse("""{"0":"Only one"}""", 2))
        assertNull(PlantLabelTable.parse("""{"0":"A","2":"C"}""", 2))
        assertNull(PlantLabelTable.parse("""{"0":"","1":"B"}""", 2))
        assertNull(PlantLabelTable.parse("""["A","B"]""", 2))
        assertEquals(
            listOf("First", "Second"),
            PlantLabelTable.parse("""{"1":"Second","0":"First"}""", 2),
        )
    }

    @Test
    fun uncertainScoresDoNotClaimThePlantIsSafe() {
        assertTrue(
            PlantSafetyValidator.uncertain(
                listOf(PlantPrediction("Genus species", 0.10f), PlantPrediction("Other plant", 0.09f)),
            ),
        )
        assertTrue(
            PlantSafetyValidator.uncertain(
                listOf(PlantPrediction("Genus species", 0.40f), PlantPrediction("Other plant", 0.37f)),
            ),
        )
        val confident = listOf(
            PlantPrediction("Genus species", 0.50f),
            PlantPrediction("Other plant", 0.10f),
        )
        assertFalse(PlantSafetyValidator.uncertain(confident))
        val note = PlantSafetyValidator.uncertainNote(confident)
        assertTrue(note.contains("Do not eat"))
        assertTrue(note.contains("Genus species"))
        assertTrue(PlantSafetyValidator.PHOTO_IS_NOT_PROOF.contains("Do not eat"))
        assertFalse(PlantSafetyValidator.PHOTO_IS_NOT_PROOF.contains("safe to eat or use"))
    }

    private fun install(
        directory: File,
        pack: PlantPackage,
        fetch: PlantFetch,
        usableBytes: Long = Long.MAX_VALUE,
        probe: (File) -> String? = { _ -> null },
    ): String? = PlantModelInstaller.install(
        directory = directory,
        usableBytes = usableBytes,
        packageSpec = pack,
        fetch = fetch,
        probe = PlantSessionProbe(probe),
        urlFor = { name -> "http://127.0.0.1/files/$name" },
    )

    private fun packageOf(model: ByteArray, labels: String = LABELS): PlantPackage {
        val labelBytes = labels.toByteArray(Charsets.UTF_8)
        return PlantPackage(
            revision = "test-rev",
            labelCount = 2,
            files = listOf(
                fileSpec(PlantModelManifest.MODEL_FILE, model),
                fileSpec(PlantModelManifest.LABELS_FILE, labelBytes),
            ),
        )
    }

    private fun packaged(model: ByteArray, labels: String = LABELS): Pair<PlantPackage, Map<String, ByteArray>> {
        val files = mapOf(
            PlantModelManifest.MODEL_FILE to model,
            PlantModelManifest.LABELS_FILE to labels.toByteArray(Charsets.UTF_8),
        )
        val pack = PlantPackage(
            revision = "test-rev",
            labelCount = 2,
            files = files.map { (name, bytes) -> fileSpec(name, bytes) },
        )
        return pack to files
    }

    private fun fileSpec(name: String, bytes: ByteArray): PlantModelFile =
        PlantModelFile(name, bytes.size.toLong(), sha256(bytes))

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun tempRoot(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "ark-openplants-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }

    private class MemoryFetch(private val files: Map<String, ByteArray>) : PlantFetch {
        val opened = mutableListOf<Pair<String, Long>>()
        var limit: Int? = null

        override fun open(url: String, rangeStart: Long): PlantHttpResult {
            opened += url to rangeStart
            val body = files[url.substringAfterLast('/')]
                ?: return PlantHttpResult(404, -1, null, null, null)
            if (rangeStart >= body.size) {
                return PlantHttpResult(416, 0, body.size.toLong(), null, null)
            }
            var slice = body.copyOfRange(rangeStart.toInt(), body.size)
            limit?.let { cap -> slice = slice.copyOf(minOf(cap, slice.size)) }
            val status = if (rangeStart > 0L) 206 else 200
            return PlantHttpResult(
                status,
                slice.size.toLong(),
                body.size.toLong(),
                null,
                ByteArrayInputStream(slice),
            )
        }
    }

    /**
     * Serves [body], stopping the first un-ranged response after 5 bytes so
     * the client has to ask for the remainder with Range.
     */
    private class RangeServer(private val body: ByteArray) : AutoCloseable {
        private val socket = ServerSocket(0)
        val port = socket.localPort
        @Volatile var sawRange = false
        private val thread = Thread {
            try {
                while (!socket.isClosed) {
                    val client = socket.accept()
                    client.soTimeout = 5_000
                    client.use { connection ->
                        val reader = connection.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        var range: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
                        }
                        val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toLongOrNull() ?: 0L
                        if (start > 0L) sawRange = true
                        val from = start.toInt().coerceIn(0, body.size)
                        val slice = body.copyOfRange(from, body.size)
                        val send = if (start == 0L) slice.copyOf(minOf(5, slice.size)) else slice
                        val status = if (start > 0L) "206 Partial Content" else "200 OK"
                        val end = from + send.size - 1
                        val header = "HTTP/1.1 $status\r\n" +
                            "Content-Length: ${send.size}\r\n" +
                            "Content-Range: bytes $from-$end/${body.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        val output = connection.getOutputStream()
                        output.write(header.toByteArray(StandardCharsets.US_ASCII))
                        output.write(send)
                        output.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        override fun close() {
            socket.close()
        }
    }

    private companion object {
        const val LABELS = """{"0":"Genus species","1":"Other plant"}"""
    }
}
