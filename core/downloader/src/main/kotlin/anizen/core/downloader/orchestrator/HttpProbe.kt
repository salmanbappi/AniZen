// ANZ -->
package anizen.core.downloader.orchestrator

import anizen.core.downloader.model.ProbeResult
import anizen.core.downloader.policy.HttpPolicy
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale

/**
 * Probes a remote URL via `HEAD` (with a `Range: bytes=0-0` fallback) to determine
 * `Accept-Ranges: bytes`, total `Content-Length`, `ETag`, and final redirected URL.
 */
class HttpProbe(
    private val client: OkHttpClient,
) {
    fun probe(url: String, headers: Headers): ProbeResult {
        val cleanHeaders = HttpPolicy.sanitizeHeaders(headers, forceIdentityEncoding = true)
        val headReq = Request.Builder()
            .url(url)
            .headers(cleanHeaders)
            .head()
            .build()

        runCatching {
            client.newCall(headReq).execute().use { res ->
                if (res.isSuccessful) {
                    val length = res.header("Content-Length")?.toLongOrNull() ?: -1L
                    val acceptRanges = res.header("Accept-Ranges")?.trim()?.lowercase(Locale.ROOT)
                    val supportsRange = acceptRanges == "bytes" && length > 0L
                    if (supportsRange || length > 0L) {
                        return ProbeResult(
                            supportsRange = supportsRange,
                            contentLength = length,
                            eTag = res.header("ETag"),
                            lastModified = res.header("Last-Modified"),
                            contentType = res.header("Content-Type"),
                            finalUrl = res.request.url.toString(),
                        )
                    }
                }
            }
        }

        val rangeReq = Request.Builder()
            .url(url)
            .headers(cleanHeaders)
            .header("Range", "bytes=0-0")
            .get()
            .build()

        return runCatching {
            client.newCall(rangeReq).execute().use { res ->
                val contentRange = res.header("Content-Range")
                val acceptRanges = res.header("Accept-Ranges")?.trim()?.lowercase(Locale.ROOT)
                val isPartial = res.code == HTTP_PARTIAL_CONTENT && !contentRange.isNullOrBlank()
                val length = when {
                    isPartial -> HttpPolicy.parseContentRangeTotal(contentRange)
                    res.isSuccessful -> res.header("Content-Length")?.toLongOrNull() ?: -1L
                    else -> -1L
                }
                ProbeResult(
                    supportsRange = isPartial || (res.isSuccessful && acceptRanges == "bytes" && length > 0L),
                    contentLength = length,
                    eTag = res.header("ETag"),
                    lastModified = res.header("Last-Modified"),
                    contentType = res.header("Content-Type"),
                    finalUrl = res.request.url.toString(),
                )
            }
        }.getOrElse {
            ProbeResult(
                supportsRange = false,
                contentLength = -1L,
                eTag = null,
                lastModified = null,
                contentType = null,
                finalUrl = url,
            )
        }
    }

    companion object {
        private const val HTTP_PARTIAL_CONTENT = 206
    }
}
// ANZ <--
