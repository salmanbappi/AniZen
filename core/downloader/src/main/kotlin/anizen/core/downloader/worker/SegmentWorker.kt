// ANZ -->
package anizen.core.downloader.worker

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
import java.io.InputStream
import java.io.OutputStream
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Shared HLS & DASH segment worker with:
 * - RFC 9110 `Content-Range` EOF-clamped byterange validation
 * - `AES-128` CBC decryption
 * - On-the-fly AIMD feedback via [HostConcurrencyController]
 * - `404` URL-refresh + backoff retry (rather than immediate abort)
 */
class SegmentWorker(
    private val client: OkHttpClient,
    private val concurrencyController: HostConcurrencyController,
) {
    suspend fun downloadSegment(
        url: String,
        headers: Headers,
        outFile: File,
        byteRange: Pair<Long, Long>? = null, // offset to length
        secretKey: SecretKeySpec? = null,
        ivBytes: ByteArray? = null,
        baseMaxConnections: Int = 4,
        maxRetries: Int = 6,
        onConcurrencyChanged: ((Int) -> Unit)? = null,
        onRefreshUrl: (suspend () -> String?)? = null,
    ) {
        val cleanHeaders = HttpPolicy.sanitizeHeaders(headers, forceIdentityEncoding = true)
        val tmpFile = File(outFile.parentFile, "${outFile.name}.tmp")
        var currentUrl = url
        var refreshedOnNotFound = false
        var attempt = 0

        while (attempt <= maxRetries) {
            currentCoroutineContext().ensureActive()
            tmpFile.delete()
            val reqBuilder = Request.Builder().url(currentUrl).headers(cleanHeaders)
            if (byteRange != null) {
                val end = byteRange.first + byteRange.second - 1L
                reqBuilder.header("Range", "bytes=${byteRange.first}-$end")
            }
            val req = reqBuilder.build()
            val host = req.url.host

            try {
                client.newCall(req).execute().use { res ->
                    if (HttpPolicy.isPermanentFailure(res.code)) {
                        throw IOException("Permanent HTTP failure: ${res.code}")
                    }
                    if (HttpPolicy.requiresUrlRefresh(res.code)) {
                        val refreshed = onRefreshUrl?.invoke()
                        if (!refreshed.isNullOrBlank()) {
                            currentUrl = refreshed
                            throw RetriableSegmentException("Refreshed expired URL on HTTP ${res.code}", 0L)
                        }
                        throw IOException("HTTP ${res.code} and no URL refresh available")
                    }
                    if (HttpPolicy.isRateLimited(res.code)) {
                        onConcurrencyChanged?.invoke(concurrencyController.recordFailure(host, baseMaxConnections))
                        val waitMs = HttpPolicy.parseRetryAfterMs(res.header("Retry-After"))
                            ?: HttpPolicy.jitteredBackoffMs(attempt)
                        throw RetriableSegmentException("Rate limited HTTP ${res.code}", waitMs)
                    }
                    if (HttpPolicy.isRetriableNotFound(res.code)) {
                        onConcurrencyChanged?.invoke(concurrencyController.recordFailure(host, baseMaxConnections))
                        if (!refreshedOnNotFound && onRefreshUrl != null) {
                            refreshedOnNotFound = true
                            val refreshed = onRefreshUrl.invoke()
                            if (!refreshed.isNullOrBlank()) {
                                currentUrl = refreshed
                            }
                        }
                        throw RetriableSegmentException(
                            "Segment HTTP 404",
                            HttpPolicy.jitteredBackoffMs(attempt),
                        )
                    }
                    if (!res.isSuccessful) {
                        onConcurrencyChanged?.invoke(concurrencyController.recordFailure(host, baseMaxConnections))
                        throw RetriableSegmentException(
                            "Segment HTTP ${res.code}",
                            HttpPolicy.jitteredBackoffMs(attempt),
                        )
                    }

                    val expectedLen = res.header("Content-Length")?.toLongOrNull() ?: -1L
                    val contentRange = res.header("Content-Range")
                    val bodyStream = res.body?.byteStream() ?: throw IOException("Empty segment body")
                    val sliceRange = if (res.code == HTTP_OK && byteRange != null) byteRange else null
                    val rawRead = writePayload(bodyStream, tmpFile, sliceRange, secretKey, ivBytes)

                    if (byteRange != null) {
                        val eofOk = HttpPolicy.isByterangeSatisfiedAtEof(
                            responseCode = res.code,
                            contentRangeHeader = contentRange,
                            contentLength = expectedLen,
                            expectedStart = byteRange.first,
                            rawRead = rawRead,
                        )
                        if (rawRead != byteRange.second && !eofOk) {
                            throw RetriableSegmentException(
                                "Truncated byterange segment: $rawRead / ${byteRange.second}",
                                HttpPolicy.jitteredBackoffMs(attempt),
                            )
                        }
                    } else if (expectedLen > 0L && rawRead != expectedLen) {
                        throw RetriableSegmentException(
                            "Truncated segment: $rawRead / $expectedLen",
                            HttpPolicy.jitteredBackoffMs(attempt),
                        )
                    }

                    if (tmpFile.length() <= 0L) {
                        throw RetriableSegmentException("Empty decrypted segment", HttpPolicy.jitteredBackoffMs(attempt))
                    }

                    outFile.delete()
                    if (!tmpFile.renameTo(outFile)) {
                        tmpFile.copyTo(outFile, overwrite = true)
                        tmpFile.delete()
                    }
                    onConcurrencyChanged?.invoke(concurrencyController.recordSuccess(host, baseMaxConnections))
                    return
                }
            } catch (e: CancellationException) {
                tmpFile.delete()
                throw e
            } catch (e: RetriableSegmentException) {
                tmpFile.delete()
                attempt++
                if (attempt > maxRetries) throw IOException(e.message, e)
                if (e.backoffMs > 0L) delay(e.backoffMs)
            } catch (e: IOException) {
                tmpFile.delete()
                onConcurrencyChanged?.invoke(concurrencyController.recordFailure(host, baseMaxConnections))
                attempt++
                if (attempt > maxRetries) throw e
                delay(HttpPolicy.jitteredBackoffMs(attempt - 1))
            }
        }
    }

    private suspend fun writePayload(
        bodyStream: InputStream,
        tmpFile: File,
        sliceRange: Pair<Long, Long>?,
        secretKey: SecretKeySpec?,
        ivBytes: ByteArray?,
    ): Long {
        if (sliceRange != null) {
            skipExact(bodyStream, sliceRange.first)
        }
        val limit = sliceRange?.second ?: Long.MAX_VALUE
        var totalRead = 0L
        val buf = ByteArray(BUFFER_BYTES)

        val rawOut = BufferedOutputStream(FileOutputStream(tmpFile), BUFFER_BYTES)
        val targetOut: OutputStream = if (secretKey != null && ivBytes != null) {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                init(Cipher.DECRYPT_MODE, secretKey, IvParameterSpec(ivBytes))
            }
            CipherOutputStream(rawOut, cipher)
        } else {
            rawOut
        }

        targetOut.use { out ->
            while (totalRead < limit) {
                currentCoroutineContext().ensureActive()
                val toRead = minOf(buf.size.toLong(), limit - totalRead).toInt()
                val n = bodyStream.read(buf, 0, toRead)
                if (n == -1) break
                out.write(buf, 0, n)
                totalRead += n
            }
            out.flush()
        }
        return totalRead
    }

    private suspend fun skipExact(stream: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val skipBuf = ByteArray(SKIP_BUFFER_BYTES)
        while (remaining > 0L) {
            currentCoroutineContext().ensureActive()
            val n = stream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
            if (n == -1) throw IOException("EOF while skipping to byterange offset")
            remaining -= n
        }
    }

    private class RetriableSegmentException(
        message: String,
        val backoffMs: Long,
    ) : IOException(message)

    companion object {
        private const val HTTP_OK = 200
        private const val BUFFER_BYTES = 32 * 1024
        private const val SKIP_BUFFER_BYTES = 8 * 1024
    }
}
// ANZ <--
