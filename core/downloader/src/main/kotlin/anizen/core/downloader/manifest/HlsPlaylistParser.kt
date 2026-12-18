// ANZ -->
package anizen.core.downloader.manifest

import java.net.URI
import java.nio.ByteBuffer
import java.util.Locale

sealed interface HlsPlaylist {
    val playlistUrl: String
}

data class HlsMasterPlaylist(
    override val playlistUrl: String,
    val variants: List<HlsVariant>,
    val mediaRenditions: List<HlsMediaRendition>,
) : HlsPlaylist {

    fun rankVariants(preferredResolution: Int? = null): List<HlsVariant> {
        return variants.sortedWith(
            compareByDescending<HlsVariant> { variant ->
                resolutionPreferenceScore(variant.height, preferredResolution)
            }
                .thenByDescending { it.height ?: 0 }
                .thenByDescending { it.bandwidth }
                .thenByDescending { it.averageBandwidth ?: 0L }
                .thenByDescending { codecRank(it.codecs) },
        )
    }

    fun selectBestVariant(preferredResolution: Int? = null): HlsVariant? {
        return rankVariants(preferredResolution).firstOrNull()
    }

    fun selectAudioRendition(
        variant: HlsVariant,
        preferredLanguages: List<String> = emptyList(),
    ): HlsMediaRendition? {
        val groupId = variant.audioGroupId ?: return null
        val candidates = mediaRenditions.filter {
            it.type == HlsMediaType.AUDIO && it.groupId == groupId && !it.uri.isNullOrBlank()
        }
        if (candidates.isEmpty()) return null
        return findPreferredRendition(candidates, preferredLanguages)
            ?: candidates.firstOrNull { it.isDefault }
            ?: candidates.firstOrNull { it.autoSelect }
            ?: candidates.first()
    }

    fun selectSubtitleRenditions(
        variant: HlsVariant,
        preferredLanguages: List<String> = emptyList(),
    ): List<HlsMediaRendition> {
        val groupId = variant.subtitlesGroupId ?: return emptyList()
        val candidates = mediaRenditions.filter {
            it.type == HlsMediaType.SUBTITLES && it.groupId == groupId && !it.uri.isNullOrBlank()
        }
        if (preferredLanguages.isEmpty()) return candidates
        val normalizedPrefs = preferredLanguages.map { it.trim().lowercase(Locale.ROOT) }
        return candidates.sortedBy { rendition ->
            val lang = rendition.language?.lowercase(Locale.ROOT).orEmpty()
            val idx = normalizedPrefs.indexOfFirst { pref -> lang == pref || lang.startsWith("$pref-") }
            if (idx >= 0) idx else Int.MAX_VALUE
        }
    }

    private fun findPreferredRendition(
        candidates: List<HlsMediaRendition>,
        preferredLanguages: List<String>,
    ): HlsMediaRendition? {
        for (pref in preferredLanguages) {
            val normalized = pref.trim().lowercase(Locale.ROOT)
            if (normalized.isEmpty()) continue
            val match = candidates.firstOrNull { rendition ->
                val lang = rendition.language?.lowercase(Locale.ROOT).orEmpty()
                val name = rendition.name.lowercase(Locale.ROOT)
                lang == normalized || lang.startsWith("$normalized-") || name == normalized
            }
            if (match != null) return match
        }
        return null
    }

    private fun resolutionPreferenceScore(height: Int?, preferredResolution: Int?): Int {
        if (preferredResolution == null || preferredResolution <= 0) return 0
        if (height == null || height <= 0) return RESOLUTION_SCORE_UNKNOWN
        return when {
            height == preferredResolution -> RESOLUTION_SCORE_EXACT
            height > preferredResolution -> RESOLUTION_SCORE_HIGHER_BASE - (height - preferredResolution)
            else -> RESOLUTION_SCORE_LOWER_BASE + height
        }
    }

    private fun codecRank(codecs: String?): Int {
        val lower = codecs?.lowercase(Locale.ROOT).orEmpty()
        return when {
            lower.contains("av01") -> CODEC_SCORE_AV1
            lower.contains("hvc1") || lower.contains("hev1") -> CODEC_SCORE_HEVC
            lower.contains("avc1") -> CODEC_SCORE_AVC
            else -> 0
        }
    }

    private companion object {
        private const val RESOLUTION_SCORE_EXACT = 1_000_000
        private const val RESOLUTION_SCORE_HIGHER_BASE = 500_000
        private const val RESOLUTION_SCORE_LOWER_BASE = 100_000
        private const val RESOLUTION_SCORE_UNKNOWN = -100_000
        private const val CODEC_SCORE_AV1 = 3
        private const val CODEC_SCORE_HEVC = 2
        private const val CODEC_SCORE_AVC = 1
    }
}

data class HlsVariant(
    val uri: String,
    val bandwidth: Long,
    val averageBandwidth: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val codecs: String? = null,
    val frameRate: Double? = null,
    val audioGroupId: String? = null,
    val subtitlesGroupId: String? = null,
)

enum class HlsMediaType {
    AUDIO,
    SUBTITLES,
    VIDEO,
    CLOSED_CAPTIONS,
    UNKNOWN,
}

data class HlsMediaRendition(
    val type: HlsMediaType,
    val groupId: String,
    val name: String,
    val language: String? = null,
    val uri: String? = null,
    val isDefault: Boolean = false,
    val autoSelect: Boolean = false,
    val forced: Boolean = false,
    val channels: String? = null,
)

data class HlsByteRange(
    val length: Long,
    val offset: Long,
) {
    val endInclusive: Long
        get() = offset + length - 1L

    fun toHttpRangeHeader(): String = "bytes=$offset-$endInclusive"
}

data class HlsInitSegment(
    val uri: String,
    val byteRange: HlsByteRange? = null,
)

enum class HlsKeyMethod {
    NONE,
    AES_128,
    SAMPLE_AES,
    SAMPLE_AES_CTR,
    UNKNOWN,
}

data class HlsEncryptionKey(
    val method: HlsKeyMethod,
    val uri: String? = null,
    val explicitIvHex: String? = null,
    val keyFormat: String? = null,
    val keyFormatVersions: String? = null,
) {
    fun resolveIv(mediaSequence: Long, segmentIndex: Int): ByteArray {
        val hex = explicitIvHex?.removePrefix("0x")?.removePrefix("0X")
        if (!hex.isNullOrBlank()) {
            return parseHexIv(hex)
        }
        val seqNum = mediaSequence + segmentIndex.toLong()
        return ByteBuffer.allocate(AES_BLOCK_BYTES).putLong(IV_SEQ_OFFSET, seqNum).array()
    }

    private fun parseHexIv(rawHex: String): ByteArray {
        val padded = rawHex.padStart(AES_HEX_CHARS, '0').takeLast(AES_HEX_CHARS)
        val out = ByteArray(AES_BLOCK_BYTES)
        for (i in 0 until AES_BLOCK_BYTES) {
            val idx = i * 2
            out[i] = padded.substring(idx, idx + 2).toInt(HEX_RADIX).toByte()
        }
        return out
    }

    private companion object {
        private const val AES_BLOCK_BYTES = 16
        private const val AES_HEX_CHARS = 32
        private const val IV_SEQ_OFFSET = 8
        private const val HEX_RADIX = 16
    }
}

data class HlsSegment(
    val index: Int,
    val uri: String,
    val durationSeconds: Double,
    val title: String? = null,
    val byteRange: HlsByteRange? = null,
    val initSegment: HlsInitSegment? = null,
    val key: HlsEncryptionKey? = null,
    val discontinuityBefore: Boolean = false,
)

data class HlsMediaPlaylist(
    override val playlistUrl: String,
    val mediaSequence: Long,
    val targetDurationSeconds: Int,
    val isEndList: Boolean,
    val playlistType: String? = null,
    val segments: List<HlsSegment>,
    val hasDiscontinuity: Boolean = false,
    val hasUnsupportedEncryption: Boolean = false,
) : HlsPlaylist {

    val initSegments: List<HlsInitSegment>
        get() = segments.mapNotNull { it.initSegment }.distinct()

    val hasFmp4Init: Boolean
        get() = segments.any { it.initSegment != null }

    val totalDurationSeconds: Double
        get() = segments.sumOf { it.durationSeconds }
}

/**
 * RFC 8216 M3U8 parser supporting master variant ranking, `#EXT-X-MEDIA` audio/subtitle
 * groups, `#EXT-X-MAP` fMP4 init segments, per-segment `#EXT-X-KEY` rotation with explicit
 * `IV=0x...` or media-sequence fallback, `#EXT-X-BYTERANGE`, and `#EXT-X-DISCONTINUITY`.
 */
object HlsPlaylistParser {

    fun isHlsPlaylist(content: String): Boolean {
        return content.lineSequence().any { it.trimStart().startsWith("#EXTM3U") }
    }

    fun parse(playlistUrl: String, content: String): HlsPlaylist {
        val lines = content.lines()
        if (lines.none { it.trimStart('\uFEFF', ' ', '\t').startsWith("#EXTM3U") }) {
            throw IllegalArgumentException("Not a valid M3U8 playlist: missing #EXTM3U header")
        }
        val isMaster = lines.any { line ->
            val trimmed = line.trim()
            trimmed.startsWith("#EXT-X-STREAM-INF:") || trimmed.startsWith("#EXT-X-MEDIA:")
        } &&
            lines.none { it.trim().startsWith("#EXTINF:") }

        return if (isMaster) {
            parseMaster(playlistUrl, lines)
        } else {
            parseMedia(playlistUrl, lines)
        }
    }

    fun resolveUrl(baseUrl: String, entry: String): String {
        val trimmed = entry.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        return runCatching {
            URI(baseUrl).resolve(trimmed).toString()
        }.getOrElse {
            val basePrefix = baseUrl.substringBefore('?').substringBeforeLast('/')
            "$basePrefix/${trimmed.trimStart('/')}"
        }
    }

    private fun parseMaster(playlistUrl: String, lines: List<String>): HlsMasterPlaylist {
        val variants = mutableListOf<HlsVariant>()
        val mediaRenditions = mutableListOf<HlsMediaRendition>()
        var pendingAttrs: Map<String, String>? = null

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MEDIA:") -> {
                    val attrs = parseAttributes(line.substringAfter("#EXT-X-MEDIA:"))
                    parseMediaRendition(playlistUrl, attrs)?.let { mediaRenditions.add(it) }
                }
                line.startsWith("#EXT-X-STREAM-INF:") -> {
                    pendingAttrs = parseAttributes(line.substringAfter("#EXT-X-STREAM-INF:"))
                }
                !line.startsWith("#") -> {
                    val attrs = pendingAttrs
                    if (attrs != null) {
                        val uri = resolveUrl(playlistUrl, line)
                        variants.add(buildVariant(uri, attrs))
                        pendingAttrs = null
                    }
                }
            }
        }
        return HlsMasterPlaylist(
            playlistUrl = playlistUrl,
            variants = variants,
            mediaRenditions = mediaRenditions,
        )
    }

    private fun buildVariant(uri: String, attrs: Map<String, String>): HlsVariant {
        val resParts = attrs["RESOLUTION"]?.lowercase(Locale.ROOT)?.split('x')
        val width = resParts?.getOrNull(0)?.toIntOrNull()
        val height = resParts?.getOrNull(1)?.toIntOrNull()
        return HlsVariant(
            uri = uri,
            bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0L,
            averageBandwidth = attrs["AVERAGE-BANDWIDTH"]?.toLongOrNull(),
            width = width,
            height = height,
            codecs = attrs["CODECS"],
            frameRate = attrs["FRAME-RATE"]?.toDoubleOrNull(),
            audioGroupId = attrs["AUDIO"],
            subtitlesGroupId = attrs["SUBTITLES"],
        )
    }

    private fun parseMediaRendition(playlistUrl: String, attrs: Map<String, String>): HlsMediaRendition? {
        val groupId = attrs["GROUP-ID"] ?: return null
        val name = attrs["NAME"] ?: groupId
        val type = when (attrs["TYPE"]?.uppercase(Locale.ROOT)) {
            "AUDIO" -> HlsMediaType.AUDIO
            "SUBTITLES" -> HlsMediaType.SUBTITLES
            "VIDEO" -> HlsMediaType.VIDEO
            "CLOSED-CAPTIONS" -> HlsMediaType.CLOSED_CAPTIONS
            else -> HlsMediaType.UNKNOWN
        }
        val uri = attrs["URI"]?.takeIf { it.isNotBlank() }?.let { resolveUrl(playlistUrl, it) }
        return HlsMediaRendition(
            type = type,
            groupId = groupId,
            name = name,
            language = attrs["LANGUAGE"],
            uri = uri,
            isDefault = attrs["DEFAULT"].equals("YES", ignoreCase = true),
            autoSelect = attrs["AUTOSELECT"].equals("YES", ignoreCase = true),
            forced = attrs["FORCED"].equals("YES", ignoreCase = true),
            channels = attrs["CHANNELS"],
        )
    }

    private fun parseMedia(playlistUrl: String, lines: List<String>): HlsMediaPlaylist {
        var mediaSequence = 0L
        var targetDuration = 0
        var isEndList = false
        var playlistType: String? = null
        var currentKey: HlsEncryptionKey? = null
        var currentInit: HlsInitSegment? = null
        var pendingDuration = 0.0
        var pendingTitle: String? = null
        var pendingByteRangeRaw: String? = null
        var pendingDiscontinuity = false
        var hasDiscontinuity = false
        var hasUnsupportedEncryption = false

        val segments = mutableListOf<HlsSegment>()
        val lastByteEndByUri = mutableMapOf<String, Long>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-TARGETDURATION:") -> {
                    targetDuration = line.substringAfter(':').trim().toIntOrNull() ?: 0
                }
                line.startsWith("#EXT-X-PLAYLIST-TYPE:") -> {
                    playlistType = line.substringAfter(':').trim()
                }
                line == "#EXT-X-ENDLIST" -> {
                    isEndList = true
                }
                line == "#EXT-X-DISCONTINUITY" -> {
                    pendingDiscontinuity = true
                    hasDiscontinuity = true
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    currentInit = parseInitMap(playlistUrl, line.substringAfter("#EXT-X-MAP:"))
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    currentKey = parseEncryptionKey(playlistUrl, line.substringAfter("#EXT-X-KEY:"))
                    if (currentKey != null &&
                        currentKey.method != HlsKeyMethod.AES_128 &&
                        currentKey.method != HlsKeyMethod.NONE
                    ) {
                        hasUnsupportedEncryption = true
                    }
                    if (currentKey?.method == HlsKeyMethod.NONE) {
                        currentKey = null
                    }
                }
                line.startsWith("#EXT-X-BYTERANGE:") -> {
                    pendingByteRangeRaw = line.substringAfter(':').trim()
                }
                line.startsWith("#EXTINF:") -> {
                    val info = line.substringAfter("#EXTINF:")
                    pendingDuration = info.substringBefore(',').trim().toDoubleOrNull() ?: 0.0
                    pendingTitle = info.substringAfter(',', "").trim().takeIf { it.isNotEmpty() }
                }
                !line.startsWith("#") -> {
                    val segUri = resolveUrl(playlistUrl, line)
                    val byteRange = pendingByteRangeRaw?.let { raw ->
                        val prevEnd = lastByteEndByUri[segUri] ?: 0L
                        parseByteRange(raw, prevEnd)?.also { parsed ->
                            lastByteEndByUri[segUri] = parsed.offset + parsed.length
                        }
                    }
                    segments.add(
                        HlsSegment(
                            index = segments.size,
                            uri = segUri,
                            durationSeconds = pendingDuration,
                            title = pendingTitle,
                            byteRange = byteRange,
                            initSegment = currentInit,
                            key = currentKey,
                            discontinuityBefore = pendingDiscontinuity,
                        ),
                    )
                    pendingDuration = 0.0
                    pendingTitle = null
                    pendingByteRangeRaw = null
                    pendingDiscontinuity = false
                }
            }
        }

        return HlsMediaPlaylist(
            playlistUrl = playlistUrl,
            mediaSequence = mediaSequence,
            targetDurationSeconds = targetDuration,
            isEndList = isEndList,
            playlistType = playlistType,
            segments = segments,
            hasDiscontinuity = hasDiscontinuity,
            hasUnsupportedEncryption = hasUnsupportedEncryption,
        )
    }

    private fun parseInitMap(playlistUrl: String, attrString: String): HlsInitSegment? {
        val attrs = parseAttributes(attrString)
        val rawUri = attrs["URI"]?.takeIf { it.isNotBlank() } ?: return null
        val byteRange = attrs["BYTERANGE"]?.let { parseByteRange(it, 0L) }
        return HlsInitSegment(uri = resolveUrl(playlistUrl, rawUri), byteRange = byteRange)
    }

    private fun parseEncryptionKey(playlistUrl: String, attrString: String): HlsEncryptionKey? {
        val attrs = parseAttributes(attrString)
        val methodStr = attrs["METHOD"]?.uppercase(Locale.ROOT) ?: return null
        val method = when (methodStr) {
            "NONE" -> HlsKeyMethod.NONE
            "AES-128" -> HlsKeyMethod.AES_128
            "SAMPLE-AES" -> HlsKeyMethod.SAMPLE_AES
            "SAMPLE-AES-CTR" -> HlsKeyMethod.SAMPLE_AES_CTR
            else -> HlsKeyMethod.UNKNOWN
        }
        val uri = attrs["URI"]?.takeIf { it.isNotBlank() }?.let { resolveUrl(playlistUrl, it) }
        return HlsEncryptionKey(
            method = method,
            uri = uri,
            explicitIvHex = attrs["IV"],
            keyFormat = attrs["KEYFORMAT"],
            keyFormatVersions = attrs["KEYFORMATVERSIONS"],
        )
    }

    private fun parseByteRange(raw: String, defaultOffset: Long): HlsByteRange? {
        val parts = raw.trim().split('@')
        val length = parts.getOrNull(0)?.toLongOrNull() ?: return null
        if (length <= 0L) return null
        val offset = parts.getOrNull(1)?.toLongOrNull() ?: defaultOffset
        return HlsByteRange(length = length, offset = offset)
    }

    internal fun parseAttributes(input: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var idx = 0
        val n = input.length
        while (idx < n) {
            while (idx < n && (input[idx] == ',' || input[idx].isWhitespace())) idx++
            if (idx >= n) break
            val eqIdx = input.indexOf('=', idx)
            if (eqIdx < 0) break
            val key = input.substring(idx, eqIdx).trim().uppercase(Locale.ROOT)
            idx = eqIdx + 1
            if (idx >= n) break
            val value = if (input[idx] == '"') {
                idx++
                val sb = StringBuilder()
                while (idx < n && input[idx] != '"') {
                    if (input[idx] == '\\' && idx + 1 < n) {
                        idx++
                    }
                    sb.append(input[idx])
                    idx++
                }
                if (idx < n && input[idx] == '"') idx++
                sb.toString()
            } else {
                val commaIdx = input.indexOf(',', idx)
                val end = if (commaIdx < 0) n else commaIdx
                val raw = input.substring(idx, end).trim()
                idx = end
                raw
            }
            if (key.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }
}
// ANZ <--
