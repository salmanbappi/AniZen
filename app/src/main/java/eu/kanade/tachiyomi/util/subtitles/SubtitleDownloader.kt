package eu.kanade.tachiyomi.util.subtitles

import android.os.Environment
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.download.DownloadHttpPolicy
import eu.kanade.tachiyomi.data.download.SourceCooldownRegistry
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import logcat.LogPriority
import okhttp3.Headers
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.util.Locale

object SubtitleDownloader {

    private val networkHelper by lazy { Injekt.get<NetworkHelper>() }
    private val storageManager by lazy { Injekt.get<StorageManager>() }

    // ANZ -->
    private const val SUBTITLE_PROBE_BYTES = 8 * 1024
    private const val SUBTITLE_IO_BUFFER_BYTES = 16 * 1024
    private const val MAX_SUBTITLE_RETRIES = 3

    private class NonRetryableSubtitleException(message: String) : IOException(message)

    fun getCleanExtension(url: String): String {
        return getCleanExtension(url, contentType = null)
    }

    fun getCleanExtension(url: String, contentType: String?): String {
        val cleanUrl = url.substringBefore('?').lowercase(Locale.ROOT)
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            cleanUrl.endsWith(".vtt") || mime == "text/vtt" -> "vtt"
            cleanUrl.endsWith(".ass") || mime == "text/x-ass" -> "ass"
            cleanUrl.endsWith(".ssa") || mime == "text/x-ssa" -> "ssa"
            else -> "srt"
        }
    }

    private fun getHeaders(source: AnimeSource?, video: Video?): Headers {
        val sourceHeaders = (source as? AnimeHttpSource)?.headers
        return DownloadHttpPolicy.buildDownloadHeaders(
            sourceHeaders = sourceHeaders,
            videoHeaders = video?.headers,
            defaultUserAgent = networkHelper.defaultUserAgentProvider(),
        )
    }
    // ANZ <--

    private fun getDestinationDir(sourceName: String, animeTitle: String): UniFile {
        val safeSource = DiskUtil.buildValidFilename(sourceName.ifBlank { "Unknown" })
        val safeAnime = DiskUtil.buildValidFilename(animeTitle)

        val baseDownloads = storageManager.getDownloadsDirectory()
        if (baseDownloads != null && baseDownloads.exists()) {
            val subDir = baseDownloads.createDirectory("subtitles") ?: baseDownloads
            val sourceDir = subDir.createDirectory(safeSource) ?: subDir
            val animeDir = sourceDir.createDirectory(safeAnime) ?: sourceDir
            return animeDir
        }

        // Fallback to public device downloads directory
        val fallback = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "AniZen/subtitles/$safeSource/$safeAnime",
        )
        if (!fallback.exists()) {
            fallback.mkdirs()
        }
        return UniFile.fromFile(fallback) ?: throw IOException("Cannot create destination directory")
    }

    // ANZ -->
    fun getSubtitleFilename(
        episode: Episode,
        track: Track,
        index: Int = 0,
        extensionOverride: String? = null,
    ): String {
        val ext = extensionOverride ?: getCleanExtension(track.url)
        return formatSubtitleFilename(episode.name, track.lang, ext, index)
    }

    fun formatSubtitleFilename(
        baseName: String,
        lang: String,
        extension: String,
        index: Int = 0,
    ): String {
        val safeBase = DiskUtil.buildValidFilename(baseName)
        val safeLang = DiskUtil.buildValidFilename(lang.ifBlank { "sub" })
        val safeExt = extension.lowercase(Locale.ROOT).ifBlank { "srt" }
        return if (index <= 0) {
            "$safeBase.$safeLang.$safeExt"
        } else {
            "$safeBase.$safeLang.$index.$safeExt"
        }
    }
    // ANZ <--

    fun isSubtitleDownloaded(
        anime: Anime,
        episode: Episode,
        source: AnimeSource?,
        track: Track,
    ): Boolean {
        return try {
            val sourceName = source?.name ?: "Unknown"
            val destDir = getDestinationDir(sourceName, anime.title)
            val filename = getSubtitleFilename(episode, track)
            val file = destDir.findFile(filename)
            // ANZ -->
            if (file == null || !file.exists() || file.length() <= 0L) return false
            val head = ByteArray(SUBTITLE_PROBE_BYTES)
            val read = file.openInputStream().use { it.read(head) }
            read > 0 &&
                DownloadHttpPolicy.isValidSubtitlePayload(
                    contentType = file.type,
                    headBytes = head,
                    length = read,
                    extension = getCleanExtension(filename),
                )
            // ANZ <--
        } catch (e: Exception) {
            false
        }
    }

    // ANZ -->
    @Suppress("RethrowCaughtException")
    suspend fun downloadSubtitleTrack(
        anime: Anime,
        episode: Episode,
        source: AnimeSource?,
        track: Track,
        video: Video?,
        trackIndex: Int = 0,
    ): Result<UniFile> = withContext(Dispatchers.IO) {
        var stagedFile: File? = null
        try {
            val headers = getHeaders(source, video)
            val resolvedTracks = StremioSubtitleResolver.resolve(track, headers)
            val actualTrack = resolvedTracks.firstOrNull() ?: track
            if (actualTrack.url.isBlank()) {
                throw NonRetryableSubtitleException("Empty subtitle URL")
            }

            val staged = stageValidatedSubtitle(actualTrack, headers)
            stagedFile = staged.file
            val ext = getCleanExtension(actualTrack.url, staged.contentType)
            val sourceName = source?.name ?: "Unknown"
            val destDir = getDestinationDir(sourceName, anime.title)
            val targetName = resolveUniqueUniFilename(destDir, episode.name, actualTrack.lang, ext, trackIndex)
            val committed = commitStagedToUniDir(staged.file, destDir, targetName)
            Result.success(committed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to download subtitle track: ${track.url}" }
            Result.failure(e)
        } finally {
            stagedFile?.delete()
        }
    }

    @Suppress("RethrowCaughtException")
    suspend fun downloadSubtitleToFile(
        track: Track,
        destDir: File,
        baseFilename: String,
        headers: Headers,
        trackIndex: Int = 0,
    ): Result<File> = withContext(Dispatchers.IO) {
        var stagedFile: File? = null
        try {
            if (!destDir.exists()) {
                destDir.mkdirs()
            }
            if (track.url.isBlank()) {
                throw NonRetryableSubtitleException("Empty subtitle URL")
            }
            val staged = stageValidatedSubtitle(track, headers)
            stagedFile = staged.file
            val ext = getCleanExtension(track.url, staged.contentType)
            val targetName = resolveUniqueLocalFilename(destDir, baseFilename, track.lang, ext, trackIndex)
            val committed = commitStagedToLocalDir(staged.file, destDir, targetName)
            Result.success(committed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to download subtitle track to sandbox: ${track.url}" }
            Result.failure(e)
        } finally {
            stagedFile?.delete()
        }
    }

    private data class StagedSubtitle(
        val file: File,
        val contentType: String?,
    )

    private suspend fun stageValidatedSubtitle(
        track: Track,
        headers: Headers,
    ): StagedSubtitle {
        if (track.url.startsWith("file://", ignoreCase = true)) {
            val sourceFile = File(track.url.removePrefix("file://"))
            if (!sourceFile.exists() || sourceFile.length() <= 0L) {
                throw NonRetryableSubtitleException("Local subtitle file missing or empty: ${track.url}")
            }
            val tmpFile = File.createTempFile("sub_stage_", ".tmp")
            try {
                sourceFile.inputStream().use { input ->
                    FileOutputStream(tmpFile).use { output -> input.copyTo(output) }
                }
                val ext = getCleanExtension(track.url)
                if (!validateSubtitleFile(tmpFile, contentType = null, ext = ext)) {
                    throw NonRetryableSubtitleException("Invalid local subtitle payload: ${track.url}")
                }
                return StagedSubtitle(tmpFile, contentType = null)
            } catch (e: Exception) {
                tmpFile.delete()
                throw e
            }
        }

        val host = runCatching { URI(track.url).host }.getOrNull()
        val sourceKey = "subtitle:${host ?: "default"}"
        var lastError: Exception? = null
        for (attempt in 0 until MAX_SUBTITLE_RETRIES) {
            currentCoroutineContext().ensureActive()
            SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, host)
            val tmpFile = File.createTempFile("sub_stage_", ".tmp")
            try {
                val req = Request.Builder().url(track.url).headers(headers).build()
                val contentType = networkHelper.client.newCall(req).execute().use { res ->
                    if (DownloadHttpPolicy.isRateLimited(res.code)) {
                        SourceCooldownRegistry.shared.recordRateLimit(
                            sourceKey = sourceKey,
                            host = host,
                            retryAfterHeader = res.header("Retry-After"),
                        )
                        throw IOException("Subtitle rate-limited HTTP ${res.code}")
                    }
                    if (DownloadHttpPolicy.requiresUrlRefresh(res.code) ||
                        DownloadHttpPolicy.isPermanentFailure(res.code)
                    ) {
                        throw NonRetryableSubtitleException("HTTP ${res.code}")
                    }
                    if (!res.isSuccessful) {
                        throw IOException("HTTP ${res.code}")
                    }
                    val body = res.body ?: throw IOException("Empty response body")
                    val mime = res.header("Content-Type")
                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buf = ByteArray(SUBTITLE_IO_BUFFER_BYTES)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buf)
                                if (read == -1) break
                                output.write(buf, 0, read)
                            }
                            output.flush()
                        }
                    }
                    mime
                }
                val ext = getCleanExtension(track.url, contentType)
                if (!validateSubtitleFile(tmpFile, contentType, ext)) {
                    throw IOException("Invalid or HTML subtitle payload")
                }
                return StagedSubtitle(tmpFile, contentType)
            } catch (e: CancellationException) {
                tmpFile.delete()
                throw e
            } catch (e: NonRetryableSubtitleException) {
                tmpFile.delete()
                throw e
            } catch (e: IOException) {
                tmpFile.delete()
                lastError = e
                if (attempt + 1 < MAX_SUBTITLE_RETRIES) {
                    delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt))
                }
            } catch (e: Exception) {
                tmpFile.delete()
                throw e
            }
        }
        throw lastError ?: IOException("Failed to download subtitle after retries")
    }

    private fun validateSubtitleFile(
        file: File,
        contentType: String?,
        ext: String,
    ): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        val head = ByteArray(SUBTITLE_PROBE_BYTES)
        val read = file.inputStream().use { it.read(head) }
        return read > 0 &&
            DownloadHttpPolicy.isValidSubtitlePayload(
                contentType = contentType,
                headBytes = head,
                length = read,
                extension = ext,
            )
    }

    private fun resolveUniqueUniFilename(
        destDir: UniFile,
        baseName: String,
        lang: String,
        ext: String,
        startIndex: Int,
    ): String {
        var idx = startIndex.coerceAtLeast(0)
        while (true) {
            val candidate = formatSubtitleFilename(baseName, lang, ext, idx)
            if (destDir.findFile(candidate) == null) {
                return candidate
            }
            idx++
        }
    }

    private fun resolveUniqueLocalFilename(
        destDir: File,
        baseName: String,
        lang: String,
        ext: String,
        startIndex: Int,
    ): String {
        var idx = startIndex.coerceAtLeast(0)
        while (true) {
            val candidate = formatSubtitleFilename(baseName, lang, ext, idx)
            if (!File(destDir, candidate).exists()) {
                return candidate
            }
            idx++
        }
    }

    private fun commitStagedToLocalDir(
        stagedFile: File,
        destDir: File,
        targetName: String,
    ): File {
        val tmpTarget = File(destDir, "$targetName.tmp")
        val finalTarget = File(destDir, targetName)
        tmpTarget.delete()
        try {
            stagedFile.inputStream().use { input ->
                FileOutputStream(tmpTarget).use { output ->
                    input.copyTo(output, SUBTITLE_IO_BUFFER_BYTES)
                    output.fd.sync()
                }
            }
            if (!tmpTarget.renameTo(finalTarget)) {
                tmpTarget.copyTo(finalTarget, overwrite = true)
                tmpTarget.delete()
            }
            return finalTarget
        } catch (e: IOException) {
            tmpTarget.delete()
            throw e
        }
    }

    private fun commitStagedToUniDir(
        stagedFile: File,
        destDir: UniFile,
        targetName: String,
    ): UniFile {
        if (destDir.uri.scheme == "file") {
            val localDir = destDir.uri.path?.let { File(it) }
            if (localDir != null) {
                val committed = commitStagedToLocalDir(stagedFile, localDir, targetName)
                return UniFile.fromFile(committed)
                    ?: throw IOException("Cannot wrap committed subtitle file: $targetName")
            }
        }
        val tmpName = "$targetName.tmp"
        destDir.findFile(tmpName)?.delete()
        val tmpUni = destDir.createFile(tmpName)
            ?: throw IOException("Cannot create temporary subtitle file: $tmpName")
        try {
            stagedFile.inputStream().use { input ->
                tmpUni.openOutputStream().use { output ->
                    input.copyTo(output, SUBTITLE_IO_BUFFER_BYTES)
                    output.flush()
                }
            }
            if (tmpUni.renameTo(targetName)) {
                return destDir.findFile(targetName) ?: tmpUni
            }
            val finalUni = destDir.createFile(targetName)
                ?: throw IOException("Cannot create subtitle file: $targetName")
            try {
                stagedFile.inputStream().use { input ->
                    finalUni.openOutputStream().use { output ->
                        input.copyTo(output, SUBTITLE_IO_BUFFER_BYTES)
                        output.flush()
                    }
                }
            } catch (e: IOException) {
                finalUni.delete()
                throw e
            }
            tmpUni.delete()
            return finalUni
        } catch (e: IOException) {
            tmpUni.delete()
            throw e
        }
    }
    // ANZ <--
}
