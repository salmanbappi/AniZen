package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.os.Looper
import androidx.core.content.edit
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tachiyomi.domain.anime.interactor.GetAnime
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.episode.interactor.GetEpisode
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * This class is used to persist active downloads across application restarts.
 */
class DownloadStore(
    context: Context,
    private val sourceManager: SourceManager = Injekt.get(),
    private val json: Json = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    private val getEpisode: GetEpisode = Injekt.get(),
) {

    /**
     * Preference file where active downloads are stored.
     */
    private val preferences = context.getSharedPreferences("active_downloads", Context.MODE_PRIVATE)

    // ANZ -->
    private val lastUpdateMap = ConcurrentHashMap<String, Long>()

    /**
     * Counter used to assign monotonically increasing order to newly queued downloads.
     */
    private val counter = AtomicInteger(0)

    private fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    private fun advanceCounterPast(order: Int) {
        while (true) {
            val current = counter.get()
            if (current > order) return
            if (counter.compareAndSet(current, order + 1)) return
        }
    }

    private fun ensureOrder(download: Download): Int {
        val existing = download.queueOrder
        if (existing >= 0) {
            advanceCounterPast(existing)
            return existing
        }
        val assigned = counter.getAndIncrement()
        download.queueOrder = assigned
        return assigned
    }
    // ANZ <--

    /**
     * Adds a list of downloads to the store.
     *
     * @param downloads the list of downloads to add.
     */
    fun addAll(downloads: List<Download>) {
        // ANZ -->
        preferences.edit(commit = !isMainThread()) {
            downloads.forEach { download ->
                ensureOrder(download)
                putString(getKey(download), serialize(download))
            }
        }
        // ANZ <--
    }

    // ANZ -->
    /**
     * Explicitly persists a reordered queue, assigning sequential [Download.queueOrder] indices
     * and pruning any stale entries no longer in [downloads].
     */
    fun reorder(downloads: List<Download>) {
        val activeKeys = HashSet<String>(downloads.size)
        val existingKeys = preferences.all.keys.toSet()
        preferences.edit(commit = !isMainThread()) {
            downloads.forEachIndexed { index, download ->
                download.queueOrder = index
                val key = getKey(download)
                activeKeys.add(key)
                putString(key, serialize(download))
            }
            existingKeys
                .filterNot { it in activeKeys }
                .forEach { remove(it) }
        }
        counter.set(downloads.size)
        lastUpdateMap.keys.removeAll { it !in activeKeys }
    }
    // ANZ <--

    /**
     * Updates a single download in the store with internal throttling.
     * Prevents SQLiteDatabaseLockedException during high-concurrency downloads.
     */
    fun update(download: Download, force: Boolean = false) {
        val key = getKey(download)
        val now = System.currentTimeMillis()
        val lastUpdate = lastUpdateMap.getOrDefault(key, 0L)

        // ANZ -->
        if (force || now - lastUpdate > UPDATE_THROTTLE_MS) { // Flush to disk every 2 seconds
            ensureOrder(download)
            preferences.edit(commit = force && !isMainThread()) {
                putString(key, serialize(download))
            }
            lastUpdateMap[key] = now
        }
        // ANZ <--
    }

    /**
     * Removes a download from the store.
     *
     * @param download the download to remove.
     */
    fun remove(download: Download) {
        // ANZ -->
        val key = getKey(download)
        lastUpdateMap.remove(key)
        preferences.edit(commit = !isMainThread()) {
            remove(key)
        }
        // ANZ <--
    }

    /**
     * Removes a list of downloads from the store.
     *
     * @param downloads the download to remove.
     */
    fun removeAll(downloads: List<Download>) {
        // ANZ -->
        preferences.edit(commit = !isMainThread()) {
            downloads.forEach { download ->
                val key = getKey(download)
                lastUpdateMap.remove(key)
                remove(key)
            }
        }
        // ANZ <--
    }

    /**
     * Removes all the downloads from the store.
     */
    fun clear() {
        // ANZ -->
        lastUpdateMap.clear()
        counter.set(0)
        preferences.edit(commit = !isMainThread()) {
            clear()
        }
        // ANZ <--
    }

    /**
     * Returns the preference's key for the given download.
     *
     * @param download the download.
     */
    private fun getKey(download: Download): String {
        return download.episode.id.toString()
    }

    /**
     * Returns the list of downloads to restore. It should be called in a background thread.
     */
    // ANZ -->
    suspend fun restore(): List<Download> {
        val rawEntries = preferences.all.entries.toList()
        val staleKeys = mutableListOf<String>()
        val objs = rawEntries
            .mapNotNull { (key, value) ->
                val serialized = value as? String
                val decoded = serialized?.let { deserialize(it) }
                if (decoded == null) {
                    staleKeys.add(key)
                    null
                } else {
                    key to decoded
                }
            }
            .sortedBy { it.second.order }

        val downloads = mutableListOf<Download>()
        var maxOrder = -1
        if (objs.isNotEmpty()) {
            val cachedAnime = mutableMapOf<Long, Anime?>()
            for ((key, obj) in objs) {
                val anime = if (cachedAnime.containsKey(obj.animeId)) {
                    cachedAnime[obj.animeId]
                } else {
                    getAnime.await(obj.animeId).also { cachedAnime[obj.animeId] = it }
                }
                if (anime == null) {
                    staleKeys.add(key)
                    continue
                }
                val source = sourceManager.get(anime.source) as? HttpSource
                if (source == null) {
                    staleKeys.add(key)
                    continue
                }
                val episode = getEpisode.await(obj.episodeId)
                if (episode == null) {
                    staleKeys.add(key)
                    continue
                }
                val download = Download(source, anime, episode).apply {
                    queueOrder = obj.order
                    engineType = obj.engineType
                    totalSize = obj.totalSize
                    downloadedBytes = obj.downloadedBytes
                    useRange = obj.useRange
                    urlEpoch = obj.urlEpoch
                    etag = obj.etag
                    lastModified = obj.lastModified
                    totalSegments = obj.totalSegments
                    downloadedSegments = obj.downloadedSegments
                    obj.segmentProgress?.let { segmentProgress.putAll(it) }
                    obj.partProgress?.let { partProgress.putAll(it) }
                    progress = computeRestoredProgress(obj)

                    val persistedStatus = stateFromValue(obj.status)
                    val persistedInterrupted = obj.interruptedState?.let(::stateFromValue)
                    when (persistedStatus) {
                        Download.State.PAUSED -> {
                            status = Download.State.PAUSED
                            interruptedState = persistedInterrupted
                        }
                        Download.State.ERROR -> {
                            status = Download.State.ERROR
                        }
                        Download.State.MERGING,
                        Download.State.DECRYPTING,
                        Download.State.FINALIZING,
                        -> {
                            interruptedState = persistedStatus
                            status = Download.State.QUEUE
                        }
                        else -> {
                            status = Download.State.QUEUE
                        }
                    }
                }

                if (obj.order > maxOrder) {
                    maxOrder = obj.order
                }
                downloads.add(download)
            }
        }

        // Remove only unresolvable/malformed entries so valid checkpoints survive a crash before re-enqueue.
        if (staleKeys.isNotEmpty()) {
            preferences.edit(commit = !isMainThread()) {
                staleKeys.forEach { remove(it) }
            }
        }
        counter.set(maxOrder + 1)
        return downloads
        // ANZ <--
    }

    // ANZ -->
    private fun computeRestoredProgress(obj: AnimeDownloadObject): Int {
        return when {
            obj.progress > 0 -> obj.progress.coerceIn(0, PERCENT_MAX)
            obj.totalSize > 0L && obj.downloadedBytes > 0L ->
                (PERCENT_MAX * obj.downloadedBytes / obj.totalSize).toInt().coerceIn(0, PERCENT_MAX)
            obj.totalSegments > 0 && obj.downloadedSegments > 0 ->
                (PERCENT_MAX * obj.downloadedSegments / obj.totalSegments).toInt().coerceIn(0, PERCENT_MAX)
            else -> 0
        }
    }

    private fun stateFromValue(value: Int): Download.State {
        return Download.State.entries.firstOrNull { it.value == value } ?: Download.State.QUEUE
    }
    // ANZ <--

    /**
     * Converts a download to a string.
     *
     * @param download the download to serialize.
     */
    private fun serialize(download: Download): String {
        // ANZ -->
        val order = ensureOrder(download)
        val segmentSnapshot = if (download.totalSegments > 0 || download.segmentProgress.isNotEmpty()) {
            download.segmentProgress.toMap()
        } else {
            null
        }
        val partSnapshot = if (download.partProgress.isNotEmpty()) {
            download.partProgress.toMap()
        } else {
            null
        }
        val obj = AnimeDownloadObject(
            animeId = download.anime.id,
            episodeId = download.episode.id,
            order = order,
            totalSegments = download.totalSegments,
            downloadedSegments = download.downloadedSegments,
            segmentProgress = segmentSnapshot,
            engineType = download.engineType,
            totalSize = download.totalSize,
            downloadedBytes = download.downloadedBytes,
            useRange = download.useRange,
            urlEpoch = download.urlEpoch,
            etag = download.etag,
            lastModified = download.lastModified,
            partProgress = partSnapshot,
            status = download.status.value,
            interruptedState = download.interruptedState?.value,
            progress = download.progress,
        )
        // ANZ <--
        return json.encodeToString(obj)
    }

    /**
     * Restore a download from a string.
     *
     * @param string the download as string.
     */
    private fun deserialize(string: String): AnimeDownloadObject? {
        return try {
            json.decodeFromString<AnimeDownloadObject>(string)
        } catch (e: Exception) {
            null
        }
    }

    // ANZ -->
    companion object {
        private const val UPDATE_THROTTLE_MS = 2000L
        private const val PERCENT_MAX = 100
    }
    // ANZ <--
}

/**
 * Class used for download serialization
 *
 * @param animeId the id of the anime.
 * @param episodeId the id of the episode.
 * @param order the order of the download in the queue.
 */
@Serializable
private data class AnimeDownloadObject(
    val animeId: Long,
    val episodeId: Long,
    val order: Int,
    val totalSegments: Int = 0,
    val downloadedSegments: Int = 0,
    val segmentProgress: Map<Int, Boolean>? = null,
    // ANZ -->
    val engineType: String? = null,
    val totalSize: Long = -1L,
    val downloadedBytes: Long = 0L,
    val useRange: Boolean? = null,
    val urlEpoch: Int = 0,
    val etag: String? = null,
    val lastModified: String? = null,
    val partProgress: Map<Int, Float>? = null,
    val status: Int = Download.State.QUEUE.value,
    val interruptedState: Int? = null,
    val progress: Int = 0,
    // ANZ <--
)
