package eu.kanade.tachiyomi.data.download

import com.hippo.unifile.UniFile
import tachiyomi.domain.episode.service.EpisodeRecognition
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Shared rules deciding whether an on-disk artifact counts as a playable downloaded episode,
 * and the episode-number fallback used when a directory no longer matches the episode name
 * verbatim (renamed episodes, torrent file names, ...).
 *
 * A stray top-level video file in the anime directory only counts when it is realistically
 * sized: failed external handoffs and misclassified HLS responses leave tiny or empty
 * `.mp4`/`.mkv` files behind.
 *
 * An episode directory counts when it holds at least one direct child with a video
 * extension. Torrent sources legitimately produce `.ts`, `.avi`, `.webm`, ... files, so
 * this set is intentionally wider than the one for stray files. A child reporting
 * `length() == 0` is still accepted: several SAF documents report unknown sizes as 0, and
 * a video-extension child is already strong evidence that finalization wrote content.
 */

// ANZ -->
internal const val MIN_VALID_VIDEO_BYTES: Long = 1024L * 1024L
private const val MEDIA_SIGNATURE_PROBE_BYTES: Int = 512
private val EPISODE_HASH_SUFFIX_REGEX = Regex("_[0-9a-f]{6}(?:\\.[a-zA-Z0-9]+)?$")
// ANZ <--

/** Extensions accepted for stray top-level files in the anime directory. */
// ANZ -->
internal val STRICT_VIDEO_EXTENSIONS = setOf("mp4", "mkv") // ANZ
// ANZ <--

/** Extensions accepted for files inside an episode directory. */
private val VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "avi", "webm", "ts", "m4v", "mov", "flv", "mpeg", "mpg", "vob", "mts", "ogg",
)

/**
 * Release tags carrying numbers that are not episode numbers: resolutions (`1920x1080`,
 * `1080p`), codecs (`x264`, `HEVC`, `Hi10P`), bit depths and sources (`BD`, `WEB-DL`).
 * Torrent file names are full release names, and these tokens otherwise win the
 * episode-number parse ("... - 02 (BD 1920x1080 Hi10P FLAC).mkv" parses as 1920).
 */
private val RELEASE_TAG_REGEX = Regex(
    """\b\d{3,4}[x×]\d{3,4}\b|\b\d{3,4}p\b|\b[xh]\.?26[45]\b|\bhevc\b|\bhi10p?\b|\b\d+\s*bit\b|\b(?:bd|blu.?ray|web.?dl|dvd)\b""",
    RegexOption.IGNORE_CASE,
)

/**
 * A leading file-size token as written by torrent extensions (Nyaa's
 * `convertBytesToReadable`): `"2.29 GB_"`, `"700 MB_"`, ... . Stripped even when the
 * scanlator field is empty — the size would otherwise win the episode-number parse.
 */
private val LEADING_SIZE_PREFIX_REGEX = Regex(
    """^\d+(?:\.\d+)?\s*(?:[KMGT]i?B|[KMGT]B)_""",
    RegexOption.IGNORE_CASE,
)

// ANZ -->
fun UniFile.hasPlayableVideo(): Boolean {
    if (isFile) {
        return hasVerifiedVideoContent(STRICT_VIDEO_EXTENSIONS)
    }
    if (!isDirectory) return false
    return listFiles().orEmpty().any { child ->
        child.hasVerifiedVideoContent(VIDEO_EXTENSIONS)
    }
}

internal fun UniFile.isPlayableVideoFile(): Boolean {
    if (!isFile) return false
    val extension = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
    val mimeType = type.orEmpty().lowercase()
    if ("video" !in mimeType && extension !in VIDEO_EXTENSIONS) return false
    return verifyStreamOrFallbackSize(extension)
}

fun File.hasValidVideoSignature(): Boolean {
    if (!isFile || length() <= 0L) return false
    val extension = name.substringAfterLast('.', "").lowercase()
    return try {
        inputStream().use { probeMediaStream(it, type = null, extension = extension) }
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

fun UniFile.hasValidVideoSignature(): Boolean {
    if (!isFile) return false
    val extension = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
    return verifyStreamOrFallbackSize(extension)
}

private fun UniFile.hasVerifiedVideoContent(allowedExtensions: Set<String>): Boolean {
    if (!isFile) return false
    val extension = name?.substringAfterLast('.', "")?.lowercase().orEmpty()
    if (extension !in allowedExtensions) return false
    return verifyStreamOrFallbackSize(extension)
}

private fun UniFile.verifyStreamOrFallbackSize(extension: String): Boolean {
    return try {
        openInputStream().use { stream ->
            probeMediaStream(stream, type = type, extension = extension)
        }
    } catch (_: IOException) {
        length() >= MIN_VALID_VIDEO_BYTES
    } catch (_: SecurityException) {
        length() >= MIN_VALID_VIDEO_BYTES
    }
}

private fun probeMediaStream(
    stream: InputStream,
    type: String?,
    extension: String,
): Boolean {
    val head = ByteArray(MEDIA_SIGNATURE_PROBE_BYTES)
    var totalRead = 0
    while (totalRead < head.size) {
        val read = stream.read(head, totalRead, head.size - totalRead)
        if (read <= 0) break
        totalRead += read
    }
    if (totalRead <= 0) return false
    if (DownloadHttpPolicy.isLikelyHtmlOrCorrupt(type, head, totalRead)) return false
    return DownloadHttpPolicy.hasValidMediaSignature(head, totalRead, extension)
}
// ANZ <--

/**
 * Parses the episode number out of a downloaded directory name for the fallback match used
 * when the episode name no longer matches the directory verbatim.
 *
 * Torrent extensions like Nyaa store the file size in the scanlator field, producing
 * directory names such as `"2.29 GB_(IK) Some Anime - 02 (1080p).mkv"`. The size prefix is
 * validated against [episodeScanlator] and stripped before parsing; otherwise `2.29` is
 * parsed as the episode number and the fallback can never match.
 *
 * @param animeTitle title of the anime, used to strip it from the directory name.
 * @param dirName raw name of the downloaded directory (extension included).
 * @param episodeScanlator scanlator of the episode, or null/blank when there is none.
 * @return the parsed episode number, or null when the directory cannot match.
 */
fun parseEpisodeNumberFromDir(
    animeTitle: String,
    dirName: String,
    episodeScanlator: String?,
): Double? {
    if (dirName.endsWith(Downloader.TMP_DIR_SUFFIX)) return null
    var name = dirName
    if (!episodeScanlator.isNullOrBlank()) {
        val parsedScanlator = name.substringBefore('_', "")
        if (parsedScanlator.isNotBlank()) {
            if (!parsedScanlator.equals(episodeScanlator, ignoreCase = true)) return null
            name = name.removePrefix("${parsedScanlator}_")
        }
    }
    name = name.replaceFirst(LEADING_SIZE_PREFIX_REGEX, "")
    // ANZ -->
    name = name.replaceFirst(EPISODE_HASH_SUFFIX_REGEX, "")
    // ANZ <--
    name = name.replace(RELEASE_TAG_REGEX, " ")
    val parsed = EpisodeRecognition.parseEpisodeNumber(animeTitle, name)
    return parsed.takeIf { it >= 0.0 }
}
