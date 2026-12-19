// ANZ -->
package anizen.core.downloader.manifest

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URI
import java.util.Locale
import kotlin.math.ceil

data class DashByteRange(
    val start: Long,
    val endInclusive: Long,
) {
    fun toHttpRangeHeader(): String = "bytes=$start-$endInclusive"
}

data class DashInitSegment(
    val url: String,
    val byteRange: DashByteRange? = null,
)

data class DashSegment(
    val index: Int,
    val url: String,
    val byteRange: DashByteRange? = null,
    val durationMs: Long = 0L,
)

data class DashContentProtection(
    val schemeIdUri: String,
    val value: String? = null,
) {
    val isEncryptedScheme: Boolean
        get() {
            val scheme = schemeIdUri.lowercase(Locale.ROOT)
            val valLower = value?.lowercase(Locale.ROOT).orEmpty()
            return ENCRYPTED_SCHEME_TOKENS.any { scheme.contains(it) } ||
                valLower.contains("cenc") ||
                valLower.contains("cbcs")
        }

    private companion object {
        private val ENCRYPTED_SCHEME_TOKENS = listOf(
            "mp4protection",
            "edef8ba9-79d6-4ace-a3c8-27dcd51d21ed",
            "9a04f079-9840-4286-ab92-e65be0885f95",
            "94ce86fb-07ff-4f43-adb8-93d2fa968ca2",
            "e2719d58-a985-b3c9-781a-b030af78d30e",
        )
    }
}

enum class DashTrackKind {
    VIDEO,
    AUDIO,
    TEXT,
    OTHER,
}

data class DashResolvedMedia(
    val initSegment: DashInitSegment? = null,
    val segments: List<DashSegment> = emptyList(),
    val directUrl: String? = null,
    val hasDrm: Boolean = false,
    val drmSchemes: List<String> = emptyList(),
    val unsupportedReason: String? = null,
) {
    val isNativeDownloadable: Boolean
        get() = !hasDrm && unsupportedReason == null && segments.isNotEmpty()
}

data class DashRepresentation(
    val id: String,
    val kind: DashTrackKind,
    val mimeType: String? = null,
    val codecs: String? = null,
    val lang: String? = null,
    val bandwidth: Long = 0L,
    val width: Int? = null,
    val height: Int? = null,
    val media: DashResolvedMedia,
)

data class DashPeriod(
    val id: String? = null,
    val startMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoTracks: List<DashRepresentation> = emptyList(),
    val audioTracks: List<DashRepresentation> = emptyList(),
)

data class DashManifest(
    val manifestUrl: String,
    val isDynamic: Boolean,
    val durationMs: Long,
    val periods: List<DashPeriod>,
    val hasDrm: Boolean,
    val drmSchemes: List<String>,
    val fallbackReason: String? = null,
) {
    val requiresFallback: Boolean
        get() {
            val unsupportedStructure = isDynamic || hasDrm || periods.size > 1
            return unsupportedStructure || fallbackReason != null || periods.all { it.videoTracks.isEmpty() }
        }

    fun extractDurationSeconds(): Long {
        return if (durationMs > 0L) durationMs / MILLIS_PER_SECOND else 0L
    }

    fun selectBestVideo(
        preferredResolution: Int? = null,
        periodIndex: Int = 0,
    ): DashRepresentation? {
        val period = periods.getOrNull(periodIndex) ?: return null
        val candidates = period.videoTracks.filter { it.media.isNativeDownloadable }
            .ifEmpty { period.videoTracks }
        return candidates.sortedWith(
            compareByDescending<DashRepresentation> {
                resolutionPreferenceScore(it.height, preferredResolution)
            }
                .thenByDescending { it.height ?: 0 }
                .thenByDescending { it.bandwidth }
                .thenByDescending { videoCodecScore(it.codecs) },
        ).firstOrNull()
    }

    fun selectAudioTracks(
        preferredLanguages: List<String> = emptyList(),
        periodIndex: Int = 0,
    ): List<DashRepresentation> {
        val period = periods.getOrNull(periodIndex) ?: return emptyList()
        val candidates = period.audioTracks.filter { it.media.isNativeDownloadable }
            .ifEmpty { period.audioTracks }
        if (candidates.isEmpty()) return emptyList()
        if (preferredLanguages.isEmpty()) {
            return candidates.sortedByDescending { it.bandwidth }
        }
        val normalized = preferredLanguages.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
        return candidates.sortedWith(
            compareBy<DashRepresentation> { track ->
                val lang = track.lang?.lowercase(Locale.ROOT).orEmpty()
                val idx = normalized.indexOfFirst { pref -> lang == pref || lang.startsWith("$pref-") }
                if (idx >= 0) idx else Int.MAX_VALUE
            }.thenByDescending { it.bandwidth },
        )
    }

    fun selectBestAudio(
        preferredLanguages: List<String> = emptyList(),
        periodIndex: Int = 0,
    ): DashRepresentation? {
        return selectAudioTracks(preferredLanguages, periodIndex).firstOrNull()
    }

    private fun resolutionPreferenceScore(height: Int?, preferredResolution: Int?): Int {
        if (preferredResolution == null || preferredResolution <= 0) return 0
        if (height == null || height <= 0) return SCORE_UNKNOWN_RES
        return when {
            height == preferredResolution -> SCORE_EXACT_RES
            height > preferredResolution -> SCORE_HIGHER_RES - (height - preferredResolution)
            else -> SCORE_LOWER_RES + height
        }
    }

    private fun videoCodecScore(codecs: String?): Int {
        val lower = codecs?.lowercase(Locale.ROOT).orEmpty()
        return when {
            lower.contains("av01") -> CODEC_SCORE_AV1
            lower.contains("hvc1") || lower.contains("hev1") -> CODEC_SCORE_HEVC
            lower.contains("avc1") -> CODEC_SCORE_AVC
            else -> 0
        }
    }

    private companion object {
        private const val MILLIS_PER_SECOND = 1_000L
        private const val SCORE_EXACT_RES = 1_000_000
        private const val SCORE_HIGHER_RES = 500_000
        private const val SCORE_LOWER_RES = 100_000
        private const val SCORE_UNKNOWN_RES = -100_000
        private const val CODEC_SCORE_AV1 = 3
        private const val CODEC_SCORE_HEVC = 2
        private const val CODEC_SCORE_AVC = 1
    }
}

/**
 * Native `XmlPullParser` DASH `.mpd` manifest parser extracting video and audio
 * `AdaptationSet`/`Representation` tracks (`BaseURL`, `SegmentTemplate` with `$Number$`,
 * `$Time$`, `$RepresentationID$`, `$Bandwidth$`, `SegmentTimeline`, `SegmentList`, and init
 * segments) plus DRM / dynamic-stream fallback detection.
 */
object DashManifestParser {

    private val ISO_DURATION_REGEX = Regex(
        """^P(?:(\d+)Y)?(?:(\d+)M)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$""",
        RegexOption.IGNORE_CASE,
    )

    private const val MILLIS_PER_SECOND_DOUBLE = 1000.0
    private const val MILLIS_PER_SECOND = 1_000L
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_HOUR = 3600L
    private const val SECONDS_PER_DAY = 86_400L
    private const val GROUP_HOURS = 4
    private const val GROUP_MINUTES = 5
    private const val GROUP_SECONDS = 6
    private const val GROUP_DAYS = 3
    private const val MAX_SEGMENTS = 100_000

    private data class TimelineEntry(
        val startTime: Long?,
        val duration: Long,
        val repeatCount: Long,
    )

    private data class SegmentTemplateSpec(
        val initialization: String? = null,
        val media: String? = null,
        val timescale: Long? = null,
        val duration: Long? = null,
        val startNumber: Long? = null,
        val timeline: List<TimelineEntry> = emptyList(),
    ) {
        fun mergeWith(child: SegmentTemplateSpec?): SegmentTemplateSpec {
            if (child == null) return this
            return SegmentTemplateSpec(
                initialization = child.initialization ?: initialization,
                media = child.media ?: media,
                timescale = child.timescale ?: timescale,
                duration = child.duration ?: duration,
                startNumber = child.startNumber ?: startNumber,
                timeline = child.timeline.ifEmpty { timeline },
            )
        }
    }

    private data class SegmentListItem(
        val media: String?,
        val mediaRange: DashByteRange?,
    )

    private data class SegmentListSpec(
        val initSourceUrl: String? = null,
        val initRange: DashByteRange? = null,
        val items: List<SegmentListItem> = emptyList(),
        val duration: Long? = null,
        val timescale: Long? = null,
    )

    private data class SegmentConfig(
        val template: SegmentTemplateSpec? = null,
        val list: SegmentListSpec? = null,
        val hasSegmentBase: Boolean = false,
    ) {
        fun mergeWith(child: SegmentConfig): SegmentConfig {
            val mergedTemplate = when {
                template != null && child.template != null -> template.mergeWith(child.template)
                child.template != null -> child.template
                else -> template
            }
            return SegmentConfig(
                template = mergedTemplate,
                list = child.list ?: list,
                hasSegmentBase = child.hasSegmentBase || hasSegmentBase,
            )
        }
    }

    private data class AdaptationDefaults(
        val kind: DashTrackKind,
        val mimeType: String?,
        val codecs: String?,
        val lang: String?,
        val width: Int?,
        val height: Int?,
        val baseUrl: String,
        val segmentConfig: SegmentConfig,
        val protections: List<DashContentProtection>,
    )

    fun isDashManifest(content: String): Boolean {
        return content.contains("<MPD", ignoreCase = true)
    }

    fun parse(manifestUrl: String, xmlContent: String): DashManifest {
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = false
        }
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xmlContent))

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG && parser.name == "MPD") {
                return parseMpd(parser, manifestUrl)
            }
            eventType = parser.next()
        }
        throw IllegalArgumentException("Invalid MPD manifest: missing <MPD> root element")
    }

    fun parseIsoDurationMs(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val match = ISO_DURATION_REGEX.matchEntire(raw.trim()) ?: return 0L
        val days = match.groupValues[GROUP_DAYS].toLongOrNull() ?: 0L
        val hours = match.groupValues[GROUP_HOURS].toLongOrNull() ?: 0L
        val mins = match.groupValues[GROUP_MINUTES].toLongOrNull() ?: 0L
        val secs = match.groupValues[GROUP_SECONDS].toDoubleOrNull() ?: 0.0
        val wholeSeconds = days * SECONDS_PER_DAY + hours * SECONDS_PER_HOUR + mins * SECONDS_PER_MINUTE
        return wholeSeconds * MILLIS_PER_SECOND + (secs * MILLIS_PER_SECOND_DOUBLE).toLong()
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

    fun expandTemplate(
        template: String,
        representationId: String,
        number: Long,
        time: Long,
        bandwidth: Long,
    ): String {
        val sb = StringBuilder(template.length)
        var i = 0
        while (i < template.length) {
            val ch = template[i]
            if (ch != '$') {
                sb.append(ch)
                i++
                continue
            }
            val nextDollar = template.indexOf('$', i + 1)
            if (nextDollar < 0) {
                sb.append(template.substring(i))
                break
            }
            if (nextDollar == i + 1) {
                sb.append('$')
                i = nextDollar + 1
                continue
            }
            val token = template.substring(i + 1, nextDollar)
            val expanded = evaluateTemplateToken(token, representationId, number, time, bandwidth)
            if (expanded != null) {
                sb.append(expanded)
            } else {
                sb.append('$').append(token).append('$')
            }
            i = nextDollar + 1
        }
        return sb.toString()
    }

    private fun evaluateTemplateToken(
        token: String,
        representationId: String,
        number: Long,
        time: Long,
        bandwidth: Long,
    ): String? {
        if (token == "RepresentationID") return representationId
        val formatIdx = token.indexOf('%')
        val name = if (formatIdx >= 0) token.substring(0, formatIdx) else token
        val formatTag = if (formatIdx >= 0) token.substring(formatIdx) else null
        val numericValue = when (name) {
            "Number" -> number
            "Time" -> time
            "Bandwidth" -> bandwidth
            else -> return null
        }
        return formatTemplateNumber(numericValue, formatTag)
    }

    private fun formatTemplateNumber(value: Long, formatTag: String?): String {
        if (formatTag.isNullOrBlank()) return value.toString()
        val widthMatch = Regex("""%0(\d+)d""").matchEntire(formatTag) ?: return value.toString()
        val width = widthMatch.groupValues[1].toIntOrNull() ?: return value.toString()
        return value.toString().padStart(width, '0')
    }

    private fun parseMpd(parser: XmlPullParser, manifestUrl: String): DashManifest {
        val isDynamic = parser.getAttributeValue(null, "type").equals("dynamic", ignoreCase = true)
        val durationMs = parseIsoDurationMs(parser.getAttributeValue(null, "mediaPresentationDuration"))
        var mpdBaseUrl = manifestUrl
        val periods = mutableListOf<DashPeriod>()

        forEachChildTag(parser) { tagName ->
            when (tagName) {
                "BaseURL" -> {
                    val raw = parser.nextText().trim()
                    if (raw.isNotEmpty()) {
                        mpdBaseUrl = resolveUrl(mpdBaseUrl, raw)
                    }
                }
                "Period" -> periods.add(parsePeriod(parser, mpdBaseUrl, durationMs))
                else -> skipTag(parser)
            }
        }

        val allTracks = periods.flatMap { it.videoTracks + it.audioTracks }
        val drmSchemes = allTracks.flatMap { it.media.drmSchemes }.distinct()
        val hasDrm = allTracks.any { it.media.hasDrm }
        val fallbackReason = when {
            isDynamic -> "Dynamic/live MPD is unsupported for native segment download"
            hasDrm -> "DRM-protected MPD (${drmSchemes.joinToString()})"
            periods.size > 1 -> "Multi-period MPD requires FFmpeg fallback"
            periods.all { it.videoTracks.isEmpty() } -> "No video tracks parsed from MPD"
            else -> null
        }

        return DashManifest(
            manifestUrl = manifestUrl,
            isDynamic = isDynamic,
            durationMs = durationMs,
            periods = periods,
            hasDrm = hasDrm,
            drmSchemes = drmSchemes,
            fallbackReason = fallbackReason,
        )
    }

    private fun parsePeriod(
        parser: XmlPullParser,
        parentBaseUrl: String,
        mpdDurationMs: Long,
    ): DashPeriod {
        val id = parser.getAttributeValue(null, "id")
        val startMs = parseIsoDurationMs(parser.getAttributeValue(null, "start"))
        val periodDurationMs = parseIsoDurationMs(parser.getAttributeValue(null, "duration"))
            .takeIf { it > 0L } ?: mpdDurationMs
        var periodBaseUrl = parentBaseUrl
        var periodSegConfig = SegmentConfig()
        val rawAdaptations = mutableListOf<Pair<AdaptationDefaults, List<ParsedRepresentationRaw>>>()

        forEachChildTag(parser) { tagName ->
            when (tagName) {
                "BaseURL" -> {
                    val raw = parser.nextText().trim()
                    if (raw.isNotEmpty()) periodBaseUrl = resolveUrl(periodBaseUrl, raw)
                }
                "SegmentTemplate" -> {
                    periodSegConfig = periodSegConfig.mergeWith(SegmentConfig(template = parseSegmentTemplate(parser)))
                }
                "SegmentList" -> {
                    periodSegConfig = periodSegConfig.mergeWith(SegmentConfig(list = parseSegmentList(parser)))
                }
                "SegmentBase" -> {
                    skipTag(parser)
                    periodSegConfig = periodSegConfig.mergeWith(SegmentConfig(hasSegmentBase = true))
                }
                "AdaptationSet" -> {
                    rawAdaptations.add(parseAdaptationSetRaw(parser, periodBaseUrl, periodSegConfig))
                }
                else -> skipTag(parser)
            }
        }

        val videoTracks = mutableListOf<DashRepresentation>()
        val audioTracks = mutableListOf<DashRepresentation>()
        for ((defaults, reps) in rawAdaptations) {
            for (rep in reps) {
                val built = buildRepresentation(defaults, rep, periodDurationMs)
                when (built.kind) {
                    DashTrackKind.VIDEO -> videoTracks.add(built)
                    DashTrackKind.AUDIO -> audioTracks.add(built)
                    else -> Unit
                }
            }
        }

        return DashPeriod(
            id = id,
            startMs = startMs,
            durationMs = periodDurationMs,
            videoTracks = videoTracks,
            audioTracks = audioTracks,
        )
    }

    private data class ParsedRepresentationRaw(
        val id: String,
        val bandwidth: Long,
        val width: Int?,
        val height: Int?,
        val codecs: String?,
        val mimeType: String?,
        val baseUrl: String?,
        val segmentConfig: SegmentConfig,
        val protections: List<DashContentProtection>,
    )

    private fun parseAdaptationSetRaw(
        parser: XmlPullParser,
        parentBaseUrl: String,
        parentConfig: SegmentConfig,
    ): Pair<AdaptationDefaults, List<ParsedRepresentationRaw>> {
        val mimeType = parser.getAttributeValue(null, "mimeType")
        val contentType = parser.getAttributeValue(null, "contentType")
        val lang = parser.getAttributeValue(null, "lang")
        val codecs = parser.getAttributeValue(null, "codecs")
        val width = parser.getAttributeValue(null, "width")?.toIntOrNull()
        val height = parser.getAttributeValue(null, "height")?.toIntOrNull()

        var baseUrl = parentBaseUrl
        var segConfig = parentConfig
        val protections = mutableListOf<DashContentProtection>()
        val reps = mutableListOf<ParsedRepresentationRaw>()

        forEachChildTag(parser) { tagName ->
            when (tagName) {
                "BaseURL" -> {
                    val raw = parser.nextText().trim()
                    if (raw.isNotEmpty()) baseUrl = resolveUrl(baseUrl, raw)
                }
                "ContentProtection" -> protections.add(parseContentProtection(parser))
                "SegmentTemplate" -> {
                    segConfig = segConfig.mergeWith(SegmentConfig(template = parseSegmentTemplate(parser)))
                }
                "SegmentList" -> {
                    segConfig = segConfig.mergeWith(SegmentConfig(list = parseSegmentList(parser)))
                }
                "SegmentBase" -> {
                    skipTag(parser)
                    segConfig = segConfig.mergeWith(SegmentConfig(hasSegmentBase = true))
                }
                "Representation" -> reps.add(parseRepresentationRaw(parser))
                else -> skipTag(parser)
            }
        }

        val kind = classifyTrackKind(contentType, mimeType ?: reps.firstOrNull()?.mimeType)
        val defaults = AdaptationDefaults(
            kind = kind,
            mimeType = mimeType,
            codecs = codecs,
            lang = lang,
            width = width,
            height = height,
            baseUrl = baseUrl,
            segmentConfig = segConfig,
            protections = protections,
        )
        return defaults to reps
    }

    private fun parseRepresentationRaw(parser: XmlPullParser): ParsedRepresentationRaw {
        val id = parser.getAttributeValue(null, "id").orEmpty()
        val bandwidth = parser.getAttributeValue(null, "bandwidth")?.toLongOrNull() ?: 0L
        val width = parser.getAttributeValue(null, "width")?.toIntOrNull()
        val height = parser.getAttributeValue(null, "height")?.toIntOrNull()
        val codecs = parser.getAttributeValue(null, "codecs")
        val mimeType = parser.getAttributeValue(null, "mimeType")

        var baseUrl: String? = null
        var segConfig = SegmentConfig()
        val protections = mutableListOf<DashContentProtection>()

        forEachChildTag(parser) { tagName ->
            when (tagName) {
                "BaseURL" -> {
                    val raw = parser.nextText().trim()
                    if (raw.isNotEmpty()) baseUrl = raw
                }
                "ContentProtection" -> protections.add(parseContentProtection(parser))
                "SegmentTemplate" -> {
                    segConfig = segConfig.mergeWith(SegmentConfig(template = parseSegmentTemplate(parser)))
                }
                "SegmentList" -> {
                    segConfig = segConfig.mergeWith(SegmentConfig(list = parseSegmentList(parser)))
                }
                "SegmentBase" -> {
                    skipTag(parser)
                    segConfig = segConfig.mergeWith(SegmentConfig(hasSegmentBase = true))
                }
                else -> skipTag(parser)
            }
        }

        return ParsedRepresentationRaw(
            id = id,
            bandwidth = bandwidth,
            width = width,
            height = height,
            codecs = codecs,
            mimeType = mimeType,
            baseUrl = baseUrl,
            segmentConfig = segConfig,
            protections = protections,
        )
    }

    private fun buildRepresentation(
        defaults: AdaptationDefaults,
        rep: ParsedRepresentationRaw,
        periodDurationMs: Long,
    ): DashRepresentation {
        val effectiveMime = rep.mimeType ?: defaults.mimeType
        val effectiveCodecs = rep.codecs ?: defaults.codecs
        val effectiveWidth = rep.width ?: defaults.width
        val effectiveHeight = rep.height ?: defaults.height
        val effectiveKind = if (defaults.kind != DashTrackKind.OTHER) {
            defaults.kind
        } else {
            classifyTrackKind(null, effectiveMime)
        }
        val effectiveBaseUrl = rep.baseUrl?.let { resolveUrl(defaults.baseUrl, it) } ?: defaults.baseUrl
        val mergedConfig = defaults.segmentConfig.mergeWith(rep.segmentConfig)
        val protections = defaults.protections + rep.protections
        val drmSchemes = protections.filter { it.isEncryptedScheme }.map { it.schemeIdUri }.distinct()
        val hasDrm = drmSchemes.isNotEmpty()

        val media = resolveMedia(
            baseUrl = effectiveBaseUrl,
            repId = rep.id,
            bandwidth = rep.bandwidth,
            periodDurationMs = periodDurationMs,
            config = mergedConfig,
            hasCustomBaseUrl = rep.baseUrl != null,
            hasDrm = hasDrm,
            drmSchemes = drmSchemes,
        )

        return DashRepresentation(
            id = rep.id,
            kind = effectiveKind,
            mimeType = effectiveMime,
            codecs = effectiveCodecs,
            lang = defaults.lang,
            bandwidth = rep.bandwidth,
            width = effectiveWidth,
            height = effectiveHeight,
            media = media,
        )
    }

    private fun resolveMedia(
        baseUrl: String,
        repId: String,
        bandwidth: Long,
        periodDurationMs: Long,
        config: SegmentConfig,
        hasCustomBaseUrl: Boolean,
        hasDrm: Boolean,
        drmSchemes: List<String>,
    ): DashResolvedMedia {
        val template = config.template
        if (template != null) {
            return resolveTemplateMedia(
                baseUrl = baseUrl,
                repId = repId,
                bandwidth = bandwidth,
                periodDurationMs = periodDurationMs,
                template = template,
                hasDrm = hasDrm,
                drmSchemes = drmSchemes,
            )
        }
        val list = config.list
        if (list != null) {
            val initSeg = list.initSourceUrl?.let {
                DashInitSegment(url = resolveUrl(baseUrl, it), byteRange = list.initRange)
            }
            val segDurationMs = computeSegmentDurationMs(list.duration, list.timescale)
            val segments = list.items.mapIndexed { idx, item ->
                val segUrl = item.media?.let { resolveUrl(baseUrl, it) } ?: baseUrl
                DashSegment(
                    index = idx,
                    url = segUrl,
                    byteRange = item.mediaRange,
                    durationMs = segDurationMs,
                )
            }
            return DashResolvedMedia(
                initSegment = initSeg,
                segments = segments,
                hasDrm = hasDrm,
                drmSchemes = drmSchemes,
                unsupportedReason = if (segments.isEmpty()) "SegmentList has no SegmentURL entries" else null,
            )
        }
        if (hasCustomBaseUrl || config.hasSegmentBase) {
            return DashResolvedMedia(
                segments = listOf(DashSegment(index = 0, url = baseUrl, durationMs = periodDurationMs)),
                directUrl = baseUrl,
                hasDrm = hasDrm,
                drmSchemes = drmSchemes,
            )
        }
        return DashResolvedMedia(
            hasDrm = hasDrm,
            drmSchemes = drmSchemes,
            unsupportedReason = "Representation has no SegmentTemplate, SegmentList, or BaseURL",
        )
    }

    private fun resolveTemplateMedia(
        baseUrl: String,
        repId: String,
        bandwidth: Long,
        periodDurationMs: Long,
        template: SegmentTemplateSpec,
        hasDrm: Boolean,
        drmSchemes: List<String>,
    ): DashResolvedMedia {
        val mediaPattern = template.media
            ?: return DashResolvedMedia(
                hasDrm = hasDrm,
                drmSchemes = drmSchemes,
                unsupportedReason = "SegmentTemplate missing media attribute",
            )
        val timescale = (template.timescale ?: 1L).coerceAtLeast(1L)
        val startNumber = template.startNumber ?: 1L
        val initSeg = template.initialization?.takeIf { it.isNotBlank() }?.let { pattern ->
            val expanded = expandTemplate(pattern, repId, startNumber, 0L, bandwidth)
            DashInitSegment(url = resolveUrl(baseUrl, expanded))
        }

        if (template.timeline.isNotEmpty()) {
            return expandTimelineSegments(
                baseUrl = baseUrl,
                repId = repId,
                bandwidth = bandwidth,
                mediaPattern = mediaPattern,
                template = template,
                initSeg = initSeg,
                hasDrm = hasDrm,
                drmSchemes = drmSchemes,
            )
        }

        val segDuration = template.duration ?: 0L
        if (segDuration <= 0L || periodDurationMs <= 0L) {
            return DashResolvedMedia(
                initSegment = initSeg,
                hasDrm = hasDrm,
                drmSchemes = drmSchemes,
                unsupportedReason = "SegmentTemplate lacks SegmentTimeline and duration",
            )
        }
        val segDurationMs = (segDuration * MILLIS_PER_SECOND_DOUBLE / timescale).coerceAtLeast(1.0)
        val count = ceil(periodDurationMs / segDurationMs).toInt().coerceIn(1, MAX_SEGMENTS)
        val segments = (0 until count).map { idx ->
            val number = startNumber + idx.toLong()
            val time = idx.toLong() * segDuration
            val expanded = expandTemplate(mediaPattern, repId, number, time, bandwidth)
            DashSegment(
                index = idx,
                url = resolveUrl(baseUrl, expanded),
                durationMs = segDurationMs.toLong(),
            )
        }
        return DashResolvedMedia(
            initSegment = initSeg,
            segments = segments,
            hasDrm = hasDrm,
            drmSchemes = drmSchemes,
        )
    }

    private fun expandTimelineSegments(
        baseUrl: String,
        repId: String,
        bandwidth: Long,
        mediaPattern: String,
        template: SegmentTemplateSpec,
        initSeg: DashInitSegment?,
        hasDrm: Boolean,
        drmSchemes: List<String>,
    ): DashResolvedMedia {
        val timescale = (template.timescale ?: 1L).coerceAtLeast(1L)
        val startNumber = template.startNumber ?: 1L
        val segments = mutableListOf<DashSegment>()
        var currentTime = 0L
        var number = startNumber
        for (entry in template.timeline) {
            if (entry.repeatCount < 0L) {
                return DashResolvedMedia(
                    initSegment = initSeg,
                    hasDrm = hasDrm,
                    drmSchemes = drmSchemes,
                    unsupportedReason = "Dynamic unbounded SegmentTimeline repeat (r < 0)",
                )
            }
            if (entry.startTime != null) {
                currentTime = entry.startTime
            }
            val occurrences = entry.repeatCount + 1L
            for (step in 0 until occurrences) {
                if (segments.size >= MAX_SEGMENTS) break
                val expanded = expandTemplate(mediaPattern, repId, number, currentTime, bandwidth)
                segments.add(
                    DashSegment(
                        index = segments.size,
                        url = resolveUrl(baseUrl, expanded),
                        durationMs = (entry.duration * MILLIS_PER_SECOND) / timescale,
                    ),
                )
                currentTime += entry.duration
                number += 1L
            }
        }
        return DashResolvedMedia(
            initSegment = initSeg,
            segments = segments,
            hasDrm = hasDrm,
            drmSchemes = drmSchemes,
        )
    }

    private fun parseSegmentTemplate(parser: XmlPullParser): SegmentTemplateSpec {
        val initialization = parser.getAttributeValue(null, "initialization")
        val media = parser.getAttributeValue(null, "media")
        val timescale = parser.getAttributeValue(null, "timescale")?.toLongOrNull()
        val duration = parser.getAttributeValue(null, "duration")?.toLongOrNull()
        val startNumber = parser.getAttributeValue(null, "startNumber")?.toLongOrNull()
        val timeline = mutableListOf<TimelineEntry>()

        forEachChildTag(parser) { tagName ->
            if (tagName == "SegmentTimeline") {
                timeline.addAll(parseSegmentTimeline(parser))
            } else {
                skipTag(parser)
            }
        }
        return SegmentTemplateSpec(
            initialization = initialization,
            media = media,
            timescale = timescale,
            duration = duration,
            startNumber = startNumber,
            timeline = timeline,
        )
    }

    private fun parseSegmentTimeline(parser: XmlPullParser): List<TimelineEntry> {
        val entries = mutableListOf<TimelineEntry>()
        forEachChildTag(parser) { tagName ->
            if (tagName == "S") {
                val start = parser.getAttributeValue(null, "t")?.toLongOrNull()
                val duration = parser.getAttributeValue(null, "d")?.toLongOrNull() ?: 0L
                val repeat = parser.getAttributeValue(null, "r")?.toLongOrNull() ?: 0L
                if (duration > 0L) {
                    entries.add(TimelineEntry(startTime = start, duration = duration, repeatCount = repeat))
                }
                skipTag(parser)
            } else {
                skipTag(parser)
            }
        }
        return entries
    }

    private fun parseSegmentList(parser: XmlPullParser): SegmentListSpec {
        val duration = parser.getAttributeValue(null, "duration")?.toLongOrNull()
        val timescale = parser.getAttributeValue(null, "timescale")?.toLongOrNull()
        var initSourceUrl: String? = null
        var initRange: DashByteRange? = null
        val items = mutableListOf<SegmentListItem>()

        forEachChildTag(parser) { tagName ->
            when (tagName) {
                "Initialization" -> {
                    initSourceUrl = parser.getAttributeValue(null, "sourceURL")
                    initRange = parseByteRange(parser.getAttributeValue(null, "range"))
                    skipTag(parser)
                }
                "SegmentURL" -> {
                    items.add(
                        SegmentListItem(
                            media = parser.getAttributeValue(null, "media"),
                            mediaRange = parseByteRange(parser.getAttributeValue(null, "mediaRange")),
                        ),
                    )
                    skipTag(parser)
                }
                else -> skipTag(parser)
            }
        }
        return SegmentListSpec(
            initSourceUrl = initSourceUrl,
            initRange = initRange,
            items = items,
            duration = duration,
            timescale = timescale,
        )
    }

    private fun parseContentProtection(parser: XmlPullParser): DashContentProtection {
        val scheme = parser.getAttributeValue(null, "schemeIdUri").orEmpty()
        val value = parser.getAttributeValue(null, "value")
        skipTag(parser)
        return DashContentProtection(schemeIdUri = scheme, value = value)
    }

    private fun parseByteRange(raw: String?): DashByteRange? {
        if (raw.isNullOrBlank()) return null
        val dashIdx = raw.indexOf('-')
        if (dashIdx <= 0) return null
        val start = raw.substring(0, dashIdx).trim().toLongOrNull() ?: return null
        val end = raw.substring(dashIdx + 1).trim().toLongOrNull() ?: return null
        return if (end >= start) DashByteRange(start = start, endInclusive = end) else null
    }

    private fun computeSegmentDurationMs(duration: Long?, timescale: Long?): Long {
        if (duration == null || duration <= 0L) return 0L
        val safeTimescale = (timescale ?: 1L).coerceAtLeast(1L)
        return (duration * MILLIS_PER_SECOND) / safeTimescale
    }

    private fun classifyTrackKind(contentType: String?, mimeType: String?): DashTrackKind {
        val typeLower = contentType?.lowercase(Locale.ROOT).orEmpty()
        val mimeLower = mimeType?.lowercase(Locale.ROOT).orEmpty()
        val isText = typeLower == "text" || mimeLower.startsWith("text/") || mimeLower.contains("vtt")
        return when {
            typeLower == "video" || mimeLower.startsWith("video/") -> DashTrackKind.VIDEO
            typeLower == "audio" || mimeLower.startsWith("audio/") -> DashTrackKind.AUDIO
            isText || mimeLower.contains("ttml") -> DashTrackKind.TEXT
            else -> DashTrackKind.OTHER
        }
    }

    private inline fun forEachChildTag(parser: XmlPullParser, onStartTag: (String) -> Unit) {
        while (true) {
            val event = parser.next()
            if (event == XmlPullParser.END_TAG || event == XmlPullParser.END_DOCUMENT) return
            if (event == XmlPullParser.START_TAG) {
                onStartTag(parser.name)
            }
        }
    }

    private fun skipTag(parser: XmlPullParser) {
        if (parser.eventType != XmlPullParser.START_TAG) return
        var depth = 1
        while (depth != 0) {
            when (parser.next()) {
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_DOCUMENT -> return
            }
        }
    }
}
// ANZ <--
