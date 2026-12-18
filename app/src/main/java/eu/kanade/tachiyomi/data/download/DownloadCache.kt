package eu.kanade.tachiyomi.data.download

import android.app.Application
import android.content.Context
import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.size
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import tachiyomi.core.common.storage.nameWithoutExtension
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * Cache where we dump the downloads directory from the filesystem. This class is needed because
 * directory checking is expensive and it slows down the app. The cache is invalidated by the time
 * defined in [renewInterval] as we don't have any control over the filesystem and the user can
 * delete the folders at any time without the app noticing.
 */
class DownloadCache(
    private val context: Context,
    private val provider: DownloadProvider = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val storageManager: StorageManager = Injekt.get(),
) {

    private val scope = CoroutineScope(Dispatchers.IO)

    // ANZ -->
    private val renewDispatcher = Dispatchers.IO.limitedParallelism(RENEW_PARALLELISM)
    // ANZ <--

    private val _changes: Channel<Unit> = Channel(Channel.UNLIMITED)
    val changes = _changes.receiveAsFlow()
        .onStart { emit(Unit) }
        .shareIn(scope, SharingStarted.Lazily, 1)

    /**
     * The interval after which this cache should be invalidated. 1 hour shouldn't cause major
     * issues, as the cache is only used for UI feedback.
     */
    private val renewInterval = 1.hours.inWholeMilliseconds

    /**
     * The last time the cache was refreshed.
     */
    private var lastRenew = 0L
    private var renewalJob: Job? = null

    private val _isInitializing = MutableStateFlow(false)
    val isInitializing = _isInitializing
        .debounce(1000L) // Don't notify if it finishes quickly enough
        .stateIn(scope, SharingStarted.WhileSubscribed(), false)

    private val diskCacheFile: File
        get() = File(context.cacheDir, "dl_index_cache_v3")

    private val rootDownloadsDirMutex = Mutex()
    private var rootDownloadsDir = RootDirectory(storageManager.getDownloadsDirectory())

    init {
        // Attempt to read cache file
        scope.launch {
            rootDownloadsDirMutex.withLock {
                try {
                    if (diskCacheFile.exists()) {
                        val diskCache = diskCacheFile.inputStream().use {
                            ProtoBuf.decodeFromByteArray<RootDirectory>(it.readBytes())
                        }
                        rootDownloadsDir = diskCache
                        lastRenew = System.currentTimeMillis()
                    }
                } catch (e: Throwable) {
                    logcat(LogPriority.ERROR, e) { "Failed to initialize from disk cache" }
                    diskCacheFile.delete()
                }
            }
        }

        storageManager.changes
            .onEach { invalidateCache() }
            .launchIn(scope)
    }

    /**
     * Returns true if the episode is downloaded.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     * @param animeTitle the title of the anime to query.
     * @param sourceId the id of the source of the episode.
     * @param skipCache whether to skip the directory cache and check in the filesystem.
     */
    fun isEpisodeDownloaded(
        episodeName: String,
        episodeScanlator: String?,
        animeTitle: String,
        sourceId: Long,
        skipCache: Boolean,
        episodeNumber: Double = -1.0,
        // ANZ -->
        episodeUrl: String? = null,
        // ANZ <--
    ): Boolean {
        if (skipCache) {
            val source = sourceManager.getOrStub(sourceId)
            // ANZ -->
            return provider.findEpisodeDir(episodeName, episodeScanlator, animeTitle, source, episodeNumber, episodeUrl) != null
            // ANZ <--
        }

        renewCache()

        val sourceDir = rootDownloadsDir.sourceDirs[sourceId]
        if (sourceDir != null) {
            val animeDir = sourceDir.animeDirs[provider.getAnimeDirName(animeTitle)]
            if (animeDir != null) {
                // ANZ -->
                val snapshot = synchronized(animeDir) { animeDir.episodeDirs.toSet() }
                val matched = provider.getValidEpisodeDirNames(
                    episodeName,
                    episodeScanlator,
                    episodeUrl,
                ).any { it in snapshot }
                if (matched) return true

                if (episodeNumber >= 0.0) {
                    return snapshot.any { dirName ->
                        parseEpisodeNumberFromDir(animeTitle, dirName, episodeScanlator) == episodeNumber
                    }
                }
                // ANZ <--
            }
        }
        return false
    }

    /**
     * Returns the amount of downloaded episodes.
     */
    fun getTotalDownloadCount(): Int {
        renewCache()

        return rootDownloadsDir.sourceDirs.values.sumOf { sourceDir ->
            sourceDir.animeDirs.values.sumOf { animeDir ->
                animeDir.episodeDirs.size
            }
        }
    }

    /**
     * Returns the amount of downloaded episodes for a anime.
     * This method is quick, but might count other junk files
     * It's still maybe useful while developing the clean-up features
     *
     * @param anime the anime to check.
     */
    fun getDownloadCount(anime: Anime): Int {
        renewCache()

        val sourceDir = rootDownloadsDir.sourceDirs[anime.source]
        if (sourceDir != null) {
            val animeDir = sourceDir.animeDirs[provider.getAnimeDirName(anime.ogTitle)]
            if (animeDir != null) {
                return animeDir.episodeDirs.size
            }
        }
        return 0
    }

    /**
     * Returns the total size of downloaded episodes.
     */
    fun getTotalDownloadSize(): Long {
        renewCache()

        return rootDownloadsDir.sourceDirs.values.sumOf { sourceDir ->
            sourceDir.dir?.size() ?: 0L
        }
    }

    /**
     * Returns the total size of downloaded chapters for an anime.
     *
     * @param anime the anime to check.
     */
    fun getDownloadSize(anime: Anime): Long {
        renewCache()

        return rootDownloadsDir.sourceDirs[anime.source]?.animeDirs?.get(
            provider.getAnimeDirName(
                anime.ogTitle,
            ),
        )?.dir?.size() ?: 0
    }

    /**
     * Returns a set of episode directory names for a specific anime.
     *
     * @param anime the anime to check.
     * @return a set of downloaded episode directory names.
     */
    fun getDownloadedEpisodeDirs(anime: Anime): Set<String> {
        renewCache()

        val sourceDir = rootDownloadsDir.sourceDirs[anime.source]
        if (sourceDir != null) {
            val animeDir = sourceDir.animeDirs[provider.getAnimeDirName(anime.ogTitle)]
            if (animeDir != null) {
                // ANZ -->
                return synchronized(animeDir) { animeDir.episodeDirs.toSet() }
                // ANZ <--
            }
        }
        return emptySet()
    }

    /**
     * Adds an episode that has just been download to this cache.
     *
     * @param episodeDirName the downloaded episode's directory name.
     * @param animeUniFile the directory of the anime.
     * @param anime the anime of the episode.
     */
    suspend fun addEpisode(episodeDirName: String, animeUniFile: UniFile, anime: Anime) {
        rootDownloadsDirMutex.withLock {
            // Retrieve the cached source directory or cache a new one
            var sourceDir = rootDownloadsDir.sourceDirs[anime.source]
            if (sourceDir == null) {
                val source = sourceManager.get(anime.source) ?: return
                val sourceUniFile = provider.findSourceDir(source) ?: return
                sourceDir = SourceDirectory(sourceUniFile)
                rootDownloadsDir.sourceDirs += anime.source to sourceDir
            }

            // Retrieve the cached anime directory or cache a new one
            val animeDirName = provider.getAnimeDirName(anime.ogTitle)
            var animeDir = sourceDir.animeDirs[animeDirName]
            if (animeDir == null) {
                animeDir = AnimeDirectory(animeUniFile)
                sourceDir.animeDirs += animeDirName to animeDir
            }

            // Save the episode directory
            // ANZ -->
            synchronized(animeDir) {
                animeDir.episodeDirs += episodeDirName
            }
            // ANZ <--
        }

        notifyChanges()
    }

    /**
     * Removes an episode that has been deleted from this cache.
     *
     * @param episode the episode to remove.
     * @param anime the anime of the episode.
     */
    suspend fun removeEpisode(episode: Episode, anime: Anime) {
        rootDownloadsDirMutex.withLock {
            val sourceDir = rootDownloadsDir.sourceDirs[anime.source] ?: return
            val animeDir = sourceDir.animeDirs[provider.getAnimeDirName(anime.ogTitle)] ?: return
            // ANZ -->
            val names = provider.getValidEpisodeDirNames(episode.name, episode.scanlator, episode.url)
            synchronized(animeDir) {
                names.forEach {
                    if (it in animeDir.episodeDirs) {
                        animeDir.episodeDirs -= it
                    }
                }
            }
            // ANZ <--
        }

        notifyChanges()
    }

    /**
     * Removes a list of episodes that have been deleted from this cache.
     *
     * @param episodes the list of episode to remove.
     * @param anime the anime of the episode.
     */
    suspend fun removeEpisodes(episodes: List<Episode>, anime: Anime) {
        rootDownloadsDirMutex.withLock {
            val sourceDir = rootDownloadsDir.sourceDirs[anime.source] ?: return
            val animeDir = sourceDir.animeDirs[provider.getAnimeDirName(anime.ogTitle)] ?: return
            // ANZ -->
            synchronized(animeDir) {
                episodes.forEach { episode ->
                    provider.getValidEpisodeDirNames(episode.name, episode.scanlator, episode.url).forEach {
                        if (it in animeDir.episodeDirs) {
                            animeDir.episodeDirs -= it
                        }
                    }
                }
            }
            // ANZ <--
        }

        notifyChanges()
    }

    /**
     * Removes an anime that has been deleted from this cache.
     *
     * @param anime the anime to remove.
     */
    suspend fun removeAnime(anime: Anime) {
        rootDownloadsDirMutex.withLock {
            val sourceDir = rootDownloadsDir.sourceDirs[anime.source] ?: return
            val animeDirName = provider.getAnimeDirName(anime.ogTitle)
            if (sourceDir.animeDirs.containsKey(animeDirName)) {
                sourceDir.animeDirs -= animeDirName
            }
        }

        notifyChanges()
    }

    suspend fun removeSource(source: Source) {
        rootDownloadsDirMutex.withLock {
            rootDownloadsDir.sourceDirs -= source.id
        }

        notifyChanges()
    }

    // ANZ -->
    suspend fun removeFolders(folders: List<String>, anime: Anime) {
        if (folders.isEmpty()) return
        rootDownloadsDirMutex.withLock {
            val sourceDir = rootDownloadsDir.sourceDirs[anime.source] ?: return
            val animeDir = sourceDir.animeDirs[provider.getAnimeDirName(anime.ogTitle)] ?: return
            synchronized(animeDir) {
                folders.forEach { folder ->
                    if (folder in animeDir.episodeDirs) {
                        animeDir.episodeDirs -= folder
                    }
                }
            }
        }

        notifyChanges()
    }
    // ANZ <--

    // ANZ -->
    fun invalidateCache() {
        lastRenew = 0L // ANZ
        renewalJob?.cancel()
        renewCache(force = true)
    }

    /**
     * Renews the downloads cache.
     */
    private fun renewCache(force: Boolean = false) {
        // Avoid renewing cache if in the process nor too often
        if (!force && (lastRenew + renewInterval >= System.currentTimeMillis() || renewalJob?.isActive == true)) {
            return
        }

        lateinit var currentJob: Job
        currentJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            var completedSuccessfully = false
            try {
                if (force || lastRenew == 0L) {
                    _isInitializing.value = true
                }

                // Try to wait until extensions and sources have loaded
                // SY -->
                var sources = emptyList<Source>()
                val sourcesReady = withTimeoutOrNull(30.seconds) {
                    extensionManager.isInitialized.first { it }
                    sourceManager.isInitialized.first { it }

                    sources = getSources()
                    true
                } == true
                // SY <--

                if (!sourcesReady) {
                    logcat(LogPriority.WARN) {
                        "DownloadCache: timed out waiting for sources, preserving existing cache"
                    }
                    return@launch
                }

                val downloadsDir = storageManager.getDownloadsDirectory()
                if (downloadsDir == null) {
                    logcat(LogPriority.WARN) {
                        "DownloadCache: downloads directory unavailable, preserving existing cache"
                    }
                    return@launch
                }

                val sourceMap = sources.associate {
                    provider.getSourceDirName(it).lowercase() to it.id
                }

                rootDownloadsDirMutex.withLock {
                    val updatedRootDir = RootDirectory(downloadsDir)

                    updatedRootDir.sourceDirs = updatedRootDir.dir?.listFiles().orEmpty()
                        .filter { it.isDirectory && !it.name.isNullOrBlank() }
                        .mapNotNull { dir ->
                            val sourceId = sourceMap[dir.name!!.lowercase()]
                            sourceId?.let { it to SourceDirectory(dir) }
                        }
                        .toMap()

                    // ANZ -->
                    updatedRootDir.sourceDirs.values.map { sourceDir ->
                        async(renewDispatcher) {
                            sourceDir.animeDirs = sourceDir.dir?.listFiles().orEmpty()
                                // ANZ <--
                                .filter { it.isDirectory && !it.name.isNullOrBlank() }
                                .associate { it.name!! to AnimeDirectory(it) }

                            sourceDir.animeDirs.values.forEach { animeDir ->
                                val episodeDirs = animeDir.dir?.listFiles().orEmpty()
                                    .mapNotNull { file ->
                                        when {
                                            // Ignore incomplete downloads
                                            file.name?.endsWith(Downloader.TMP_DIR_SUFFIX) == true -> null
                                            // A file/folder counts only when it holds a playable video.
                                            // Failed external handoffs leave empty folders; misclassified
                                            // HLS responses can leave tiny playlist text files carrying
                                            // an MP4/MKV extension.
                                            !file.hasPlayableVideo() -> null
                                            file.isDirectory -> file.name
                                            else -> file.nameWithoutExtension
                                        }
                                    }
                                    .toMutableSet()

                                animeDir.episodeDirs = episodeDirs
                            }
                        }
                    }
                        .awaitAll()

                    rootDownloadsDir = updatedRootDir
                }
                completedSuccessfully = true
            } finally {
                if (renewalJob === currentJob) {
                    _isInitializing.value = false
                }
                if (completedSuccessfully && renewalJob === currentJob) {
                    lastRenew = System.currentTimeMillis()
                    notifyChanges()
                }
            }
        }.also {
            it.invokeOnCompletion(onCancelling = false) { exception ->
                if (exception != null && exception !is CancellationException) {
                    logcat(LogPriority.ERROR, exception) { "DownloadCache: failed to create cache" }
                }
            }
        }
        renewalJob = currentJob
        currentJob.start()
    }
    // ANZ <--

    private fun getSources(): List<Source> {
        return sourceManager.getOnlineSources() + sourceManager.getStubSources()
    }

    private fun notifyChanges() {
        scope.launchNonCancellable {
            _changes.send(Unit)
        }
        updateDiskCache()
    }

    private var updateDiskCacheJob: Job? = null
    private fun updateDiskCache() {
        updateDiskCacheJob?.cancel()
        updateDiskCacheJob = scope.launchIO {
            delay(1000)
            ensureActive()
            val bytes = ProtoBuf.encodeToByteArray(rootDownloadsDir)
            ensureActive()
            try {
                diskCacheFile.writeBytes(bytes)
            } catch (e: Throwable) {
                logcat(
                    priority = LogPriority.ERROR,
                    throwable = e,
                    message = { "Failed to write disk cache file" },
                )
            }
        }
    }
}

/**
 * Class to store the files under the root downloads directory.
 */
@Serializable
private class RootDirectory(
    @Serializable(with = UniFileAsStringSerializer::class)
    val dir: UniFile?,
    var sourceDirs: Map<Long, SourceDirectory> = mapOf(),
)

/**
 * Class to store the files under a source directory.
 */
@Serializable
private class SourceDirectory(
    @Serializable(with = UniFileAsStringSerializer::class)
    val dir: UniFile?,
    var animeDirs: Map<String, AnimeDirectory> = mapOf(),
)

/**
 * Class to store the files under a anime directory.
 */
@Serializable
private class AnimeDirectory(
    @Serializable(with = UniFileAsStringSerializer::class)
    val dir: UniFile?,
    var episodeDirs: MutableSet<String> = mutableSetOf(),
)

private object UniFileAsStringSerializer : KSerializer<UniFile?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("UniFile", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: UniFile?) {
        return if (value == null) {
            encoder.encodeNull()
        } else {
            encoder.encodeString(value.uri.toString())
        }
    }

    override fun deserialize(decoder: Decoder): UniFile? {
        return if (decoder.decodeNotNullMark()) {
            UniFile.fromUri(Injekt.get<Application>(), Uri.parse(decoder.decodeString()))
        } else {
            decoder.decodeNull()
        }
    }
}

// ANZ -->
private const val RENEW_PARALLELISM = 3
// ANZ <--
