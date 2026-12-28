/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.unit.IntSize
import androidx.core.net.toUri
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.Utils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import logcat.LogPriority
import logcat.asLog
import logcat.logcat
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

internal fun Uri.openContentFd(context: Context): String? {
    // ANZ -->
    return try {
        val pfd = context.contentResolver.openFileDescriptor(this, "r") ?: return null
        var detached = false
        try {
            val path = Utils.findRealPath(pfd.fd)
            if (path != null && java.io.File(path).canRead()) {
                path
            } else {
                val fd = pfd.detachFd()
                detached = true
                "fd://$fd"
            }
        } finally {
            if (!detached) {
                runCatching { pfd.close() }
            }
        }
    } catch (e: Exception) {
        logcat(LogPriority.WARN) { "Failed to open content URI: $this\n${e.asLog()}" }
        null
    }
    // ANZ <--
}

internal fun Uri.resolveUri(context: Context): String? {
    val filepath = when (scheme) {
        "file" -> path
        "content" -> openContentFd(context)
        "data" -> "data://$schemeSpecificPart"
        in Utils.PROTOCOLS -> toString()
        else -> null
    }

    if (filepath == null) logcat(LogPriority.ERROR) { "unknown scheme: $scheme" }
    return filepath
}

internal fun Uri.getFileName(context: Context): String? {
    return context.contentResolver.query(this, null, null, null, null)?.use { cursor ->
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        cursor.moveToFirst()
        cursor.getString(nameIndex)
    }
}

// ANZ -->
inline fun <reified T> MPVNode.toObject(json: Json): T = json.decodeFromString<T>(toJson())

fun <T> Flow<T>.collectAsState(scope: CoroutineScope, initialValue: T? = null) =
    object : ReadOnlyProperty<Any?, T?> {
        private var value: T? = initialValue
        init {
            scope.launch { collect { value = it } }
        }
        override fun getValue(thisRef: Any?, property: KProperty<*>) = value
    }

/**
 * Returns the width and height of the video as it appears on the screen at 1x zoom.
 * This takes into account the video's aspect ratio and the screen's aspect ratio.
 */
internal fun videoDisplaySize(screenSize: IntSize, mpv: MPV? = null): Pair<Float, Float> {
    val sw = screenSize.width.toFloat()
    val sh = screenSize.height.toFloat()
    // "video-params/aspect" tells us the video's actual ratio (e.g., 2.35:1)
    val va = mpv?.getPropertyDouble("video-params/aspect")?.toFloat() ?: (sw / sh)
    val sa = sw / sh
    return if (va >= sa) Pair(sw, sw / va) else Pair(sh * va, sh)
}

private val MPV_OPTION_NAME_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9_-]*$")
private val MPV_PLAIN_OPTION_VALUE_REGEX = Regex("^[a-zA-Z0-9_.:/+-]*$")

/**
 * Appends `demuxer-lavf-format=dash` for `.mpd` manifests when not already specified so FFmpeg's
 * libxml2-backed DASH demuxer handles signed or extension-masked URLs cleanly.
 */
internal fun withDashDemuxerIfNeeded(
    url: String,
    mpvArgs: List<Pair<String, String>>,
): List<Pair<String, String>> {
    if (mpvArgs.any { it.first == "demuxer-lavf-format" }) return mpvArgs
    val path = runCatching { Uri.parse(url).path }.getOrNull() ?: ""
    val isDash = path.endsWith(".mpd", ignoreCase = true) || url.contains(".mpd", ignoreCase = true)
    return if (isDash) mpvArgs + ("demuxer-lavf-format" to "dash") else mpvArgs
}

/**
 * Formats [options] for the `options` argument of `loadfile`.
 */
internal fun formatMpvOptions(options: List<Pair<String, String>>): String {
    val (valid, invalid) = options.partition { (option, _) -> MPV_OPTION_NAME_REGEX.matches(option) }

    invalid.forEach { (option, _) ->
        logcat("PlayerUtils", LogPriority.WARN) { "Ignoring mpv option with unusable name: $option" }
    }

    return valid.joinToString(",") { (option, value) ->
        if (MPV_PLAIN_OPTION_VALUE_REGEX.matches(value)) {
            "$option=$value"
        } else {
            "$option=%${value.toByteArray().size}%$value"
        }
    }
}

/**
 * Builds the complete per-entry options string for `loadfile ... append`, including
 * HTTP headers, demuxer hints, start position, track selection, and external sub/audio tracks.
 */
internal fun buildAppendMpvOptions(
    context: Context,
    resolvedUrl: String,
    video: Video,
    source: AnimeSource?,
    startSeconds: Float,
    sid: String = "auto",
    aid: String = "auto",
    alang: String? = null,
    slang: String? = null,
    preferredSubtitleUrl: String? = null,
    preferredAudioUrl: String? = null,
): String {
    val options = mutableListOf<Pair<String, String>>()
    options += withDashDemuxerIfNeeded(resolvedUrl, video.mpvArgs)

    val scheme = resolvedUrl.toUri().scheme?.lowercase()
    val isRemote = scheme != null && scheme !in setOf("file", "content", "data")
    if (isRemote && video.mpvArgs.none { it.first == "http-header-fields" }) {
        val httpSource = source as? AnimeHttpSource
        val rawHeaders = video.headers ?: httpSource?.headers
        val headers = rawHeaders
            ?.toMultimap()
            ?.mapValues { it.value.firstOrNull() ?: "" }
            .orEmpty()
        if (headers.isNotEmpty()) {
            val httpHeaderString = headers.entries.joinToString(",") { (k, v) ->
                "$k: ${v.replace(",", "\\,")}"
            }
            options += "http-header-fields" to httpHeaderString
        }
    }

    listOfNotNull(preferredSubtitleUrl).forEach { rawUrl ->
        val subUrl = rawUrl.toUri().resolveUri(context) ?: rawUrl
        if (subUrl.isNotBlank()) {
            options += "sub-files-append" to subUrl
        }
    }

    listOfNotNull(preferredAudioUrl).forEach { rawUrl ->
        val audUrl = rawUrl.toUri().resolveUri(context) ?: rawUrl
        if (audUrl.isNotBlank()) {
            options += "audio-files-append" to audUrl
        }
    }

    if (!alang.isNullOrBlank()) {
        options += "alang" to alang
    }
    if (!slang.isNullOrBlank()) {
        options += "slang" to slang
    }

    options += "sid" to sid
    options += "aid" to aid
    // ANZ -->
    // Always override `start` per file so an unwatched prefetched episode (0s) does not inherit
    // a stale global `start` left over from a resumed previous episode.
    options += "start" to if (startSeconds > 0f) "$startSeconds" else "0"
    // ANZ <--

    return formatMpvOptions(options)
}
// ANZ <--

fun parseButtons(
    csv: String,
): List<PlayerButton> =
    csv
        .splitToSequence(',')
        .map { it.trim() }
        .mapNotNull { name ->
            try {
                PlayerButton.valueOf(name)
            } catch (_: IllegalArgumentException) {
                null
            }
        }.toList()
