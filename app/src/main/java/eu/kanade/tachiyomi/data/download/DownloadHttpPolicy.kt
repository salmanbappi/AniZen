package eu.kanade.tachiyomi.data.download

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Headers
import okhttp3.Response
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * HTTP header merging, captive-portal/media-signature validation, per-source rate-limit
 * cooldown tracking, coalesced signed-URL refresh coordination, and HTTP Range probing.
 */
object DownloadHttpPolicy {

    private val STRIPPED_HEADERS = setOf(
        "sec-fetch-dest",
        "sec-fetch-mode",
        "sec-fetch-site",
        "sec-fetch-user",
        "x-requested-with",
    )

    private val HTML_PREFIXES = listOf(
        "<!doctype",
        "<html",
        "<head",
        "<body",
        "<script",
        "<title",
        "<svg",
    )

    private val CHALLENGE_MARKERS = listOf(
        "just a moment...",
        "cf-browser-verification",
        "cf-challenge",
        "enable javascript and cookies",
    )

    private val ISO_BMFF_BOXES = setOf(
        "ftyp",
        "moov",
        "moof",
        "styp",
        "sidx",
        "mdat",
        "free",
        "skip",
        "wide",
        "uuid",
    )

    private const val UTF8_BOM_0 = 0xEF.toByte()
    private const val UTF8_BOM_1 = 0xBB.toByte()
    private const val UTF8_BOM_2 = 0xBF.toByte()
    private const val UTF8_BOM_LEN = 3
    private const val ASCII_SPACE = 0x20
    private const val ASCII_PRINTABLE_MAX = 0x7E
    private const val ASCII_TAB = 0x09
    private const val ASCII_LF = 0x0A
    private const val ASCII_CR = 0x0D
    private const val MAX_TEXT_PROBE_BYTES = 512
    private const val MIN_MEDIA_SIGNATURE_BYTES = 4
    private const val ISO_BMFF_BOX_OFFSET = 4
    private const val ISO_BMFF_MIN_BYTES = 8
    private const val EBML_0 = 0x1A.toByte()
    private const val EBML_1 = 0x45.toByte()
    private const val EBML_2 = 0xDF.toByte()
    private const val EBML_3 = 0xA3.toByte()
    private const val TS_SYNC_BYTE = 0x47.toByte()
    private const val TS_PACKET_SIZE = 188
    private const val M2TS_SYNC_OFFSET = 4
    private const val M2TS_PACKET_SIZE = 192
    private const val FLV_0 = 0x46.toByte()
    private const val FLV_1 = 0x4C.toByte()
    private const val FLV_2 = 0x56.toByte()
    private const val FLV_VERSION = 0x01.toByte()
    private const val AVI_MIN_BYTES = 12
    private const val AVI_TYPE_OFFSET = 8
    private const val MPEG_PS_SYNC_2 = 0x01.toByte()
    private const val MPEG_PS_PACK = 0xBA.toByte()
    private const val MPEG_PS_SEQ = 0xB3.toByte()
    private const val ID3_0 = 0x49.toByte()
    private const val ID3_1 = 0x44.toByte()
    private const val ID3_2 = 0x33.toByte()
    private const val ADTS_SYNC_0 = 0xFF.toByte()
    private const val ADTS_MASK = 0xF6
    private const val ADTS_MATCH = 0xF0
    private const val BYTE_MASK = 0xFF
    private val EBML_MAGIC = byteArrayOf(EBML_0, EBML_1, EBML_2, EBML_3)
    private val FLV_MAGIC = byteArrayOf(FLV_0, FLV_1, FLV_2, FLV_VERSION)
    private val MPEG_PS_PACK_MAGIC = byteArrayOf(0.toByte(), 0.toByte(), MPEG_PS_SYNC_2, MPEG_PS_PACK)
    private val MPEG_PS_SEQ_MAGIC = byteArrayOf(0.toByte(), 0.toByte(), MPEG_PS_SYNC_2, MPEG_PS_SEQ)
    private val ID3_MAGIC = byteArrayOf(ID3_0, ID3_1, ID3_2)
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_NOT_FOUND = 404
    private const val HTTP_GONE = 410
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val HTTP_UNAVAILABLE_LEGAL = 451
    private const val HTTP_SERVICE_UNAVAILABLE = 503

    /**
     * Merges [sourceHeaders] and [videoHeaders] (case-insensitively giving precedence to
     * [videoHeaders]) and strips internal browser-only headers that cause CDN rejections.
     */
    fun mergeHeaders(sourceHeaders: Headers?, videoHeaders: Headers?): Headers {
        val builder = Headers.Builder()
        val videoNames = mutableSetOf<String>()
        if (videoHeaders != null) {
            for (i in 0 until videoHeaders.size) {
                videoNames.add(videoHeaders.name(i).lowercase(Locale.ROOT))
            }
        }
        if (sourceHeaders != null) {
            for (i in 0 until sourceHeaders.size) {
                val name = sourceHeaders.name(i)
                val lower = name.lowercase(Locale.ROOT)
                if (lower !in videoNames && lower !in STRIPPED_HEADERS) {
                    builder.add(name, sourceHeaders.value(i))
                }
            }
        }
        if (videoHeaders != null) {
            for (i in 0 until videoHeaders.size) {
                val name = videoHeaders.name(i)
                if (name.lowercase(Locale.ROOT) !in STRIPPED_HEADERS) {
                    builder.add(name, videoHeaders.value(i))
                }
            }
        }
        return builder.build()
    }

    /**
     * Merges [sourceHeaders] and [videoHeaders] and ensures a `User-Agent` header is present.
     */
    fun buildDownloadHeaders(
        sourceHeaders: Headers?,
        videoHeaders: Headers?,
        defaultUserAgent: String? = null,
    ): Headers {
        val merged = mergeHeaders(sourceHeaders, videoHeaders)
        if (!merged.get("User-Agent").isNullOrBlank() || defaultUserAgent.isNullOrBlank()) {
            return merged
        }
        return merged.newBuilder().add("User-Agent", defaultUserAgent).build()
    }

    /**
     * Returns `true` when [contentType] or [headBytes] indicates an HTML error/captive-portal page.
     */
    fun isLikelyHtml(contentType: String?, headBytes: ByteArray, length: Int = headBytes.size): Boolean {
        val mime = contentType?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()
        if (mime == "text/html" || mime == "application/xhtml+xml") {
            return true
        }
        val text = extractTrimmedAsciiPrefix(headBytes, length) ?: return false
        return HTML_PREFIXES.any { text.startsWith(it) } ||
            CHALLENGE_MARKERS.any { text.contains(it) }
    }

    /**
     * Returns `true` when a media response looks empty, HTML/captive-portal, JSON error,
     * or XML error payload rather than a binary video/audio stream.
     */
    fun isLikelyHtmlOrCorrupt(contentType: String?, headBytes: ByteArray, length: Int = headBytes.size): Boolean {
        if (length <= 0) return true
        val mime = contentType?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()
        if (mime == "text/html" || mime == "application/xhtml+xml" || mime == "application/json") {
            return true
        }
        if (isLikelyHtml(contentType, headBytes, length)) {
            return true
        }
        val text = extractTrimmedAsciiPrefix(headBytes, length) ?: return false
        val isXmlError = text.startsWith("<?xml") && text.contains("<error")
        val isJsonError = text.startsWith("{") && (text.contains("\"error\"") || text.contains("\"message\""))
        return isXmlError || isJsonError
    }

    /**
     * Checks [headBytes] for known video/audio container magic bytes (MP4/fMP4, MKV/WebM,
     * MPEG-TS/M2TS, FLV, AVI, OGG, MPEG-PS, ID3/ADTS/FLAC).
     */
    @Suppress("UNUSED_PARAMETER")
    fun hasValidMediaSignature(
        headBytes: ByteArray,
        length: Int = headBytes.size,
        expectedExtension: String? = null,
    ): Boolean {
        val len = min(length, headBytes.size)
        if (len < MIN_MEDIA_SIGNATURE_BYTES) return false
        if (isLikelyHtmlOrCorrupt(null, headBytes, len)) return false

        return isIsoBmff(headBytes, len) ||
            isEbml(headBytes, len) ||
            isMpegTs(headBytes, len) ||
            isSimpleContainer(headBytes, len)
    }

    /**
     * Validates that a subtitle payload is non-empty, not an HTML/JSON error page,
     * and carries recognizable subtitle cues/headers when text can be decoded.
     */
    fun isValidSubtitlePayload(
        contentType: String?,
        headBytes: ByteArray,
        length: Int = headBytes.size,
        extension: String? = null,
    ): Boolean {
        val len = min(length, headBytes.size)
        if (len <= 0) return false
        if (isLikelyHtml(contentType, headBytes, len)) return false
        val mime = contentType?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()
        if (mime == "application/json") return false

        val text = String(headBytes, 0, len, Charsets.UTF_8)
        val trimmed = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (trimmed.isEmpty()) return false
        val ext = extension?.lowercase(Locale.ROOT)
        return when (ext) {
            "ass", "ssa" -> text.contains("[Script Info]", ignoreCase = true) ||
                text.contains("Dialogue:", ignoreCase = true) ||
                text.contains("[V4", ignoreCase = true)
            "vtt" -> trimmed.startsWith("WEBVTT", ignoreCase = true) || text.contains("-->")
            "srt" -> text.contains("-->")
            else -> trimmed.startsWith("WEBVTT", ignoreCase = true) ||
                text.contains("[Script Info]", ignoreCase = true) ||
                text.contains("Dialogue:", ignoreCase = true) ||
                text.contains("-->")
        }
    }

    fun requiresUrlRefresh(statusCode: Int): Boolean {
        return statusCode == HTTP_UNAUTHORIZED ||
            statusCode == HTTP_FORBIDDEN ||
            statusCode == HTTP_GONE
    }

    fun isRateLimited(statusCode: Int): Boolean {
        return statusCode == HTTP_TOO_MANY_REQUESTS || statusCode == HTTP_SERVICE_UNAVAILABLE
    }

    fun isPermanentFailure(statusCode: Int): Boolean {
        return statusCode == HTTP_NOT_FOUND || statusCode == HTTP_UNAVAILABLE_LEGAL
    }

    private fun extractTrimmedAsciiPrefix(bytes: ByteArray, length: Int): String? {
        val len = min(length, bytes.size)
        if (len <= 0) return null
        var start = 0
        if (len >= UTF8_BOM_LEN &&
            bytes[0] == UTF8_BOM_0 &&
            bytes[1] == UTF8_BOM_1 &&
            bytes[2] == UTF8_BOM_2
        ) {
            start = UTF8_BOM_LEN
        }
        while (start < len && (bytes[start].toInt() and BYTE_MASK) <= ASCII_SPACE) {
            start++
        }
        if (start >= len) return null
        val sliceLen = min(len - start, MAX_TEXT_PROBE_BYTES)
        return String(bytes, start, sliceLen, Charsets.ISO_8859_1).lowercase(Locale.ROOT)
    }

    private fun isIsoBmff(bytes: ByteArray, len: Int): Boolean {
        if (len < ISO_BMFF_MIN_BYTES) return false
        val boxType = String(bytes, ISO_BMFF_BOX_OFFSET, MIN_MEDIA_SIGNATURE_BYTES, Charsets.US_ASCII)
        return boxType in ISO_BMFF_BOXES
    }

    private fun isEbml(bytes: ByteArray, len: Int): Boolean {
        return matchesPrefix(bytes, len, EBML_MAGIC)
    }

    private fun isMpegTs(bytes: ByteArray, len: Int): Boolean {
        if (bytes[0] == TS_SYNC_BYTE) {
            if (len > TS_PACKET_SIZE) {
                return bytes[TS_PACKET_SIZE] == TS_SYNC_BYTE
            }
            return !looksLikePlainText(bytes, len)
        }
        val m2tsSecondOffset = M2TS_SYNC_OFFSET + M2TS_PACKET_SIZE
        return len > m2tsSecondOffset &&
            bytes[M2TS_SYNC_OFFSET] == TS_SYNC_BYTE &&
            bytes[m2tsSecondOffset] == TS_SYNC_BYTE
    }

    private fun isSimpleContainer(bytes: ByteArray, len: Int): Boolean {
        if (matchesPrefix(bytes, len, FLV_MAGIC) || matchesPrefix(bytes, len, ID3_MAGIC)) {
            return true
        }
        if (matchesPrefix(bytes, len, MPEG_PS_PACK_MAGIC) || matchesPrefix(bytes, len, MPEG_PS_SEQ_MAGIC)) {
            return true
        }
        val isAdts = len >= MIN_MEDIA_SIGNATURE_BYTES &&
            bytes[0] == ADTS_SYNC_0 &&
            ((bytes[1].toInt() and ADTS_MASK) == ADTS_MATCH)
        if (isAdts) return true
        return isAviOrRiffMedia(bytes, len)
    }

    private fun isAviOrRiffMedia(bytes: ByteArray, len: Int): Boolean {
        val isAvi = len >= AVI_MIN_BYTES &&
            String(bytes, 0, MIN_MEDIA_SIGNATURE_BYTES, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, AVI_TYPE_OFFSET, MIN_MEDIA_SIGNATURE_BYTES, Charsets.US_ASCII) == "AVI "
        if (isAvi) return true
        val headFour = if (len >= MIN_MEDIA_SIGNATURE_BYTES) {
            String(bytes, 0, MIN_MEDIA_SIGNATURE_BYTES, Charsets.US_ASCII)
        } else {
            return false
        }
        return headFour == "OggS" || headFour == "fLaC"
    }

    private fun matchesPrefix(bytes: ByteArray, len: Int, prefix: ByteArray): Boolean {
        if (len < prefix.size) return false
        for (i in prefix.indices) {
            if (bytes[i] != prefix[i]) return false
        }
        return true
    }

    private fun looksLikePlainText(bytes: ByteArray, len: Int): Boolean {
        val probeLen = min(len, MAX_TEXT_PROBE_BYTES)
        for (i in 0 until probeLen) {
            val b = bytes[i].toInt() and BYTE_MASK
            val isAllowedWhitespace = b == ASCII_TAB || b == ASCII_LF || b == ASCII_CR
            val isPrintableAscii = b in ASCII_SPACE..ASCII_PRINTABLE_MAX
            if (!isAllowedWhitespace && !isPrintableAscii) {
                return false
            }
        }
        return true
    }
}

/**
 * Snapshot of an HTTP `HEAD` or `Range: bytes=0-0` probe describing byte-range capability
 * and cache validators for safe resume checks.
 */
data class RangeProbeResult(
    val supportsRange: Boolean,
    val contentLength: Long,
    val etag: String?,
    val lastModified: String?,
    val contentType: String?,
    val statusCode: Int,
) {
    /**
     * Returns an `If-Range` header value (`ETag` if strong, else `Last-Modified`).
     */
    fun ifRangeHeaderValue(): String? {
        return etag?.takeIf { it.isNotBlank() && !it.startsWith("W/") }
            ?: lastModified?.takeIf { it.isNotBlank() }
    }

    /**
     * Returns `true` if [response] validators are consistent with this probe (no remote file swap).
     */
    fun matchesValidator(response: Response): Boolean {
        val respEtag = response.header("ETag")
        if (!etag.isNullOrBlank() && !respEtag.isNullOrBlank()) {
            return etag == respEtag
        }
        val respModified = response.header("Last-Modified")
        if (!lastModified.isNullOrBlank() && !respModified.isNullOrBlank()) {
            return lastModified == respModified
        }
        return true
    }

    companion object {
        private const val HTTP_PARTIAL_CONTENT = 206

        fun fromHeadResponse(response: Response): RangeProbeResult {
            val acceptRanges = response.header("Accept-Ranges")?.trim()?.lowercase(Locale.ROOT)
            val length = if (response.isSuccessful) {
                response.header("Content-Length")?.toLongOrNull() ?: -1L
            } else {
                -1L
            }
            return RangeProbeResult(
                supportsRange = response.isSuccessful && acceptRanges == "bytes",
                contentLength = length,
                etag = response.header("ETag"),
                lastModified = response.header("Last-Modified"),
                contentType = response.header("Content-Type"),
                statusCode = response.code,
            )
        }

        fun fromRangeGetResponse(response: Response): RangeProbeResult {
            val contentRange = response.header("Content-Range")
            val acceptRanges = response.header("Accept-Ranges")?.trim()?.lowercase(Locale.ROOT)
            val isPartial = response.code == HTTP_PARTIAL_CONTENT && !contentRange.isNullOrBlank()
            val length = when {
                isPartial -> parseContentRangeTotal(contentRange)
                response.isSuccessful -> response.header("Content-Length")?.toLongOrNull() ?: -1L
                else -> -1L
            }
            return RangeProbeResult(
                supportsRange = isPartial || (response.isSuccessful && acceptRanges == "bytes"),
                contentLength = length,
                etag = response.header("ETag"),
                lastModified = response.header("Last-Modified"),
                contentType = response.header("Content-Type"),
                statusCode = response.code,
            )
        }

        fun parseContentRangeTotal(contentRange: String?): Long {
            if (contentRange.isNullOrBlank()) return -1L
            val totalPart = contentRange.substringAfterLast('/', "").trim()
            return if (totalPart == "*" || totalPart.isEmpty()) -1L else totalPart.toLongOrNull() ?: -1L
        }
    }
}

/**
 * Tracks per-source and per-host HTTP `429`/`503` `Retry-After` cooldowns so concurrent
 * episode jobs and chunks back off together rather than hammering rate-limited hosts.
 */
open class SourceCooldownRegistry {

    private val cooldownUntilByKey = ConcurrentHashMap<String, Long>()
    private val epochByKey = ConcurrentHashMap<String, Int>()

    // ANZ -->
    /**
     * Parses an HTTP `Retry-After` header (integer seconds or HTTP-date) without clamping, so
     * callers can fail fast on long IP bans (e.g. `Retry-After: 3600`).
     */
    fun parseRawRetryAfterMs(retryAfterHeader: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        val raw = retryAfterHeader?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { seconds ->
            return (seconds * MILLIS_PER_SECOND).coerceAtLeast(0L)
        }
        val rfc1123Instant = runCatching {
            ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull()
        val parsedMs = rfc1123Instant ?: parseLegacyHttpDateMs(raw) ?: return null
        return (parsedMs - nowMs).coerceAtLeast(0L)
    }

    /**
     * Parses an HTTP `Retry-After` header (integer seconds or HTTP-date) into delay milliseconds.
     */
    fun parseRetryAfterMs(retryAfterHeader: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        return parseRawRetryAfterMs(retryAfterHeader, nowMs)?.coerceIn(0L, MAX_RETRY_AFTER_MS)
    }
    // ANZ <--

    /**
     * Records a `429`/`503` rate-limit signal for [sourceKey] (and optionally [host]) and
     * returns the resulting cooldown deadline in epoch milliseconds.
     */
    fun recordRateLimit(
        sourceKey: String,
        host: String? = null,
        retryAfterHeader: String? = null,
        defaultCooldownMs: Long = DEFAULT_COOLDOWN_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        // ANZ -->
        if (isLoopbackHost(host)) return nowMs
        // ANZ <--
        val delayMs = (parseRetryAfterMs(retryAfterHeader, nowMs) ?: defaultCooldownMs)
            .coerceIn(MIN_COOLDOWN_MS, MAX_RETRY_AFTER_MS)
        val targetUntil = nowMs + delayMs
        applyCooldown(sourceKey, targetUntil)
        if (!host.isNullOrBlank()) {
            applyCooldown(hostKey(host), targetUntil)
        }
        return targetUntil
    }

    fun cooldownUntilMs(sourceKey: String, host: String? = null): Long {
        val sourceUntil = cooldownUntilByKey[sourceKey] ?: 0L
        val hostUntil = if (!host.isNullOrBlank()) cooldownUntilByKey[hostKey(host)] ?: 0L else 0L
        return max(sourceUntil, hostUntil)
    }

    fun remainingCooldownMs(
        sourceKey: String,
        host: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        // ANZ -->
        if (isLoopbackHost(host)) return 0L
        // ANZ <--
        val until = cooldownUntilMs(sourceKey, host)
        return (until - nowMs).coerceAtLeast(0L)
    }

    fun currentEpoch(sourceKey: String): Int {
        return epochByKey[sourceKey] ?: 0
    }

    suspend fun awaitCooldownIfNeeded(sourceKey: String, host: String? = null) {
        // ANZ -->
        if (isLoopbackHost(host)) return
        // ANZ <--
        val remaining = remainingCooldownMs(sourceKey, host)
        if (remaining > 0L) {
            // ANZ -->
            // Add wakeup jitter so concurrent workers do not stampede the host at the same ms.
            val jitterMs = Random.nextLong(0L, COOLDOWN_WAKEUP_JITTER_MS + 1L)
            delay(remaining + jitterMs)
            // ANZ <--
        }
    }

    fun jitteredBackoffMs(
        attempt: Int,
        baseDelayMs: Long = DEFAULT_BACKOFF_BASE_MS,
        maxDelayMs: Long = DEFAULT_BACKOFF_MAX_MS,
    ): Long {
        val safeAttempt = attempt.coerceIn(0, MAX_BACKOFF_SHIFT)
        val exp = (baseDelayMs shl safeAttempt).coerceAtMost(maxDelayMs)
        val minWait = (exp / 2L).coerceAtLeast(1L)
        val span = (exp - minWait).coerceAtLeast(1L)
        return minWait + Random.nextLong(span + 1L)
    }

    fun clear(sourceKey: String, host: String? = null) {
        cooldownUntilByKey.remove(sourceKey)
        epochByKey.remove(sourceKey)
        if (!host.isNullOrBlank()) {
            val hk = hostKey(host)
            cooldownUntilByKey.remove(hk)
            epochByKey.remove(hk)
        }
    }

    private fun applyCooldown(key: String, targetUntil: Long) {
        var updated = false
        cooldownUntilByKey.compute(key) { _, existing ->
            val current = existing ?: 0L
            if (targetUntil > current) {
                updated = true
                targetUntil
            } else {
                current
            }
        }
        if (updated) {
            epochByKey.compute(key) { _, cur -> (cur ?: 0) + 1 }
        }
    }

    private fun parseLegacyHttpDateMs(value: String): Long? {
        for (pattern in LEGACY_DATE_PATTERNS) {
            val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val pos = ParsePosition(0)
            val parsed = fmt.parse(value, pos)
            if (parsed != null && pos.index == value.length) {
                return parsed.time
            }
        }
        return null
    }

    private fun hostKey(host: String): String = "host:${host.lowercase(Locale.ROOT)}"

    // ANZ -->
    private fun isLoopbackHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val normalized = host.lowercase(Locale.ROOT)
        return normalized == "127.0.0.1" || normalized == "localhost" || normalized == "::1" || normalized == "[::1]"
    }
    // ANZ <--

    companion object {
        val shared = SourceCooldownRegistry()

        const val DEFAULT_COOLDOWN_MS = 2_000L
        const val MIN_COOLDOWN_MS = 250L
        const val MAX_RETRY_AFTER_MS = 120_000L

        // ANZ -->
        const val COOLDOWN_WAKEUP_JITTER_MS = 8_000L
        const val MAX_BLOCKING_RETRY_AFTER_MS = 300_000L

        // ANZ <--
        const val DEFAULT_BACKOFF_BASE_MS = 500L
        const val DEFAULT_BACKOFF_MAX_MS = 15_000L
        private const val MILLIS_PER_SECOND = 1_000L
        private const val MAX_BACKOFF_SHIFT = 10

        private val LEGACY_DATE_PATTERNS = listOf(
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy",
        )
    }
}

sealed interface UrlRefreshResult<out T> {
    data class Refreshed<T>(val newEpoch: Int, val value: T) : UrlRefreshResult<T>
    data class AlreadyRefreshed<T>(val newEpoch: Int, val value: T) : UrlRefreshResult<T>
    data object LimitExceeded : UrlRefreshResult<Nothing>
}

/**
 * Coalesces concurrent `401`/`403`/`410` signed-URL re-resolution calls per `(episodeId, urlEpoch)`
 * so sibling chunk/segment workers reuse the newly resolved target instead of stampeding the source.
 */
class UrlRefreshCoordinator<T>(
    private val maxRefreshesPerEpisode: Int = DEFAULT_MAX_REFRESHES,
) {
    private class EpisodeState<T> {
        val mutex = Mutex()
        var currentEpoch: Int = 0
        var refreshCount: Int = 0
        var lastValue: T? = null
    }

    private val states = ConcurrentHashMap<Long, EpisodeState<T>>()

    suspend fun refreshIfNeeded(
        episodeId: Long,
        failedEpoch: Int,
        maxRefreshes: Int = maxRefreshesPerEpisode,
        resolver: suspend () -> T,
    ): UrlRefreshResult<T> {
        val state = states.computeIfAbsent(episodeId) { EpisodeState() }
        return state.mutex.withLock {
            val cached = state.lastValue
            if (state.currentEpoch > failedEpoch && cached != null) {
                return@withLock UrlRefreshResult.AlreadyRefreshed(state.currentEpoch, cached)
            }
            if (state.refreshCount >= maxRefreshes) {
                return@withLock UrlRefreshResult.LimitExceeded
            }
            val resolved = resolver()
            val nextEpoch = max(state.currentEpoch, failedEpoch) + 1
            state.currentEpoch = nextEpoch
            state.refreshCount += 1
            state.lastValue = resolved
            UrlRefreshResult.Refreshed(nextEpoch, resolved)
        }
    }

    fun currentEpoch(episodeId: Long): Int = states[episodeId]?.currentEpoch ?: 0

    fun refreshCount(episodeId: Long): Int = states[episodeId]?.refreshCount ?: 0

    fun seedEpoch(episodeId: Long, epoch: Int) {
        val state = states.computeIfAbsent(episodeId) { EpisodeState() }
        state.currentEpoch = max(state.currentEpoch, epoch)
    }

    fun reset(episodeId: Long) {
        states.remove(episodeId)
    }

    companion object {
        const val DEFAULT_MAX_REFRESHES = 5
    }
}

/**
 * Coroutine-friendly token-bucket rate limiter backed by [Mutex] and `System.nanoTime()`.
 * Provides a zero-allocation no-op fast path when [bytesPerSecondProvider] returns `<= 0L`.
 */
class EpisodeRateLimiter(
    private val bytesPerSecondProvider: () -> Long,
) {
    private val mutex = Mutex()
    private var initialized: Boolean = false
    private var lastRefillNs: Long = 0L
    private var availableTokens: Double = 0.0

    suspend fun acquire(bytes: Int) {
        if (bytes <= 0) return
        if (bytesPerSecondProvider() <= 0L) return

        var waitMs = 0L
        mutex.withLock {
            val currentRate = bytesPerSecondProvider()
            if (currentRate <= 0L) {
                initialized = false
                availableTokens = 0.0
                return
            }
            val nowNs = System.nanoTime()
            val burst = max(currentRate * BURST_SECONDS, MIN_BURST_BYTES).toDouble()
            if (!initialized) {
                initialized = true
                lastRefillNs = nowNs
                availableTokens = min(burst, INITIAL_BURST_BYTES.toDouble())
            } else {
                val elapsedNs = (nowNs - lastRefillNs).coerceAtLeast(0L)
                lastRefillNs = nowNs
                val refill = elapsedNs.toDouble() * currentRate.toDouble() / NANOS_PER_SECOND_DOUBLE
                availableTokens = min(burst, availableTokens + refill)
            }

            availableTokens -= bytes.toDouble()
            if (availableTokens < 0.0) {
                val deficitBytes = -availableTokens
                waitMs = ceil(deficitBytes * MILLIS_PER_SECOND_DOUBLE / currentRate.toDouble()).toLong()
            }
        }
        if (waitMs > 0L) {
            delay(waitMs)
        }
    }

    private companion object {
        private const val BURST_SECONDS = 2L
        private const val MIN_BURST_BYTES = 256L * 1024L
        private const val INITIAL_BURST_BYTES = 64L * 1024L
        private const val NANOS_PER_SECOND_DOUBLE = 1_000_000_000.0
        private const val MILLIS_PER_SECOND_DOUBLE = 1_000.0
    }
}
