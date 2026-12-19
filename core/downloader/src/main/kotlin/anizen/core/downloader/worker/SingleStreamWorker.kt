// ANZ -->
package anizen.core.downloader.worker

import anizen.core.downloader.model.DownloadProgress
import anizen.core.downloader.model.DownloadState
import anizen.core.downloader.orchestrator.HostConcurrencyController
import anizen.core.downloader.policy.HttpPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Single-connection stream worker (1DM C2468xT equivalent) used when the server
 * does not support HTTP `Range` or reports an unknown `Content-Length`.
 */
class SingleStreamWorker(
    private val client: OkHttpClient,
    private val concurrencyController: HostConcurrencyController,
) {
    suspend fun download(
        url: String,
        headers: Headers,
        partFile: File,
        expectedSize: Long,
        maxRetries: Int,
        onProgress: (DownloadProgress) -> Unit,
    ) {
        val cleanHeaders = HttpPolicy.sanitizeHeaders(headers, forceIdentityEncoding = true)
        var attempt = 0
        while (attempt <= maxRetries) {
            currentCoroutineContext().ensureActive()
            val req = Request.Builder().url(url).headers(cleanHeaders).get().build()
            val host = req.url.host
            try {
                client.newCall(req).execute().use { res ->
                    if (HttpPolicy.isPermanentFailure(res.code)) {
                        throw IOException("Permanent HTTP failure: ${res.code}")
                    }
                    if (HttpPolicy.isRateLimited(res.code)) {
                        concurrencyController.recordFailure(host, 1)
                        val waitMs = HttpPolicy.parseRetryAfterMs(res.header("Retry-After"))
                            ?: HttpPolicy.jitteredBackoffMs(attempt)
                        throw RetriableStreamException("Rate limited HTTP ${res.code}", waitMs)
                    }
                    if (!res.isSuccessful) {
                        concurrencyController.recordFailure(host, 1)
                        throw RetriableStreamException(
                            "HTTP ${res.code}",
                            HttpPolicy.jitteredBackoffMs(attempt),
                        )
                    }

                    val contentLength = res.header("Content-Length")?.toLongOrNull() ?: expectedSize
                    val body = res.body?.byteStream() ?: throw IOException("Empty response body")
                    var readTotal = 0L
                    var lastReportMs = System.currentTimeMillis()
                    var lastReportBytes = 0L
                    val buf = ByteArray(BUFFER_BYTES)

                    BufferedOutputStream(FileOutputStream(partFile), BUFFER_BYTES).use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = body.read(buf)
                            if (n == -1) break
                            out.write(buf, 0, n)
                            readTotal += n

                            val now = System.currentTimeMillis()
                            val elapsed = now - lastReportMs
                            if (elapsed >= PROGRESS_INTERVAL_MS) {
                                val speed = ((readTotal - lastReportBytes) * MILLIS_PER_SECOND) / elapsed.coerceAtLeast(1L)
                                lastReportMs = now
                                lastReportBytes = readTotal
                                onProgress(
                                    DownloadProgress(
                                        bytesDownloaded = readTotal,
                                        totalBytes = contentLength,
                                        speedBps = speed,
                                        activeThreads = 1,
                                        state = DownloadState.DOWNLOADING,
                                    ),
                                )
                            }
                        }
                        out.flush()
                    }

                    if (contentLength > 0L && readTotal != contentLength) {
                        throw RetriableStreamException(
                            "Truncated stream: $readTotal / $contentLength",
                            HttpPolicy.jitteredBackoffMs(attempt),
                        )
                    }
                    onProgress(
                        DownloadProgress(
                            bytesDownloaded = readTotal,
                            totalBytes = if (contentLength > 0L) contentLength else readTotal,
                            speedBps = 0L,
                            activeThreads = 1,
                            state = DownloadState.DOWNLOADING,
                        ),
                    )
                    return
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RetriableStreamException) {
                partFile.delete()
                attempt++
                if (attempt > maxRetries) throw IOException(e.message, e)
                delay(e.backoffMs)
            } catch (e: IOException) {
                partFile.delete()
                if (HttpPolicy.isFatalStorageError(e)) throw e
                attempt++
                if (attempt > maxRetries) throw e
                delay(HttpPolicy.jitteredBackoffMs(attempt - 1))
            }
        }
    }

    private class RetriableStreamException(
        message: String,
        val backoffMs: Long,
    ) : IOException(message)

    companion object {
        private const val BUFFER_BYTES = 32 * 1024
        private const val PROGRESS_INTERVAL_MS = 200L
        private const val MILLIS_PER_SECOND = 1000L
    }
}
// ANZ <--
