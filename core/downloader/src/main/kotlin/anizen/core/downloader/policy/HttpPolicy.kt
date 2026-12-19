// ANZ -->
package anizen.core.downloader.policy

import okhttp3.Headers
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.random.Random

data class ContentRangeSpan(
    val start: Long,
    val end: Long,
    val total: Long,
)

/**
 * Shared HTTP header hygiene, RFC 9110 Content-Range parsing, status classification,
 * and jittered exponential backoff policy.
 */
object HttpPolicy {

    private const val HTTP_OK = 200
    private const val HTTP_PARTIAL_CONTENT = 206
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_GONE = 410
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val HTTP_UNAVAILABLE_LEGAL = 451
    private const val HTTP_BANDWIDTH_LIMIT = 509
    private const val HTTP_SERVICE_UNAVAILABLE = 503
    private const val BASE_BACKOFF_MS = 500L
    private const val MAX_BACKOFF_MS = 15_000L
    private const val MAX_RETRY_AFTER_MS = 60_000L
    private const val MILLIS_PER_SECOND = 1000L

    private val STRIPPED_HEADERS = setOf(
        "sec-fetch-dest",
        "sec-fetch-mode",
        "sec-fetch-site",
        "sec-fetch-user",
        "x-requested-with",
    )

    private val CONTENT_RANGE_REGEX = Regex(
        """^bytes\s+(\d+)-(\d+)/(\d+|\*)$""",
        RegexOption.IGNORE_CASE,
    )

    fun sanitizeHeaders(headers: Headers, forceIdentityEncoding: Boolean = true): Headers {
        val builder = Headers.Builder()
        var hasAcceptEncoding = false
        for (i in 0 until headers.size) {
            val name = headers.name(i)
            val lower = name.lowercase(Locale.ROOT)
            if (lower in STRIPPED_HEADERS) continue
            if (lower == "accept-encoding") {
                hasAcceptEncoding = true
                if (forceIdentityEncoding) continue
            }
            builder.add(name, headers.value(i))
        }
        if (forceIdentityEncoding || !hasAcceptEncoding) {
            builder["Accept-Encoding"] = "identity"
        }
        return builder.build()
    }

    fun parseContentRange(header: String?): ContentRangeSpan? {
        val raw = header?.trim() ?: return null
        val match = CONTENT_RANGE_REGEX.matchEntire(raw) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val end = match.groupValues[2].toLongOrNull() ?: return null
        val total = if (match.groupValues[3] == "*") -1L else match.groupValues[3].toLongOrNull() ?: -1L
        if (end < start) return null
        return ContentRangeSpan(start = start, end = end, total = total)
    }

    fun parseContentRangeTotal(header: String?): Long {
        return parseContentRange(header)?.total ?: -1L
    }

    /**
     * Verifies whether a byterange transfer that returned fewer bytes than [expectedLength]
     * cleanly reached EOF per RFC 9110 (e.g., server-clamped final segment).
     */
    fun isByterangeSatisfiedAtEof(
        responseCode: Int,
        contentRangeHeader: String?,
        contentLength: Long,
        expectedStart: Long,
        rawRead: Long,
    ): Boolean {
        if (rawRead <= 0L) return false
        return when (responseCode) {
            HTTP_PARTIAL_CONTENT -> {
                if (contentLength > 0L && rawRead != contentLength) return false
                val span = parseContentRange(contentRangeHeader)
                if (span == null) {
                    contentLength > 0L && rawRead == contentLength
                } else {
                    span.start == expectedStart &&
                        rawRead == (span.end - span.start + 1L) &&
                        span.total > 0L &&
                        span.end + 1L == span.total
                }
            }
            HTTP_OK -> contentLength > 0L && expectedStart + rawRead == contentLength
            else -> false
        }
    }

    fun requiresUrlRefresh(statusCode: Int): Boolean {
        return statusCode == HTTP_UNAUTHORIZED ||
            statusCode == HTTP_FORBIDDEN ||
            statusCode == HTTP_GONE
    }

    fun isRateLimited(statusCode: Int): Boolean {
        return statusCode == HTTP_TOO_MANY_REQUESTS ||
            statusCode == HTTP_SERVICE_UNAVAILABLE ||
            statusCode == HTTP_BANDWIDTH_LIMIT
    }

    fun isRetriableNotFound(statusCode: Int): Boolean = statusCode == HTTP_NOT_FOUND

    fun isPermanentFailure(statusCode: Int): Boolean = statusCode == HTTP_UNAVAILABLE_LEGAL

    fun isFatalStorageError(error: Throwable): Boolean {
        if (error is java.io.FileNotFoundException) return true
        val msg = error.message?.lowercase(Locale.ROOT) ?: return false
        return msg.contains("permission denied") ||
            msg.contains("read-only file system") ||
            msg.contains("read only file system") ||
            msg.contains("readonly file system") ||
            msg.contains("no space left") ||
            msg.contains("enospc")
    }

    fun parseRetryAfterMs(retryAfterHeader: String?): Long? {
        val seconds = retryAfterHeader?.trim()?.toLongOrNull() ?: return null
        return TimeUnit.SECONDS.toMillis(seconds).coerceIn(0L, MAX_RETRY_AFTER_MS)
    }

    fun jitteredBackoffMs(attempt: Int): Long {
        val shift = attempt.coerceIn(0, 6)
        val exponential = min(BASE_BACKOFF_MS shl shift, MAX_BACKOFF_MS)
        val jitter = Random.nextLong(0L, (exponential / 2L).coerceAtLeast(1L))
        return (exponential / 2L + jitter).coerceAtLeast(BASE_BACKOFF_MS)
    }
}
// ANZ <--
