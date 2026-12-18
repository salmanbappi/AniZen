// ANZ -->
package anizen.core.downloader

import anizen.core.downloader.model.DownloadRequest
import anizen.core.downloader.orchestrator.HostConcurrencyController
import anizen.core.downloader.policy.HttpPolicy
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureTimeMillis

class DownloadEngineBehavioralTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `aimd backs off on failure and recovers after clean streak`() {
        val controller = HostConcurrencyController(increaseStreakThreshold = 12)
        val host = "cdn.example.test"

        assertEquals(4, controller.effectiveLimit(host, 4))
        assertEquals(2, controller.recordFailure(host, 4))
        assertEquals(1, controller.recordFailure(host, 4))

        repeat(11) {
            assertEquals(1, controller.recordSuccess(host, 4))
        }
        assertEquals(2, controller.recordSuccess(host, 4))
    }

    @Test
    fun `byterange eof validation accepts clamped eof and rejects mid-stream drops`() {
        assertTrue(
            HttpPolicy.isByterangeSatisfiedAtEof(
                responseCode = 206,
                contentRangeHeader = "bytes 1000-1999/2000",
                contentLength = 1000L,
                expectedStart = 1000L,
                rawRead = 1000L,
            ),
        )
        assertFalse(
            HttpPolicy.isByterangeSatisfiedAtEof(
                responseCode = 206,
                contentRangeHeader = "bytes 1000-1499/2000",
                contentLength = 1000L,
                expectedStart = 1000L,
                rawRead = 500L,
            ),
        )
        assertFalse(
            HttpPolicy.isByterangeSatisfiedAtEof(
                responseCode = 206,
                contentRangeHeader = "bytes 1000-1499/2000",
                contentLength = 500L,
                expectedStart = 1000L,
                rawRead = 500L,
            ),
        )
    }

    @Test
    fun `multipart recovers from transient 429 throttling and beats single stream under per-connection shaping`() = runBlocking {
        val payloadSize = 2 * 1024 * 1024 // 2 MB
        val payload = ByteArray(payloadSize) { (it % 251).toByte() }
        val activeConnections = AtomicInteger(0)
        val throttleHits = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()

        // Endpoint 1: Throttled per-connection (simulates CDN per-socket cap ~500 KB/s)
        server.createContext("/shaped") { exchange ->
            val rangeHeader = exchange.requestHeaders.getFirst("Range")
            if (exchange.requestMethod == "HEAD") {
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                exchange.responseHeaders.add("Content-Length", payloadSize.toString())
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
                return@createContext
            }

            var start = 0
            var end = payloadSize - 1
            var code = 200
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val parts = rangeHeader.removePrefix("bytes=").split("-")
                start = parts[0].toInt()
                end = if (parts.size > 1 && parts[1].isNotEmpty()) parts[1].toInt().coerceAtMost(payloadSize - 1) else payloadSize - 1
                code = 206
                exchange.responseHeaders.add("Content-Range", "bytes $start-$end/$payloadSize")
            }
            val len = end - start + 1
            exchange.responseHeaders.add("Accept-Ranges", "bytes")
            exchange.responseHeaders.add("Content-Length", len.toString())
            exchange.sendResponseHeaders(code, len.toLong())

            exchange.responseBody.use { out ->
                var pos = start
                val chunk = 32 * 1024
                while (pos <= end) {
                    val toWrite = minOf(chunk, end - pos + 1)
                    out.write(payload, pos, toWrite)
                    pos += toWrite
                    Thread.sleep(15) // ~2 MB/s per socket cap -> multi-part should scale ~3-4x
                }
            }
            exchange.close()
        }

        // Endpoint 2: Rejects >1 concurrent request with 429 until AIMD drops concurrency to 1
        server.createContext("/strict") { exchange ->
            val rangeHeader = exchange.requestHeaders.getFirst("Range")
            if (exchange.requestMethod == "HEAD") {
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                exchange.responseHeaders.add("Content-Length", payloadSize.toString())
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
                return@createContext
            }
            val inflight = activeConnections.incrementAndGet()
            try {
                if (inflight > 1) {
                    throttleHits.incrementAndGet()
                    exchange.responseHeaders.add("Retry-After", "0")
                    exchange.sendResponseHeaders(429, -1)
                    exchange.close()
                    return@createContext
                }
                var start = 0
                var end = payloadSize - 1
                var code = 200
                if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                    val parts = rangeHeader.removePrefix("bytes=").split("-")
                    start = parts[0].toInt()
                    end = if (parts.size > 1 && parts[1].isNotEmpty()) parts[1].toInt().coerceAtMost(payloadSize - 1) else payloadSize - 1
                    code = 206
                    exchange.responseHeaders.add("Content-Range", "bytes $start-$end/$payloadSize")
                }
                val len = end - start + 1
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                exchange.responseHeaders.add("Content-Length", len.toString())
                exchange.sendResponseHeaders(code, len.toLong())
                exchange.responseBody.use { out ->
                    out.write(payload, start, len)
                }
                exchange.close()
            } finally {
                activeConnections.decrementAndGet()
            }
        }

        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val client = OkHttpClient()
            val engine = DownloadEngine(client)

            val singleOut = File(tempDir, "single.bin")
            val singleMs = measureTimeMillis {
                engine.download(
                    DownloadRequest(
                        id = "single",
                        url = "$baseUrl/shaped",
                        destinationFile = singleOut,
                        maxConnections = 1,
                    ),
                )
            }
            assertArrayEquals(payload, singleOut.readBytes())

            val multiOut = File(tempDir, "multi.bin")
            val multiMs = measureTimeMillis {
                engine.download(
                    DownloadRequest(
                        id = "multi",
                        url = "$baseUrl/shaped",
                        destinationFile = multiOut,
                        maxConnections = 4,
                    ),
                )
            }
            assertArrayEquals(payload, multiOut.readBytes())

            val strictOut = File(tempDir, "strict.bin")
            val strictEngine = DownloadEngine(client)
            strictEngine.download(
                DownloadRequest(
                    id = "strict",
                    url = "$baseUrl/strict",
                    destinationFile = strictOut,
                    maxConnections = 4,
                    maxRetries = 6,
                ),
            )
            assertArrayEquals(payload, strictOut.readBytes())

            println("BENCHMARK single_1_conn=${singleMs}ms multi_4_conn=${multiMs}ms strict_429_hits=${throttleHits.get()} final_aimd_limit=${strictEngine.concurrencyController.effectiveLimit("127.0.0.1", 4)}")
            assertTrue(multiMs < singleMs, "Expected 4-connection download ($multiMs ms) to beat 1-connection ($singleMs ms)")
        } finally {
            server.stop(0)
        }
    }
}
// ANZ <--
