@file:Suppress("TooManyFunctions")

package eu.kanade.tachiyomi.data.download

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.StatFs
// ANZ -->
import animiru.feature.mpvfiles.MpvConfig
// ANZ <--
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.Level
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.HttpServer
// ANZ -->
import eu.kanade.tachiyomi.animesource.model.Track
// ANZ <--
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.model.VideoType
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.data.torrentServer.service.TorrentServerService
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.torrentServer.TorrentServerApi
import eu.kanade.tachiyomi.torrentServer.TorrentServerUtils
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.utils.DefaultStreamPreferenceStore
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.storage.toFFmpegString
import eu.kanade.tachiyomi.util.subtitles.StremioSubtitleResolver
import eu.kanade.tachiyomi.util.subtitles.SubtitleDownloader
import eu.kanade.tachiyomi.util.system.activeNetworkState
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import logcat.LogPriority
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.episode.service.EpisodeRecognition
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.URI
import java.nio.ByteBuffer
import java.nio.channels.WritableByteChannel
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
// ANZ -->
import java.util.concurrent.CopyOnWriteArrayList
// ANZ <--
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.LongAdder
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Pro-Level Downloader matching 1DM+ Architecture.
 * Features: FilesDir Sandbox, Startup Truncation, Micro-Chunk Queueing, Jittered Exponential Backoff.
 */
class Downloader(
    private val context: Context,
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val sourceManager: SourceManager = Injekt.get(),
    private val networkHelper: eu.kanade.tachiyomi.network.NetworkHelper = Injekt.get(),
) {

    private val preferences: DownloadPreferences by injectLazy()
    private val store = DownloadStore(context)
    private val _queueState = MutableStateFlow<List<Download>>(emptyList())
    val queueState = _queueState.asStateFlow()

    // ANZ -->
    private data class ActiveDownloadEntry(
        val job: Job,
        val generation: Long,
    )

    private val globalConnectionSemaphore = Semaphore(MAX_GLOBAL_CONNECTIONS)
    private val ffmpegMutex = Mutex()
    private val notifier by lazy { DownloadNotifier(context) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Any()
    private val dispatchChannel = Channel<Unit>(Channel.CONFLATED)
    private val generationTracker = DownloadGenerationTracker()
    private val episodeIoMutexes = ConcurrentHashMap<Long, Mutex>()
    private val sourceResolveMutexes = ConcurrentHashMap<Long, Mutex>()
    private val episodeRateLimiters = ConcurrentHashMap<Long, EpisodeRateLimiter>()
    private val urlRefreshCoordinator = UrlRefreshCoordinator<Video>(MAX_URL_REFRESHES)
    private var downloaderJob: Job? = null
    private var cooldownWakeupJob: Job? = null
    private val activeDownloads = ConcurrentHashMap<Long, ActiveDownloadEntry>()
    private val hostConcurrencyController = HostConcurrencyController()
    // ANZ <--

    private val _isRunningFlow = MutableStateFlow(false)
    val isRunningFlow = _isRunningFlow.asStateFlow()

    val isRunning: Boolean
        get() = _isRunningFlow.value

    // ANZ -->
    val isLocalPhase: Boolean
        get() {
            val activeIds = activeDownloads.keys.toSet()
            if (activeIds.isEmpty()) return false
            val snapshot = queueState.value
            return activeIds.all { id ->
                val status = snapshot.find { it.episode.id == id }?.status
                status == Download.State.MERGING ||
                    status == Download.State.DECRYPTING ||
                    status == Download.State.FINALIZING
            }
        }

    init {
        launchIO {
            sourceManager.isInitialized.first { it }
            val restored = store.restore()
            var shouldStart = false
            synchronized(queueLock) {
                val current = _queueState.value
                val restoredIds = restored.mapTo(HashSet()) { it.episode.id }
                val pendingDuringInit = current.filterNot { it.episode.id in restoredIds }
                val combined = restored + pendingDuringInit
                if (combined.isNotEmpty()) {
                    _queueState.value = combined
                    store.reorder(combined)
                    shouldStart = combined.any { it.status == Download.State.QUEUE }
                }
            }
            sweepOrphanedFiles(_queueState.value)
            if (shouldStart) {
                start()
            }
        }
    }

    private fun episodeIoMutex(episodeId: Long): Mutex {
        return episodeIoMutexes.computeIfAbsent(episodeId) { Mutex() }
    }

    private fun requestDispatch() {
        dispatchChannel.trySend(Unit)
    }

    private fun scheduleCooldownWakeup(delayMs: Long) {
        if (delayMs <= 0L) {
            requestDispatch()
            return
        }
        cooldownWakeupJob?.cancel()
        cooldownWakeupJob = scope.launch {
            delay(delayMs)
            requestDispatch()
        }
    }
    // ANZ <--

    private fun isLocalFile(file: UniFile): Boolean {
        return file.uri.scheme == "file" || file.filePath != null
    }

    private fun getLocalFile(file: UniFile): File? {
        return when {
            file.uri.scheme == "file" -> File(file.uri.path!!)
            file.filePath != null -> File(file.filePath!!)
            else -> null
        }
    }

    // ANZ -->
    private fun calculateBaseConcurrencyCap(): Int {
        val userThreads = preferences.downloadThreads().get().coerceAtLeast(1)
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val cap = if (activityManager?.isLowRamDevice == true) LOW_RAM_CONNS_PER_EPISODE else MAX_CONNS_PER_EPISODE
        return userThreads.coerceIn(1, cap)
    }

    private fun calculateDynamicConcurrency(host: String): Int {
        val baseCap = calculateBaseConcurrencyCap()
        return if (host.isBlank()) baseCap else hostConcurrencyController.effectiveLimit(host, baseCap)
    }

    private fun recordHostFailure(host: String?): Int {
        val baseCap = calculateBaseConcurrencyCap()
        return if (host.isNullOrBlank()) {
            (baseCap / 2).coerceAtLeast(1)
        } else {
            hostConcurrencyController.recordFailure(host, baseCap)
        }
    }

    private fun recordHostSuccess(host: String?): Int {
        val baseCap = calculateBaseConcurrencyCap()
        return if (host.isNullOrBlank()) {
            baseCap
        } else {
            hostConcurrencyController.recordSuccess(host, baseCap)
        }
    }

    fun start(): Boolean {
        synchronized(queueLock) {
            val current = _queueState.value
            if (current.isEmpty()) return false
            if (isRunning) {
                requestDispatch()
                return false
            }

            current.forEach { download ->
                if (download.status == Download.State.PAUSED || isActiveOrQueuedState(download.status)) {
                    download.status = Download.State.QUEUE
                }
            }
            store.addAll(current)
            _isRunningFlow.value = true
            DownloadJob.start(context)
            downloaderJob = scope.launch { runDispatchLoop() }
            requestDispatch()
            return true
        }
    }

    private suspend fun runDispatchLoop() {
        while (isRunning) {
            activeDownloads.entries.removeIf { !it.value.job.isActive }

            if (isNetworkConstraintFailed() && !isLocalPhase) {
                stop(getNetworkConstraintErrorString())
                return
            }

            val maxGlobalEpisodes = preferences.concurrentDownloads().get().coerceIn(1, MAX_GLOBAL_EPISODES)
            // ANZ -->
            val maxPerSource = preferences.concurrentDownloadsPerSource()
                .get()
                .coerceIn(1, maxGlobalEpisodes)
            // ANZ <--
            val snapshot = queueState.value
            val activeIds = activeDownloads.keys.toSet()
            val perSourceCounts = HashMap<Long, Int>()
            snapshot.forEach { item ->
                if (item.episode.id in activeIds) {
                    perSourceCounts[item.source.id] = (perSourceCounts[item.source.id] ?: 0) + 1
                }
            }

            var activeCount = activeDownloads.size
            var earliestCooldownMs = Long.MAX_VALUE
            val nowMs = System.currentTimeMillis()

            for (candidate in snapshot) {
                if (activeCount >= maxGlobalEpisodes) break
                if (candidate.status != Download.State.QUEUE || activeDownloads.containsKey(candidate.episode.id)) {
                    continue
                }
                val sourceCount = perSourceCounts[candidate.source.id] ?: 0
                if (sourceCount >= maxPerSource) continue

                val cooldownMs = SourceCooldownRegistry.shared.remainingCooldownMs(
                    sourceKey = sourceKey(candidate),
                    host = hostFromUrl(candidate.video?.videoUrl),
                    nowMs = nowMs,
                )
                if (cooldownMs > 0L) {
                    if (cooldownMs < earliestCooldownMs) {
                        earliestCooldownMs = cooldownMs
                    }
                    continue
                }

                perSourceCounts[candidate.source.id] = sourceCount + 1
                activeCount++
                launchEpisodeDownload(candidate)
            }

            val shouldExit = synchronized(queueLock) {
                activeDownloads.entries.removeIf { !it.value.job.isActive }
                val noQueued = _queueState.value.none { it.status == Download.State.QUEUE }
                if (activeDownloads.isEmpty() && noQueued) {
                    _isRunningFlow.value = false
                    downloaderJob = null
                    cooldownWakeupJob?.cancel()
                    cooldownWakeupJob = null
                    true
                } else {
                    false
                }
            }
            if (shouldExit) {
                val hasUnfinished = queueState.value.any {
                    it.status == Download.State.QUEUE || it.status == Download.State.DOWNLOADING
                }
                if (!hasUnfinished) {
                    notifier.onComplete()
                } else {
                    notifier.onPaused()
                }
                DownloadJob.stop(context)
                return
            }

            if (earliestCooldownMs < Long.MAX_VALUE) {
                scheduleCooldownWakeup(earliestCooldownMs)
            }

            dispatchChannel.receive()
        }
    }

    @Suppress("RethrowCaughtException")
    private fun launchEpisodeDownload(download: Download) {
        val episodeId = download.episode.id
        val generation = generationTracker.acquire(episodeId)
        download.status = Download.State.DOWNLOADING
        notifyProgress(download)

        val job = scope.launch {
            try {
                downloadEpisode(download, generation)
            } catch (e: CancellationException) {
                logcat(LogPriority.INFO) { "Individual download cancelled: ${download.episode.name}" }
                throw e
            } catch (e: Exception) {
                if (generationTracker.isCurrent(episodeId, generation)) {
                    logcat(LogPriority.ERROR, e) { "Download failed: ${download.episode.name}" }
                    download.status = Download.State.ERROR
                    store.update(download, force = true)
                    notifyProgress(download)
                    notifier.onError(e.message)
                }
            } finally {
                generationTracker.release(episodeId, generation)
                val entry = activeDownloads[episodeId]
                if (entry != null && entry.generation == generation) {
                    activeDownloads.remove(episodeId, entry)
                }
                requestDispatch()
            }
        }
        activeDownloads[episodeId] = ActiveDownloadEntry(job, generation)
    }

    fun stop(reason: String? = null) {
        if (reason != null && isLocalPhase) {
            logcat(LogPriority.INFO) {
                "Network offline, but keeping downloader running for local phase (merging/decrypting/finalizing)"
            }
            return
        }
        val hasMoreToDownload: Boolean
        synchronized(queueLock) {
            _isRunningFlow.value = false
            cooldownWakeupJob?.cancel()
            cooldownWakeupJob = null
            downloaderJob?.cancel()
            downloaderJob = null
            generationTracker.invalidateAll()
            activeDownloads.values.forEach { it.job.cancel() }
            activeDownloads.clear()

            val current = _queueState.value
            hasMoreToDownload = current.any { isActiveOrQueuedState(it.status) }
            current.forEach { download ->
                if (isActiveOrQueuedState(download.status)) {
                    download.interruptedState = download.status
                    download.status = Download.State.PAUSED
                    notifier.dismissProgress(download)
                }
            }
            if (current.isNotEmpty()) {
                store.addAll(current)
            }
        }

        if (reason != null) {
            notifier.onWarning(reason)
        } else if (hasMoreToDownload) {
            notifier.onPaused()
        } else {
            notifier.onComplete()
            notifier.dismissAll()
        }
        DownloadJob.stop(context)
    }

    fun pause() {
        synchronized(queueLock) {
            _isRunningFlow.value = false
            cooldownWakeupJob?.cancel()
            cooldownWakeupJob = null
            downloaderJob?.cancel()
            downloaderJob = null
            generationTracker.invalidateAll()
            activeDownloads.values.forEach { it.job.cancel() }
            activeDownloads.clear()
            val current = _queueState.value
            current.forEach { download ->
                if (isActiveOrQueuedState(download.status)) {
                    download.interruptedState = download.status
                    download.status = Download.State.PAUSED
                    notifier.dismissProgress(download)
                }
            }
            if (current.isNotEmpty()) {
                store.addAll(current)
            }
        }
        notifier.onPaused()
    }

    fun dismissAll() {
        notifier.dismissAll()
    }

    fun clearQueue() {
        val removed: List<Download>
        synchronized(queueLock) {
            _isRunningFlow.value = false
            cooldownWakeupJob?.cancel()
            cooldownWakeupJob = null
            downloaderJob?.cancel()
            downloaderJob = null
            generationTracker.invalidateAll()
            activeDownloads.values.forEach { it.job.cancel() }
            activeDownloads.clear()
            removed = _queueState.value
            // ANZ -->
            removed.forEach { download ->
                download.status = Download.State.NOT_DOWNLOADED
                download.clearProgress()
            }
            _queueState.value = emptyList()
            store.clear()
            // ANZ <--
        }
        // ANZ -->
        removed.forEach { download ->
            notifier.dismissProgress(download)
            scheduleEpisodeTempCleanup(download)
        }
        // ANZ <--
        notifier.dismissProgress()
        notifier.dismissAll()
        stop()
    }

    fun updateQueue(downloads: List<Download>) {
        val wasRunning = isRunning
        if (downloads.isEmpty()) {
            clearQueue()
            return
        }
        if (wasRunning) {
            pause()
        }
        synchronized(queueLock) {
            val deduped = downloads.distinctBy { it.episode.id }
            deduped.forEachIndexed { index, download ->
                download.queueOrder = index
            }
            _queueState.value = deduped
            store.reorder(deduped)
        }
        if (wasRunning) {
            start()
        }
    }

    fun queueEpisodes(
        anime: Anime,
        episodes: List<Episode>,
        autoStart: Boolean,
        alt: Boolean = false,
        video: Video? = null,
    ) {
        val source = sourceManager.get(anime.source) as? HttpSource ?: return
        val downloads = episodes.map { Download(source, anime, it, alt, video) }
        addAllToQueue(downloads, autoStart)
    }

    @JvmOverloads
    fun addAllToQueue(downloads: List<Download>, autoStart: Boolean = true) {
        if (downloads.isEmpty()) return
        synchronized(queueLock) {
            val current = _queueState.value.toMutableList()
            downloads.forEach { download ->
                val existing = current.find { it.episode.id == download.episode.id }
                if (existing != null) {
                    if (existing.status == Download.State.PAUSED || existing.status == Download.State.ERROR) {
                        existing.status = Download.State.QUEUE
                    }
                } else {
                    download.status = Download.State.QUEUE
                    current.add(download)
                }
            }
            _queueState.value = current
            store.addAll(current)
        }
        if (autoStart) {
            if (isRunning) {
                requestDispatch()
            } else {
                start()
            }
        }
    }

    fun removeFromQueue(anime: Anime) {
        val removed: List<Download>
        val isEmptyNow: Boolean
        synchronized(queueLock) {
            removed = _queueState.value.filter { it.anime.id == anime.id }
            removed.forEach { item ->
                generationTracker.invalidate(item.episode.id)
                activeDownloads.remove(item.episode.id)?.job?.cancel()
            }
            val remaining = _queueState.value.filterNot { it.anime.id == anime.id }
            _queueState.value = remaining
            store.removeAll(removed)
            isEmptyNow = remaining.isEmpty()
        }
        // ANZ -->
        removed.forEach { item ->
            notifier.dismissProgress(item)
            scheduleEpisodeTempCleanup(item)
        }
        // ANZ <--
        if (isEmptyNow) stop() else requestDispatch()
    }

    fun removeFromQueue(episodes: List<Episode>) {
        if (episodes.isEmpty()) return
        val episodeIds = episodes.mapTo(HashSet()) { it.id }
        val removed: List<Download>
        val isEmptyNow: Boolean
        synchronized(queueLock) {
            removed = _queueState.value.filter { it.episode.id in episodeIds }
            removed.forEach { item ->
                generationTracker.invalidate(item.episode.id)
                activeDownloads.remove(item.episode.id)?.job?.cancel()
            }
            val remaining = _queueState.value.filterNot { it.episode.id in episodeIds }
            _queueState.value = remaining
            store.removeAll(removed)
            isEmptyNow = remaining.isEmpty()
        }
        // ANZ -->
        removed.forEach { item ->
            notifier.dismissProgress(item)
            scheduleEpisodeTempCleanup(item)
        }
        // ANZ <--
        if (isEmptyNow) stop() else requestDispatch()
    }

    private fun scheduleEpisodeTempCleanup(download: Download) {
        val episodeId = download.episode.id
        urlRefreshCoordinator.reset(episodeId)
        scope.launch {
            episodeIoMutex(episodeId).withLock {
                cleanupEpisodeTempDirs(download)
            }
        }
    }

    private fun cleanupEpisodeTempDirs(download: Download) {
        // ANZ -->
        val episodeDirname = provider.getEpisodeDirName(download.episode.name, download.episode.scanlator, download.episode.url)
        // ANZ <--
        context.getExternalFilesDir("downloads")?.let { root ->
            File(root, episodeDirname).deleteRecursively()
        }
        runCatching {
            val animeDir = provider.findAnimeDir(download.anime.ogTitle, download.source)
            animeDir?.findFile(episodeDirname + TMP_DIR_SUFFIX)?.delete()
        }
    }
    // ANZ <--

    private fun notifyProgress(download: Download) {
        _queueState.update { it }
        notifier.onProgressChange(download)
    }

    private fun isNetworkConnected(): Boolean {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val network = connectivityManager?.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // ANZ -->
    @Suppress("RethrowCaughtException")
    private suspend fun <T> retry(
        download: Download? = null,
        times: Int = DEFAULT_RETRY_TIMES,
        initialDelay: Long = DEFAULT_RETRY_INITIAL_DELAY_MS,
        maxDelay: Long = DEFAULT_RETRY_MAX_DELAY_MS,
        onUrlExpired: (suspend (UrlExpiredHttpException) -> Unit)? = null,
        block: suspend () -> T,
    ): T {
        var attempt = 0
        var rateLimitHits = 0
        var lastError: Exception? = null
        val sourceKey = download?.let(::sourceKey) ?: "global"
        val host = download?.video?.videoUrl?.let(::hostFromUrl)
        while (attempt < times) {
            currentCoroutineContext().ensureActive()
            if (download?.status == Download.State.PAUSED) {
                throw CancellationException()
            }
            SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, host)
            if (!isNetworkConnected()) {
                if (attempt + 1 >= times) throw IOException("No internet connection")
                attempt++
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1, initialDelay, maxDelay))
                continue
            }
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: RangeIgnoredException) {
                throw e
            } catch (e: RerouteEngineException) {
                throw e
            } catch (e: TorrentStallException) {
                throw e
            } catch (e: UrlExpiredHttpException) {
                if (onUrlExpired == null) throw e
                onUrlExpired(e)
            } catch (e: RateLimitedHttpException) {
                rateLimitHits++
                if (rateLimitHits > MAX_RATE_LIMIT_EPOCHS) throw e
                SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, e.host ?: host)
            } catch (e: HttpException) {
                if (DownloadHttpPolicy.isPermanentFailure(e.code) ||
                    DownloadHttpPolicy.requiresUrlRefresh(e.code)
                ) {
                    throw e
                }
                lastError = e
                attempt++
                if (attempt >= times) throw e
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1, initialDelay, maxDelay))
            } catch (e: Exception) {
                lastError = e
                attempt++
                if (attempt >= times) throw e
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1, initialDelay, maxDelay))
            }
        }
        throw lastError ?: IOException("Retry budget exhausted")
    }
    // ANZ <--

    private fun sweepOrphanedFiles(activeDownloads: List<Download>) {
        launchIO {
            try {
                val sandboxRoot = context.getExternalFilesDir("downloads") ?: return@launchIO
                if (!sandboxRoot.exists()) return@launchIO

                // Map the valid, active download directory names
                val expectedDirs = activeDownloads.map {
                    // ANZ -->
                    provider.getEpisodeDirName(it.episode.name, it.episode.scanlator, it.episode.url)
                    // ANZ <--
                }.toSet()

                // Sweep the sandbox directory
                sandboxRoot.listFiles()?.forEach { file ->
                    if (file.isDirectory && file.name !in expectedDirs) {
                        logcat(LogPriority.INFO) { "Janitor Protocol: Deleting orphaned sandbox directory: ${file.name}" }
                        file.deleteRecursively()
                    }
                }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to sweep orphaned files" }
            }
        }
    }

    // ANZ -->
    private fun isHlsUrl(url: String): Boolean {
        return url.contains("m3u8", ignoreCase = true) ||
            // Hanime's signed HLS endpoint is extensionless: /hls/{id}/{token}
            url.contains("/hls/", ignoreCase = true) ||
            url.contains("/oppai/") ||
            url.contains("/proxy/oppai/")
    }

    private fun detectEngineType(video: Video, contentType: String? = null): String {
        val url = video.videoUrl
        val lowerUrl = url.lowercase(Locale.ROOT)
        val mime = (contentType ?: video.mimeType)
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        val isTorrent = lowerUrl.startsWith("magnet:") ||
            lowerUrl.endsWith(".torrent") ||
            mime == "application/x-bittorrent"
        val isExplicitDash = video.type == VideoType.DASH ||
            mime == "application/dash+xml" ||
            lowerUrl.contains(".mpd")
        val isExplicitHls = video.type == VideoType.HLS ||
            mime == "application/vnd.apple.mpegurl" ||
            mime == "application/x-mpegurl" ||
            isHlsUrl(url)
        val needsFfmpegMux = video.audioTracks.isNotEmpty() || video.ffmpegStreamArgs.isNotEmpty()
        return when {
            isTorrent -> ENGINE_TORRENT
            isExplicitDash -> ENGINE_DASH
            // ANZ -->
            isExplicitHls -> ENGINE_HLS
            // ANZ <--
            needsFfmpegMux -> ENGINE_DASH
            else -> ENGINE_NORMAL
        }
    }

    private suspend fun resolveVideoForDownload(download: Download): Video {
        // ANZ -->
        // Serialize per-source video/hoster resolution so concurrent episode downloads do not
        // hammer rate-limited sources (e.g. AnimePahe/Kwik) simultaneously and fall back to lowest quality.
        val mutex = sourceResolveMutexes.computeIfAbsent(download.source.id) { Mutex() }
        return mutex.withLock {
            val hosters = EpisodeLoader.getHosters(
                download.episode,
                download.anime,
                download.source as AnimeSource,
                allowDownloaded = false,
            )
            val defaultSelector = DefaultStreamPreferenceStore(
                Injekt.get<PlayerPreferences>(),
            ).getEffectiveSelector(download.anime.id)
            val resolved = if (defaultSelector.isNotBlank()) {
                HosterLoader.resolveDefaultStream(download.source as AnimeSource, hosters, defaultSelector)
            } else {
                null
            } ?: HosterLoader.getBestVideo(download.source as AnimeSource, hosters)
                ?: throw IOException(context.stringResource(MR.strings.video_list_empty_error))
            if (resolved.videoUrl.isBlank()) {
                throw IOException(context.stringResource(MR.strings.video_list_empty_error))
            }
            resolved
        }
        // ANZ <--
    }

    private suspend fun refreshExpiredVideoUrl(
        download: Download,
        failedEpoch: Int,
        httpServerHolder: AtomicReference<HttpServer?>? = null,
    ): Video {
        val result = urlRefreshCoordinator.refreshIfNeeded(
            episodeId = download.episode.id,
            failedEpoch = failedEpoch,
            maxRefreshes = MAX_URL_REFRESHES,
        ) {
            val resolved = retry(download) { resolveVideoForDownload(download) }
            val effective = applyHttpServerIfNeeded(download, resolved, httpServerHolder)
            download.video = effective
            download.advanceUrlEpoch(clearValidators = false)
            store.update(download, force = true)
            effective
        }
        return when (result) {
            is UrlRefreshResult.Refreshed -> result.value
            is UrlRefreshResult.AlreadyRefreshed -> result.value
            is UrlRefreshResult.LimitExceeded -> throw HttpException(HTTP_FORBIDDEN)
        }
    }

    private fun applyHttpServerIfNeeded(
        download: Download,
        video: Video,
        httpServerHolder: AtomicReference<HttpServer?>?,
    ): Video {
        if (!video.usesHttpServer()) return video
        val existingServer = httpServerHolder?.get()
        if (existingServer != null) {
            return video.copyHttpServer(existingServer.listeningPort)
        }
        val httpSource = download.source as AnimeHttpSource
        val server = httpSource.createHttpServer() ?: return video
        server.start()
        val port = server.listeningPort
        if (httpServerHolder == null || !httpServerHolder.compareAndSet(null, server)) {
            if (httpServerHolder != null) {
                server.stop()
                val activePort = httpServerHolder.get()?.listeningPort ?: 0
                return if (activePort > 0) video.copyHttpServer(activePort) else video
            }
        }
        return if (port > 0) video.copyHttpServer(port) else video
    }

    @Suppress("RethrowCaughtException")
    private suspend fun downloadEpisode(download: Download, generation: Long) {
        episodeIoMutex(download.episode.id).withLock {
            if (!generationTracker.isCurrent(download.episode.id, generation)) {
                throw CancellationException()
            }
            val previousState = download.interruptedState ?: download.status
            download.interruptedState = null
            urlRefreshCoordinator.seedEpoch(download.episode.id, download.urlEpoch)

            val animeDir = provider.getAnimeDir(download.anime.ogTitle, download.source)
            // ANZ -->
            val episodeDirname = provider.getEpisodeDirName(download.episode.name, download.episode.scanlator, download.episode.url)
            // ANZ <--
            val sandboxDir = File(context.getExternalFilesDir("downloads"), episodeDirname)
            if (!sandboxDir.exists() && !sandboxDir.mkdirs()) {
                throw IOException("Failed to create sandbox directory: ${sandboxDir.absolutePath}")
            }

            val videoFilename = DiskUtil.buildValidFilename(download.episode.name)
            notifier.onProgressChange(download)

            val httpServerHolder = AtomicReference<HttpServer?>(null)
            episodeRateLimiters[download.episode.id] = EpisodeRateLimiter {
                preferences.downloadSpeedLimit().get().coerceAtLeast(0).toLong() * KIB_BYTES
            }
            var terminalFailure = false
            try {
                currentCoroutineContext().ensureActive()

                if (previousState == Download.State.FINALIZING) {
                    val alreadyCommitted = animeDir.findFile(episodeDirname)?.hasPlayableVideo() == true
                    if (alreadyCommitted) {
                        completeAlreadyCommittedDownload(download, animeDir, episodeDirname, sandboxDir)
                        return@withLock
                    }
                    val recovered = findRecoverableSandboxVideo(sandboxDir, videoFilename)
                    if (recovered != null) {
                        val recoveredUni = UniFile.fromFile(recovered)
                            ?: throw IOException("Recovered file is inaccessible: ${recovered.absolutePath}")
                        val ext = recovered.extension.takeIf { it in RECOVERABLE_EXTENSIONS }
                        finalizeDownload(download, recoveredUni, animeDir, episodeDirname, overrideExt = ext)
                        return@withLock
                    }
                }

                if (previousState == Download.State.MERGING) {
                    cleanIncompleteMergeArtifacts(sandboxDir, animeDir, episodeDirname, videoFilename)
                }

                download.status = Download.State.DOWNLOADING
                notifyProgress(download)

                val initialVideo = retry(download) {
                    download.video?.takeIf { it.videoUrl.isRemote() } ?: resolveVideoForDownload(download)
                }
                val effectiveVideo = applyHttpServerIfNeeded(download, initialVideo, httpServerHolder)
                download.video = effectiveVideo
                download.engineType = detectEngineType(effectiveVideo)
                store.update(download, force = true)

                currentCoroutineContext().ensureActive()

                // ANZ -->
                val videoFile = coroutineScope {
                    val subtitleDeferred = async {
                        try {
                            downloadSubtitles(download, effectiveVideo, sandboxDir, videoFilename)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logcat(LogPriority.WARN, e) { "Subtitles failed but continuing download: ${e.message}" }
                        }
                    }

                    if (download.changeDownloader) {
                        subtitleDeferred.await()
                        val success = externalDownload(download, animeDir, episodeDirname)
                        if (success) {
                            return@coroutineScope null
                        } else {
                            throw IOException("Could not open external downloader")
                        }
                    }

                    val downloaded = executeSelectedEngine(
                        download = download,
                        sandboxDir = sandboxDir,
                        videoFilename = videoFilename,
                        httpServerHolder = httpServerHolder,
                    )
                    subtitleDeferred.await()
                    downloaded
                } ?: return@withLock
                // ANZ <--

                if (videoFile.length() <= 0L || !videoFile.hasValidVideoSignature()) {
                    videoFile.delete()
                    throw IOException("Downloaded video failed validation")
                }

                val remuxed = try {
                    remuxSidecars(download, videoFile, sandboxDir, videoFilename)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "Sidecar remux skipped: ${e.message}" }
                    null
                }

                finalizeDownload(
                    download = download,
                    videoFile = remuxed?.file ?: videoFile,
                    publicDir = animeDir,
                    filename = episodeDirname,
                    overrideExt = remuxed?.extension,
                )
            } catch (e: CancellationException) {
                if (download.status != Download.State.PAUSED) {
                    cleanupEpisodeTempDirs(download)
                    urlRefreshCoordinator.reset(download.episode.id)
                } else {
                    cleanPartialTransientFiles(sandboxDir, animeDir, episodeDirname)
                }
                throw e
            } catch (e: Exception) {
                terminalFailure = true
                cleanupEpisodeTempDirs(download)
                urlRefreshCoordinator.reset(download.episode.id)
                throw e
            } finally {
                episodeRateLimiters.remove(download.episode.id)
                httpServerHolder.getAndSet(null)?.stop()
                if (terminalFailure) {
                    cleanPartialTransientFiles(sandboxDir, animeDir, episodeDirname)
                }
            }
        }
    }

    private suspend fun executeSelectedEngine(
        download: Download,
        sandboxDir: File,
        videoFilename: String,
        httpServerHolder: AtomicReference<HttpServer?>,
    ): UniFile {
        return try {
            runEngineByType(download, sandboxDir, videoFilename, httpServerHolder)
        } catch (e: RerouteEngineException) {
            download.updateMetadata(engineType = e.newEngineType)
            store.update(download, force = true)
            runEngineByType(download, sandboxDir, videoFilename, httpServerHolder)
        }
    }

    private suspend fun runEngineByType(
        download: Download,
        sandboxDir: File,
        videoFilename: String,
        httpServerHolder: AtomicReference<HttpServer?>,
    ): UniFile {
        return when (download.engineType) {
            ENGINE_TORRENT -> torrentDownload(download, sandboxDir, videoFilename)
            ENGINE_HLS -> nativeHlsDownload(download, sandboxDir, videoFilename, httpServerHolder)
            ENGINE_DASH -> UniFile.fromFile(dashDownload(download, sandboxDir, videoFilename, httpServerHolder))
                ?: throw IOException("Failed to wrap DASH output file")
            else -> internalDownload(
                download = download,
                sandboxDir = sandboxDir,
                filename = videoFilename,
                httpServerHolder = httpServerHolder,
            )
        }
    }

    private suspend fun completeAlreadyCommittedDownload(
        download: Download,
        animeDir: UniFile,
        episodeDirname: String,
        sandboxDir: File,
    ) {
        cache.addEpisode(episodeDirname, animeDir, download.anime)
        sandboxDir.deleteRecursively()
        animeDir.findFile(episodeDirname + TMP_DIR_SUFFIX)?.delete()
        urlRefreshCoordinator.reset(download.episode.id)
        download.status = Download.State.DOWNLOADED
        download.progress = FULL_PROGRESS
        notifyProgress(download)
        synchronized(queueLock) {
            _queueState.update { it - download }
            store.remove(download)
        }
        notifier.dismissProgress(download)
    }

    private fun findRecoverableSandboxVideo(sandboxDir: File, videoFilename: String): File? {
        val candidates = listOf(
            File(sandboxDir, "$videoFilename.mkv"),
            File(sandboxDir, "$videoFilename.mp4"),
            File(sandboxDir, "$videoFilename.ts"),
            File(sandboxDir, "$videoFilename.tmp"),
        )
        return candidates.firstOrNull { it.isFile && it.length() > 0L && it.hasValidVideoSignature() }
    }

    private fun cleanIncompleteMergeArtifacts(
        sandboxDir: File,
        animeDir: UniFile,
        episodeDirname: String,
        videoFilename: String,
    ) {
        logcat(LogPriority.WARN) { "Recovery: Cleaning incomplete merge artifacts for ${episodeDirname}" }
        File(sandboxDir, "$videoFilename.remux.tmp").delete()
        File(sandboxDir, "$videoFilename.ffmpeg.tmp").delete()
        animeDir.findFile(episodeDirname + TMP_DIR_SUFFIX)?.delete()
    }

    private fun cleanPartialTransientFiles(
        sandboxDir: File,
        animeDir: UniFile,
        episodeDirname: String,
    ) {
        if (sandboxDir.exists()) {
            sandboxDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".part.tmp") ||
                    file.name.endsWith(".remux.tmp") ||
                    file.name.endsWith(".ffmpeg.tmp")
                ) {
                    file.delete()
                }
            }
        }
        runCatching {
            animeDir.findFile(episodeDirname + TMP_DIR_SUFFIX)?.delete()
        }
    }
    // ANZ <--

    private fun checkFreeSpace(dir: File, requiredSize: Long) {
        val stats = StatFs(dir.absolutePath)
        val available = stats.availableBlocksLong * stats.blockSizeLong
        if (available < requiredSize + MIN_DISK_SPACE) {
            throw IOException(context.stringResource(MR.strings.download_insufficient_space))
        }
    }

    // ANZ -->
    private suspend fun downloadSubtitles(
        download: Download,
        video: Video,
        sandboxDir: File,
        videoFilename: String,
    ) {
        val tracks = download.selectedSubtitleTracks.ifEmpty { video.subtitleTracks }
        if (tracks.isEmpty()) return

        val headers = getHeaders(video, download.source.headers)
        val trackCounter = AtomicInteger(0)
        coroutineScope {
            tracks.forEach { originalTrack ->
                launch {
                    val resolvedTracks = StremioSubtitleResolver.resolve(originalTrack, headers)
                    resolvedTracks.forEach { track ->
                        if (track.url.isBlank()) return@forEach
                        val idx = trackCounter.getAndIncrement()
                        val result = SubtitleDownloader.downloadSubtitleToFile(
                            track = track,
                            destDir = sandboxDir,
                            baseFilename = videoFilename,
                            headers = headers,
                            trackIndex = idx,
                        )
                        result.onFailure { err ->
                            logcat(LogPriority.WARN, err) { "Subtitle download skipped: ${track.url}" }
                        }
                    }
                }
            }
        }
    }
    // ANZ <--

    // ANZ -->
    /**
     * Muxes the subtitle sidecars of [download] into the finished video, so the episode stays a
     * single self-contained file.
     *
     * Sidecars are deliberately kept separate until this point: a subtitle that is unreachable,
     * malformed or blocked by the hoster must never fail an episode whose video is already on
     * disk. The remux only reads and writes local files, and returns `null` on any problem so the
     * caller finalizes the plain video file with its sidecars, exactly like before.
     */
    private suspend fun remuxSidecars(
        download: Download,
        videoFile: UniFile,
        sandboxDir: File,
        videoFilename: String,
    ): RemuxResult? {
        if (!preferences.remuxSidecarSubtitles().get()) return null
        val source = getLocalFile(videoFile)?.takeIf { it.length() > 0L }
        val subtitles = collectSidecarSubtitles(sandboxDir, videoFilename)
        return if (source != null && subtitles.isNotEmpty() && hasSpaceForRemux(source, sandboxDir)) {
            performRemux(download, source, sandboxDir, videoFilename, subtitles)
        } else {
            null
        }
    }

    private suspend fun performRemux(
        download: Download,
        source: File,
        sandboxDir: File,
        videoFilename: String,
        subtitles: List<SidecarSubtitle>,
    ): RemuxResult? {
        val output = File(sandboxDir, "$videoFilename.remux.tmp")
        download.status = Download.State.MERGING
        download.progress = 0
        download.activeThreads = 0
        notifyProgress(download)

        // Matroska can technically store WebVTT (S_TEXT/WEBVTT), but Android players routinely
        // ignore that codec, so VTT is always converted: ASS keeps the styling, SubRip is the
        // fallback used when a cue cannot be converted.
        val codecs = if (subtitles.any { it.needsConversion }) listOf("ass", "srt") else listOf("copy")
        var result: RemuxResult? = null
        for (codec in codecs) {
            output.delete()
            if (runFFmpegRemux(download, source, output, subtitles, codec)) {
                result = publishRemuxedFile(download, source, output, sandboxDir, videoFilename)
                break
            }
            logcat(LogPriority.WARN) { "Sidecar remux with '$codec' failed" }
        }

        if (result == null) {
            output.delete()
            logcat(LogPriority.WARN) { "Keeping plain video file and subtitle sidecars" }
        }
        return result
    }

    private fun publishRemuxedFile(
        download: Download,
        source: File,
        output: File,
        sandboxDir: File,
        videoFilename: String,
    ): RemuxResult? {
        if (!output.exists() || output.length() <= 0L || !output.hasValidVideoSignature()) {
            output.delete()
            return null
        }
        val muxed = File(sandboxDir, "$videoFilename.mkv")
        // The DASH engine already produces that exact path; renaming onto it is atomic, so the
        // file is only deleted first when it is a different artifact.
        if (muxed.absolutePath != source.absolutePath) muxed.delete()
        if (!output.renameTo(muxed)) {
            output.copyTo(muxed, overwrite = true)
            output.delete()
        }
        // Delete original un-muxed source video if it was a different file to prevent storage leakage
        if (source.absolutePath != muxed.absolutePath) {
            source.delete()
        }
        // Clean up all subtitle sidecars in the sandbox so none linger as duplicates
        sandboxDir.listFiles()?.forEach { file ->
            val ext = file.extension.lowercase()
            if (file.name.startsWith("$videoFilename.") && ext in SIDECAR_SUBTITLE_EXTENSIONS) {
                file.delete()
            }
        }
        download.progress = FULL_PROGRESS
        notifyProgress(download)
        return UniFile.fromFile(muxed)?.let { RemuxResult(it, "mkv") }
    }

    private suspend fun runFFmpegRemux(
        download: Download,
        source: File,
        output: File,
        subtitles: List<SidecarSubtitle>,
        convertedCodec: String,
    ): Boolean {
        val arguments = buildRemuxArguments(source, output, subtitles, convertedCodec)
        val duration = download.totalDuration
        val lastNotified = AtomicLong(System.currentTimeMillis())

        val logCallback = LogCallback { log ->
            if (log.level <= Level.AV_LOG_WARNING) {
                logcat(LogPriority.WARN) { "FFmpeg remux: ${log.message}" }
            }
        }
        val statCallback = StatisticsCallback { stats ->
            if (duration > 0L) {
                val seconds = stats.time / MILLIS_PER_SECOND
                download.progress = (FULL_PROGRESS * seconds / duration).toInt().coerceIn(0, FULL_PROGRESS - 1)
            }
            val now = System.currentTimeMillis()
            val prev = lastNotified.get()
            if (now - prev > REMUX_NOTIFY_INTERVAL_MS && lastNotified.compareAndSet(prev, now)) {
                notifier.onProgressChange(download)
            }
        }

        return ffmpegMutex.withLock {
            suspendCancellableCoroutine { continuation ->
                val session = FFmpegKit.executeWithArgumentsAsync(
                    arguments,
                    { continuation.resume(ReturnCode.isSuccess(it.getReturnCode())) },
                    logCallback,
                    statCallback,
                )
                continuation.invokeOnCancellation {
                    session.cancel()
                    output.delete()
                }
            }
        }
    }
    // ANZ <--

    // ANZ -->
    private suspend fun finalizeDownload(
        download: Download,
        videoFile: UniFile,
        publicDir: UniFile,
        filename: String,
        // Container to advertise for the finished file. A subtitle remux always outputs
        // Matroska, so the caller must be able to override the extension derived from the URL.
        overrideExt: String? = null,
    ) {
        if (videoFile.length() <= 0L || !videoFile.hasValidVideoSignature()) {
            throw IOException("Cannot finalize empty or invalid video file")
        }
        if (download.engineType == ENGINE_NORMAL &&
            download.totalSize > 0L &&
            videoFile.length() != download.totalSize
        ) {
            throw IOException("Cannot finalize truncated file: ${videoFile.length()} / ${download.totalSize}")
        }

        download.status = Download.State.FINALIZING
        download.progress = 0
        notifyProgress(download)
        store.update(download, force = true)

        val videoFilename = DiskUtil.buildValidFilename(download.episode.name)
        val finalExt = overrideExt ?: resolveFinalExtension(download, videoFile)
        val finalName = "$videoFilename.$finalExt"

        // ANZ -->
        if (publicDir.uri.scheme != "file") {
            finalizeDownloadDirectOnSaf(
                download = download,
                videoFile = videoFile,
                publicDir = publicDir,
                filename = filename,
                videoFilename = videoFilename,
                finalName = finalName,
            )
            return
        }
        // ANZ <--

        val tmpFilename = filename + TMP_DIR_SUFFIX
        val destDir = publicDir.findFile(tmpFilename)
            ?: publicDir.createDirectory(tmpFilename)
            ?: throw IOException("Could not create temporary episode directory: $tmpFilename")

        try {
            stageVideoAndSidecarsToTempDir(
                download = download,
                videoFile = videoFile,
                destDir = destDir,
                videoFilename = videoFilename,
                finalName = finalName,
                episodeDirname = filename,
            )

            val stagedVideo = destDir.findFile(finalName)
            if (stagedVideo == null || stagedVideo.length() <= 0L || !stagedVideo.hasValidVideoSignature()) {
                throw IOException("Staged video validation failed before commit: $finalName")
            }

            commitTempDirAtomically(destDir, publicDir, filename, download)

            val committedDir = publicDir.findFile(filename)
            if (committedDir == null || !committedDir.hasPlayableVideo()) {
                throw IOException("Committed episode directory failed validation: $filename")
            }

            cache.addEpisode(filename, publicDir, download.anime)
            if (isLocalFile(videoFile)) {
                getLocalFile(videoFile)?.parentFile?.deleteRecursively()
            }
            urlRefreshCoordinator.reset(download.episode.id)

            download.status = Download.State.DOWNLOADED
            download.progress = FULL_PROGRESS
            notifyProgress(download)

            synchronized(queueLock) {
                _queueState.update { it - download }
                store.remove(download)
            }
            notifier.dismissProgress(download)
        } catch (e: Exception) {
            runCatching { destDir.delete() }
            throw e
        }
    }

    // ANZ -->
    @Suppress("LongParameterList")
    private suspend fun finalizeDownloadDirectOnSaf(
        download: Download,
        videoFile: UniFile,
        publicDir: UniFile,
        filename: String,
        videoFilename: String,
        finalName: String,
    ) {
        val existedBefore = publicDir.findFile(filename) != null
        val finalDir = publicDir.findFile(filename)
            ?: publicDir.createDirectory(filename)
            ?: throw IOException("Could not create episode directory: $filename")
        val tmpVideoName = "$videoFilename.tmp"
        var tmpTarget: UniFile? = null

        try {
            val existingFinal = finalDir.findFile(finalName)
            val alreadyMatches = existingFinal != null &&
                existingFinal.length() > 0L &&
                existingFinal.length() == videoFile.length() &&
                existingFinal.hasValidVideoSignature()

            if (!alreadyMatches) {
                finalDir.findFile(tmpVideoName)?.delete()
                val created = finalDir.createFile(tmpVideoName)
                    ?: throw IOException("Could not create destination file: $tmpVideoName")
                tmpTarget = created
                copyUniFile(videoFile, created, download)
                if (created.length() <= 0L || !created.hasValidVideoSignature()) {
                    throw IOException("Staged video validation failed before commit: $tmpVideoName")
                }
                existingFinal?.delete()
                if (!created.renameTo(finalName)) {
                    logcat(LogPriority.WARN) {
                        "Finalize: SAF file rename failed for $tmpVideoName -> $finalName, falling back to copy"
                    }
                    val renamedTarget = finalDir.createFile(finalName)
                        ?: throw IOException("Could not create destination file: $finalName")
                    copyUniStream(created, renamedTarget, download, AtomicLong(0L), created.length().coerceAtLeast(1L))
                    created.delete()
                }
                tmpTarget = null
            }

            copySidecarsToDir(videoFile, finalDir, videoFilename, filename)

            if (!finalDir.hasPlayableVideo()) {
                throw IOException("Committed episode directory failed validation: $filename")
            }

            cache.addEpisode(filename, publicDir, download.anime)
            if (isLocalFile(videoFile)) {
                getLocalFile(videoFile)?.parentFile?.deleteRecursively()
            }
            urlRefreshCoordinator.reset(download.episode.id)

            download.status = Download.State.DOWNLOADED
            download.progress = FULL_PROGRESS
            notifyProgress(download)

            synchronized(queueLock) {
                _queueState.update { it - download }
                store.remove(download)
            }
            notifier.dismissProgress(download)
        } catch (e: Exception) {
            runCatching { tmpTarget?.delete() }
            if (!existedBefore) {
                runCatching { finalDir.delete() }
            }
            throw e
        }
    }

    private fun copySidecarsToDir(
        videoFile: UniFile,
        destDir: UniFile,
        videoFilename: String,
        episodeDirname: String,
    ) {
        val sandboxDir = getLocalFile(videoFile)?.parentFile
            ?: File(context.getExternalFilesDir("downloads"), episodeDirname)
        sandboxDir.listFiles()?.forEach { file ->
            val ext = file.extension.lowercase(Locale.ROOT)
            val isSubFile = file.nameWithoutExtension.startsWith(videoFilename) && file.name != videoFile.name
            val isSidecar = isSubFile &&
                ext in SIDECAR_SUBTITLE_EXTENSIONS &&
                !file.name.endsWith(".part") &&
                !file.name.endsWith(".tmp")
            if (isSidecar && file.length() > 0L) {
                destDir.findFile(file.name)?.delete()
                val subFile = destDir.createFile(file.name) ?: return@forEach
                copyLocalFileToUniFile(file, subFile)
            }
        }
    }
    // ANZ <--

    private fun resolveFinalExtension(download: Download, videoFile: UniFile): String {
        if (download.engineType == ENGINE_DASH) return "mkv"
        val sourceExt = videoFile.name?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
        if (sourceExt == "mp4" || download.video?.videoUrl?.contains(".mp4", ignoreCase = true) == true) {
            return "mp4"
        }
        return "mkv"
    }

    private suspend fun stageVideoAndSidecarsToTempDir(
        download: Download,
        videoFile: UniFile,
        destDir: UniFile,
        videoFilename: String,
        finalName: String,
        episodeDirname: String,
    ) {
        val destFile = destDir.findFile(finalName)
        val sameUri = destFile != null && destFile.uri == videoFile.uri
        val sameValidSize = destFile != null &&
            destFile.length() > 0L &&
            destFile.length() == videoFile.length() &&
            destFile.hasValidVideoSignature()
        val isAlreadyAtDestination = sameUri || sameValidSize

        if (!isAlreadyAtDestination) {
            destFile?.delete()
            destDir.findFile("$videoFilename.tmp")?.delete()

            val localSource = getLocalFile(videoFile)
            val localDestDir = if (destDir.uri.scheme == "file") getLocalFile(destDir) else null
            if (localSource != null && localDestDir != null) {
                val localDestFile = File(localDestDir, finalName)
                if (localSource.renameTo(localDestFile)) {
                    logcat(LogPriority.INFO) {
                        "Finalize: Instant rename success: ${localSource.name} -> ${localDestFile.name}"
                    }
                } else {
                    val target = destDir.createFile(finalName)
                        ?: throw IOException("Could not create destination file: $finalName")
                    copyUniFile(videoFile, target, download)
                }
            } else {
                val target = destDir.createFile(finalName)
                    ?: throw IOException("Could not create destination file: $finalName")
                copyUniFile(videoFile, target, download)
            }
        }

        val sandboxDir = getLocalFile(videoFile)?.parentFile
            ?: File(context.getExternalFilesDir("downloads"), episodeDirname)
        sandboxDir.listFiles()?.forEach { file ->
            val ext = file.extension.lowercase(Locale.ROOT)
            val isSubFile = file.nameWithoutExtension.startsWith(videoFilename) && file.name != videoFile.name
            val isSidecar = isSubFile &&
                ext in SIDECAR_SUBTITLE_EXTENSIONS &&
                !file.name.endsWith(".part") &&
                !file.name.endsWith(".tmp")
            if (isSidecar && file.length() > 0L) {
                destDir.findFile(file.name)?.delete()
                val subFile = destDir.createFile(file.name) ?: return@forEach
                copyLocalFileToUniFile(file, subFile)
            }
        }
    }

    private suspend fun commitTempDirAtomically(
        destDir: UniFile,
        publicDir: UniFile,
        filename: String,
        // ANZ -->
        download: Download,
        // ANZ <--
    ) {
        val existingFinal = publicDir.findFile(filename)
        if (existingFinal == null) {
            if (destDir.renameTo(filename)) return
            val targetDir = publicDir.createDirectory(filename)
                ?: throw IOException("Could not create episode directory: $filename")
            try {
                // ANZ -->
                copyUniDirChildren(destDir, targetDir, download)
                // ANZ <--
                if (!targetDir.hasPlayableVideo()) {
                    throw IOException("Copied episode directory failed validation: $filename")
                }
                destDir.delete()
            } catch (e: Exception) {
                runCatching { targetDir.delete() }
                throw e
            }
            return
        }

        val backupName = filename + BACKUP_DIR_SUFFIX
        publicDir.findFile(backupName)?.delete()
        if (existingFinal.renameTo(backupName)) {
            val backupDir = publicDir.findFile(backupName)
            var createdTarget: UniFile? = null
            try {
                if (!destDir.renameTo(filename)) {
                    val targetDir = publicDir.createDirectory(filename)
                        ?: throw IOException("Could not create episode directory: $filename")
                    createdTarget = targetDir
                    // ANZ -->
                    copyUniDirChildren(destDir, targetDir, download)
                    // ANZ <--
                    destDir.delete()
                }
                val committed = publicDir.findFile(filename)
                if (committed == null || !committed.hasPlayableVideo()) {
                    throw IOException("Committed directory invalid after backup swap: $filename")
                }
                backupDir?.delete()
            } catch (e: Exception) {
                runCatching { createdTarget?.delete() }
                runCatching { publicDir.findFile(filename)?.delete() }
                runCatching { backupDir?.renameTo(filename) }
                throw e
            }
            return
        }

        // SAF refused directory rename for existingFinal; verify destDir completely before replacing children
        logcat(LogPriority.WARN) { "Finalize: SAF backup rename unsupported, replacing verified files in $filename" }
        val stagedChildren = destDir.listFiles().orEmpty().filter { it.isFile && it.length() > 0L }
        if (stagedChildren.isEmpty()) {
            throw IOException("No staged files found for SAF fallback commit")
        }
        val oldNames = existingFinal.listFiles().orEmpty().mapNotNull { it.name }.toSet()
        val newNames = stagedChildren.mapNotNull { it.name }.toSet()
        // ANZ -->
        val totalFallbackBytes = stagedChildren.sumOf { it.length().coerceAtLeast(0L) }.coerceAtLeast(1L)
        val fallbackCopied = AtomicLong(0L)
        for (child in stagedChildren) {
            val childName = child.name ?: continue
            existingFinal.findFile(childName)?.delete()
            val targetFile = existingFinal.createFile(childName)
                ?: throw IOException("Could not create file while finalizing: $childName")
            copyUniStream(child, targetFile, download, fallbackCopied, totalFallbackBytes)
        }
        // ANZ <--
        oldNames.filterNot { it in newNames }.forEach { staleName ->
            existingFinal.findFile(staleName)?.delete()
        }
        destDir.delete()
    }

    private suspend fun copyUniDirChildren(
        srcDir: UniFile,
        targetDir: UniFile,
        // ANZ -->
        download: Download,
        // ANZ <--
    ) {
        // ANZ -->
        val children = srcDir.listFiles().orEmpty()
        val totalBytes = children.sumOf { it.length().coerceAtLeast(0L) }.coerceAtLeast(1L)
        val copiedSoFar = AtomicLong(0L)
        for (child in children) {
            currentCoroutineContext().ensureActive()
            val childName = child.name ?: continue
            val targetFile = targetDir.createFile(childName)
                ?: throw IOException("Could not create file while finalizing: $childName")
            copyUniStream(child, targetFile, download, copiedSoFar, totalBytes)
        }
        // ANZ <--
    }

    private suspend fun copyUniStream(
        source: UniFile,
        dest: UniFile,
        // ANZ -->
        download: Download,
        copiedSoFar: AtomicLong,
        totalBytes: Long,
        // ANZ <--
    ) {
        val buffer = BufferPool.obtain()
        try {
            source.openInputStream().use { input ->
                dest.openOutputStream().use { output ->
                    var read: Int
                    // ANZ -->
                    var lastUpdate = System.currentTimeMillis()
                    while (input.read(buffer).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, read)
                        val done = copiedSoFar.addAndGet(read.toLong())
                        val now = System.currentTimeMillis()
                        if (now - lastUpdate > FINALIZE_NOTIFY_INTERVAL_MS) {
                            val pct = ((done.toDouble() / totalBytes.coerceAtLeast(1L)) * FULL_PROGRESS)
                                .toInt()
                                .coerceIn(0, FULL_PROGRESS - 1)
                            download.progress = pct
                            notifyProgress(download)
                            store.update(download)
                            lastUpdate = now
                        }
                    }
                    // ANZ <--
                    output.flush()
                    runCatching { (output as? FileOutputStream)?.fd?.sync() }
                }
            }
        } finally {
            BufferPool.recycle(buffer)
        }
    }

    private fun copyLocalFileToUniFile(source: File, dest: UniFile) {
        val buffer = BufferPool.obtain()
        try {
            source.inputStream().use { input ->
                dest.openOutputStream().use { output ->
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
        } finally {
            BufferPool.recycle(buffer)
        }
    }

    private suspend fun copyUniFile(source: UniFile, dest: UniFile, download: Download) {
        val buffer = BufferPool.obtain()
        try {
            source.openInputStream().use { input ->
                dest.openOutputStream().use { output ->
                    var bytesCopied = 0L
                    val totalBytes = source.length()
                    var read: Int
                    var lastUpdate = System.currentTimeMillis()

                    while (input.read(buffer).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, read)
                        bytesCopied += read

                        val now = System.currentTimeMillis()
                        // ANZ -->
                        if (now - lastUpdate > FINALIZE_NOTIFY_INTERVAL_MS || bytesCopied == totalBytes) {
                            val ratio = bytesCopied.toDouble() / totalBytes.coerceAtLeast(1L)
                            download.progress = (ratio * FULL_PROGRESS)
                                .toInt()
                                .coerceIn(0, FULL_PROGRESS - 1)
                            notifyProgress(download)
                            store.update(download)
                            lastUpdate = now
                        }
                        // ANZ <--
                    }
                    output.flush()
                    runCatching { (output as? FileOutputStream)?.fd?.sync() }
                }
            }
        } finally {
            BufferPool.recycle(buffer)
        }
    }

    private fun getHeaders(video: Video, fallbackHeaders: Headers? = null): Headers {
        return DownloadHttpPolicy.buildDownloadHeaders(
            sourceHeaders = fallbackHeaders,
            videoHeaders = video.headers,
            defaultUserAgent = networkHelper.defaultUserAgentProvider(),
        )
    }

    private suspend fun internalDownload(
        download: Download,
        sandboxDir: File,
        filename: String,
        streamUrlOverride: String? = null,
        isTorrentStream: Boolean = false,
        httpServerHolder: AtomicReference<HttpServer?>? = null,
    ): UniFile {
        var currentVideo = download.video!!
        var activeUrl = streamUrlOverride ?: currentVideo.videoUrl

        // Scheme Validation: this engine fetches over OkHttp, so only http(s) is usable. A local
        // URI here means the video resolved to an existing download instead of the source's stream.
        if (!activeUrl.startsWith("http", ignoreCase = true)) {
            throw IllegalArgumentException(
                "Cannot download from non-HTTP URL (scheme: ${activeUrl.substringBefore(":")})",
            )
        }

        val client = if (isTorrentStream) networkHelper.torrentClient else networkHelper.downloadClient
        val sourceKey = sourceKey(download)
        var headers = getHeaders(currentVideo, download.source.headers)
        var probe: RangeProbeResult? = null

        if (!isTorrentStream) {
            probe = probeDirectStream(
                download = download,
                client = client,
                initialVideo = currentVideo,
                initialHeaders = headers,
                httpServerHolder = httpServerHolder,
            ) { refreshedVideo ->
                currentVideo = refreshedVideo
                activeUrl = refreshedVideo.videoUrl
                headers = getHeaders(refreshedVideo, download.source.headers)
            }
            val detectedFromContentType = detectEngineType(currentVideo, probe.contentType)
            if (detectedFromContentType != ENGINE_NORMAL) {
                throw RerouteEngineException(detectedFromContentType)
            }
            if (probe.contentLength > 0L) {
                checkFreeSpace(sandboxDir, probe.contentLength)
            }
        } else if (download.totalSize > 0L) {
            checkFreeSpace(sandboxDir, download.totalSize)
        }

        val host = hostFromUrl(activeUrl).orEmpty()
        val conns = if (isTorrentStream) 1 else calculateDynamicConcurrency(host)
        val canMultiRange = !isTorrentStream &&
            probe?.supportsRange == true &&
            (probe.contentLength > MULTI_RANGE_MIN_SIZE) &&
            conns > 1

        if (canMultiRange && probe != null) {
            try {
                return downloadDirectMultiRange(
                    download = download,
                    sandboxDir = sandboxDir,
                    filename = filename,
                    client = client,
                    probe = probe,
                    initialConns = conns,
                    httpServerHolder = httpServerHolder,
                )
            } catch (_: RangeIgnoredException) {
                logcat(LogPriority.WARN) {
                    "Server ignored Range (returned 200 OK); downgrading to single-stream for ${download.episode.name}"
                }
                download.updateMetadata(useRange = false)
                download.partProgress.clear()
                download.updateProgress(0L, probe.contentLength, false)
                store.update(download, force = true)
            }
        }

        return downloadDirectSingleStream(
            download = download,
            sandboxDir = sandboxDir,
            filename = filename,
            client = client,
            streamUrlOverride = streamUrlOverride,
            isTorrentStream = isTorrentStream,
            initialProbe = probe,
            httpServerHolder = httpServerHolder,
        )
    }

    @Suppress("RethrowCaughtException")
    private suspend fun probeDirectStream(
        download: Download,
        client: OkHttpClient,
        initialVideo: Video,
        initialHeaders: Headers,
        httpServerHolder: AtomicReference<HttpServer?>?,
        onVideoRefreshed: (Video) -> Unit,
    ): RangeProbeResult {
        var video = initialVideo
        var headers = initialHeaders
        val sourceKey = sourceKey(download)
        var attempt = 0
        var rateLimits = 0
        var refreshedOnNotFound = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val host = hostFromUrl(video.videoUrl)
            SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, host)
            val reqEpoch = download.urlEpoch
            try {
                val headProbe = globalConnectionSemaphore.withPermit {
                    val req = Request.Builder().url(video.videoUrl).headers(headers).head().build()
                    client.newCall(req).execute().use { res ->
                        checkProbeStatus(res, sourceKey, host, reqEpoch)
                        if (res.isSuccessful) RangeProbeResult.fromHeadResponse(res) else null
                    }
                }
                if (headProbe != null && detectEngineType(video, headProbe.contentType) != ENGINE_NORMAL) {
                    return headProbe
                }
                val mightBeSmallManifest = headProbe != null && headProbe.contentLength in 1L..MAX_MANIFEST_PROBE_BYTES
                val needsRangeGet = headProbe == null ||
                    !headProbe.supportsRange ||
                    headProbe.contentLength <= 0L ||
                    mightBeSmallManifest
                val finalProbe = if (!needsRangeGet && headProbe != null) {
                    headProbe
                } else {
                    globalConnectionSemaphore.withPermit {
                        val req = Request.Builder()
                            .url(video.videoUrl)
                            .headers(headers)
                            .header("Range", PROBE_RANGE_HEADER)
                            .build()
                        client.newCall(req).execute().use { res ->
                            checkProbeStatus(res, sourceKey, host, reqEpoch)
                            val sniff = readProbeSniffBytes(res)
                            detectManifestReroute(sniff.first, sniff.second)?.let { rerouteType ->
                                throw RerouteEngineException(rerouteType)
                            }
                            if (DownloadHttpPolicy.isLikelyHtmlOrCorrupt(res.header("Content-Type"), sniff.first, sniff.second)) {
                                throw CaptivePortalException("Probe received HTML/corrupt payload")
                            }
                            RangeProbeResult.fromRangeGetResponse(res)
                        }
                    }
                }

                val prevSize = download.totalSize
                val prevEtag = download.etag
                val sizeChanged = prevSize > 0L && finalProbe.contentLength > 0L && prevSize != finalProbe.contentLength
                val etagChanged = !prevEtag.isNullOrBlank() && !finalProbe.etag.isNullOrBlank() && prevEtag != finalProbe.etag
                if (sizeChanged || etagChanged) {
                    download.partProgress.clear()
                }
                val resolvedSize = if (finalProbe.contentLength > 0L) finalProbe.contentLength else prevSize
                download.updateMetadata(
                    totalSize = resolvedSize,
                    useRange = finalProbe.supportsRange && resolvedSize > 0L,
                    etag = finalProbe.etag,
                    lastModified = finalProbe.lastModified,
                )
                store.update(download, force = true)
                return finalProbe.copy(contentLength = resolvedSize)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RerouteEngineException) {
                throw e
            } catch (e: UrlExpiredHttpException) {
                video = refreshExpiredVideoUrl(download, e.epoch, httpServerHolder)
                headers = getHeaders(video, download.source.headers)
                onVideoRefreshed(video)
            } catch (e: RateLimitedHttpException) {
                rateLimits++
                if (rateLimits > MAX_RATE_LIMIT_EPOCHS) throw e
                SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, e.host ?: host)
            } catch (e: HttpException) {
                if (DownloadHttpPolicy.isPermanentFailure(e.code)) throw e
                attempt++
                if (attempt >= DEFAULT_RETRY_TIMES) throw e
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1))
            } catch (e: Exception) {
                attempt++
                if (attempt >= DEFAULT_RETRY_TIMES) {
                    return RangeProbeResult(
                        supportsRange = false,
                        contentLength = download.totalSize,
                        etag = download.etag,
                        lastModified = download.lastModified,
                        contentType = null,
                        statusCode = 0,
                    )
                }
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1))
            }
        }
    }

    private fun checkProbeStatus(res: Response, sourceKey: String, host: String?, reqEpoch: Int) {
        if (DownloadHttpPolicy.requiresUrlRefresh(res.code)) {
            throw UrlExpiredHttpException(res.code, reqEpoch)
        }
        if (DownloadHttpPolicy.isRateLimited(res.code)) {
            SourceCooldownRegistry.shared.recordRateLimit(sourceKey, host, res.header("Retry-After"))
            throw RateLimitedHttpException(res.code, host)
        }
        if (DownloadHttpPolicy.isPermanentFailure(res.code)) {
            throw HttpException(res.code)
        }
    }

    private fun readProbeSniffBytes(res: Response): Pair<ByteArray, Int> {
        val body = res.body ?: return ByteArray(0) to 0
        val buf = ByteArray(PROBE_SNIFF_BYTES)
        val stream = body.byteStream()
        var total = 0
        while (total < buf.size) {
            val r = stream.read(buf, total, buf.size - total)
            if (r <= 0) break
            total += r
        }
        return buf to total
    }

    private suspend fun downloadDirectMultiRange(
        download: Download,
        sandboxDir: File,
        filename: String,
        client: OkHttpClient,
        probe: RangeProbeResult,
        initialConns: Int,
        httpServerHolder: AtomicReference<HttpServer?>?,
    ): UniFile {
        val totalSize = probe.contentLength
        val chunkSize = if (totalSize > LARGE_FILE_THRESHOLD_BYTES) LARGE_RANGE_CHUNK_BYTES else RANGE_CHUNK_BYTES
        val numChunks = ((totalSize + chunkSize - 1L) / chunkSize).toInt()
        val tempFile = File(sandboxDir, "$filename.tmp")
        val ckptFile = File(sandboxDir, "$filename.ckpt")

        val completedChunks = loadOrResetRangeCheckpoint(
            tempFile = tempFile,
            ckptFile = ckptFile,
            totalSize = totalSize,
            chunkSize = chunkSize,
            probe = probe,
            numChunks = numChunks,
        )

        val initialDoneBytes = completedChunks.sumOf { idx -> rangeChunkLength(idx, totalSize, chunkSize) }
        val downloadedBytes = LongAdder().apply { add(initialDoneBytes) }
        val workerCount = initialConns.coerceIn(1, minOf(MAX_CONNS_PER_EPISODE, numChunks.coerceAtLeast(1)))
        download.activeThreads = workerCount
        download.update(initialDoneBytes, totalSize, false)
        notifyProgress(download)

        val nextChunkIdx = AtomicInteger(0)
        val maxConnsLimit = AtomicInteger(workerCount)
        val lastUpdateMs = AtomicLong(System.currentTimeMillis())
        val ckptLock = Any()
        val sourceKey = sourceKey(download)
        val currentVideoRef = AtomicReference(download.video!!)

        try {
            RandomAccessFile(tempFile, "rw").use { raf ->
                val fileChannel = raf.channel
                coroutineScope {
                    val workers = List(workerCount) { workerIdx ->
                        async {
                            while (isActive) {
                                if (download.status == Download.State.PAUSED) throw CancellationException()
                                if (workerIdx >= maxConnsLimit.get()) break

                                var idx = nextChunkIdx.getAndIncrement()
                                while (idx < numChunks && completedChunks.contains(idx)) {
                                    idx = nextChunkIdx.getAndIncrement()
                                }
                                if (idx >= numChunks) break

                                val chunkStart = idx.toLong() * chunkSize
                                val chunkLen = rangeChunkLength(idx, totalSize, chunkSize)
                                val chunkEnd = chunkStart + chunkLen - 1L

                                downloadSingleRangeChunk(
                                    download = download,
                                    client = client,
                                    probe = probe,
                                    currentVideoRef = currentVideoRef,
                                    httpServerHolder = httpServerHolder,
                                    sourceKey = sourceKey,
                                    fileChannel = fileChannel,
                                    chunkStart = chunkStart,
                                    chunkEnd = chunkEnd,
                                    expectedLen = chunkLen,
                                    downloadedBytes = downloadedBytes,
                                    workerIdx = workerIdx,
                                    totalSize = totalSize,
                                    lastUpdateMs = lastUpdateMs,
                                    onRateLimit = {
                                        val prev = maxConnsLimit.get()
                                        if (prev > 1) {
                                            maxConnsLimit.compareAndSet(prev, (prev / 2).coerceAtLeast(1))
                                            download.activeThreads = maxConnsLimit.get()
                                        }
                                    },
                                )

                                completedChunks.add(idx)
                                synchronized(ckptLock) {
                                    ckptFile.appendText("$idx\n")
                                }
                            }
                        }
                    }
                    workers.awaitAll()
                }
                fileChannel.force(true)
            }
        } catch (e: RangeIgnoredException) {
            tempFile.delete()
            ckptFile.delete()
            throw e
        }

        if (completedChunks.size != numChunks || tempFile.length() != totalSize) {
            throw IOException(
                "Direct multi-range incomplete: ${completedChunks.size}/$numChunks chunks, " +
                    "size=${tempFile.length()}/$totalSize",
            )
        }
        ckptFile.delete()
        download.update(totalSize, totalSize, true)
        notifyProgress(download)
        return UniFile.fromFile(tempFile) ?: throw IOException("Failed to wrap downloaded temp file")
    }

    @Suppress("LongParameterList")
    private suspend fun downloadSingleRangeChunk(
        download: Download,
        client: OkHttpClient,
        probe: RangeProbeResult,
        currentVideoRef: AtomicReference<Video>,
        httpServerHolder: AtomicReference<HttpServer?>?,
        sourceKey: String,
        fileChannel: java.nio.channels.FileChannel,
        chunkStart: Long,
        chunkEnd: Long,
        expectedLen: Long,
        downloadedBytes: LongAdder,
        workerIdx: Int,
        totalSize: Long,
        lastUpdateMs: AtomicLong,
        onRateLimit: () -> Unit,
    ) {
        retry(
            download = download,
            times = MAX_TRANSFER_RETRIES,
            onUrlExpired = { e ->
                val refreshed = refreshExpiredVideoUrl(download, e.epoch, httpServerHolder)
                currentVideoRef.set(refreshed)
            },
        ) {
            val video = currentVideoRef.get()
            val reqEpoch = download.urlEpoch
            val host = hostFromUrl(video.videoUrl)
            val headers = getHeaders(video, download.source.headers)
            globalConnectionSemaphore.withPermit {
                val reqBuilder = Request.Builder()
                    .url(video.videoUrl)
                    .headers(headers)
                    .header("Range", "bytes=$chunkStart-$chunkEnd")
                probe.ifRangeHeaderValue()?.let { reqBuilder.header("If-Range", it) }

                client.newCall(reqBuilder.build()).execute().use { res ->
                    if (DownloadHttpPolicy.requiresUrlRefresh(res.code)) {
                        throw UrlExpiredHttpException(res.code, reqEpoch)
                    }
                    if (DownloadHttpPolicy.isRateLimited(res.code)) {
                        SourceCooldownRegistry.shared.recordRateLimit(sourceKey, host, res.header("Retry-After"))
                        onRateLimit()
                        throw RateLimitedHttpException(res.code, host)
                    }
                    if (DownloadHttpPolicy.isPermanentFailure(res.code)) {
                        throw HttpException(res.code)
                    }
                    if (res.code == HTTP_OK) {
                        throw RangeIgnoredException()
                    }
                    if (res.code != HTTP_PARTIAL_CONTENT) {
                        throw IOException("Unexpected range HTTP ${res.code}")
                    }
                    if (!probe.matchesValidator(res)) {
                        throw RangeIgnoredException()
                    }

                    val contentType = res.header("Content-Type")
                    val stream = res.body?.byteStream() ?: throw IOException("Empty chunk body")
                    val written = streamBatchedToChannel(
                        stream = stream,
                        contentType = contentType,
                        fileChannel = fileChannel,
                        startOffset = chunkStart,
                        maxBytes = expectedLen,
                        download = download,
                        onBatchWritten = { batchLen, chunkSoFar ->
                            downloadedBytes.add(batchLen.toLong())
                            download.updatePartProgress(workerIdx, chunkSoFar, expectedLen)
                            val now = System.currentTimeMillis()
                            val prev = lastUpdateMs.get()
                            if (now - prev > DIRECT_NOTIFY_INTERVAL_MS && lastUpdateMs.compareAndSet(prev, now)) {
                                download.update(downloadedBytes.sum(), totalSize, false)
                                notifier.onProgressChange(download)
                                store.update(download)
                            }
                        },
                    )
                    if (written != expectedLen) {
                        downloadedBytes.add(-written)
                        throw IOException("Truncated chunk at $chunkStart: $written / $expectedLen")
                    }
                }
            }
        }
    }

    @Suppress("LongParameterList")
    private suspend fun streamBatchedToChannel(
        stream: InputStream,
        contentType: String?,
        fileChannel: java.nio.channels.FileChannel,
        startOffset: Long,
        maxBytes: Long,
        download: Download,
        onBatchWritten: (Int, Long) -> Unit,
    ): Long {
        val batchBuffer = BufferPool.obtain()
        val rateLimiter = episodeRateLimiters[download.episode.id]
        try {
            var batchPos = 0
            var totalWritten = 0L
            var firstValidated = false

            while (true) {
                currentCoroutineContext().ensureActive()
                if (download.status == Download.State.PAUSED) throw CancellationException()
                val spaceLeft = batchBuffer.size - batchPos
                val read = stream.read(batchBuffer, batchPos, spaceLeft)
                if (read == -1) break
                rateLimiter?.acquire(read)
                batchPos += read

                if (batchPos == batchBuffer.size) {
                    if (!firstValidated) {
                        if (DownloadHttpPolicy.isLikelyHtmlOrCorrupt(contentType, batchBuffer, batchPos)) {
                            throw CaptivePortalException("HTML/corrupt response disguised as media")
                        }
                        firstValidated = true
                    }
                    val writeLen = minOf(batchPos.toLong(), maxBytes - totalWritten).toInt().coerceAtLeast(0)
                    if (writeLen > 0) {
                        writeFullyToChannel(fileChannel, batchBuffer, writeLen, startOffset + totalWritten)
                        totalWritten += writeLen
                        onBatchWritten(writeLen, totalWritten)
                    }
                    batchPos = 0
                    if (totalWritten >= maxBytes) break
                }
            }

            if (batchPos > 0 && totalWritten < maxBytes) {
                if (!firstValidated && DownloadHttpPolicy.isLikelyHtmlOrCorrupt(contentType, batchBuffer, batchPos)) {
                    throw CaptivePortalException("HTML/corrupt response disguised as media")
                }
                val writeLen = minOf(batchPos.toLong(), maxBytes - totalWritten).toInt().coerceAtLeast(0)
                if (writeLen > 0) {
                    writeFullyToChannel(fileChannel, batchBuffer, writeLen, startOffset + totalWritten)
                    totalWritten += writeLen
                    onBatchWritten(writeLen, totalWritten)
                }
            }
            return totalWritten
        } finally {
            BufferPool.recycle(batchBuffer)
        }
    }

    private fun writeFullyToChannel(
        channel: java.nio.channels.FileChannel,
        buffer: ByteArray,
        length: Int,
        position: Long,
    ) {
        val byteBuf = ByteBuffer.wrap(buffer, 0, length)
        var pos = position
        while (byteBuf.hasRemaining()) {
            pos += channel.write(byteBuf, pos)
        }
    }

    private fun loadOrResetRangeCheckpoint(
        tempFile: File,
        ckptFile: File,
        totalSize: Long,
        chunkSize: Long,
        probe: RangeProbeResult,
        numChunks: Int,
    ): MutableSet<Int> {
        val completed = ConcurrentHashMap.newKeySet<Int>()
        val expectedHeader = "v1|$totalSize|$chunkSize|${probe.etag.orEmpty()}|${probe.lastModified.orEmpty()}"
        if (ckptFile.exists() && tempFile.exists() && tempFile.length() <= totalSize) {
            val lines = runCatching { ckptFile.readLines() }.getOrNull()
            if (!lines.isNullOrEmpty() && lines[0] == expectedHeader) {
                for (i in 1 until lines.size) {
                    val idx = lines[i].trim().toIntOrNull()
                    if (idx != null && idx in 0 until numChunks) {
                        val expectedEnd = (idx.toLong() * chunkSize) + rangeChunkLength(idx, totalSize, chunkSize)
                        if (tempFile.length() >= expectedEnd) {
                            completed.add(idx)
                        }
                    }
                }
                return completed
            }
        }
        tempFile.delete()
        ckptFile.delete()
        ckptFile.writeText("$expectedHeader\n")
        return completed
    }

    private fun rangeChunkLength(idx: Int, totalSize: Long, chunkSize: Long): Long {
        val start = idx.toLong() * chunkSize
        return minOf(chunkSize, totalSize - start).coerceAtLeast(0L)
    }

    @Suppress("RethrowCaughtException")
    private suspend fun downloadDirectSingleStream(
        download: Download,
        sandboxDir: File,
        filename: String,
        client: OkHttpClient,
        streamUrlOverride: String?,
        isTorrentStream: Boolean,
        initialProbe: RangeProbeResult?,
        httpServerHolder: AtomicReference<HttpServer?>?,
    ): UniFile {
        val tempFile = File(sandboxDir, "$filename.tmp")
        var currentVideo = download.video!!
        var activeUrl = streamUrlOverride ?: currentVideo.videoUrl
        var totalSize = download.totalSize
        var canRange = !isTorrentStream && (initialProbe?.supportsRange ?: (download.useRange == true))

        if (!isTorrentStream && totalSize > 0L && tempFile.exists() && tempFile.length() == totalSize) {
            if (tempFile.hasValidVideoSignature()) {
                download.update(totalSize, totalSize, true)
                return UniFile.fromFile(tempFile) ?: throw IOException("Failed to wrap completed file")
            }
            tempFile.delete()
        }

        download.activeThreads = 1
        download.partProgress.clear()
        val sourceKey = sourceKey(download)
        var attempt = 0
        var rateLimitHits = 0
        var lastError: Exception? = null

        while (attempt < MAX_TRANSFER_RETRIES) {
            currentCoroutineContext().ensureActive()
            if (download.status == Download.State.PAUSED) throw CancellationException()
            val host = hostFromUrl(activeUrl)
            SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, host)
            val reqEpoch = download.urlEpoch
            val headers = getHeaders(currentVideo, download.source.headers)

            var startOffset = if (canRange && tempFile.exists()) tempFile.length() else 0L
            if (totalSize > 0L && startOffset > totalSize) {
                tempFile.delete()
                startOffset = 0L
            } else if (!isTorrentStream && totalSize > 0L && startOffset == totalSize) {
                if (tempFile.hasValidVideoSignature()) {
                    download.update(totalSize, totalSize, true)
                    return UniFile.fromFile(tempFile) ?: throw IOException("Failed to wrap completed file")
                }
                tempFile.delete()
                startOffset = 0L
            }

            try {
                val finished = globalConnectionSemaphore.withPermit {
                    val reqBuilder = Request.Builder().url(activeUrl).headers(headers)
                    if (startOffset > 0L) {
                        reqBuilder.header("Range", "bytes=$startOffset-")
                        initialProbe?.ifRangeHeaderValue()?.let { reqBuilder.header("If-Range", it) }
                    }
                    client.newCall(reqBuilder.build()).execute().use { res ->
                        if (!isTorrentStream && DownloadHttpPolicy.requiresUrlRefresh(res.code)) {
                            throw UrlExpiredHttpException(res.code, reqEpoch)
                        }
                        if (!isTorrentStream && DownloadHttpPolicy.isRateLimited(res.code)) {
                            SourceCooldownRegistry.shared.recordRateLimit(sourceKey, host, res.header("Retry-After"))
                            throw RateLimitedHttpException(res.code, host)
                        }
                        if (DownloadHttpPolicy.isPermanentFailure(res.code)) {
                            throw HttpException(res.code)
                        }
                        if (res.code == HTTP_RANGE_NOT_SATISFIABLE && startOffset > 0L) {
                            if (totalSize > 0L && tempFile.length() == totalSize && tempFile.hasValidVideoSignature()) {
                                return@withPermit true
                            }
                            tempFile.delete()
                            throw RetryFromScratchException("HTTP 416 reset")
                        }
                        if (!res.isSuccessful) {
                            throw IOException("Unexpected HTTP ${res.code}")
                        }

                        val isResuming = startOffset > 0L &&
                            res.code == HTTP_PARTIAL_CONTENT &&
                            (initialProbe?.matchesValidator(res) != false)
                        val actualStart = if (isResuming) startOffset else 0L
                        if (!isResuming && startOffset > 0L) {
                            download.updateProgress(0L, totalSize, false)
                        }

                        val expectedBodyLen = res.header("Content-Length")?.toLongOrNull() ?: -1L
                        if (res.code == HTTP_OK && expectedBodyLen > 0L) {
                            totalSize = expectedBodyLen
                            download.totalSize = totalSize
                        }

                        val contentType = res.header("Content-Type")
                        if (!isTorrentStream && actualStart == 0L) {
                            val rerouteType = detectEngineType(currentVideo, contentType)
                            if (rerouteType != ENGINE_NORMAL) {
                                throw RerouteEngineException(rerouteType)
                            }
                        }

                        val stream = res.body?.byteStream() ?: throw IOException("Empty response body")
                        val bytesReadThisCall = streamBatchedToFile(
                            stream = stream,
                            outFile = tempFile,
                            append = isResuming,
                            contentType = contentType,
                            validateHeader = actualStart == 0L,
                            allowManifestReroute = !isTorrentStream && actualStart == 0L,
                            download = download,
                            initialOffset = actualStart,
                            totalSize = totalSize,
                        )

                        if (expectedBodyLen > 0L && bytesReadThisCall != expectedBodyLen) {
                            throw IOException("Truncated body: $bytesReadThisCall / $expectedBodyLen")
                        }
                        val totalWritten = actualStart + bytesReadThisCall
                        if (totalSize > 0L && totalWritten != totalSize) {
                            throw IOException("Incomplete download: $totalWritten / $totalSize")
                        }
                        if (totalWritten <= 0L) {
                            throw IOException("Downloaded zero bytes")
                        }
                        download.update(totalWritten, totalSize, true)
                        true
                    }
                }
                if (finished) {
                    return UniFile.fromFile(tempFile) ?: throw IOException("Failed to wrap downloaded file")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RerouteEngineException) {
                tempFile.delete()
                throw e
            } catch (e: RetryFromScratchException) {
                lastError = e
                attempt++
            } catch (e: UrlExpiredHttpException) {
                if (streamUrlOverride != null) throw HttpException(e.code)
                currentVideo = refreshExpiredVideoUrl(download, e.epoch, httpServerHolder)
                activeUrl = currentVideo.videoUrl
            } catch (e: RateLimitedHttpException) {
                rateLimitHits++
                if (rateLimitHits > MAX_RATE_LIMIT_EPOCHS) throw e
                SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, e.host ?: host)
            } catch (e: HttpException) {
                if (DownloadHttpPolicy.isPermanentFailure(e.code)) throw e
                lastError = e
                attempt++
                if (attempt >= MAX_TRANSFER_RETRIES) throw e
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1))
            } catch (e: Exception) {
                if (e is CaptivePortalException) {
                    tempFile.delete()
                }
                lastError = e
                attempt++
                if (attempt >= MAX_TRANSFER_RETRIES) throw e
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1))
            }
        }
        throw lastError ?: IOException("Single-stream download failed")
    }

    @Suppress("LongParameterList")
    private suspend fun streamBatchedToFile(
        stream: InputStream,
        outFile: File,
        append: Boolean,
        contentType: String?,
        validateHeader: Boolean,
        download: Download,
        initialOffset: Long,
        totalSize: Long,
        allowManifestReroute: Boolean = false,
    ): Long {
        val batchBuffer = BufferPool.obtain()
        val rateLimiter = episodeRateLimiters[download.episode.id]
        try {
            FileOutputStream(outFile, append).use { out ->
                var batchPos = 0
                var bytesThisCall = 0L
                var headerChecked = !validateHeader
                var lastUpdate = System.currentTimeMillis()

                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (download.status == Download.State.PAUSED) throw CancellationException()
                    val read = stream.read(batchBuffer, batchPos, batchBuffer.size - batchPos)
                    if (read == -1) break
                    rateLimiter?.acquire(read)
                    batchPos += read

                    if (batchPos == batchBuffer.size) {
                        if (!headerChecked) {
                            validateInitialStreamBuffer(contentType, batchBuffer, batchPos, allowManifestReroute)
                            headerChecked = true
                        }
                        out.write(batchBuffer, 0, batchPos)
                        bytesThisCall += batchPos
                        batchPos = 0

                        val now = System.currentTimeMillis()
                        val totalRead = initialOffset + bytesThisCall
                        if (totalSize > 0L) {
                            download.updatePartProgress(0, totalRead, totalSize)
                        }
                        if (now - lastUpdate > DIRECT_NOTIFY_INTERVAL_MS) {
                            download.update(totalRead, totalSize, false)
                            notifier.onProgressChange(download)
                            store.update(download)
                            lastUpdate = now
                        }
                    }
                }

                if (batchPos > 0) {
                    if (!headerChecked) {
                        validateInitialStreamBuffer(contentType, batchBuffer, batchPos, allowManifestReroute)
                    }
                    out.write(batchBuffer, 0, batchPos)
                    bytesThisCall += batchPos
                    val totalRead = initialOffset + bytesThisCall
                    if (totalSize > 0L) {
                        download.updatePartProgress(0, totalRead, totalSize)
                    }
                    download.update(totalRead, totalSize, false)
                    notifier.onProgressChange(download)
                    store.update(download)
                }
                out.flush()
                return bytesThisCall
            }
        } finally {
            BufferPool.recycle(batchBuffer)
        }
    }

    private suspend fun nativeHlsDownload(
        download: Download,
        sandboxDir: File,
        filename: String,
        httpServerHolder: AtomicReference<HttpServer?>? = null,
    ): UniFile {
        val video = download.video!!
        val mergedFile = downloadHlsStreamToFile(
            streamUrl = video.videoUrl,
            headers = getHeaders(video, download.source.headers),
            sandboxDir = sandboxDir,
            filename = filename,
            download = download,
            httpServerHolder = httpServerHolder,
        )
        return UniFile.fromFile(mergedFile) ?: throw IOException("Failed to wrap HLS output file")
    }

    private suspend fun fetchPlaylistTextWithPolicy(
        download: Download,
        playlistUrl: String,
        headers: Headers,
        httpServerHolder: AtomicReference<HttpServer?>?,
        onVideoRefreshed: ((Video, Headers) -> String?)? = null,
    ): Pair<String, String> {
        var activeUrl = playlistUrl
        var activeHeaders = headers
        val sourceKey = sourceKey(download)
        var attempt = 0
        var rateLimits = 0
        var refreshedOnNotFound = false
        while (true) {
            currentCoroutineContext().ensureActive()
            val host = hostFromUrl(activeUrl)
            // ANZ -->
            val cooldownMs = SourceCooldownRegistry.shared.remainingCooldownMs(sourceKey, host)
            if (cooldownMs > 0L) {
                logcat(LogPriority.WARN) {
                    "HLS/DASH playlist waiting ${cooldownMs}ms for cooldown ($host, ${download.episode.name})"
                }
            }
            // ANZ <--
            SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, host)
            val reqEpoch = download.urlEpoch
            try {
                val text = globalConnectionSemaphore.withPermit {
                    val req = Request.Builder().url(activeUrl).headers(activeHeaders).build()
                    networkHelper.downloadClient.newCall(req).execute().use { res ->
                        if (DownloadHttpPolicy.requiresUrlRefresh(res.code)) {
                            throw UrlExpiredHttpException(res.code, reqEpoch)
                        }
                        if (DownloadHttpPolicy.isRateLimited(res.code)) {
                            // ANZ -->
                            val retryAfter = res.header("Retry-After")
                            val rawWaitMs = SourceCooldownRegistry.shared.parseRawRetryAfterMs(retryAfter)
                            if (rawWaitMs != null && rawWaitMs > SourceCooldownRegistry.MAX_BLOCKING_RETRY_AFTER_MS) {
                                val waitMins = ((rawWaitMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                                logcat(LogPriority.WARN) {
                                    "Playlist HTTP ${res.code} from $host with long Retry-After=${retryAfter}s"
                                }
                                throw LongRateLimitException(
                                    "Rate limited by $host (try again in ~${waitMins}m or switch server)",
                                )
                            }
                            val until = SourceCooldownRegistry.shared.recordRateLimit(sourceKey, host, retryAfter)
                            val waitMs = (until - System.currentTimeMillis()).coerceAtLeast(0L)
                            logcat(LogPriority.WARN) {
                                "Playlist HTTP ${res.code} from $host " +
                                    "(Retry-After=$retryAfter), cooling down ${waitMs}ms"
                            }
                            // ANZ <--
                            throw RateLimitedHttpException(res.code, host)
                        }
                        if (DownloadHttpPolicy.isPermanentFailure(res.code)) {
                            throw HttpException(res.code)
                        }
                        if (!res.isSuccessful) throw IOException("Failed to fetch manifest/playlist: HTTP ${res.code}")
                        // ANZ -->
                        val body = res.body ?: throw IOException("Empty playlist body")
                        val bodyBytes = readBoundedBytes(body, MAX_PLAYLIST_BYTES, "playlist/manifest")
                        // ANZ <--
                        if (DownloadHttpPolicy.isLikelyHtml(res.header("Content-Type"), bodyBytes, bodyBytes.size)) {
                            throw CaptivePortalException("Captive portal / HTML returned for playlist")
                        }
                        String(bodyBytes, Charsets.UTF_8)
                    }
                }
                return activeUrl to text
            } catch (e: UrlExpiredHttpException) {
                if (onVideoRefreshed == null) throw HttpException(e.code)
                val refreshed = refreshExpiredVideoUrl(download, e.epoch, httpServerHolder)
                // ANZ -->
                activeHeaders = getHeaders(refreshed, download.source.headers)
                val nextUrl = onVideoRefreshed(refreshed, activeHeaders)
                if (nextUrl.isNullOrBlank()) throw HttpException(e.code)
                activeUrl = nextUrl
                // ANZ <--
            } catch (e: RateLimitedHttpException) {
                rateLimits++
                if (rateLimits > MAX_RATE_LIMIT_EPOCHS) throw e
                SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, e.host ?: host)
            } catch (e: HttpException) {
                if (DownloadHttpPolicy.isPermanentFailure(e.code)) throw e
                attempt++
                if (attempt >= DEFAULT_RETRY_TIMES) throw e
                // ANZ -->
                logcat(LogPriority.WARN) {
                    "Playlist retry $attempt/$DEFAULT_RETRY_TIMES after HTTP ${e.code} ($host)"
                }
                // ANZ <--
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1))
            } catch (e: LongRateLimitException) {
                throw e
            // ANZ -->
            } catch (e: PlaylistTooLargeException) {
                throw e
            // ANZ <--
            } catch (e: IOException) {
                attempt++
                if (attempt >= DEFAULT_RETRY_TIMES) throw e
                // ANZ -->
                logcat(LogPriority.WARN, e) {
                    "Playlist retry $attempt/$DEFAULT_RETRY_TIMES after IO error ($host)"
                }
                // ANZ <--
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1))
            }
        }
    }

    private suspend fun resolveHlsMediaAndMaster(
        download: Download,
        streamUrl: String,
        headers: Headers,
        httpServerHolder: AtomicReference<HttpServer?>?,
        // ANZ -->
        refreshUrlSelector: ((Video) -> String?)? = { it.videoUrl },
        // ANZ <--
    ): ResolvedHlsSelection {
        var currentUrl = streamUrl
        var currentHeaders = headers
        var audioRendition: HlsMediaRendition? = null
        var subtitleRenditions: List<HlsMediaRendition> = emptyList()
        val preferredResolution = runCatching {
            Injekt.get<PlayerPreferences>().preferredQuality().get().trimEnd('p', 'P').toIntOrNull()
        }.getOrNull()
        val preferredAudioLangs = parsePreferredLanguageList(preferences.preferredDownloadAudioLanguages().get())
        val preferredSubLangs = parsePreferredLanguageList(preferences.preferredDownloadSubtitleLanguages().get())

        for (depth in 0 until MAX_MASTER_PLAYLIST_DEPTH) {
            val (resolvedUrl, text) = fetchPlaylistTextWithPolicy(
                download = download,
                playlistUrl = currentUrl,
                headers = currentHeaders,
                httpServerHolder = httpServerHolder,
                // ANZ -->
                onVideoRefreshed = if (refreshUrlSelector != null) {
                    { refreshed, newHeaders ->
                        val nextUrl = refreshUrlSelector(refreshed)
                        if (!nextUrl.isNullOrBlank()) {
                            currentUrl = nextUrl
                            currentHeaders = newHeaders
                        }
                        nextUrl
                    }
                } else {
                    null
                },
                // ANZ <--
            )
            val parsed = HlsPlaylistParser.parse(resolvedUrl, text)
            when (parsed) {
                is HlsMediaPlaylist -> {
                    return ResolvedHlsSelection(
                        mediaPlaylist = parsed,
                        audioRendition = audioRendition,
                        subtitleRenditions = subtitleRenditions,
                        headers = currentHeaders,
                    )
                }
                is HlsMasterPlaylist -> {
                    val variant = parsed.selectBestVariant(preferredResolution)
                        ?: throw IOException("No variant playlist found in master playlist")
                    if (audioRendition == null) {
                        audioRendition = parsed.selectAudioRendition(variant, preferredAudioLangs)
                    }
                    if (subtitleRenditions.isEmpty()) {
                        subtitleRenditions = parsed.selectSubtitleRenditions(variant, preferredSubLangs)
                    }
                    currentUrl = variant.uri
                    logcat(LogPriority.INFO) { "HLS Engine: Selected variant ${variant.height ?: "?"}p -> $currentUrl" }
                }
            }
        }
        throw IOException("Exceeded max HLS master playlist depth")
    }

    @Suppress("LongParameterList")
    private suspend fun downloadHlsStreamToFile(
        streamUrl: String,
        headers: Headers,
        sandboxDir: File,
        filename: String,
        download: Download,
        partPrefix: String = "",
        trackProgress: Boolean = true,
        httpServerHolder: AtomicReference<HttpServer?>? = null,
        // ANZ -->
        refreshUrlSelector: ((Video) -> String?)? = null,
        onProgressFraction: ((Float) -> Unit)? = null,
        skipMergeToLocalPlaylist: Boolean = false,
        sharedSemaphore: Semaphore? = null,
        sharedBytesAdder: LongAdder? = null,
        sharedLiveBytesAdder: LongAdder? = null,
        // ANZ <--
    ): File {
        // ANZ -->
        val effectiveRefreshSelector: ((Video) -> String?)? =
            refreshUrlSelector ?: if (trackProgress) ({ it.videoUrl }) else null
        // ANZ <--
        val selection = resolveHlsMediaAndMaster(
            download = download,
            streamUrl = streamUrl,
            headers = headers,
            httpServerHolder = httpServerHolder,
            // ANZ -->
            refreshUrlSelector = effectiveRefreshSelector,
            // ANZ <--
        )
        val initialPlaylist = selection.mediaPlaylist
        // ANZ -->
        val activeHeadersRef = AtomicReference(selection.headers)
        // ANZ <--
        if (initialPlaylist.segments.isEmpty()) throw IOException("No segments found in HLS playlist")
        if (initialPlaylist.hasUnsupportedEncryption) {
            throw IOException("Unsupported HLS encryption method (SAMPLE-AES)")
        }

        if (trackProgress) {
            download.totalSegments = initialPlaylist.segments.size
            download.downloadedSegments = 0
            download.segmentProgress.clear()
            if (download.totalDuration <= 0L && initialPlaylist.totalDurationSeconds > 0.0) {
                download.totalDuration = initialPlaylist.totalDurationSeconds.toLong()
            }
        }

        val playlistRef = AtomicReference(initialPlaylist)
        val playlistRefreshMutex = Mutex()
        val playlistEpoch = AtomicInteger(download.urlEpoch)

        suspend fun refreshPlaylistIfNeeded(refreshed: Video, newHeaders: Headers): HlsMediaPlaylist {
            return playlistRefreshMutex.withLock {
                if (playlistEpoch.get() < download.urlEpoch) {
                    // ANZ -->
                    val refreshedUrl = effectiveRefreshSelector?.invoke(refreshed)
                    if (!refreshedUrl.isNullOrBlank()) {
                        val reResolved = resolveHlsMediaAndMaster(
                            download = download,
                            streamUrl = refreshedUrl,
                            headers = newHeaders,
                            httpServerHolder = httpServerHolder,
                            refreshUrlSelector = effectiveRefreshSelector,
                        )
                        playlistRef.set(reResolved.mediaPlaylist)
                    }
                    playlistEpoch.set(download.urlEpoch)
                    // ANZ <--
                }
                playlistRef.get()
            }
        }

        val initSegments = initialPlaylist.initSegments
        val initFilesBySeg = HashMap<HlsInitSegment, File>(initSegments.size)
        for ((initIdx, initSeg) in initSegments.withIndex()) {
            val initFile = File(sandboxDir, "${partPrefix}init_$initIdx.part")
            if (!initFile.exists() || initFile.length() <= 0L) {
                downloadBinarySegmentToFile(
                    download = download,
                    url = initSeg.uri,
                    headers = activeHeadersRef.get(),
                    byteRangeHeader = initSeg.byteRange?.toHttpRangeHeader(),
                    expectedByteRange = initSeg.byteRange?.let { it.offset to it.length },
                    outFile = initFile,
                    secretKey = null,
                    ivBytes = null,
                    httpServerHolder = httpServerHolder,
                    onVideoRefreshed = if (effectiveRefreshSelector != null) {
                        { refreshed, newHeaders ->
                            activeHeadersRef.set(newHeaders)
                            refreshPlaylistIfNeeded(refreshed, newHeaders).initSegments.getOrNull(initIdx)?.uri
                        }
                    } else {
                        null
                    },
                )
            }
            initFilesBySeg[initSeg] = initFile
        }

        val keyCache = ConcurrentHashMap<String, SecretKeySpec>()
        val keyMutex = Mutex()
        val downloadedCount = LongAdder()
        val downloadedBytes = LongAdder()
        val segmentIndex = AtomicInteger(0)
        val lastUpdateMs = AtomicLong(System.currentTimeMillis())
        val host = hostFromUrl(streamUrl).orEmpty()
        val totalSegments = initialPlaylist.segments.size
        // ANZ -->
        val baseCap = calculateBaseConcurrencyCap().coerceAtMost(totalSegments.coerceAtLeast(1))
        val initialConns = calculateDynamicConcurrency(host).coerceIn(1, baseCap)
        val maxConnsLimit = AtomicInteger(initialConns)
        if (trackProgress) {
            download.activeThreads = initialConns
        }

        val audioUri = if (trackProgress) selection.audioRendition?.uri else null
        val externalAudioTracks = if (trackProgress) download.video?.audioTracks.orEmpty() else emptyList()
        val hasSeparateAudio = trackProgress && (!audioUri.isNullOrBlank() || externalAudioTracks.isNotEmpty())
        val totalAudioCount = (if (!audioUri.isNullOrBlank()) 1 else 0) + externalAudioTracks.size
        val activeSemaphore = sharedSemaphore ?: if (hasSeparateAudio) Semaphore(baseCap) else null
        val combinedBytesAdder = sharedBytesAdder ?: if (hasSeparateAudio) LongAdder() else null
        val liveBytesAdder = sharedLiveBytesAdder ?: if (trackProgress) LongAdder() else null
        val videoPermille = AtomicInteger(0)
        val audioPermilles = Array(totalAudioCount) { AtomicInteger(0) }
        val maxUnifiedPct = AtomicInteger(0)
        val totalWeight = HLS_VIDEO_PROGRESS_WEIGHT + (totalAudioCount * HLS_AUDIO_PROGRESS_WEIGHT)

        fun reportUnifiedDownloadProgress() {
            if (!hasSeparateAudio) return
            val videoFrac = videoPermille.get().toDouble() / PERMILLE_SCALE
            var weightedDone = videoFrac * HLS_VIDEO_PROGRESS_WEIGHT
            for (i in 0 until totalAudioCount) {
                weightedDone += (audioPermilles[i].get().toDouble() / PERMILLE_SCALE) * HLS_AUDIO_PROGRESS_WEIGHT
            }
            val downloadFrac = (weightedDone / totalWeight).coerceIn(0.0, 1.0)
            val pct = (downloadFrac * FULL_PROGRESS)
                .toInt()
                .coerceIn(0, FULL_PROGRESS)
            val bytesNow = combinedBytesAdder?.sum() ?: downloadedBytes.sum()
            val liveBytesNow = liveBytesAdder?.sum() ?: bytesNow
            download.downloadProgressFraction = downloadFrac
            download.updateSpeed(bytesRead = liveBytesNow, displayBytes = bytesNow)
            val bestPct = maxUnifiedPct.updateAndGet { prev -> maxOf(prev, pct) }
            if (bestPct > download.progress) {
                download.progress = bestPct
            }
            store.update(download)
            // ANZ -->
            notifyProgress(download)
            // ANZ <--
        }

        fun maybeReportUnifiedDownloadProgress(force: Boolean = false) {
            if (!hasSeparateAudio) return
            val now = System.currentTimeMillis()
            val prev = lastUpdateMs.get()
            if (force || (now - prev > HLS_NOTIFY_INTERVAL_MS && lastUpdateMs.compareAndSet(prev, now))) {
                reportUnifiedDownloadProgress()
            }
        }

        fun maybeReportLiveBytes() {
            if (!trackProgress) return
            val now = System.currentTimeMillis()
            val prev = lastUpdateMs.get()
            if (now - prev > HLS_NOTIFY_INTERVAL_MS && lastUpdateMs.compareAndSet(prev, now)) {
                if (hasSeparateAudio) {
                    reportUnifiedDownloadProgress()
                } else {
                    val doneBytes = downloadedBytes.sum()
                    val liveBytesNow = liveBytesAdder?.sum() ?: doneBytes
                    val doneCount = downloadedCount.sum().toInt()
                    val totalSafe = totalSegments.coerceAtLeast(1)
                    val frac = (doneCount.toDouble() / totalSafe).coerceIn(0.0, 1.0)
                    val pct = (frac * FULL_PROGRESS).toInt().coerceIn(0, FULL_PROGRESS)
                    download.downloadProgressFraction = frac
                    if (pct > download.progress) {
                        download.progress = pct
                    }
                    download.updateSpeed(bytesRead = liveBytesNow, displayBytes = doneBytes)
                    store.update(download)
                    // ANZ -->
                    notifyProgress(download)
                    // ANZ <--
                }
            }
        }

        val audioFiles = mutableListOf<File>()
        val audioLanguages = mutableListOf<String>()
        val tempTrackFiles = CopyOnWriteArrayList<File>()
        val tempAudioPrefixes = mutableListOf<String>()
        // ANZ <--

        coroutineScope {
            // ANZ -->
            val hlsSubsJob = if (trackProgress && selection.subtitleRenditions.isNotEmpty()) {
                async {
                    downloadHlsSubtitleRenditions(
                        download = download,
                        renditions = selection.subtitleRenditions,
                        headers = activeHeadersRef.get(),
                        sandboxDir = sandboxDir,
                        videoFilename = filename,
                        httpServerHolder = httpServerHolder,
                    )
                }
            } else {
                null
            }

            val hlsAudioDeferred = if (hasSeparateAudio && !audioUri.isNullOrBlank()) {
                val audioPrefix = "${filename}_audio_"
                tempAudioPrefixes.add(audioPrefix)
                val slot = 0
                async {
                    val file = downloadHlsStreamToFile(
                        streamUrl = audioUri,
                        headers = activeHeadersRef.get(),
                        sandboxDir = sandboxDir,
                        filename = "${filename}_audio_stream",
                        download = download,
                        partPrefix = audioPrefix,
                        trackProgress = false,
                        httpServerHolder = httpServerHolder,
                        refreshUrlSelector = null,
                        onProgressFraction = { frac ->
                            audioPermilles[slot].set((frac.coerceIn(0f, 1f) * PERMILLE_SCALE).toInt())
                            maybeReportUnifiedDownloadProgress()
                        },
                        skipMergeToLocalPlaylist = true,
                        sharedSemaphore = activeSemaphore,
                        sharedBytesAdder = combinedBytesAdder,
                        sharedLiveBytesAdder = liveBytesAdder,
                    )
                    audioPermilles[slot].set(PERMILLE_SCALE)
                    maybeReportUnifiedDownloadProgress(force = true)
                    val renditionLabel = selection.audioRendition?.language
                        ?: selection.audioRendition?.name.orEmpty()
                    file to renditionLabel
                }
            } else {
                null
            }

            val extAudioOffset = if (!audioUri.isNullOrBlank()) 1 else 0
            val extAudioDeferreds = if (hasSeparateAudio) {
                externalAudioTracks.mapIndexed { index, track ->
                    val trackName = "${filename}_ext_audio_$index"
                    tempAudioPrefixes.add("${trackName}_")
                    val slot = extAudioOffset + index
                    async {
                        val file = resolveFFmpegInputFile(
                            streamUrl = track.url,
                            headers = activeHeadersRef.get(),
                            sandboxDir = sandboxDir,
                            trackName = trackName,
                            download = download,
                            tempFiles = tempTrackFiles,
                            trackProgress = false,
                            httpServerHolder = httpServerHolder,
                            refreshUrlSelector = { refreshed -> refreshed.audioTracks.getOrNull(index)?.url },
                            onProgressFraction = { frac ->
                                audioPermilles[slot].set((frac.coerceIn(0f, 1f) * PERMILLE_SCALE).toInt())
                                maybeReportUnifiedDownloadProgress()
                            },
                            skipMergeToLocalPlaylist = true,
                            sharedSemaphore = activeSemaphore,
                            sharedBytesAdder = combinedBytesAdder,
                            sharedLiveBytesAdder = liveBytesAdder,
                        )
                        audioPermilles[slot].set(PERMILLE_SCALE)
                        maybeReportUnifiedDownloadProgress(force = true)
                        file?.takeIf { it.exists() }?.let { it to track.lang }
                    }
                }
            } else {
                emptyList()
            }
            // ANZ <--

            repeat(baseCap) { workerIdx ->
                launch {
                    val workerCipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                    while (isActive) {
                        while (isActive && workerIdx >= maxConnsLimit.get()) {
                            if (download.status == Download.State.PAUSED || segmentIndex.get() >= totalSegments) break
                            delay(WORKER_THROTTLE_POLL_MS)
                        }
                        if (download.status == Download.State.PAUSED) break
                        val segIdx = segmentIndex.getAndIncrement()
                        if (segIdx >= totalSegments) break

                        val segmentFile = File(sandboxDir, "${partPrefix}seg_$segIdx.part")
                        if (segmentFile.exists() && segmentFile.length() > 0L) {
                            val existingLen = segmentFile.length()
                            downloadedCount.increment()
                            downloadedBytes.add(existingLen)
                            combinedBytesAdder?.add(existingLen)
                            liveBytesAdder?.add(existingLen)
                            if (trackProgress) {
                                download.updateSegmentProgress(segIdx, true, totalSegments)
                                videoPermille.set(
                                    ((downloadedCount.sum().toDouble() / totalSegments) * PERMILLE_SCALE).toInt(),
                                )
                            }
                            continue
                        }

                        var currentSeg = playlistRef.get().segments.getOrElse(segIdx) {
                            throw IOException("Refreshed playlist shrank below segment $segIdx")
                        }
                        val key = currentSeg.key
                        val secretKey = if (key != null && key.method == HlsKeyMethod.AES_128 && !key.uri.isNullOrBlank()) {
                            resolveHlsEncryptionKey(
                                download = download,
                                keyUri = key.uri,
                                headers = activeHeadersRef.get(),
                                keyCache = keyCache,
                                keyMutex = keyMutex,
                                httpServerHolder = httpServerHolder,
                                onVideoRefreshed = if (effectiveRefreshSelector != null) {
                                    { refreshed, newHeaders ->
                                        activeHeadersRef.set(newHeaders)
                                        val freshPl = refreshPlaylistIfNeeded(refreshed, newHeaders)
                                        freshPl.segments.getOrNull(segIdx)?.key?.uri
                                    }
                                } else {
                                    null
                                },
                            )
                        } else {
                            null
                        }
                        val ivBytes = if (secretKey != null && key != null) {
                            key.resolveIv(playlistRef.get().mediaSequence, segIdx)
                        } else {
                            null
                        }

                        // ANZ -->
                        val fetchSegmentBlock: suspend () -> Unit = {
                            downloadBinarySegmentToFile(
                                download = download,
                                url = currentSeg.uri,
                                headers = activeHeadersRef.get(),
                                byteRangeHeader = currentSeg.byteRange?.toHttpRangeHeader(),
                                expectedByteRange = currentSeg.byteRange?.let { it.offset to it.length },
                                outFile = segmentFile,
                                secretKey = secretKey,
                                ivBytes = ivBytes,
                                cipher = workerCipher,
                                httpServerHolder = httpServerHolder,
                                onRateLimit = { newLimit ->
                                    val clamped = newLimit.coerceIn(1, baseCap)
                                    maxConnsLimit.updateAndGet { prev -> minOf(prev, clamped).coerceAtLeast(1) }
                                    if (trackProgress) download.activeThreads = maxConnsLimit.get()
                                },
                                onSegmentSuccess = { newLimit ->
                                    val clamped = newLimit.coerceIn(1, baseCap)
                                    val updated = maxConnsLimit.updateAndGet { prev -> maxOf(prev, clamped) }
                                    if (trackProgress && download.activeThreads != updated) {
                                        download.activeThreads = updated
                                    }
                                },
                                onVideoRefreshed = if (effectiveRefreshSelector != null) {
                                    { refreshed, newHeaders ->
                                        activeHeadersRef.set(newHeaders)
                                        val freshPl = refreshPlaylistIfNeeded(refreshed, newHeaders)
                                        val updated = freshPl.segments.getOrNull(segIdx)
                                        if (updated != null) {
                                            currentSeg = updated
                                        }
                                        updated?.uri
                                    }
                                } else {
                                    null
                                },
                                onBytesRead = if (liveBytesAdder != null) {
                                    { bytesDelta ->
                                        liveBytesAdder.add(bytesDelta)
                                        if (trackProgress) maybeReportLiveBytes()
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                        if (activeSemaphore != null) {
                            activeSemaphore.withPermit { fetchSegmentBlock() }
                        } else {
                            fetchSegmentBlock()
                        }

                        val segLen = segmentFile.length()
                        downloadedCount.increment()
                        downloadedBytes.add(segLen)
                        combinedBytesAdder?.add(segLen)
                        val currentCount = downloadedCount.sum().toInt()
                        if (trackProgress) {
                            download.updateSegmentProgress(segIdx, true, totalSegments)
                            val frac = (currentCount.toFloat() / totalSegments.coerceAtLeast(1)).coerceIn(0f, 1f)
                            videoPermille.set((frac * PERMILLE_SCALE).toInt())
                            val now = System.currentTimeMillis()
                            val prev = lastUpdateMs.get()
                            if ((now - prev > HLS_NOTIFY_INTERVAL_MS && lastUpdateMs.compareAndSet(prev, now)) ||
                                currentCount == totalSegments
                            ) {
                                if (hasSeparateAudio) {
                                    reportUnifiedDownloadProgress()
                                } else {
                                    val doneBytes = downloadedBytes.sum()
                                    val liveBytesNow = liveBytesAdder?.sum() ?: doneBytes
                                    val frac = (currentCount.toDouble() / totalSegments.coerceAtLeast(1))
                                        .coerceIn(0.0, 1.0)
                                    val pct = (frac * FULL_PROGRESS).toInt().coerceIn(0, FULL_PROGRESS)
                                    download.downloadProgressFraction = frac
                                    if (pct != download.progress) {
                                        download.progress = pct
                                    }
                                    download.updateSpeed(bytesRead = liveBytesNow, displayBytes = doneBytes)
                                    store.update(download)
                                    // ANZ -->
                                    notifyProgress(download)
                                    // ANZ <--
                                }
                            }
                        } else if (onProgressFraction != null) {
                            val now = System.currentTimeMillis()
                            val prev = lastUpdateMs.get()
                            if ((now - prev > HLS_NOTIFY_INTERVAL_MS && lastUpdateMs.compareAndSet(prev, now)) ||
                                currentCount == totalSegments
                            ) {
                                val fraction = (currentCount.toFloat() / totalSegments.coerceAtLeast(1))
                                    .coerceIn(0f, 1f)
                                onProgressFraction(fraction)
                            }
                        }
                        // ANZ <--
                    }
                }
            }

            // ANZ -->
            hlsAudioDeferred?.await()?.let { (file, label) ->
                audioFiles.add(file)
                audioLanguages.add(label)
                tempTrackFiles.add(file)
            }
            extAudioDeferreds.awaitAll().filterNotNull().forEach { (file, label) ->
                audioFiles.add(file)
                audioLanguages.add(label)
                tempTrackFiles.add(file)
            }
            hlsSubsJob?.await()
            // ANZ <--
        }

        currentCoroutineContext().ensureActive()
        if (download.status == Download.State.PAUSED) throw CancellationException()

        val activePlaylist = playlistRef.get()
        // ANZ -->
        if (skipMergeToLocalPlaylist) {
            return writeLocalHlsPlaylist(activePlaylist, sandboxDir, filename, partPrefix, initFilesBySeg)
        }

        val useDirectFfmpegMux = (hasSeparateAudio && audioFiles.isNotEmpty()) ||
            (trackProgress && activePlaylist.hasDiscontinuity)

        if (useDirectFfmpegMux) {
            checkFreeSpace(sandboxDir, combinedBytesAdder?.sum() ?: downloadedBytes.sum())
            val vidLocalM3u8 = writeLocalHlsPlaylist(activePlaylist, sandboxDir, filename, partPrefix, initFilesBySeg)
            val muxedMkv = File(sandboxDir, "$filename.mkv")
            try {
                muxLocalTracksWithFFmpeg(
                    download = download,
                    videoFile = vidLocalM3u8,
                    audioFiles = audioFiles,
                    outputFile = muxedMkv,
                    audioLanguages = audioLanguages,
                    progressStart = 0,
                    progressEnd = FULL_PROGRESS,
                )
                if (muxedMkv.exists() && muxedMkv.length() > 0L && muxedMkv.hasValidVideoSignature()) {
                    return muxedMkv
                }
                muxedMkv.delete()
                throw IOException("Direct FFmpeg HLS mux produced invalid output")
            } finally {
                if (download.status != Download.State.PAUSED) {
                    deleteHlsPartsByPrefix(sandboxDir, partPrefix, totalSegments, initSegments.size)
                    vidLocalM3u8.delete()
                    tempTrackFiles.forEach { it.delete() }
                    tempAudioPrefixes.forEach { prefix ->
                        deleteHlsPartsByPrefix(sandboxDir, prefix)
                    }
                }
            }
        }

        if (trackProgress) {
            val hasEncrypted = activePlaylist.segments.any { it.key?.method == HlsKeyMethod.AES_128 }
            download.status = if (hasEncrypted) Download.State.DECRYPTING else Download.State.MERGING
            download.speed = ""
            download.eta = ""
            download.progress = 0
            notifyProgress(download)
        }

        val mergeInputs = buildList {
            if (activePlaylist.hasFmp4Init && initSegments.isNotEmpty()) {
                initFilesBySeg[initSegments.first()]?.let { add(it) }
            }
            for (i in 0 until totalSegments) {
                add(File(sandboxDir, "${partPrefix}seg_$i.part"))
            }
        }
        val totalMergeSize = mergeInputs.sumOf { it.length() }
        checkFreeSpace(sandboxDir, totalMergeSize)

        val rawExt = if (activePlaylist.hasFmp4Init) "mp4" else "ts"
        val mergedRawFile = File(sandboxDir, "$filename.$rawExt")
        FileOutputStream(mergedRawFile).use { outStream ->
            mergeChannels(
                partFiles = mergeInputs,
                outChannel = outStream.channel,
                download = download,
                totalSizeOverride = totalMergeSize,
                deleteAfterMerge = false,
                progressStart = 0,
                progressEnd = FULL_PROGRESS,
                updateProgress = trackProgress,
            )
        }
        deleteHlsPartsByPrefix(sandboxDir, partPrefix, totalSegments, initSegments.size)
        tempTrackFiles.forEach { it.delete() }
        tempAudioPrefixes.forEach { prefix -> deleteHlsPartsByPrefix(sandboxDir, prefix) }
        return mergedRawFile
        // ANZ <--
    }

    // ANZ -->
    private fun writeLocalHlsPlaylist(
        playlist: HlsMediaPlaylist,
        sandboxDir: File,
        filename: String,
        partPrefix: String,
        initFilesBySeg: Map<HlsInitSegment, File>,
    ): File {
        val m3u8File = File(sandboxDir, "${filename}_local.m3u8")
        val targetDuration = playlist.targetDurationSeconds
            .takeIf { it > 0 }
            ?: (playlist.segments.maxOfOrNull { it.durationSeconds }?.toInt()?.plus(1) ?: 1)
        val version = if (playlist.hasFmp4Init) 7 else 3
        var lastInit: HlsInitSegment? = null
        val content = buildString {
            append("#EXTM3U\n")
            append("#EXT-X-VERSION:$version\n")
            append("#EXT-X-TARGETDURATION:$targetDuration\n")
            append("#EXT-X-MEDIA-SEQUENCE:0\n")
            playlist.segments.forEachIndexed { i, seg ->
                if (seg.discontinuityBefore) {
                    append("#EXT-X-DISCONTINUITY\n")
                }
                val segInit = seg.initSegment
                if (segInit != null && segInit != lastInit) {
                    initFilesBySeg[segInit]?.let { initFile ->
                        append("#EXT-X-MAP:URI=\"${initFile.name}\"\n")
                    }
                    lastInit = segInit
                }
                val dur = seg.durationSeconds.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
                append("#EXTINF:$dur,\n")
                append("${partPrefix}seg_$i.part\n")
            }
            append("#EXT-X-ENDLIST\n")
        }
        m3u8File.writeText(content, Charsets.UTF_8)
        return m3u8File
    }

    private fun deleteHlsPartsByPrefix(
        sandboxDir: File,
        partPrefix: String,
        knownSegments: Int = 0,
        knownInitCount: Int = 0,
    ) {
        if (knownSegments > 0 || knownInitCount > 0) {
            for (i in 0 until knownSegments) {
                File(sandboxDir, "${partPrefix}seg_$i.part").delete()
                File(sandboxDir, "${partPrefix}seg_$i.part.tmp").delete()
            }
            for (i in 0 until knownInitCount) {
                File(sandboxDir, "${partPrefix}init_$i.part").delete()
                File(sandboxDir, "${partPrefix}init_$i.part.tmp").delete()
            }
            return
        }
        sandboxDir.listFiles()?.forEach { file ->
            val name = file.name
            if (name.startsWith(partPrefix) &&
                (name.endsWith(".part") || name.endsWith(".part.tmp") || name.endsWith("_local.m3u8"))
            ) {
                file.delete()
            }
        }
    }
    // ANZ <--

    private suspend fun downloadHlsSubtitleRenditions(
        download: Download,
        renditions: List<HlsMediaRendition>,
        headers: Headers,
        sandboxDir: File,
        videoFilename: String,
        httpServerHolder: AtomicReference<HttpServer?>?,
    ) {
        for ((index, rendition) in renditions.withIndex()) {
            val uri = rendition.uri ?: continue
            runCatching {
                val (_, text) = fetchPlaylistTextWithPolicy(download, uri, headers, httpServerHolder)
                val mediaPlaylist = HlsPlaylistParser.parse(uri, text) as? HlsMediaPlaylist ?: return@runCatching
                val lang = DiskUtil.buildValidFilename(rendition.language?.ifBlank { rendition.name } ?: "sub")
                val vttName = SubtitleDownloader.formatSubtitleFilename(videoFilename, lang, "vtt", index)
                val tmpVtt = File(sandboxDir, "$vttName.tmp")
                val finalVtt = File(sandboxDir, vttName)
                FileOutputStream(tmpVtt).use { out ->
                    for (seg in mediaPlaylist.segments) {
                        val segBytes = fetchRawBytesWithPolicy(download, seg.uri, headers, seg.byteRange?.toHttpRangeHeader())
                        if (DownloadHttpPolicy.isLikelyHtml(null, segBytes, segBytes.size)) {
                            throw CaptivePortalException("HTML returned for HLS subtitle segment")
                        }
                        out.write(segBytes)
                        out.write('\n'.code)
                    }
                    out.flush()
                }
                if (tmpVtt.length() > 0L) {
                    if (!tmpVtt.renameTo(finalVtt)) {
                        tmpVtt.copyTo(finalVtt, overwrite = true)
                        tmpVtt.delete()
                    }
                } else {
                    tmpVtt.delete()
                }
            }.onFailure { err ->
                logcat(LogPriority.WARN, err) { "HLS subtitle rendition skipped: ${rendition.name}" }
            }
        }
    }

    private suspend fun fetchRawBytesWithPolicy(
        download: Download,
        url: String,
        headers: Headers,
        rangeHeader: String? = null,
    ): ByteArray {
        return retry(download) {
            globalConnectionSemaphore.withPermit {
                val reqBuilder = Request.Builder().url(url).headers(headers)
                if (rangeHeader != null) reqBuilder.header("Range", rangeHeader)
                networkHelper.downloadClient.newCall(reqBuilder.build()).execute().use { res ->
                    if (!res.isSuccessful) throw IOException("HTTP ${res.code} for $url")
                    res.body?.bytes() ?: throw IOException("Empty response for $url")
                }
            }
        }
    }

    @Suppress("LongParameterList")
    private suspend fun resolveHlsEncryptionKey(
        download: Download,
        keyUri: String,
        headers: Headers,
        keyCache: ConcurrentHashMap<String, SecretKeySpec>,
        keyMutex: Mutex,
        httpServerHolder: AtomicReference<HttpServer?>?,
        onVideoRefreshed: (suspend (Video, Headers) -> String?)? = null,
    ): SecretKeySpec {
        keyCache[keyUri]?.let { return it }
        return keyMutex.withLock {
            keyCache[keyUri]?.let { return@withLock it }
            var currentKeyUri = keyUri
            var currentHeaders = headers
            val keyBytes = retry(
                download = download,
                onUrlExpired = { e ->
                    val refreshed = refreshExpiredVideoUrl(download, e.epoch, httpServerHolder)
                    currentHeaders = getHeaders(refreshed, download.source.headers)
                    currentKeyUri = onVideoRefreshed?.invoke(refreshed, currentHeaders) ?: currentKeyUri
                },
            ) {
                val host = hostFromUrl(currentKeyUri)
                val sourceKey = sourceKey(download)
                val reqEpoch = download.urlEpoch
                globalConnectionSemaphore.withPermit {
                    val req = Request.Builder().url(currentKeyUri).headers(currentHeaders).build()
                    networkHelper.downloadClient.newCall(req).execute().use { res ->
                        if (DownloadHttpPolicy.requiresUrlRefresh(res.code)) {
                            throw UrlExpiredHttpException(res.code, reqEpoch)
                        }
                        if (DownloadHttpPolicy.isRateLimited(res.code)) {
                            SourceCooldownRegistry.shared.recordRateLimit(sourceKey, host, res.header("Retry-After"))
                            throw RateLimitedHttpException(res.code, host)
                        }
                        if (!res.isSuccessful) throw IOException("Failed to fetch AES key: ${res.code}")
                        // ANZ -->
                        val body = res.body ?: throw IOException("Empty AES key body")
                        val bytes = readBoundedBytes(body, MAX_AES_KEY_BYTES, "AES key")
                        // ANZ <--
                        if (bytes.size != AES_128_KEY_BYTES) {
                            throw IOException("Invalid AES-128 key length: ${bytes.size}")
                        }
                        bytes
                    }
                }
            }
            SecretKeySpec(keyBytes, "AES").also { keyCache[keyUri] = it }
        }
    }

    @Suppress("LongParameterList")
    private suspend fun downloadBinarySegmentToFile(
        download: Download,
        url: String,
        headers: Headers,
        byteRangeHeader: String?,
        expectedByteRange: Pair<Long, Long>?,
        outFile: File,
        secretKey: SecretKeySpec?,
        ivBytes: ByteArray?,
        cipher: Cipher? = null,
        httpServerHolder: AtomicReference<HttpServer?>? = null,
        onRateLimit: ((Int) -> Unit)? = null,
        onSegmentSuccess: ((Int) -> Unit)? = null,
        onVideoRefreshed: (suspend (Video, Headers) -> String?)? = null,
        // ANZ -->
        onBytesRead: ((Long) -> Unit)? = null,
        // ANZ <--
    ) {
        val tmpFile = File(outFile.parentFile, "${outFile.name}.tmp")
        var currentUrl = url
        var currentHeaders = headers
        val sourceKey = sourceKey(download)
        var attempt = 0
        var rateLimits = 0
        var refreshedOnNotFound = false

        while (attempt < MAX_TRANSFER_RETRIES) {
            currentCoroutineContext().ensureActive()
            if (download.status == Download.State.PAUSED) throw CancellationException()
            val host = hostFromUrl(currentUrl)
            // ANZ -->
            val cooldownMs = SourceCooldownRegistry.shared.remainingCooldownMs(sourceKey, host)
            if (cooldownMs > 0L) {
                logcat(LogPriority.WARN) {
                    "Segment waiting ${cooldownMs}ms for cooldown ($host, ${download.episode.name})"
                }
            }
            // ANZ <--
            SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, host)
            val reqEpoch = download.urlEpoch
            tmpFile.delete()
            try {
                globalConnectionSemaphore.withPermit {
                    val reqBuilder = Request.Builder().url(currentUrl).headers(currentHeaders)
                    if (byteRangeHeader != null) {
                        reqBuilder.header("Range", byteRangeHeader)
                    }
                    networkHelper.downloadClient.newCall(reqBuilder.build()).execute().use { res ->
                        if (DownloadHttpPolicy.requiresUrlRefresh(res.code)) {
                            throw UrlExpiredHttpException(res.code, reqEpoch)
                        }
                        if (DownloadHttpPolicy.isRateLimited(res.code)) {
                            // ANZ -->
                            val retryAfter = res.header("Retry-After")
                            val rawWaitMs = SourceCooldownRegistry.shared.parseRawRetryAfterMs(retryAfter)
                            if (rawWaitMs != null && rawWaitMs > SourceCooldownRegistry.MAX_BLOCKING_RETRY_AFTER_MS) {
                                val waitMins = ((rawWaitMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                                logcat(LogPriority.WARN) {
                                    "Segment HTTP ${res.code} from $host with long Retry-After=${retryAfter}s"
                                }
                                throw LongRateLimitException(
                                    "Rate limited by $host (try again in ~${waitMins}m or switch server)",
                                )
                            }
                            val until = SourceCooldownRegistry.shared.recordRateLimit(sourceKey, host, retryAfter)
                            val waitMs = (until - System.currentTimeMillis()).coerceAtLeast(0L)
                            logcat(LogPriority.WARN) {
                                "Segment HTTP ${res.code} from $host " +
                                    "(Retry-After=$retryAfter), cooling down ${waitMs}ms"
                            }
                            // ANZ <--
                            onRateLimit?.invoke(recordHostFailure(host))
                            throw RateLimitedHttpException(res.code, host)
                        }
                        if (res.code == HTTP_NOT_FOUND) {
                            // ANZ -->
                            val canRefresh = onVideoRefreshed != null && !refreshedOnNotFound
                            logcat(LogPriority.WARN) {
                                "Segment HTTP 404 from $host (${download.episode.name}), " +
                                    "refreshable=$canRefresh"
                            }
                            // ANZ <--
                            onRateLimit?.invoke(recordHostFailure(host))
                            if (onVideoRefreshed != null && !refreshedOnNotFound) {
                                refreshedOnNotFound = true
                                throw UrlExpiredHttpException(res.code, reqEpoch)
                            }
                            throw HttpException(res.code)
                        }
                        if (DownloadHttpPolicy.isPermanentFailure(res.code) && res.code != HTTP_NOT_FOUND) {
                            throw HttpException(res.code)
                        }
                        if (!res.isSuccessful) throw IOException("Segment failed: HTTP ${res.code}")

                        val contentType = res.header("Content-Type")
                        val expectedLen = res.header("Content-Length")?.toLongOrNull() ?: -1L
                        val bodyStream = res.body?.byteStream() ?: throw IOException("Empty segment body")

                        val rawRead = streamSegmentPayload(
                            bodyStream = bodyStream,
                            contentType = contentType,
                            tmpFile = tmpFile,
                            sliceRange = if (res.code == HTTP_OK && expectedByteRange != null) expectedByteRange else null,
                            secretKey = secretKey,
                            ivBytes = ivBytes,
                            cipher = cipher,
                            download = download,
                            // ANZ -->
                            onBytesRead = onBytesRead,
                            // ANZ <--
                        )
                        if (expectedByteRange != null) {
                            if (rawRead != expectedByteRange.second &&
                                !isByterangeSatisfiedAtEof(
                                    responseCode = res.code,
                                    contentRangeHeader = res.header("Content-Range"),
                                    contentLength = expectedLen,
                                    expectedByteRange = expectedByteRange,
                                    rawRead = rawRead,
                                )
                            ) {
                                throw IOException("Truncated byterange segment: $rawRead / ${expectedByteRange.second}")
                            }
                        } else if (expectedLen > 0L && rawRead != expectedLen) {
                            throw IOException("Truncated segment: $rawRead / $expectedLen")
                        }
                        if (tmpFile.length() <= 0L) {
                            throw IOException("Decrypted/written segment is empty")
                        }
                    }
                }
                outFile.delete()
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                }
                onSegmentSuccess?.invoke(recordHostSuccess(host))
                return
            } catch (e: CancellationException) {
                tmpFile.delete()
                throw e
            } catch (e: UrlExpiredHttpException) {
                tmpFile.delete()
                if (onVideoRefreshed == null) throw HttpException(e.code)
                val refreshed = refreshExpiredVideoUrl(download, e.epoch, httpServerHolder)
                val newHeaders = getHeaders(refreshed, download.source.headers)
                currentHeaders = newHeaders
                currentUrl = onVideoRefreshed(refreshed, newHeaders) ?: currentUrl
            } catch (e: RateLimitedHttpException) {
                tmpFile.delete()
                rateLimits++
                if (rateLimits > MAX_RATE_LIMIT_EPOCHS) throw e
                SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, e.host ?: host)
            } catch (e: HttpException) {
                tmpFile.delete()
                if (DownloadHttpPolicy.isPermanentFailure(e.code) && e.code != HTTP_NOT_FOUND) throw e
                if (e.code != HTTP_NOT_FOUND) {
                    onRateLimit?.invoke(recordHostFailure(host))
                }
                attempt++
                if (attempt >= MAX_TRANSFER_RETRIES) throw e
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1))
            } catch (e: LongRateLimitException) {
                tmpFile.delete()
                throw e
            } catch (e: Exception) {
                tmpFile.delete()
                onRateLimit?.invoke(recordHostFailure(host))
                attempt++
                // ANZ -->
                logcat(LogPriority.WARN, e) {
                    "Segment retry $attempt/$MAX_TRANSFER_RETRIES from $host (${download.episode.name})"
                }
                // ANZ <--
                if (attempt >= MAX_TRANSFER_RETRIES) throw e
                delay(SourceCooldownRegistry.shared.jitteredBackoffMs(attempt - 1))
            }
        }
        throw IOException("Segment download failed after $MAX_TRANSFER_RETRIES attempts")
    }

    private fun isByterangeSatisfiedAtEof(
        responseCode: Int,
        contentRangeHeader: String?,
        contentLength: Long,
        expectedByteRange: Pair<Long, Long>,
        rawRead: Long,
    ): Boolean {
        if (rawRead <= 0L) return false
        return when (responseCode) {
            HTTP_PARTIAL_CONTENT -> {
                if (contentLength > 0L && rawRead != contentLength) {
                    false
                } else if (contentRangeHeader.isNullOrBlank()) {
                    contentLength > 0L && rawRead == contentLength
                } else {
                    val match = CONTENT_RANGE_REGEX.matchEntire(contentRangeHeader.trim())
                    if (match == null) {
                        false
                    } else {
                        val (startStr, endStr, totalStr) = match.destructured
                        val start = startStr.toLongOrNull()
                        val end = endStr.toLongOrNull()
                        val total = totalStr.toLongOrNull()
                        start != null &&
                            end != null &&
                            total != null &&
                            start == expectedByteRange.first &&
                            rawRead == (end - start + 1L) &&
                            total > 0L &&
                            end + 1L == total
                    }
                }
            }
            HTTP_OK -> contentLength > 0L && expectedByteRange.first + rawRead == contentLength
            else -> false
        }
    }

    @Suppress("LongParameterList")
    private suspend fun streamSegmentPayload(
        bodyStream: InputStream,
        contentType: String?,
        tmpFile: File,
        sliceRange: Pair<Long, Long>?,
        secretKey: SecretKeySpec?,
        ivBytes: ByteArray?,
        cipher: Cipher?,
        download: Download,
        // ANZ -->
        onBytesRead: ((Long) -> Unit)? = null,
        // ANZ <--
    ): Long {
        val batchBuffer = BufferPool.obtain()
        val rateLimiter = episodeRateLimiters[download.episode.id]
        try {
            if (sliceRange != null) {
                skipExactBytes(bodyStream, sliceRange.first)
            }
            val limit = sliceRange?.second ?: Long.MAX_VALUE
            var totalRawRead = 0L
            var headerChecked = false

            // ANZ -->
            // batchBuffer is already pooled at WRITE_BUFFER_BYTES; avoid allocating a second 512KB
            // BufferedOutputStream array on every segment.
            val rawOut = FileOutputStream(tmpFile)
            // ANZ <--
            val targetOut: OutputStream = if (secretKey != null && ivBytes != null) {
                val activeCipher = (cipher ?: Cipher.getInstance("AES/CBC/PKCS5Padding")).apply {
                    init(Cipher.DECRYPT_MODE, secretKey, IvParameterSpec(ivBytes))
                }
                CipherOutputStream(rawOut, activeCipher)
            } else {
                rawOut
            }

            targetOut.use { out ->
                // ANZ -->
                var batchPos = 0
                while (totalRawRead < limit) {
                    currentCoroutineContext().ensureActive()
                    if (download.status == Download.State.PAUSED) throw CancellationException()
                    val maxToRead = minOf((batchBuffer.size - batchPos).toLong(), limit - totalRawRead).toInt()
                    val read = bodyStream.read(batchBuffer, batchPos, maxToRead)
                    if (read == -1) break
                    rateLimiter?.acquire(read)
                    if (!headerChecked) {
                        if (DownloadHttpPolicy.isLikelyHtmlOrCorrupt(contentType, batchBuffer, batchPos + read)) {
                            throw CaptivePortalException("HTML/corrupt response in segment")
                        }
                        headerChecked = true
                    }
                    batchPos += read
                    totalRawRead += read
                    onBytesRead?.invoke(read.toLong())
                    if (batchPos >= batchBuffer.size) {
                        out.write(batchBuffer, 0, batchPos)
                        batchPos = 0
                    }
                }
                if (batchPos > 0) {
                    out.write(batchBuffer, 0, batchPos)
                }
                // ANZ <--
                out.flush()
            }
            return totalRawRead
        } finally {
            BufferPool.recycle(batchBuffer)
        }
    }

    private suspend fun skipExactBytes(stream: InputStream, toSkip: Long) {
        var remaining = toSkip
        val skipBuf = ByteArray(SKIP_SCRATCH_BYTES)
        while (remaining > 0L) {
            currentCoroutineContext().ensureActive()
            val n = stream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
            if (n == -1) throw IOException("EOF while skipping to byterange offset")
            remaining -= n
        }
    }

    private suspend fun downloadDirectTrackToFile(
        download: Download,
        streamUrl: String,
        headers: Headers,
        sandboxDir: File,
        filename: String,
    ): File {
        val outFile = File(sandboxDir, "$filename.track.tmp")
        val sourceKey = sourceKey(download)
        val host = hostFromUrl(streamUrl)
        var succeeded = false
        try {
            retry(download = download, times = DIRECT_TRACK_RETRIES) {
                currentCoroutineContext().ensureActive()
                if (download.status == Download.State.PAUSED) throw CancellationException()
                SourceCooldownRegistry.shared.awaitCooldownIfNeeded(sourceKey, host)
                globalConnectionSemaphore.withPermit {
                    val req = Request.Builder().url(streamUrl).headers(headers).build()
                    networkHelper.downloadClient.newCall(req).execute().use { res ->
                        checkProbeStatus(res, sourceKey, host, download.urlEpoch)
                        if (!res.isSuccessful) throw IOException("Failed to fetch track: ${res.code}")
                        val contentType = res.header("Content-Type")
                        val mime = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
                        if (mime == "application/vnd.apple.mpegurl" || mime == "application/x-mpegurl") {
                            throw RerouteEngineException(ENGINE_HLS)
                        }
                        val expectedLen = res.header("Content-Length")?.toLongOrNull() ?: -1L
                        val body = res.body ?: throw IOException("Empty track body")
                        val written = streamBatchedToFile(
                            stream = body.byteStream(),
                            outFile = outFile,
                            append = false,
                            contentType = contentType,
                            validateHeader = true,
                            allowManifestReroute = true,
                            download = download,
                            initialOffset = 0L,
                            totalSize = expectedLen,
                        )
                        if (expectedLen > 0L && written != expectedLen) {
                            throw IOException("Truncated track: $written / $expectedLen")
                        }
                    }
                }
            }
            succeeded = true
            return outFile
        } finally {
            if (!succeeded) {
                outFile.delete()
            }
        }
    }
    // ANZ <--

    private fun isPackageInstalled(packageName: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
            false
        }
    }

    private suspend fun externalDownload(download: Download, animeDir: UniFile, episodeDirname: String): Boolean {
        val video = download.video ?: return false
        val url = video.videoUrl
        val packageName = preferences.externalDownloaderSelection().get()

        try {
            val intent = Intent(Intent.ACTION_VIEW)
            val animeTitle = download.anime.title
            val episodeName = download.episode.name
            val filename = DiskUtil.buildValidFilename("$animeTitle - $episodeName") + ".mp4"

            // Preserve the external downloader's per-episode target directory. The download cache
            // now ignores this directory until it actually contains a video file.
            val episodeDir = animeDir.createDirectory(episodeDirname)
            val dirPath = episodeDir?.filePath ?: animeDir.filePath

            withUIContext {
                if (dirPath != null) {
                    context.copyToClipboard("Episode download location", dirPath)
                }
            }

            intent.setDataAndType(Uri.parse(url), "video/*")

            when {
                packageName.startsWith("idm.internet.download.manager") -> {
                    val headers = video.headers ?: (download.source as? HttpSource)?.headers
                    val bundle = Bundle()
                    headers?.let {
                        for (i in 0 until it.size) {
                            bundle.putString(it.name(i), it.value(i))
                        }
                    }

                    intent.apply {
                        putExtra("extra_filename", filename)
                        putExtra("extra_headers", bundle)
                        if (dirPath != null) {
                            putExtra("extra_path", dirPath)
                        }
                    }
                }
                packageName.startsWith("com.dv.adm") -> {
                    val headers = video.headers ?: (download.source as? HttpSource)?.headers
                    val bundle = Bundle()
                    headers?.let {
                        for (i in 0 until it.size) {
                            bundle.putString(it.name(i), it.value(i).replace("http", "h_ttp"))
                        }
                    }

                    intent.apply {
                        putExtra(
                            "com.dv.get.ACTION_LIST_ADD",
                            "${Uri.parse(url)}<info>$filename",
                        )
                        if (dirPath != null) {
                            putExtra("com.dv.get.ACTION_LIST_PATH", dirPath)
                        }
                        putExtra("android.media.intent.extra.HTTP_HEADERS", bundle)
                    }
                }
                else -> {
                    val headers = video.headers ?: (download.source as? HttpSource)?.headers
                    if (headers != null) {
                        val headersBundle = Bundle()
                        for (i in 0 until headers.size) {
                            headersBundle.putString(headers.name(i), headers.value(i))
                        }
                        intent.putExtra("android.media.intent.extra.HTTP_HEADERS", headersBundle)

                        val headersArray = Array(headers.size) { i -> "${headers.name(i)}: ${headers.value(i)}" }
                        intent.putExtra("headers", headersArray)
                    }

                    intent.apply {
                        putExtra("title", "${download.anime.title} - ${download.episode.name}")
                        putExtra("filename", filename)
                        putExtra("extra_filename", filename)
                        if (dirPath != null) {
                            putExtra("extra_path", dirPath) // fallback 1DM
                            putExtra("com.dv.get.ext_dir", dirPath) // fallback ADM
                        }
                    }
                }
            }

            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)

            val pm = context.packageManager
            if (packageName.isNotBlank() && packageName != "None" && isPackageInstalled(packageName)) {
                intent.setPackage(packageName)
                // Attempt to find the specific downloader activity to bypass the 'Open With' dialog
                val resolveInfo = pm.queryIntentActivities(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                if (resolveInfo.isNotEmpty()) {
                    // Optimized for 1DM+: Look for Editor or Add activity first to avoid browser-only components
                    val bestMatch = resolveInfo.find { it.activityInfo.name.contains("Editor", ignoreCase = true) }
                        ?: resolveInfo.find { it.activityInfo.name.contains("Add", ignoreCase = true) }
                        ?: resolveInfo.find { it.activityInfo.name.contains("Download", ignoreCase = true) }
                        ?: resolveInfo.first()
                    intent.component = ComponentName(bestMatch.activityInfo.packageName, bestMatch.activityInfo.name)
                }
            }

            try {
                context.startActivity(intent)
            } catch (e: Exception) {
                // Fallback to chooser if direct launch fails or component is invalid
                intent.component = null
                val chooser = Intent.createChooser(intent, "Download with...")
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(chooser)
            }

            // A successful intent handoff is not a completed Anizen download. The external app has
            // only accepted the request, so do not show a downloaded checkmark or cache an empty dir.
            download.status = Download.State.NOT_DOWNLOADED
            // ANZ -->
            synchronized(queueLock) {
                _queueState.update { it - download }
                store.remove(download)
            }
            // ANZ <--
            notifier.dismissProgress(download)

            // ANZ -->
            delay(EXTERNAL_HANDOFF_DELAY_MS)
            // ANZ <--
            return true
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to launch external downloader: ${e.message}" }
            return false
        }
    }

    @Suppress("LongParameterList")
    private suspend fun mergeChannels(
        partFiles: List<File>,
        // ANZ -->
        outChannel: WritableByteChannel,
        // ANZ <--
        download: Download,
        totalSizeOverride: Long = -1L,
        // ANZ -->
        deleteAfterMerge: Boolean = true,
        progressStart: Int = 0,
        progressEnd: Int = FULL_PROGRESS,
        updateProgress: Boolean = true,
        // ANZ <--
    ) {
        val totalMergeSize = if (totalSizeOverride > 0) totalSizeOverride else partFiles.sumOf { it.length() }
        var mergedBytes = 0L
        var lastUpdate = System.currentTimeMillis()
        // ANZ -->
        val fallbackBuffer = BufferPool.obtain()
        try {
            partFiles.forEach { partFile ->
                if (partFile.exists()) {
                    FileInputStream(partFile).use { inStream ->
                        val inChannel = inStream.channel
                        val size = inChannel.size()
                        var remaining = size
                        var position = 0L

                        while (remaining > 0) {
                            currentCoroutineContext().ensureActive()
                            val toTransfer = minOf(remaining, CHANNEL_TRANSFER_CHUNK_BYTES)

                            // SAF COMPATIBILITY: SAF OutputStreams wrapped in Channels might not support transferTo
                            try {
                                val transferred = inChannel.transferTo(position, toTransfer, outChannel)
                                if (transferred <= 0L) {
                                    inChannel.position(position)
                                    val byteBuf = ByteBuffer.wrap(fallbackBuffer)
                                    while (inChannel.read(byteBuf) > 0) {
                                        byteBuf.flip()
                                        while (byteBuf.hasRemaining()) {
                                            outChannel.write(byteBuf)
                                        }
                                        byteBuf.clear()
                                    }
                                    mergedBytes += (size - position)
                                    break
                                }
                                position += transferred
                                remaining -= transferred
                                mergedBytes += transferred
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                inChannel.position(position)
                                val byteBuf = ByteBuffer.wrap(fallbackBuffer)
                                while (inChannel.read(byteBuf) > 0) {
                                    byteBuf.flip()
                                    while (byteBuf.hasRemaining()) {
                                        outChannel.write(byteBuf)
                                    }
                                    byteBuf.clear()
                                }
                                mergedBytes += (size - position)
                                break
                            }

                            val now = System.currentTimeMillis()
                            if (updateProgress && now - lastUpdate > DIRECT_NOTIFY_INTERVAL_MS && totalMergeSize > 0L) {
                                val span = (progressEnd - progressStart).coerceAtLeast(0)
                                val pct = progressStart +
                                    ((mergedBytes.toDouble() / totalMergeSize) * span).toInt()
                                val clamped = pct.coerceIn(progressStart, progressEnd)
                                if (clamped > download.progress) {
                                    download.progress = clamped
                                    notifier.onProgressChange(download)
                                }
                                lastUpdate = now
                            }
                        }
                    }
                    if (deleteAfterMerge) {
                        partFile.delete()
                    }
                }
            }
            if (updateProgress && progressEnd > download.progress) {
                download.progress = progressEnd
                notifyProgress(download)
                store.update(download)
            }
        } finally {
            BufferPool.recycle(fallbackBuffer)
        }
        // ANZ <--
    }

    // ANZ -->
    private suspend fun dashDownload(
        download: Download,
        sandboxDir: File,
        filename: String,
        httpServerHolder: AtomicReference<HttpServer?>? = null,
    ): File {
        val video = download.video!!
        val headers = getHeaders(video, download.source.headers)
        val isMpd = video.type == VideoType.DASH ||
            video.mimeType?.contains("dash", ignoreCase = true) == true ||
            video.videoUrl.contains(".mpd", ignoreCase = true)

        if (!isMpd || video.ffmpegStreamArgs.isNotEmpty()) {
            return ffmpegDownload(download, sandboxDir, filename, httpServerHolder)
        }

        var currentHeaders = headers
        val (resolvedMpdUrl, xmlContent) = fetchPlaylistTextWithPolicy(
            download = download,
            playlistUrl = video.videoUrl,
            headers = headers,
            httpServerHolder = httpServerHolder,
        ) { refreshed, newHeaders ->
            // ANZ -->
            currentHeaders = newHeaders
            refreshed.videoUrl
            // ANZ <--
        }

        if (!DashManifestParser.isDashManifest(xmlContent)) {
            return ffmpegDownload(download, sandboxDir, filename, httpServerHolder)
        }

        val manifest = DashManifestParser.parse(resolvedMpdUrl, xmlContent)
        if (download.totalDuration <= 0L) {
            val dur = manifest.extractDurationSeconds()
            if (dur > 0L) download.totalDuration = dur
        }

        if (manifest.requiresFallback) {
            logcat(LogPriority.INFO) { "DASH Engine: Falling back to FFmpegKit (${manifest.fallbackReason})" }
            return ffmpegDownload(download, sandboxDir, filename, httpServerHolder)
        }

        val preferredRes = runCatching {
            Injekt.get<PlayerPreferences>().preferredQuality().get().trimEnd('p', 'P').toIntOrNull()
        }.getOrNull()
        val videoTrack = manifest.selectBestVideo(preferredRes)
        if (videoTrack == null || !videoTrack.media.isNativeDownloadable) {
            return ffmpegDownload(download, sandboxDir, filename, httpServerHolder)
        }

        val preferredAudioLangs = parsePreferredLanguageList(preferences.preferredDownloadAudioLanguages().get())
        val manifestAudio = if (video.audioTracks.isEmpty()) {
            manifest.selectBestAudio(preferredAudioLangs)?.takeIf { it.media.isNativeDownloadable }
        } else {
            null
        }

        val tempTrackFiles = mutableListOf<File>()
        try {
            val localVideoFile = downloadDashMediaToFile(
                download = download,
                media = videoTrack.media,
                repId = videoTrack.id,
                headers = currentHeaders,
                sandboxDir = sandboxDir,
                trackName = "${filename}_dash_video",
                trackProgress = true,
                httpServerHolder = httpServerHolder,
            )
            tempTrackFiles.add(localVideoFile)

            val audioInputs = mutableListOf<File>()
            if (manifestAudio != null) {
                val localAudioFile = downloadDashMediaToFile(
                    download = download,
                    media = manifestAudio.media,
                    repId = manifestAudio.id,
                    headers = currentHeaders,
                    sandboxDir = sandboxDir,
                    trackName = "${filename}_dash_audio",
                    trackProgress = false,
                    httpServerHolder = httpServerHolder,
                )
                tempTrackFiles.add(localAudioFile)
                audioInputs.add(localAudioFile)
            }
            for ((index, track) in video.audioTracks.withIndex()) {
                val audioFile = resolveFFmpegInputFile(
                    streamUrl = track.url,
                    headers = currentHeaders,
                    sandboxDir = sandboxDir,
                    trackName = "${filename}_audio_$index",
                    download = download,
                    tempFiles = tempTrackFiles,
                    trackProgress = false,
                    httpServerHolder = httpServerHolder,
                )
                if (audioFile != null && audioFile.exists()) audioInputs.add(audioFile)
            }

            val finalMkv = File(sandboxDir, "$filename.mkv")
            muxLocalTracksWithFFmpeg(
                download = download,
                videoFile = localVideoFile,
                audioFiles = audioInputs,
                outputFile = finalMkv,
                audioLanguages = listOfNotNull(manifestAudio?.lang) + video.audioTracks.map { it.lang },
            )
            return finalMkv
        } finally {
            tempTrackFiles.forEach { it.delete() }
        }
    }

    @Suppress("LongParameterList")
    private suspend fun downloadDashMediaToFile(
        download: Download,
        media: DashResolvedMedia,
        repId: String,
        headers: Headers,
        sandboxDir: File,
        trackName: String,
        trackProgress: Boolean,
        httpServerHolder: AtomicReference<HttpServer?>?,
    ): File {
        var activeHeaders = headers
        val segmentsRef = AtomicReference(media.segments)
        val initSegRef = AtomicReference(media.initSegment)
        val manifestRefreshMutex = Mutex()
        val manifestEpoch = AtomicInteger(download.urlEpoch)

        suspend fun refreshDashRepIfNeeded(refreshed: Video, newHeaders: Headers) {
            manifestRefreshMutex.withLock {
                if (manifestEpoch.get() < download.urlEpoch) {
                    val (_, freshXml) = fetchPlaylistTextWithPolicy(download, refreshed.videoUrl, newHeaders, httpServerHolder)
                    val freshManifest = DashManifestParser.parse(refreshed.videoUrl, freshXml)
                    val matchingPeriod = freshManifest.periods.firstOrNull()
                    val freshRep = (matchingPeriod?.videoTracks.orEmpty() + matchingPeriod?.audioTracks.orEmpty())
                        .firstOrNull { it.id == repId }
                        ?: if (trackProgress) freshManifest.selectBestVideo() else freshManifest.selectBestAudio()
                    if (freshRep != null && freshRep.media.segments.isNotEmpty()) {
                        initSegRef.set(freshRep.media.initSegment)
                        segmentsRef.set(freshRep.media.segments)
                        manifestEpoch.set(download.urlEpoch)
                    }
                }
            }
        }

        val initFile = media.initSegment?.let { initSeg ->
            val file = File(sandboxDir, "${trackName}_init.part")
            if (!file.exists() || file.length() <= 0L) {
                downloadBinarySegmentToFile(
                    download = download,
                    url = initSeg.url,
                    headers = activeHeaders,
                    byteRangeHeader = initSeg.byteRange?.toHttpRangeHeader(),
                    expectedByteRange = initSeg.byteRange?.let { it.start to (it.endInclusive - it.start + 1L) },
                    outFile = file,
                    secretKey = null,
                    ivBytes = null,
                    httpServerHolder = httpServerHolder,
                    onVideoRefreshed = { refreshed, newHeaders ->
                        activeHeaders = newHeaders
                        refreshDashRepIfNeeded(refreshed, newHeaders)
                        initSegRef.get()?.url
                    },
                )
            }
            file
        }

        val totalSegments = media.segments.size
        if (trackProgress) {
            download.totalSegments = totalSegments
            download.downloadedSegments = 0
            download.segmentProgress.clear()
        }

        val downloadedCount = LongAdder()
        val downloadedBytes = LongAdder()
        val segmentIndex = AtomicInteger(0)
        val lastUpdateMs = AtomicLong(System.currentTimeMillis())
        val host = hostFromUrl(media.segments.first().url).orEmpty()
        // ANZ -->
        val baseCap = calculateBaseConcurrencyCap().coerceAtMost(totalSegments.coerceAtLeast(1))
        val initialConns = calculateDynamicConcurrency(host).coerceIn(1, baseCap)
        val maxConnsLimit = AtomicInteger(initialConns)
        if (trackProgress) {
            download.activeThreads = initialConns
        }

        coroutineScope {
            repeat(baseCap) { workerIdx ->
                launch {
                    while (isActive) {
                        while (isActive && workerIdx >= maxConnsLimit.get()) {
                            if (download.status == Download.State.PAUSED || segmentIndex.get() >= totalSegments) break
                            delay(WORKER_THROTTLE_POLL_MS)
                        }
                        if (download.status == Download.State.PAUSED) break
                        val segIdx = segmentIndex.getAndIncrement()
                        if (segIdx >= totalSegments) break
                        // ANZ <--

                        val segFile = File(sandboxDir, "${trackName}_seg_$segIdx.part")
                        if (segFile.exists() && segFile.length() > 0L) {
                            downloadedCount.increment()
                            downloadedBytes.add(segFile.length())
                            if (trackProgress) download.updateSegmentProgress(segIdx, true, totalSegments)
                            continue
                        }

                        var seg = segmentsRef.get().getOrElse(segIdx) {
                            throw IOException("Refreshed MPD shrank below segment $segIdx")
                        }

                        downloadBinarySegmentToFile(
                            download = download,
                            url = seg.url,
                            headers = activeHeaders,
                            byteRangeHeader = seg.byteRange?.toHttpRangeHeader(),
                            expectedByteRange = seg.byteRange?.let { it.start to (it.endInclusive - it.start + 1L) },
                            outFile = segFile,
                            secretKey = null,
                            ivBytes = null,
                            httpServerHolder = httpServerHolder,
                            onRateLimit = { newLimit ->
                                // ANZ -->
                                val clamped = newLimit.coerceIn(1, baseCap)
                                maxConnsLimit.updateAndGet { prev -> minOf(prev, clamped).coerceAtLeast(1) }
                                if (trackProgress) download.activeThreads = maxConnsLimit.get()
                                // ANZ <--
                            },
                            onSegmentSuccess = { newLimit ->
                                // ANZ -->
                                val clamped = newLimit.coerceIn(1, baseCap)
                                val updated = maxConnsLimit.updateAndGet { prev -> maxOf(prev, clamped) }
                                if (trackProgress && download.activeThreads != updated) {
                                    download.activeThreads = updated
                                }
                                // ANZ <--
                            },
                            onVideoRefreshed = { refreshed, newHeaders ->
                                activeHeaders = newHeaders
                                refreshDashRepIfNeeded(refreshed, newHeaders)
                                val updated = segmentsRef.get().getOrNull(segIdx)
                                if (updated != null) {
                                    seg = updated
                                }
                                updated?.url
                            },
                        )

                        downloadedCount.increment()
                        downloadedBytes.add(segFile.length())
                        val countNow = downloadedCount.sum().toInt()
                        if (trackProgress) {
                            download.updateSegmentProgress(segIdx, true, totalSegments)
                            val now = System.currentTimeMillis()
                            val prev = lastUpdateMs.get()
                            if ((now - prev > HLS_NOTIFY_INTERVAL_MS && lastUpdateMs.compareAndSet(prev, now)) ||
                                countNow == totalSegments
                            ) {
                                download.update(downloadedBytes.sum(), -1L, false)
                                store.update(download)
                                notifier.onProgressChange(download)
                            }
                        }
                    }
                }
            }
        }

        currentCoroutineContext().ensureActive()
        if (download.status == Download.State.PAUSED) throw CancellationException()

        val mergeInputs = buildList {
            if (initFile != null) add(initFile)
            for (i in 0 until totalSegments) {
                add(File(sandboxDir, "${trackName}_seg_$i.part"))
            }
        }
        val totalSize = mergeInputs.sumOf { it.length() }
        checkFreeSpace(sandboxDir, totalSize)

        val mergedFile = File(sandboxDir, "$trackName.m4s")
        FileOutputStream(mergedFile).use { outStream ->
            mergeChannels(mergeInputs, outStream.channel, download, totalSize, deleteAfterMerge = false)
        }
        initFile?.delete()
        for (i in 0 until totalSegments) {
            File(sandboxDir, "${trackName}_seg_$i.part").delete()
            File(sandboxDir, "${trackName}_seg_$i.part.tmp").delete()
        }
        return mergedFile
    }

    @Suppress("LongParameterList")
    private suspend fun muxLocalTracksWithFFmpeg(
        download: Download,
        videoFile: File,
        audioFiles: List<File>,
        outputFile: File,
        audioLanguages: List<String> = emptyList(),
        // ANZ -->
        progressStart: Int = 0,
        progressEnd: Int = FULL_PROGRESS,
        // ANZ <--
    ) {
        download.status = Download.State.MERGING
        // ANZ -->
        download.speed = ""
        download.eta = ""
        download.progress = if (progressStart > 0) maxOf(download.progress, progressStart) else 0
        // ANZ <--
        download.activeThreads = 0
        notifyProgress(download)
        store.update(download, force = true)

        val tmpOut = File(outputFile.parentFile, "${outputFile.name}.ffmpeg.tmp")
        tmpOut.delete()

        val args = buildList {
            add("-y")
            // ANZ -->
            fun addMediaInput(file: File) {
                if (file.extension.equals("m3u8", ignoreCase = true)) {
                    add("-extension_picky")
                    add("0")
                    add("-allowed_extensions")
                    add("ALL")
                    add("-f")
                    add("hls")
                }
                add("-i")
                add(file.absolutePath)
            }
            addMediaInput(videoFile)
            audioFiles.forEach(::addMediaInput)
            // ANZ <--
            add("-map")
            add("0:v")
            if (audioFiles.isEmpty()) {
                add("-map")
                add("0:a?")
            } else {
                audioFiles.indices.forEach { idx ->
                    add("-map")
                    add("${idx + 1}:a")
                }
                add("-map")
                add("0:a?")
            }
            add("-map")
            add("0:s?")
            add("-c")
            add("copy")
            audioLanguages.forEachIndexed { i, lang ->
                if (lang.isNotBlank()) {
                    add("-metadata:s:a:$i")
                    add("language=${subtitleLanguageTag(lang)}")
                    add("-metadata:s:a:$i")
                    add("title=$lang")
                }
            }
            add("-f")
            add("matroska")
            add(tmpOut.absolutePath)
        }.toTypedArray()

        val duration = download.totalDuration
        val lastUpdate = AtomicLong(System.currentTimeMillis())
        val statCallback = StatisticsCallback { stats ->
            if (duration > 0L) {
                val outSec = stats.time / MILLIS_PER_SECOND
                // ANZ -->
                val span = (progressEnd - progressStart).coerceAtLeast(1)
                val pct = progressStart + (span * outSec / duration).toInt().coerceIn(0, span - 1)
                if (pct > download.progress) download.progress = pct
                // ANZ <--
            }
            val now = System.currentTimeMillis()
            val prev = lastUpdate.get()
            if (now - prev > REMUX_NOTIFY_INTERVAL_MS && lastUpdate.compareAndSet(prev, now)) {
                // ANZ -->
                notifyProgress(download)
                // ANZ <--
            }
        }
        val muxErrorLog = StringBuilder()
        val logCallback = LogCallback { log ->
            if (log.level <= Level.AV_LOG_WARNING) {
                val msg = log.message.orEmpty()
                logcat(LogPriority.WARN) { "FFmpeg mux: $msg" }
                synchronized(muxErrorLog) {
                    muxErrorLog.append(msg)
                    if (muxErrorLog.length > MAX_LOG_BUFFER_CHARS) {
                        muxErrorLog.delete(0, LOG_BUFFER_TRIM_CHARS)
                    }
                }
            }
        }

        val returnCode = ffmpegMutex.withLock {
            suspendCancellableCoroutine<ReturnCode?> { continuation ->
                val session = FFmpegKit.executeWithArgumentsAsync(
                    args,
                    { continuation.resume(it.getReturnCode()) },
                    logCallback,
                    statCallback,
                )
                continuation.invokeOnCancellation {
                    session.cancel()
                    tmpOut.delete()
                }
            }
        }
        val success = ReturnCode.isSuccess(returnCode)
        if (!success || !tmpOut.exists() || tmpOut.length() <= 0L || !tmpOut.hasValidVideoSignature()) {
            val detail = synchronized(muxErrorLog) { muxErrorLog.toString().trim().takeLast(300) }
            tmpOut.delete()
            throw IOException("Local FFmpeg mux failed (rc=$returnCode)${if (detail.isNotEmpty()) ": $detail" else ""}")
        }
        outputFile.delete()
        if (!tmpOut.renameTo(outputFile)) {
            tmpOut.copyTo(outputFile, overwrite = true)
            tmpOut.delete()
        }
        download.progress = FULL_PROGRESS
        notifyProgress(download)
    }

    @Suppress("LongParameterList")
    private suspend fun resolveFFmpegInputFile(
        streamUrl: String,
        headers: Headers,
        sandboxDir: File,
        trackName: String,
        download: Download,
        tempFiles: MutableList<File>,
        trackProgress: Boolean,
        httpServerHolder: AtomicReference<HttpServer?>? = null,
        // ANZ -->
        refreshUrlSelector: ((Video) -> String?)? = null,
        onProgressFraction: ((Float) -> Unit)? = null,
        skipMergeToLocalPlaylist: Boolean = false,
        sharedSemaphore: Semaphore? = null,
        sharedBytesAdder: LongAdder? = null,
        sharedLiveBytesAdder: LongAdder? = null,
        // ANZ <--
    ): File? {
        if (!streamUrl.startsWith("http", ignoreCase = true) || streamUrl.contains(".mpd", ignoreCase = true)) {
            return null
        }
        val localFile = if (isHlsUrl(streamUrl)) {
            downloadHlsStreamToFile(
                streamUrl = streamUrl,
                headers = headers,
                sandboxDir = sandboxDir,
                filename = trackName,
                download = download,
                partPrefix = "${trackName}_",
                trackProgress = trackProgress,
                httpServerHolder = httpServerHolder,
                // ANZ -->
                refreshUrlSelector = refreshUrlSelector,
                onProgressFraction = onProgressFraction,
                skipMergeToLocalPlaylist = skipMergeToLocalPlaylist,
                sharedSemaphore = sharedSemaphore,
                sharedBytesAdder = sharedBytesAdder,
                sharedLiveBytesAdder = sharedLiveBytesAdder,
                // ANZ <--
            )
        } else {
            try {
                downloadDirectTrackToFile(
                    download = download,
                    streamUrl = streamUrl,
                    headers = headers,
                    sandboxDir = sandboxDir,
                    filename = trackName,
                )
            } catch (e: RerouteEngineException) {
                if (e.newEngineType != ENGINE_HLS) throw e
                downloadHlsStreamToFile(
                    streamUrl = streamUrl,
                    headers = headers,
                    sandboxDir = sandboxDir,
                    filename = trackName,
                    download = download,
                    partPrefix = "${trackName}_",
                    trackProgress = trackProgress,
                    httpServerHolder = httpServerHolder,
                    // ANZ -->
                    refreshUrlSelector = refreshUrlSelector,
                    onProgressFraction = onProgressFraction,
                    skipMergeToLocalPlaylist = skipMergeToLocalPlaylist,
                    sharedSemaphore = sharedSemaphore,
                    sharedBytesAdder = sharedBytesAdder,
                    sharedLiveBytesAdder = sharedLiveBytesAdder,
                    // ANZ <--
                )
            }
        }
        tempFiles.add(localFile)
        return localFile
    }

    @Suppress("LongParameterList")
    private suspend fun resolveFFmpegInputUrl(
        streamUrl: String,
        headers: Headers,
        sandboxDir: File,
        trackName: String,
        download: Download,
        tempFiles: MutableList<File>,
        trackProgress: Boolean,
        httpServerHolder: AtomicReference<HttpServer?>? = null,
    ): String {
        val localFile = resolveFFmpegInputFile(
            streamUrl = streamUrl,
            headers = headers,
            sandboxDir = sandboxDir,
            trackName = trackName,
            download = download,
            tempFiles = tempFiles,
            trackProgress = trackProgress,
            httpServerHolder = httpServerHolder,
        ) ?: return streamUrl
        return UniFile.fromFile(localFile)?.toFFmpegString(context) ?: localFile.absolutePath
    }
    // ANZ <--

    private suspend fun ffmpegDownload(
        download: Download,
        // ANZ -->
        sandboxDir: File,
        filename: String,
        httpServerHolder: AtomicReference<HttpServer?>? = null,
    ): File {
        val video = download.video!!
        // PRO-LEVEL: Use sandboxDir for temp file to allow instant rename to final sandbox output
        val tmpFile = File(sandboxDir, "$filename.ffmpeg.tmp")
        val uniFile = UniFile.fromFile(tmpFile) ?: throw IOException("Failed to create temporary file for FFmpeg")
        val ffmpegFilename = uniFile.toFFmpegString(context)

        // PRE-FLIGHT: DASH/FFmpeg muxing requires space for [Raw Audio + Raw Video + Muxed Output]
        // We check for ~1.5x the total size as a safety margin for the muxing operation
        if (download.totalSize > 0) {
            checkFreeSpace(sandboxDir, (download.totalSize * FFMPEG_SPACE_FACTOR).toLong())
        }
        // ANZ <--

        // ANZ -->
        val headers = getHeaders(video, download.source.headers)
        val headerString = if (headers.size == 0) {
            ""
        } else {
            headers.joinToString("") {
                "${it.first}: ${it.second}\r\n"
            }
        }

        if (download.totalDuration <= 0L) {
            if (download.episode.totalSeconds > 0) {
                download.totalDuration = download.episode.totalSeconds
            } else if (video.timestamps.isNotEmpty()) {
                val maxTimestamp = video.timestamps.maxOfOrNull { it.end }?.toLong() ?: 0L
                if (maxTimestamp > 0) {
                    download.totalDuration = maxTimestamp
                }
            } else if (video.videoUrl.contains(".mpd")) {
                download.totalDuration = extractMpdDuration(video.videoUrl, headers)
            }
        }

        val host = hostFromUrl(video.videoUrl).orEmpty()
        val dashThreads = calculateDynamicConcurrency(host).coerceIn(MIN_DASH_THREADS, MAX_DASH_THREADS)

        // Initial UI State
        download.status = Download.State.DOWNLOADING
        download.activeThreads = dashThreads
        notifier.onProgressChange(download)
        store.update(download)

        // Pre-download HLS and direct HTTP tracks via OkHttp (using Android's verified TLS
        // trust store and source headers) so FFmpegKit muxes local files instead of hitting
        // OpenSSL certificate verification failures on Android CA stores.
        val tempTrackFiles = mutableListOf<File>()
        try {
            val resolvedVideoUrl = resolveFFmpegInputUrl(
                streamUrl = video.videoUrl,
                headers = headers,
                sandboxDir = sandboxDir,
                trackName = "${filename}_video",
                download = download,
                tempFiles = tempTrackFiles,
                trackProgress = true,
                httpServerHolder = httpServerHolder,
            )
            val resolvedAudioTracks = video.audioTracks.mapIndexed { index, track ->
                val resolvedAudioUrl = resolveFFmpegInputUrl(
                    streamUrl = track.url,
                    headers = headers,
                    sandboxDir = sandboxDir,
                    trackName = "${filename}_audio_$index",
                    download = download,
                    tempFiles = tempTrackFiles,
                    trackProgress = false,
                    httpServerHolder = httpServerHolder,
                )
                track.copy(url = resolvedAudioUrl)
            }

            if (tempTrackFiles.isNotEmpty()) {
                val tracksSize = tempTrackFiles.sumOf { it.length() }
                if (tracksSize > 0L) {
                    checkFreeSpace(sandboxDir, tracksSize)
                }
                download.status = Download.State.MERGING
                download.progress = 0
                notifier.onProgressChange(download)
                store.update(download)
            }

            val ffmpegOptions = getFFmpegOptions(
                videoUrl = resolvedVideoUrl,
                audioTracks = resolvedAudioTracks,
                headerString = headerString,
                ffmpegFilename = ffmpegFilename,
                threadCount = dashThreads,
                extraStreamArgs = video.ffmpegStreamArgs,
                extraVideoArgs = video.ffmpegVideoArgs,
            )

            val logBuffer = StringBuilder()
            val logCallback = LogCallback { log ->
                val msg = log.message ?: ""
                if (download.totalDuration <= 0L) {
                    synchronized(logBuffer) {
                        logBuffer.append(msg)
                        if (logBuffer.length > MAX_LOG_BUFFER_CHARS) {
                            logBuffer.delete(0, LOG_BUFFER_TRIM_CHARS)
                        }
                        val match = DURATION_REGEX.find(logBuffer.toString())
                        if (match != null) {
                            val (h, m, s) = match.destructured
                            val totalSec = h.toLong() * SECONDS_PER_HOUR + m.toLong() * SECONDS_PER_MINUTE + s.toDouble().toLong()
                            if (totalSec > 0L) {
                                download.totalDuration = totalSec
                            }
                        }
                    }
                }
                if (log.level <= Level.AV_LOG_WARNING) {
                    logcat(LogPriority.ERROR) { "FFmpeg: $msg" }
                }
            }

            val lastUpdate = AtomicLong(System.currentTimeMillis())
            val statCallback = StatisticsCallback { s ->
                val now = System.currentTimeMillis()
                val outTime = (s.time / MILLIS_PER_SECOND_DOUBLE).toLong()

                if (download.totalDuration <= 0L) {
                    download.totalDuration = if (download.episode.totalSeconds > 0L) {
                        download.episode.totalSeconds
                    } else {
                        DEFAULT_ANIME_DURATION_SECONDS
                    }
                }

                download.update(s.size, -1L, false)

                if (download.totalDuration > 0L && outTime > 0L) {
                    val timeProgress = (FULL_PROGRESS * outTime / download.totalDuration).toInt().coerceIn(0, FULL_PROGRESS - 1)
                    if (timeProgress > download.progress) {
                        download.progress = timeProgress
                    }
                }

                val prev = lastUpdate.get()
                if (now - prev > DIRECT_NOTIFY_INTERVAL_MS && lastUpdate.compareAndSet(prev, now)) {
                    notifier.onProgressChange(download)
                    store.update(download)
                }
            }

            return ffmpegMutex.withLock {
                suspendCancellableCoroutine { continuation ->
                    val session = FFmpegKit.executeWithArgumentsAsync(
                        ffmpegOptions,
                        {
                            if (ReturnCode.isSuccess(it.getReturnCode())) {
                                download.progress = FULL_PROGRESS
                                val finalFile = File(sandboxDir, "$filename.mkv")
                                if (!tmpFile.renameTo(finalFile)) {
                                    tmpFile.copyTo(finalFile, overwrite = true)
                                    tmpFile.delete()
                                }
                                continuation.resume(finalFile)
                            } else {
                                tmpFile.delete()
                                if (ReturnCode.isCancel(it.getReturnCode())) {
                                    continuation.cancel()
                                } else {
                                    continuation.resumeWithException(IOException("FFmpeg failed: ${it.getReturnCode()}"))
                                }
                            }
                        },
                        logCallback,
                        statCallback,
                    )
                    continuation.invokeOnCancellation {
                        session.cancel()
                        tmpFile.delete()
                    }
                }
            }
        } finally {
            tempTrackFiles.forEach { it.delete() }
        }
        // ANZ <--
    }

    // ANZ -->
    @Suppress("LongParameterList")
    private fun getFFmpegOptions(
        videoUrl: String,
        audioTracks: List<Track>,
        headerString: String,
        ffmpegFilename: String,
        threadCount: Int = MAX_CONNS_PER_EPISODE,
        extraStreamArgs: List<Pair<String, String>> = emptyList(),
        extraVideoArgs: List<Pair<String, String>> = emptyList(),
    ): Array<String> {
        val needsHttps = videoUrl.startsWith("https", ignoreCase = true) ||
            audioTracks.any { it.url.startsWith("https", ignoreCase = true) }
        val caFilePath = if (needsHttps) ensureCaCertFile(context) else null

        fun MutableList<String>.addNetworkOptions(isHttps: Boolean) {
            if (headerString.isNotBlank()) {
                add("-headers")
                add(headerString)
            }
            if (isHttps && caFilePath != null) {
                add("-ca_file")
                add(caFilePath)
                add("-tls_verify")
                add("1")
            }
            add("-reconnect")
            add("1")
            add("-reconnect_streamed")
            add("1")
            add("-reconnect_on_network_error")
            add("1")
            add("-reconnect_on_http_error")
            add("5xx")
            add("-reconnect_delay_max")
            add("5")
            add("-rw_timeout")
            add("15000000")
            add("-multiple_requests")
            add("1")
            add("-tcp_nodelay")
            add("1")
            add("-recv_buffer_size")
            add("1048576")
        }

        return buildList {
            add("-y")

            // Primary video input
            if (videoUrl.startsWith("http", ignoreCase = true)) {
                addNetworkOptions(videoUrl.startsWith("https", ignoreCase = true))
            }
            extraStreamArgs.forEach { (key, value) ->
                if (key.isNotBlank()) add(key)
                if (value.isNotBlank()) add(value)
            }
            add("-thread_queue_size")
            add("4096")
            add("-i")
            add(videoUrl)

            // Audio track inputs
            audioTracks.forEach { track ->
                if (track.url.startsWith("http", ignoreCase = true)) {
                    addNetworkOptions(track.url.startsWith("https", ignoreCase = true))
                }
                add("-thread_queue_size")
                add("4096")
                add("-i")
                add(track.url)
            }

            // Stream mapping
            add("-map")
            add("0:v")
            audioTracks.indices.forEach { index ->
                add("-map")
                add("${index + 1}:a")
            }
            add("-map")
            add("0:a?")
            add("-map")
            add("0:s?")

            // Output codecs and container options
            add("-f")
            add("matroska")
            add("-c:v")
            add("copy")
            add("-c:a")
            add("copy")
            add("-c:s")
            add("copy")
            extraVideoArgs.forEach { (key, value) ->
                if (key.isNotBlank()) add(key)
                if (value.isNotBlank()) add(value)
            }
            add("-reserve_index_space")
            add("100k")
            add("-max_interleave_delta")
            add("0")
            add("-cluster_size_limit")
            add("2097152")
            add("-threads")
            add(threadCount.toString())
            add("-filter_threads")
            add(threadCount.toString())

            // Track metadata
            audioTracks.forEachIndexed { i, t ->
                if (t.lang.isNotBlank()) {
                    add("-metadata:s:a:$i")
                    add("title=${t.lang}")
                }
            }

            // Destination file
            add(ffmpegFilename)
        }.toTypedArray()
    }

    private fun extractMpdDuration(url: String, headers: Headers?): Long {
        return try {
            val req = Request.Builder().url(url).apply {
                if (headers != null) headers(headers)
            }.build()
            // ANZ -->
            val body = networkHelper.client.newCall(req).execute().use { res ->
                res.body?.let {
                    String(readBoundedBytes(it, MAX_PLAYLIST_BYTES, "MPD manifest"), Charsets.UTF_8)
                }
            } ?: return 0L
            // ANZ <--
            DashManifestParser.parse(url, body).extractDurationSeconds()
        } catch (_: Exception) {
            0L
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private suspend fun torrentDownload(
        download: Download,
        sandboxDir: File,
        filename: String,
        destDir: UniFile? = null,
    ): UniFile {
        val video = download.video!!
        val originalUrl = video.videoUrl
        retry(download) {
            currentCoroutineContext().ensureActive()
            TorrentServerService.start()
            if (!TorrentServerService.wait(TORRENT_SERVER_WAIT_SECONDS)) {
                throw IOException("TorrentServer did not start in time")
            }
        }

        val initialTorrent = retry(download) {
            currentCoroutineContext().ensureActive()
            TorrentServerApi.addTorrent(
                link = originalUrl,
                title = video.videoTitle,
                poster = "",
                data = "",
                save = false,
            )
        }
        val torrentHash = initialTorrent.hash?.takeIf { it.isNotBlank() }

        try {
            var resolvedTorrent = initialTorrent
            if (torrentHash != null && resolvedTorrent.file_stats.isNullOrEmpty()) {
                val deadline = System.currentTimeMillis() + TORRENT_METADATA_WAIT_MS
                while (System.currentTimeMillis() < deadline && resolvedTorrent.file_stats.isNullOrEmpty()) {
                    currentCoroutineContext().ensureActive()
                    delay(TORRENT_METADATA_POLL_MS)
                    resolvedTorrent = runCatching { TorrentServerApi.getTorrent(torrentHash) }.getOrDefault(resolvedTorrent)
                }
            }

            val index = selectTorrentFileIndex(originalUrl, resolvedTorrent, download)
            val fileStat = resolvedTorrent.file_stats?.firstOrNull { (it.id ?: 0) == index }
                ?: resolvedTorrent.file_stats?.getOrNull(index)
            if (fileStat != null && fileStat.length > 0L) {
                download.updateMetadata(totalSize = fileStat.length, useRange = false)
                checkFreeSpace(sandboxDir, fileStat.length)
                store.update(download)
            }

            val rawPlayLink = TorrentServerUtils.getTorrentPlayLink(resolvedTorrent, index)
            val loopbackStreamUrl = rawPlayLink.toHttpUrlOrNull()
                ?.newBuilder()
                ?.host("127.0.0.1")
                ?.build()
                ?.toString()
                ?: rawPlayLink

            return coroutineScope {
                val monitorJob = if (torrentHash != null) {
                    launch {
                        monitorTorrentSwarmStall(download, torrentHash)
                    }
                } else {
                    null
                }
                try {
                    val result = internalDownload(
                        download = download,
                        sandboxDir = sandboxDir,
                        filename = filename,
                        streamUrlOverride = loopbackStreamUrl,
                        isTorrentStream = true,
                    )
                    monitorJob?.cancel()
                    result
                } finally {
                    monitorJob?.cancel()
                }
            }
        } finally {
            if (torrentHash != null) {
                withContext(NonCancellable) {
                    runCatching { TorrentServerApi.remTorrent(torrentHash) }
                        .onFailure { logcat(LogPriority.WARN, it) { "Failed to remove torrent $torrentHash" } }
                }
            }
        }
    }

    private fun selectTorrentFileIndex(
        originalUrl: String,
        torrent: eu.kanade.tachiyomi.torrentServer.model.Torrent,
        download: Download,
    ): Int {
        if (originalUrl.contains("index=")) {
            return originalUrl.substringAfter("index=").substringBefore("&").toIntOrNull() ?: 0
        }
        val stats = torrent.file_stats.orEmpty()
        if (stats.size <= 1) return stats.firstOrNull()?.id ?: 0

        val targetEp = download.episode.episodeNumber
        if (targetEp >= 0.0) {
            val matched = stats.firstOrNull { stat ->
                val ext = stat.path.substringAfterLast('.', "").lowercase(Locale.ROOT)
                ext in TORRENT_VIDEO_EXTENSIONS &&
                    EpisodeRecognition.parseEpisodeNumber(download.anime.ogTitle, stat.path) == targetEp
            }
            if (matched?.id != null) return matched.id!!
        }
        val largestVideo = stats.filter {
            it.path.substringAfterLast('.', "").lowercase(Locale.ROOT) in TORRENT_VIDEO_EXTENSIONS
        }.maxByOrNull { it.length }
        return largestVideo?.id ?: stats.firstOrNull()?.id ?: 0
    }

    private suspend fun monitorTorrentSwarmStall(download: Download, torrentHash: String) {
        var lastProgressMs = System.currentTimeMillis()
        var lastBytes = download.downloadedBytes
        var lastWrittenData = 0L

        while (currentCoroutineContext().isActive) {
            delay(TORRENT_STALL_POLL_MS)
            if (download.status == Download.State.PAUSED) return
            val status = runCatching { TorrentServerApi.getTorrent(torrentHash) }.getOrNull()
            val nowBytes = download.downloadedBytes
            val writtenData = status?.bytes_written_data ?: 0L
            val speed = status?.download_speed ?: 0.0
            val activePeers = (status?.connected_seeders ?: 0) + (status?.active_peers ?: 0)

            if (nowBytes > lastBytes || writtenData > lastWrittenData || speed > 0.0) {
                lastProgressMs = System.currentTimeMillis()
                lastBytes = nowBytes
                lastWrittenData = writtenData
                continue
            }

            val stalledMs = System.currentTimeMillis() - lastProgressMs
            val deadline = if (activePeers == 0) TORRENT_ZERO_PEER_STALL_MS else TORRENT_ACTIVE_STALL_MS
            if (stalledMs >= deadline) {
                throw TorrentStallException("Torrent swarm stalled (${stalledMs / MILLIS_PER_SECOND}s with $activePeers peers)")
            }
        }
    }
    // ANZ <--

    private fun isNetworkConstraintFailed(): Boolean {
        val state = context.activeNetworkState()
        if (!state.isOnline) return true
        val requireWifi = preferences.downloadOnlyOverWifi().get()
        return requireWifi && !state.isWifi
    }

    private fun getNetworkConstraintErrorString(): String {
        val state = context.activeNetworkState()
        return if (!state.isOnline) {
            context.stringResource(MR.strings.download_notifier_no_network)
        } else {
            context.stringResource(MR.strings.download_notifier_text_only_wifi)
        }
    }

    companion object {
        const val TMP_DIR_SUFFIX = "_tmp"
        const val WARNING_NOTIF_TIMEOUT_MS = 30_000L
    }
}

// ANZ -->
private const val ENGINE_NORMAL = "Normal"
private const val ENGINE_HLS = "HLS"
private const val ENGINE_DASH = "DASH"
private const val ENGINE_TORRENT = "Torrent"
private const val BACKUP_DIR_SUFFIX = "_bak"
private const val MAX_GLOBAL_CONNECTIONS = 128
private const val MAX_GLOBAL_EPISODES = 10
private const val KIB_BYTES = 1_024L
private const val MAX_CONNS_PER_EPISODE = 64
private const val LOW_RAM_CONNS_PER_EPISODE = 8
private const val WRITE_BUFFER_BYTES = 512 * 1024
private const val BUFFER_POOL_CAPACITY = 64
private const val RANGE_CHUNK_BYTES = 1024L * 1024L
private const val LARGE_RANGE_CHUNK_BYTES = 2L * 1024L * 1024L
private const val LARGE_FILE_THRESHOLD_BYTES = 256L * 1024L * 1024L
private const val MULTI_RANGE_MIN_SIZE = 2L * 1024L * 1024L
private const val PROBE_SNIFF_BYTES = 512
private const val PROBE_RANGE_HEADER = "bytes=0-511"
private const val MAX_MANIFEST_PROBE_BYTES = 1024L * 1024L
// ANZ -->
private const val MAX_PLAYLIST_BYTES = 10L * 1024L * 1024L
private const val MAX_AES_KEY_BYTES = 64L * 1024L
private const val PLAYLIST_READ_CHUNK_BYTES = 8 * 1024
// ANZ <--
private const val SKIP_SCRATCH_BYTES = 8 * 1024
private const val AES_128_KEY_BYTES = 16
private const val MAX_MASTER_PLAYLIST_DEPTH = 4
private const val MAX_TRANSFER_RETRIES = 10
private const val MAX_RATE_LIMIT_EPOCHS = 24
// ANZ -->
private const val WORKER_THROTTLE_POLL_MS = 250L
private const val HLS_VIDEO_PROGRESS_WEIGHT = 100.0
private const val HLS_AUDIO_PROGRESS_WEIGHT = 8.0
private const val PERMILLE_SCALE = 1_000
// ANZ <--
private const val MAX_URL_REFRESHES = 10
private const val DEFAULT_RETRY_TIMES = 5
private const val DEFAULT_RETRY_INITIAL_DELAY_MS = 1_000L
private const val DEFAULT_RETRY_MAX_DELAY_MS = 15_000L
private const val DIRECT_NOTIFY_INTERVAL_MS = 500L
// ANZ -->
private const val HLS_NOTIFY_INTERVAL_MS = 500L
// ANZ <--
private const val FINALIZE_NOTIFY_INTERVAL_MS = 500L
private const val EXTERNAL_HANDOFF_DELAY_MS = 1_500L
private const val CHANNEL_TRANSFER_CHUNK_BYTES = 4L * 1024L * 1024L
private const val FFMPEG_SPACE_FACTOR = 1.5
private const val MIN_DASH_THREADS = 3
private const val MAX_DASH_THREADS = 8
private const val MAX_LOG_BUFFER_CHARS = 2_000
private const val LOG_BUFFER_TRIM_CHARS = 1_000
private const val SECONDS_PER_HOUR = 3_600L
private const val SECONDS_PER_MINUTE = 60L
private const val MILLIS_PER_SECOND_DOUBLE = 1_000.0
private const val DEFAULT_ANIME_DURATION_SECONDS = 1_440L
private const val TORRENT_SERVER_WAIT_SECONDS = 10
private const val TORRENT_METADATA_WAIT_MS = 15_000L
private const val TORRENT_METADATA_POLL_MS = 500L
private const val TORRENT_STALL_POLL_MS = 2_000L
private const val TORRENT_ZERO_PEER_STALL_MS = 60_000L
private const val TORRENT_ACTIVE_STALL_MS = 90_000L
private const val HTTP_OK = 200
private const val HTTP_PARTIAL_CONTENT = 206
private const val HTTP_FORBIDDEN = 403
// ANZ -->
private const val HTTP_NOT_FOUND = 404
// ANZ <--
private const val HTTP_RANGE_NOT_SATISFIABLE = 416
private val RECOVERABLE_EXTENSIONS = setOf("mkv", "mp4", "ts")
private val TORRENT_VIDEO_EXTENSIONS = setOf("mkv", "mp4", "avi", "webm", "ts", "m4v", "mov")
private val DURATION_REGEX = Regex("""Duration:\s*(\d+):(\d+):(\d+\.?\d*)""")
// ANZ -->
private val CONTENT_RANGE_REGEX = Regex("""^bytes\s+(\d+)-(\d+)/(\d+)$""", RegexOption.IGNORE_CASE)
// ANZ <--

private data class ResolvedHlsSelection(
    val mediaPlaylist: HlsMediaPlaylist,
    val audioRendition: HlsMediaRendition?,
    val subtitleRenditions: List<HlsMediaRendition>,
    val headers: Headers,
)

private class UrlExpiredHttpException(val code: Int, val epoch: Int) : IOException("HTTP $code expired URL")
private class RateLimitedHttpException(val code: Int, val host: String?) : IOException("HTTP $code rate limited")
// ANZ -->
private class LongRateLimitException(message: String) : IOException(message)
private class PlaylistTooLargeException(message: String) : IOException(message)
// ANZ <--
private class CaptivePortalException(message: String) : IOException(message)
private class RangeIgnoredException : IOException("Server ignored Range header and returned 200 OK")
private class RetryFromScratchException(message: String) : IOException(message)
private class RerouteEngineException(val newEngineType: String) : IOException("Reroute to $newEngineType")
private class TorrentStallException(message: String) : IOException(message)

// ANZ -->
private fun readBoundedBytes(body: ResponseBody, maxBytes: Long, label: String): ByteArray {
    val contentLength = body.contentLength()
    if (contentLength > maxBytes) {
        throw PlaylistTooLargeException(
            "Refusing to buffer $label: Content-Length $contentLength exceeds $maxBytes bytes",
        )
    }
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(PLAYLIST_READ_CHUNK_BYTES)
    var total = 0L
    body.source().inputStream().use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw PlaylistTooLargeException(
                    "Refusing to buffer $label: response exceeded $maxBytes bytes",
                )
            }
            output.write(buffer, 0, read)
        }
    }
    return output.toByteArray()
}
// ANZ <--

private val ACTIVE_OR_QUEUED_STATES = setOf(
    Download.State.QUEUE,
    Download.State.DOWNLOADING,
    Download.State.MERGING,
    Download.State.DECRYPTING,
    Download.State.FINALIZING,
)

private fun isActiveOrQueuedState(state: Download.State): Boolean = state in ACTIVE_OR_QUEUED_STATES

private fun detectManifestReroute(bytes: ByteArray, length: Int): String? {
    val len = minOf(length, PROBE_SNIFF_BYTES)
    if (len <= 0) return null
    val text = String(bytes, 0, len, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    return when {
        text.startsWith("#EXTM3U") -> ENGINE_HLS
        text.contains("<MPD", ignoreCase = true) -> ENGINE_DASH
        else -> null
    }
}

private fun validateInitialStreamBuffer(
    contentType: String?,
    buffer: ByteArray,
    length: Int,
    allowManifestReroute: Boolean,
) {
    if (allowManifestReroute) {
        detectManifestReroute(buffer, length)?.let { rerouteType ->
            throw RerouteEngineException(rerouteType)
        }
    }
    if (DownloadHttpPolicy.isLikelyHtmlOrCorrupt(contentType, buffer, length)) {
        throw CaptivePortalException("HTML/corrupt response disguised as media")
    }
}

private fun sourceKey(download: Download): String = "source:${download.source.id}"

private fun hostFromUrl(url: String?): String? {
    if (url.isNullOrBlank()) return null
    return runCatching { URI(url).host }.getOrNull()
}

private fun parsePreferredLanguageList(raw: String): List<String> {
    return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
}
// ANZ <--

private const val MIN_DISK_SPACE = 200L * 1024 * 1024
// ANZ -->
private const val DIRECT_TRACK_RETRIES = 5

private fun ensureCaCertFile(context: Context): String? {
    val mpvDir = File(context.filesDir, MpvConfig.MPV_DIR).apply { mkdirs() }
    val caFile = File(mpvDir, "cacert.pem")
    if (caFile.exists() && caFile.length() > 0L) return caFile.absolutePath
    return runCatching {
        context.assets.open("cacert.pem").use { input ->
            FileOutputStream(caFile).use { output -> input.copyTo(output) }
        }
        caFile.takeIf { it.exists() && it.length() > 0L }?.absolutePath
    }.getOrNull()
}
// ANZ <--

// ANZ -->
/** Result of a subtitle remux: the muxed file, plus the container its name must advertise. */
private data class RemuxResult(val file: UniFile, val extension: String)

/** A subtitle already downloaded next to the video, waiting to be muxed into it. */
private data class SidecarSubtitle(
    val file: File,
    val uniqueKey: String,
    val language: String,
    val extension: String,
) {
    val needsConversion: Boolean get() = extension == "vtt"

    val languageTag: String get() = subtitleLanguageTag(language)

    val displayTitle: String get() = subtitleDisplayTitle(language)

    /** Lower wins when the same language is available in several formats. */
    val formatPriority: Int
        get() = when (extension) {
            "ass", "ssa" -> 0
            "srt" -> 1
            else -> 2
        }

    /**
     * Cheap guard against sidecars that are not subtitles at all: hosts answer a blocked or
     * expired subtitle URL with an HTML page, which would otherwise become an empty track.
     */
    fun hasSubtitleSignature(): Boolean {
        val head = file.readHead(SUBTITLE_SIGNATURE_PROBE_BYTES)
        return when (extension) {
            "ass", "ssa" -> head.contains("[Script Info]") || head.contains("Dialogue:")
            "vtt" -> head.contains("WEBVTT") || head.contains("-->")
            else -> head.contains("-->")
        }
    }
}

private val SIDECAR_SUBTITLE_EXTENSIONS = setOf("ass", "ssa", "srt", "vtt")

/** ISO 639-2 tags players and Matroska expect, keyed by the labels extensions actually emit. */
private val SUBTITLE_LANGUAGE_TAGS = mapOf(
    "fr" to "fre", "fra" to "fre", "vf" to "fre", "vff" to "fre", "vostfr" to "fre", "french" to "fre",
    "en" to "eng", "eng" to "eng", "english" to "eng",
    "es" to "spa", "spa" to "spa", "spanish" to "spa",
    "de" to "ger", "deu" to "ger", "german" to "ger",
    "it" to "ita", "ita" to "ita", "italian" to "ita",
    "pt" to "por", "pt-br" to "por", "por" to "por", "portuguese" to "por",
    "ja" to "jpn", "jp" to "jpn", "jpn" to "jpn", "japanese" to "jpn",
    "ko" to "kor", "kor" to "kor",
    "ru" to "rus", "rus" to "rus",
    "ar" to "ara", "ara" to "ara",
    "zh" to "chi", "chi" to "chi",
    "hi" to "hin", "hin" to "hin",
)

private val ISO639_2_CODE = Regex("[a-z]{3}")

private fun collectSidecarSubtitles(sandboxDir: File, videoFilename: String): List<SidecarSubtitle> = sandboxDir
    .listFiles()
    .orEmpty()
    .filter { it.isFile && it.length() > 0L }
    .mapNotNull { it.toSidecarSubtitle(videoFilename) }
    .groupBy { it.uniqueKey.lowercase(Locale.ROOT) }
    .mapNotNull { (_, candidates) -> candidates.minByOrNull { it.formatPriority } }
    .sortedBy { it.uniqueKey.lowercase(Locale.ROOT) }

private fun File.toSidecarSubtitle(videoFilename: String): SidecarSubtitle? {
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val suffix = name.removePrefix("$videoFilename.")
    val rawKey = if (suffix.contains('.')) suffix.substringBeforeLast('.') else "und"
    val trailingIdx = rawKey.substringAfterLast('.', "")
    val language = if (rawKey.contains('.') && trailingIdx.toIntOrNull() != null) {
        rawKey.substringBeforeLast('.')
    } else {
        rawKey
    }
    val isSidecar = name.startsWith("$videoFilename.") && extension in SIDECAR_SUBTITLE_EXTENSIONS
    return if (isSidecar) SidecarSubtitle(this, rawKey, language, extension).takeIf { it.hasSubtitleSignature() } else null
}

private fun subtitleLanguageTag(language: String): String {
    val key = language.trim().lowercase(Locale.ROOT)
    return SUBTITLE_LANGUAGE_TAGS[key]
        ?: key.takeIf { ISO639_2_CODE.matches(it) }
        ?: "und"
}

private fun subtitleDisplayTitle(language: String): String {
    val label = language.trim().replace('\n', ' ').take(MAX_SUBTITLE_TITLE_LENGTH)
    return if (label.length <= SHORT_LANGUAGE_CODE_LENGTH) label.uppercase(Locale.ROOT) else label
}

private fun File.readHead(byteCount: Int): String {
    val buffer = ByteArray(byteCount)
    val read = try {
        inputStream().use { it.read(buffer) }
    } catch (e: IOException) {
        logcat(LogPriority.DEBUG) { "Cannot probe subtitle header of $name: ${e.message}" }
        -1
    }
    return if (read > 0) String(buffer, 0, read, Charsets.ISO_8859_1) else ""
}

private fun hasSpaceForRemux(source: File, targetDir: File): Boolean {
    val stats = StatFs(targetDir.absolutePath)
    val available = stats.availableBlocksLong * stats.blockSizeLong
    return available > (source.length() * REMUX_SPACE_FACTOR).toLong() + MIN_DISK_SPACE
}

/**
 * Builds a local-only remux: the video and audio streams are copied, every sidecar is mapped as
 * its own subtitle track, and any embedded subtitle tracks from the source (`0:s?`) are preserved
 * right after the sidecars.
 */
private fun buildRemuxArguments(
    source: File,
    output: File,
    subtitles: List<SidecarSubtitle>,
    convertedCodec: String,
): Array<String> = buildList {
    add("-hide_banner")
    add("-nostdin")
    add("-y")
    add("-i")
    add(source.absolutePath)

    subtitles.forEach { subtitle ->
        add("-i")
        add(subtitle.file.absolutePath)
    }

    add("-map")
    add("0:v")
    add("-map")
    add("0:a?")
    subtitles.indices.forEach { index ->
        add("-map")
        add("${index + 1}:0")
    }
    add("-map")
    add("0:s?")

    add("-c:v")
    add("copy")
    add("-c:a")
    add("copy")
    add("-c:s")
    add("copy")
    subtitles.forEachIndexed { index, subtitle ->
        add("-c:s:$index")
        add(if (subtitle.needsConversion) convertedCodec else "copy")
    }
    subtitles.forEachIndexed { index, subtitle ->
        add("-metadata:s:s:$index")
        add("language=${subtitle.languageTag}")
        add("-metadata:s:s:$index")
        add("title=${subtitle.displayTitle}")
    }

    add("-disposition:s:0")
    add("default")
    add("-f")
    add("matroska")
    add(output.absolutePath)
}.toTypedArray()

private const val SUBTITLE_SIGNATURE_PROBE_BYTES = 8 * 1024
private const val FULL_PROGRESS = 100
private const val REMUX_NOTIFY_INTERVAL_MS = 500L
private const val MILLIS_PER_SECOND = 1000L
private const val REMUX_SPACE_FACTOR = 1.1
private const val MAX_SUBTITLE_TITLE_LENGTH = 40
private const val SHORT_LANGUAGE_CODE_LENGTH = 3
// ANZ <--

/**
 * Schemes the download engines can actually fetch. `content://` and `file://` URIs point at a
 * local copy (produced by [DownloadManager.buildVideo] for already-downloaded episodes) and are
 * never valid download inputs.
 */
internal fun String.isRemote(): Boolean {
    return startsWith("http", ignoreCase = true) ||
        startsWith("magnet:", ignoreCase = true) ||
        endsWith(".torrent", ignoreCase = true)
}

object BufferPool {
    // ANZ -->
    private val pool = ArrayBlockingQueue<ByteArray>(BUFFER_POOL_CAPACITY)
    fun obtain(): ByteArray = pool.poll() ?: ByteArray(WRITE_BUFFER_BYTES)
    fun recycle(buffer: ByteArray) {
        if (buffer.size == WRITE_BUFFER_BYTES) {
            pool.offer(buffer)
        }
    }
    // ANZ <--
}

// ANZ -->
private class HostConcurrencyController {
    private class HostState(
        var limit: Int,
        var successStreak: Int = 0,
    )

    private val states = ConcurrentHashMap<String, HostState>()

    fun effectiveLimit(host: String, baseCap: Int): Int {
        val normalizedCap = baseCap.coerceAtLeast(1)
        val key = host.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return normalizedCap
        val state = states.computeIfAbsent(key) { HostState(limit = normalizedCap) }
        return synchronized(state) {
            state.limit = state.limit.coerceIn(1, normalizedCap)
            state.limit
        }
    }

    fun recordFailure(host: String, baseCap: Int): Int {
        val normalizedCap = baseCap.coerceAtLeast(1)
        val key = host.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return (normalizedCap / 2).coerceAtLeast(1)
        val state = states.computeIfAbsent(key) { HostState(limit = normalizedCap) }
        return synchronized(state) {
            val current = state.limit.coerceIn(1, normalizedCap)
            val next = (current / 2).coerceAtLeast(1)
            state.limit = next
            state.successStreak = 0
            next
        }
    }

    fun recordSuccess(host: String, baseCap: Int): Int {
        val normalizedCap = baseCap.coerceAtLeast(1)
        val key = host.trim().lowercase(Locale.ROOT)
        if (key.isEmpty()) return normalizedCap
        val state = states.computeIfAbsent(key) { HostState(limit = normalizedCap) }
        return synchronized(state) {
            var current = state.limit.coerceIn(1, normalizedCap)
            if (current < normalizedCap) {
                state.successStreak++
                if (state.successStreak >= AIMD_INCREASE_STREAK) {
                    current = (current + 1).coerceAtMost(normalizedCap)
                    state.successStreak = 0
                }
            } else {
                state.successStreak = 0
            }
            state.limit = current
            current
        }
    }

    companion object {
        private const val AIMD_INCREASE_STREAK = 12
    }
}
// ANZ <--
