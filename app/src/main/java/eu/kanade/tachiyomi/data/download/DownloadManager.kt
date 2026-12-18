package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.size
import eu.kanade.tachiyomi.util.system.activeNetworkState
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.nameWithoutExtension
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import tachiyomi.source.localanime.io.Archive
import tachiyomi.source.localanime.io.LocalAnimeSourceFileSystem
import tachiyomi.source.localanime.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * This class is used to manage episode downloads in the application. It must be instantiated once
 * and retrieved through dependency injection. You can use this class to queue new episodes or query
 * downloaded episodes.
 */
class DownloadManager(
    private val context: Context,
    private val storageManager: StorageManager = Injekt.get(),
    private val provider: DownloadProvider = Injekt.get(),
    private val cache: DownloadCache = Injekt.get(),
    private val getCategories: GetCategories = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val downloadPreferences: DownloadPreferences = Injekt.get(),
    private val deleteEpisodes: tachiyomi.domain.episode.interactor.DeleteEpisodes = Injekt.get(),
) {

    /**
     * Downloader whose only task is to download episodes.
     */
    private val downloader = Downloader(context, provider, cache, sourceManager)

    // ANZ -->
    val generationTracker = DownloadGenerationTracker()
    // ANZ <--

    val isRunning: Boolean
        get() = downloader.isRunning

    val isLocalPhase: Boolean
        get() = downloader.isLocalPhase

    /**
     * Queue to delay the deletion of a list of episodes until triggered.
     */
    private val pendingDeleter = DownloadPendingDeleter(context)

    val queueState
        get() = downloader.queueState

    // For use by DownloadService only
    fun downloaderStart() = downloader.start()
    fun downloaderStop(reason: String? = null) = downloader.stop(reason)

    fun dismissNotifications() {
        downloader.dismissAll()
    }

    val isDownloaderRunning: Flow<Boolean>
        get() = downloader.isRunningFlow

    /**
     * Tells the downloader to begin downloads.
     */
    // ANZ -->
    fun startDownloads(showNetworkWarning: Boolean = true) {
        if (showNetworkWarning && queueState.value.isNotEmpty()) {
            warnIfWifiOnlyOnMobile()
        }
        // ANZ <--
        if (DownloadJob.isRunning(context)) {
            downloader.start()
        } else {
            DownloadJob.start(context)
        }
    }

    // ANZ -->
    private fun warnIfWifiOnlyOnMobile() {
        if (!downloadPreferences.downloadOnlyOverWifi().get()) return
        val state = context.activeNetworkState()
        if (state.isOnline && !state.isWifi) {
            Handler(Looper.getMainLooper()).post {
                context.toast(AMR.strings.download_wifi_only_queued_toast, Toast.LENGTH_LONG)
            }
        }
    }
    // ANZ <--

    /**
     * Tells the downloader to pause downloads.
     */
    fun pauseDownloads() {
        // ANZ -->
        generationTracker.invalidateAll()
        // ANZ <--
        downloader.pause()
    }

    /**
     * Empties the download queue.
     */
    fun clearQueue() {
        // ANZ -->
        generationTracker.invalidateAll()
        // ANZ <--
        downloader.clearQueue()
        downloader.stop()
    }

    /**
     * Returns the download from queue if the episode is queued for download
     * else it will return null which means that the episode is not queued for download
     *
     * @param episodeId the episode to check.
     */
    fun getQueuedDownloadOrNull(episodeId: Long): Download? {
        return queueState.value.find { it.episode.id == episodeId }
    }

    fun startDownloadNow(episodeId: Long) {
        // ANZ -->
        val existingDownload = getQueuedDownloadOrNull(episodeId)
        if (existingDownload != null) {
            existingDownload.status = Download.State.QUEUE
            val remaining = queueState.value.filterNot { it.episode.id == episodeId }
            reorderQueue(listOf(existingDownload) + remaining)
            startDownloads()
        } else {
            launchIO {
                val current = getQueuedDownloadOrNull(episodeId)
                if (current != null) {
                    current.status = Download.State.QUEUE
                    val remaining = queueState.value.filterNot { it.episode.id == episodeId }
                    reorderQueue(listOf(current) + remaining)
                    startDownloads()
                    return@launchIO
                }
                val newDownload = Download.fromEpisodeId(episodeId) ?: return@launchIO
                newDownload.status = Download.State.QUEUE
                addDownloadsToStartOfQueue(listOf(newDownload))
            }
        }
        // ANZ <--
    }

    /**
     * Reorders the download queue.
     *
     * @param downloads value to set the download queue to
     */
    fun reorderQueue(downloads: List<Download>) {
        // ANZ -->
        val deduped = downloads.distinctBy { it.episode.id }
        deduped.forEachIndexed { index, download ->
            download.queueOrder = index
        }
        generationTracker.invalidateAll()
        downloader.updateQueue(deduped)
        // ANZ <--
    }

    /**
     * Tells the downloader to enqueue the given list of episodes.
     *
     * @param anime the anime of the episodes.
     * @param episodes the list of episodes to enqueue.
     * @param autoStart whether to start the downloader after enqueuing the episodes.
     * @param alt whether to use the alternative downloader
     */
    fun downloadEpisodes(
        anime: Anime,
        episodes: List<Episode>,
        autoStart: Boolean = true,
        alt: Boolean = false,
        video: Video? = null,
    ) {
        // AM (FILLERMARK) -->
        val filteredEpisodes = getEpisodesToDownload(episodes)
        // ANZ -->
        if (autoStart && filteredEpisodes.isNotEmpty()) {
            warnIfWifiOnlyOnMobile()
        }
        // ANZ <--
        downloader.queueEpisodes(anime, filteredEpisodes, autoStart, alt, video)
        // <-- AM (FILLERMARK)
    }

    /**
     * Tells the downloader to enqueue the given list of downloads at the start of the queue.
     *
     * @param downloads the list of downloads to enqueue.
     */
    fun addDownloadsToStartOfQueue(downloads: List<Download>) {
        if (downloads.isEmpty()) return
        // ANZ -->
        val incomingById = LinkedHashMap<Long, Download>(downloads.size)
        downloads.forEach { download ->
            download.status = Download.State.QUEUE
            incomingById.putIfAbsent(download.episode.id, download)
        }
        val remaining = queueState.value.filterNot { it.episode.id in incomingById }
        reorderQueue(incomingById.values.toList() + remaining)
        startDownloads()
        // ANZ <--
    }

    /**
     * Builds the page list of a downloaded episode.
     *
     * @param source the source of the episode.
     * @param anime the anime of the episode.
     * @param episode the downloaded episode.
     * @return an observable containing the list of pages from the episode.
     */
    fun buildVideo(source: Source, anime: Anime, episode: Episode): Video {
        val episodeDir =
            // ANZ -->
            provider.findEpisodeDir(
                episode.name,
                episode.scanlator,
                if (source.isLocal()) anime.url else anime.ogTitle,
                source,
                episode.episodeNumber,
                episode.url,
            )
        // ANZ <--

        // ANZ -->
        val files = if (episodeDir?.isFile == true) { // ANZ
            listOf(episodeDir)
        } else {
            episodeDir?.listFiles().orEmpty()
                .filter { it.isPlayableVideoFile() }
                .sortedByDescending { it.length() }
        }
        // ANZ <--

        if (files.isEmpty()) {
            throw Exception(context.stringResource(MR.strings.video_list_empty_error))
        }

        val file = files[0]

        val subtitleTracks = episodeDir?.listFiles().orEmpty()
            .filter {
                val name = it.name.orEmpty().lowercase()
                name.endsWith(".srt") || name.endsWith(".ass") || name.endsWith(".vtt")
            }
            .map {
                eu.kanade.tachiyomi.animesource.model.Track(it.uri.toString(), it.nameWithoutExtension.orEmpty())
            }

        val video = Video(
            file.uri.toString(),
            "download: " + file.uri.toString(),
            file.uri.toString(),
            file.uri,
        ).apply {
            status = Video.State.READY
            mimeType = "video/mp4"
        }

        return video.copy(initialized = true, subtitleTracks = subtitleTracks)
    }

    /**
     * Returns true if the episode is downloaded.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     * @param animeTitle the title of the anime to query.
     * @param sourceId the id of the source of the episode.
     * @param skipCache whether to skip the directory cache and check in the filesystem.
     * @param episodeNumber the episode number to fallback to if the name was changed
     */
    fun isEpisodeDownloaded(
        episodeName: String,
        episodeScanlator: String?,
        animeTitle: String,
        sourceId: Long,
        skipCache: Boolean = false,
        episodeNumber: Double = -1.0,
        // ANZ -->
        episodeUrl: String? = null,
        // ANZ <--
    ): Boolean {
        val source = sourceManager.getOrStub(sourceId)
        if (source.isLocal() || skipCache) {
            // ANZ -->
            return provider.findEpisodeDir(episodeName, episodeScanlator, animeTitle, source, episodeNumber, episodeUrl) != null
            // ANZ <--
        }
        return cache.isEpisodeDownloaded(
            episodeName,
            episodeScanlator,
            animeTitle,
            sourceId,
            skipCache,
            episodeNumber,
            // ANZ -->
            episodeUrl,
            // ANZ <--
        )
    }

    /**
     * Returns the amount of downloaded episodes.
     */
    fun getDownloadCount(): Int {
        return cache.getTotalDownloadCount()
    }

    /**
     * Returns the amount of downloaded/local episodes for an anime.
     *
     * @param anime the anime to check.
     */
    fun getDownloadCount(anime: Anime): Int {
        return if (anime.isLocal()) {
            LocalAnimeSourceFileSystem(storageManager).getFilesInAnimeDirectory(anime.url)
                .count { Archive.isSupported(it) }
        } else {
            cache.getDownloadCount(anime)
        }
    }

    /**
     * Returns the size of downloaded episodes.
     */
    fun getDownloadSize(): Long {
        return cache.getTotalDownloadSize()
    }

    /**
     * Returns the size of downloaded/local episodes for an anime.
     *
     * @param anime the anime to check.
     */
    fun getDownloadSize(anime: Anime): Long {
        return if (anime.isLocal()) {
            LocalAnimeSourceFileSystem(storageManager).getAnimeDirectory(anime.url)
                ?.size() ?: 0L
        } else {
            cache.getDownloadSize(anime)
        }
    }

    fun getDownloadedEpisodeDirs(anime: Anime): Set<String> {
        return cache.getDownloadedEpisodeDirs(anime)
    }

    fun cancelQueuedDownloads(downloads: List<Download>) {
        // ANZ -->
        if (downloads.isEmpty()) return
        removeFromDownloadQueue(downloads.map { it.episode })
        // ANZ <--
    }

    /**
     * Deletes the directories of a list of downloaded episodes.
     *
     * @param episodes the list of episodes to delete.
     * @param anime the anime of the episodes.
     * @param source the source of the episodes.
     */
    fun deleteEpisodes(episodes: List<Episode>, anime: Anime, source: Source, isManual: Boolean = false) {
        launchIO {
            val filteredEpisodes = if (isManual) episodes else getEpisodesToDelete(episodes, anime)
            if (filteredEpisodes.isEmpty()) {
                return@launchIO
            }

            removeFromDownloadQueue(filteredEpisodes)
            val (animeDir, episodeDirs) = provider.findEpisodeDirs(
                filteredEpisodes,
                anime,
                source,
            )
            episodeDirs.forEach { it.delete() }
            // ANZ -->
            filteredEpisodes.forEach { episode ->
                val tmpDirName = provider.getEpisodeDirName(episode.name, episode.scanlator, episode.url) + Downloader.TMP_DIR_SUFFIX
                animeDir?.findFile(tmpDirName)?.delete()
            }
            // ANZ <--
            cache.removeEpisodes(filteredEpisodes, anime)

            if (source.isLocal()) {
                deleteEpisodes.await(filteredEpisodes.map { it.id })
            }

            // KMK -->
            // Clean up sandbox
            val sandboxRoot = context.getExternalFilesDir("downloads")
            if (sandboxRoot != null && sandboxRoot.exists()) {
                filteredEpisodes.forEach { episode ->
                    val episodeDirname = provider.getEpisodeDirName(episode.name, episode.scanlator, episode.url)
                    File(sandboxRoot, episodeDirname).deleteRecursively()
                }
            }
            // KMK <--

            // Delete anime directory if empty
            if (animeDir?.listFiles()?.isEmpty() == true) {
                deleteAnime(anime, source, removeQueued = false)
            }
        }
    }

    /**
     * Deletes the directory of a downloaded anime.
     *
     * @param anime the anime to delete.
     * @param source the source of the anime.
     * @param removeQueued whether to also remove queued downloads.
     */
    fun deleteAnime(anime: Anime, source: Source, removeQueued: Boolean = true) {
        launchIO {
            if (removeQueued) {
                // ANZ -->
                val queuedEpisodes = queueState.value
                    .filter { it.anime.id == anime.id }
                    .map { it.episode }
                queuedEpisodes.forEach { generationTracker.invalidate(it.id) }
                // ANZ <--
                downloader.removeFromQueue(anime)
                // ANZ -->
                val sandboxRoot = context.getExternalFilesDir("downloads")
                if (sandboxRoot != null && sandboxRoot.exists()) {
                    queuedEpisodes.forEach { episode ->
                        val episodeDirname = provider.getEpisodeDirName(episode.name, episode.scanlator, episode.url)
                        File(sandboxRoot, episodeDirname).deleteRecursively()
                    }
                }
                // ANZ <--
            }
            provider.findAnimeDir(anime.ogTitle, source)?.delete()
            cache.removeAnime(anime)

            // KMK -->
            // Clean up sandbox for this anime
            val sandboxRoot = context.getExternalFilesDir("downloads")
            if (sandboxRoot != null && sandboxRoot.exists()) {
                val animeDirname = provider.getAnimeDirName(anime.ogTitle)
                // Since sandbox doesn't have an anime subfolder structure usually based on our implementation,
                // we should at least try to clean up if we had any logic for it.
                // But according to downloadEpisode, we use episodeDirname directly under sandboxRoot.
                // To be safe, we'd need to know all episodes, but usually deleteAnime is called when everything is already gone.
            }
            // KMK <--

            // Delete source directory if empty
            val sourceDir = provider.findSourceDir(source)
            if (sourceDir?.listFiles()?.isEmpty() == true) {
                sourceDir.delete()
                cache.removeSource(source)
            }
        }
    }

    private fun removeFromDownloadQueue(episodes: List<Episode>) {
        // ANZ -->
        episodes.forEach { generationTracker.invalidate(it.id) }
        // ANZ <--
        downloader.removeFromQueue(episodes)
    }

    /**
     * Adds a list of episodes to be deleted later.
     *
     * @param episodes the list of episodes to delete.
     * @param anime the anime of the episodes.
     */
    suspend fun enqueueEpisodesToDelete(episodes: List<Episode>, anime: Anime) {
        pendingDeleter.addEpisodes(getEpisodesToDelete(episodes, anime), anime)
    }

    /**
     * Triggers the execution of the deletion of pending episodes.
     */
    fun deletePendingEpisodes() {
        val pendingEpisodes = pendingDeleter.getPendingEpisodes()
        for ((anime, episodes) in pendingEpisodes) {
            val source = sourceManager.get(anime.source) ?: continue
            deleteEpisodes(episodes, anime, source)
        }
    }

    /**
     * Renames source download folder
     *
     * @param oldSource the old source.
     * @param newSource the new source.
     */
    fun renameSource(oldSource: Source, newSource: Source) {
        val oldFolder = provider.findSourceDir(oldSource) ?: return
        val newName = provider.getSourceDirName(newSource)

        if (oldFolder.name == newName) return

        val capitalizationChanged = oldFolder.name.equals(newName, ignoreCase = true)
        if (capitalizationChanged) {
            val tempName = newName + Downloader.TMP_DIR_SUFFIX
            if (!oldFolder.renameTo(tempName)) {
                logcat(LogPriority.ERROR) { "Failed to rename source download folder: ${oldFolder.name}" }
                return
            }
        }

        if (!oldFolder.renameTo(newName)) {
            logcat(LogPriority.ERROR) { "Failed to rename source download folder: ${oldFolder.name}" }
        }
    }

    /**
     * Renames an already downloaded episode
     *
     * @param source the source of the anime.
     * @param anime the anime of the episode.
     * @param oldEpisode the existing episode with the old name.
     * @param newEpisode the target episode with the new name.
     */
    suspend fun renameEpisode(source: Source, anime: Anime, oldEpisode: Episode, newEpisode: Episode) {
        // ANZ -->
        val oldNames = provider.getValidEpisodeDirNames(oldEpisode.name, oldEpisode.scanlator, oldEpisode.url)
        // ANZ <--
        val animeDir = provider.getAnimeDir(anime.ogTitle, source)

        // Assume there's only 1 version of the episode name formats present
        val oldFolder = oldNames.asSequence()
            .mapNotNull { animeDir.findFile(it) }
            .firstOrNull()

        // ANZ -->
        val newName = provider.getEpisodeDirName(newEpisode.name, newEpisode.scanlator, newEpisode.url)
        // ANZ <--

        if (oldFolder?.name == newName) return

        if (oldFolder?.renameTo(newName) == true) {
            cache.removeEpisode(oldEpisode, anime)
            cache.addEpisode(newName, animeDir, anime)
        } else {
            logcat(LogPriority.ERROR) { "Could not rename downloaded episode: ${oldNames.joinToString()}" }
        }
    }

    private suspend fun getEpisodesToDelete(episodes: List<Episode>, anime: Anime): List<Episode> {
        // Retrieve the categories that are set to exclude from being deleted on read
        val categoriesToExclude =
            downloadPreferences.removeExcludeCategories().get().map(String::toLong)

        val categoriesForAnime = getCategories.await(anime.id)
            .map { it.id }
            .ifEmpty { listOf(0) }
        val filteredCategoryAnime = if (categoriesForAnime.intersect(categoriesToExclude).isNotEmpty()) {
            episodes.filterNot { it.seen }
        } else {
            episodes
        }

        return if (!downloadPreferences.removeBookmarkedChapters().get()) {
            filteredCategoryAnime.filterNot { it.bookmark }
        } else {
            filteredCategoryAnime
        }
    }

    // ANZ -->
    fun getAnimeFolders(source: Source): List<UniFile> {
        return provider.findSourceDir(source)?.listFiles()?.toList().orEmpty()
    }

    suspend fun cleanupEpisodes(
        allEpisodes: List<Episode>,
        anime: Anime,
        source: Source,
        removeSeen: Boolean,
        removeNonFavorite: Boolean,
    ): Int {
        var cleaned = 0

        if (removeNonFavorite && !anime.favorite) {
            val animeFolder = provider.findAnimeDir(anime.ogTitle, source) ?: return 0
            cleaned += 1 + animeFolder.listFiles().orEmpty().size
            animeFolder.delete()
            cache.removeAnime(anime)
            return cleaned
        }

        val filesWithNoEpisode = provider.findUnmatchedEpisodeDirs(allEpisodes, anime, source)
        cleaned += filesWithNoEpisode.size
        cache.removeFolders(filesWithNoEpisode.mapNotNull { it.name }, anime)
        filesWithNoEpisode.forEach { it.delete() }

        if (removeSeen) {
            val seenEpisodes = allEpisodes.filter { it.seen }
            val seenDirs = provider.findEpisodeDirs(seenEpisodes, anime, source)
            seenDirs.second.forEach { it.delete() }
            cleaned += seenDirs.second.size
            cache.removeEpisodes(seenEpisodes, anime)
        }

        if (cache.getDownloadCount(anime) == 0) {
            val animeFolder = provider.findAnimeDir(anime.ogTitle, source)
            if (animeFolder != null) {
                cleaned += 1 + animeFolder.listFiles().orEmpty().size
                animeFolder.delete()
                cache.removeAnime(anime)
            }
        }

        return cleaned
    }
    // ANZ <--

    // AM (FILLERMARK) -->
    private fun getEpisodesToDownload(episodes: List<Episode>): List<Episode> {
        return if (!downloadPreferences.notDownloadFillermarkedItems().get()) {
            episodes.filterNot { it.fillermark }
        } else {
            episodes
        }
    }
    // <-- AM (FILLERMARK)

    fun statusFlow(): Flow<Download> = queueState
        .flatMapLatest { downloads ->
            downloads
                .map { download ->
                    download.statusFlow.drop(1).map { download }
                }
                .merge()
        }
        .onStart {
            emitAll(
                queueState.value.filter { download -> download.status == Download.State.DOWNLOADING }
                    .asFlow(),
            )
        }

    fun progressFlow(): Flow<Download> = queueState
        .flatMapLatest { downloads ->
            downloads
                .map { download ->
                    kotlinx.coroutines.flow.merge(
                        download.progressFlow.drop(1).map { download },
                        download.statusFlow.flatMapLatest { status ->
                            if (status == Download.State.DOWNLOADING) {
                                kotlinx.coroutines.flow.flow {
                                    while (true) {
                                        kotlinx.coroutines.delay(1000)
                                        emit(download)
                                    }
                                }
                            } else {
                                kotlinx.coroutines.flow.emptyFlow()
                            }
                        },
                    )
                }
                .merge()
        }
        .onStart {
            emitAll(
                queueState.value.filter { download -> download.status == Download.State.DOWNLOADING }
                    .asFlow(),
            )
        }
}

// ANZ -->
/**
 * Tracks monotonic generation tokens for queued/active episodes so stale coroutine cleanup
 * cannot remove or mutate a newer job for the same episode.
 */
class DownloadGenerationTracker {
    private val queueGenerationCounter = AtomicLong(0L)
    private val episodeTokenCounter = AtomicLong(0L)
    private val activeEpisodes = ConcurrentHashMap<Long, Long>()

    val queueGeneration: Long
        get() = queueGenerationCounter.get()

    fun acquire(episodeId: Long): Long {
        val token = episodeTokenCounter.incrementAndGet()
        activeEpisodes[episodeId] = token
        return token
    }

    fun isCurrent(episodeId: Long, generation: Long): Boolean {
        return activeEpisodes[episodeId] == generation
    }

    fun release(episodeId: Long, generation: Long): Boolean {
        return activeEpisodes.remove(episodeId, generation)
    }

    fun invalidate(episodeId: Long) {
        activeEpisodes.remove(episodeId)
    }

    fun invalidateAll(): Long {
        activeEpisodes.clear()
        return queueGenerationCounter.incrementAndGet()
    }
}
// ANZ <--
