package com.thinkoff.tensorfold

import com.thinkoff.tensorfold.models.core.ByteRange
import com.thinkoff.tensorfold.models.core.ContentRange
import com.thinkoff.tensorfold.models.core.DownloadProgress
import com.thinkoff.tensorfold.models.core.FileHasher
import com.thinkoff.tensorfold.models.core.ModelDownloader
import com.thinkoff.tensorfold.models.core.ModelManifest
import com.thinkoff.tensorfold.models.core.ModelStore
import com.thinkoff.tensorfold.models.core.PlainFormat
import com.thinkoff.tensorfold.models.core.RateEstimator
import com.thinkoff.tensorfold.models.core.SegmentOutcome
import com.thinkoff.tensorfold.models.core.SegmentPlanner
import com.thinkoff.tensorfold.models.core.SpaceDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

class ModelDownloadTests {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun segmentPlannerComputesMissingRangesAndHonorsHeldPieces() {
        val missing = SegmentPlanner.missing(
            fileSize = 100L,
            partSize = 20L,
            held = listOf(ByteRange(40L, 20L)),
            segmentBytes = 15L,
        )
        assertEquals(
            listOf(
                ByteRange(20L, 15L),
                ByteRange(35L, 5L),
                ByteRange(60L, 15L),
                ByteRange(75L, 15L),
                ByteRange(90L, 10L),
            ),
            missing,
        )
    }

    @Test
    fun contentRangeParsesValidAndRejectsInvalidHeaders() {
        assertEquals(ContentRange(0, 99, 1000), ContentRange.parse("bytes 0-99/1000"))
        assertEquals(ContentRange(10, 19, null), ContentRange.parse("bytes 10-19/*"))
        assertNull(ContentRange.parse("items 0-99/1000"))
        assertNull(ContentRange.parse("bytes 100-50/1000"))
        assertNull(ContentRange.parse("bytes 0-99/99"))
    }

    @Test
    fun segmentOutcomeDecidesPartialWholeRetryAndFatal() {
        val req = ByteRange(10, 10)
        assertEquals(
            SegmentOutcome.Segment(ByteRange(10, 10)),
            SegmentOutcome.decide(206, "bytes 10-19/100", 10, req, 100),
        )
        assertEquals(
            SegmentOutcome.WholeFile,
            SegmentOutcome.decide(200, null, 100, req, 100),
        )
        assertTrue(SegmentOutcome.decide(503, null, 0, req, 100) is SegmentOutcome.Retry)
        assertTrue(SegmentOutcome.decide(404, null, 0, req, 100) is SegmentOutcome.Fatal)
    }

    @Test
    fun spaceDecisionAndPlainFormatWork() {
        val fits = SpaceDecision.decide(bytesOnDisk = 10_000, alreadyThere = 4_000, margin = 2_000, free = 10_000)
        assertTrue(fits.allowsStart)
        val tooSmall = SpaceDecision.decide(bytesOnDisk = 10_000, alreadyThere = 0, margin = 2_000, free = 5_000)
        assertFalse(tooSmall.allowsStart)

        assertEquals("46.9 GB", PlainFormat.bytes(46_920_402_677L))
        assertEquals("12 MB", PlainFormat.bytes(12_000_000L))
        assertEquals("Less than a minute left", PlainFormat.timeLeft(30.0))

        val rate = RateEstimator(windowSeconds = 30.0, minimumSpanSeconds = 2.0)
        rate.add(0, 0.0)
        rate.add(10_000, 5.0)
        assertEquals(2000.0, rate.bytesPerSecond!!, 0.1)
        assertEquals(5.0, rate.secondsLeft(10_000)!!, 0.1)
    }

    @Test
    fun bundledQwen4ManifestParsesAndIsPinned() {
        val manifestFile = File("src/main/assets/models/qwen4.manifest.json")
        assertTrue("Expected bundled qwen4.manifest.json", manifestFile.isFile)
        val manifest = ModelManifest.parse(manifestFile.readText())
        assertEquals("qwen4", manifest.family)
        assertTrue(manifest.isPinned)
        assertEquals("RadixArk/Qwen4-35B-A3B-NVFP4", manifest.repo)
        assertTrue(manifest.files.isNotEmpty())
        assertTrue(manifest.urlFor(manifest.files.first()).startsWith("https://huggingface.co/RadixArk/Qwen4-35B-A3B-NVFP4/resolve/"))
    }

    @Test
    fun downloaderFetchesOverHttpRangeResumesAndVerifiesSha256() {
        val payloadA = ByteArray(10_000) { ((it * 31 + 7) and 0xff).toByte() }
        val payloadB = "hello tensorfold android".toByteArray(Charsets.UTF_8)
        val shaA = sha256(payloadA)
        val shaB = sha256(payloadB)
        val revision = "0123456789abcdef0123456789abcdef01234567"

        val files = mapOf(
            "/test/model/resolve/$revision/weights.bin" to payloadA,
            "/test/model/resolve/$revision/config.json" to payloadB,
        )

        val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true) {
            while (!serverSocket.isClosed) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                runCatching {
                    client.use { sock ->
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(" ").getOrNull(1).orEmpty()
                        var rangeHeader: String? = null
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.lowercase().startsWith("range:")) {
                                rangeHeader = line.substringAfter(":").trim()
                            }
                        }
                        val out = sock.getOutputStream()
                        val data = files[path]
                        if (data == null) {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            out.flush()
                            return@use
                        }
                        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                            val parts = rangeHeader.removePrefix("bytes=").split("-")
                            val start = parts[0].toInt()
                            val end = parts[1].toInt().coerceAtMost(data.size - 1)
                            val slice = data.copyOfRange(start, end + 1)
                            val headers = "HTTP/1.1 206 Partial Content\r\n" +
                                "Content-Range: bytes $start-$end/${data.size}\r\n" +
                                "Content-Length: ${slice.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(headers.toByteArray())
                            out.write(slice)
                        } else {
                            val headers = "HTTP/1.1 200 OK\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n"
                            out.write(headers.toByteArray())
                            out.write(data)
                        }
                        out.flush()
                    }
                }
            }
        }

        try {
            val manifest = ModelManifest(
                schema = 1,
                family = "qwen4",
                name = "Test Qwen4",
                folder = "Test-Qwen4",
                repo = "test/model",
                revision = revision,
                license = ModelManifest.License("apache-2.0", "Apache-2.0", "https://apache.org"),
                attribution = listOf("Test"),
                totalBytes = (payloadA.size + payloadB.size).toLong(),
                files = listOf(
                    ModelManifest.ManifestFile("weights.bin", payloadA.size.toLong(), shaA),
                    ModelManifest.ManifestFile("config.json", payloadB.size.toLong(), shaB),
                ),
            )
            manifest.validate()

            val root = tmp.newFolder("models")
            val store = ModelStore(manifest, root)
            store.preparePartial(allowCellular = false)
            store.appendPart(0, 0L, payloadA.copyOfRange(0, 2048), 2048)

            val phases = mutableListOf<DownloadProgress.Phase>()
            val baseUrl = "http://127.0.0.1:${serverSocket.localPort}"
            val downloader = ModelDownloader(store, baseUrl = baseUrl, segmentBytes = 3000L)
            val result = downloader.run { phases += it.phase }

            assertTrue("Download should succeed: ${result.exceptionOrNull()}", result.isSuccess)
            val finalDir = result.getOrThrow()
            assertTrue(finalDir.isDirectory)
            assertFalse(store.partialExists)
            assertEquals(shaA, FileHasher.sha256Hex(File(finalDir, "weights.bin")))
            assertEquals(shaB, FileHasher.sha256Hex(File(finalDir, "config.json")))
            assertTrue(phases.contains(DownloadProgress.Phase.COMPLETE))
            assertNotNull(phases.firstOrNull { it == DownloadProgress.Phase.VERIFYING })
        } finally {
            serverSocket.close()
            serverThread.join(1000)
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
