package eu.kanade.tachiyomi.data.download.model

import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.ProgressListener
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import tachiyomi.domain.anime.interactor.GetAnime
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.episode.interactor.GetEpisode
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class Download(
    val source: HttpSource,
    val anime: Anime,
    val episode: Episode,
    val changeDownloader: Boolean = false,
    var video: Video? = null,
    var selectedAudioTracks: List<Track> = emptyList(),
    var selectedSubtitleTracks: List<Track> = emptyList(),
) : ProgressListener {

    @Transient
    private val _statusFlow = MutableStateFlow(State.NOT_DOWNLOADED)

    @Transient
    val statusFlow = _statusFlow.asStateFlow()

    // ANZ -->
    // ANZ <--
    @Transient
    @Volatile
    var status: State = State.NOT_DOWNLOADED
        set(value) {
            if (field == value) return
            field = value
            _statusFlow.update { value }
        }

    @Transient
    private val progressStateFlow = MutableStateFlow(0)

    @Transient
    val progressFlow = progressStateFlow.asStateFlow()

    // ANZ -->
    // ANZ <--
    @Transient
    @Volatile
    var progress: Int = 0
        set(value) {
            // PRO-LEVEL: Prevent StateFlow flood by only updating on actual integer changes
            if (field == value) return
            field = value
            progressStateFlow.update { value }
        }

    // Rich Notification Fields
    @Transient var speed: String = ""

    @Transient var eta: String = ""

    // ANZ -->
    @Volatile
    var totalSize: Long = -1L

    var totalDuration: Long = 0L

    @Transient var downloadedSize: String = ""

    @Transient
    @Volatile
    var downloadedSegments: Int = 0

    @Volatile
    var totalSegments: Int = 0

    @Transient
    @Volatile
    var activeThreads: Int = 0

    @Volatile
    var engineType: String? = null

    @Transient
    @Volatile
    var downloadedBytes: Long = 0L

    @Transient
    @Volatile
    var downloadProgressFraction: Double = 0.0

    @Volatile
    var useRange: Boolean? = null

    @Volatile
    var urlEpoch: Int = 0

    @Volatile
    var queueOrder: Int = -1

    @Volatile
    var etag: String? = null

    @Volatile
    var lastModified: String? = null
    // ANZ <--

    // "HLS", "DASH", or "Normal"
    // ANZ -->
    @Transient
    @Volatile
    var interruptedState: State? = null
    // ANZ <--

    // 1DM-style granular progress
    @Transient val partProgress = ConcurrentHashMap<Int, Float>()

    @Transient val segmentProgress = ConcurrentHashMap<Int, Boolean>()

    @Transient var lastNotifiedTime: Long = 0L

    // PERFORMANCE: Atomic accumulators for lock-free metric updates
    private val totalBytesAccumulator = AtomicLong(0)

    // ANZ -->
    private val lastUpdateTime = AtomicLong(System.currentTimeMillis())
    private val lastBytesRead = AtomicLong(0)
    private val lastSpeedBytes = AtomicLong(0)
    private val speedLock = Any()
    private val metadataLock = Any()
    private val speedSamples = mutableListOf<Double>()
    // ANZ <--

    /**
     * Updates the status of the download
     */
    override fun update(bytesRead: Long, contentLength: Long, done: Boolean) {
        if (contentLength > 0) {
            totalSize = contentLength
        }

        // ANZ -->
        val safeBytes = bytesRead.coerceAtLeast(0L)
        downloadedBytes = safeBytes
        totalBytesAccumulator.set(safeBytes)

        val newProgress = when {
            done && totalSize <= 0L && totalSegments <= 0 -> PERCENT_MAX
            totalSize > 0 -> (PERCENT_MAX * safeBytes / totalSize).toInt().coerceIn(0, PERCENT_MAX)
            totalSegments > 0 -> (PERCENT_MAX * downloadedSegments / totalSegments).toInt().coerceIn(0, PERCENT_MAX)
            progress > 0 -> progress
            else -> 0
        }

        calculateSpeed(safeBytes, safeBytes)

        if (progress != newProgress) progress = newProgress
        // ANZ <--
    }

    /**
     * Updates only the speed of the download
     */
    fun updateSpeed(bytesRead: Long, displayBytes: Long = bytesRead) {
        // ANZ -->
        val safeSpeedBytes = bytesRead.coerceAtLeast(0L)
        val safeDisplayBytes = displayBytes.coerceAtLeast(0L)
        downloadedBytes = safeDisplayBytes
        totalBytesAccumulator.set(safeDisplayBytes)
        calculateSpeed(safeSpeedBytes, safeDisplayBytes)
        // ANZ <--
    }

    // ANZ -->
    /**
     * Convenience helper for updating byte progress without requiring all [ProgressListener] arguments.
     */
    fun updateProgress(bytesRead: Long, contentLength: Long = totalSize, done: Boolean = false) {
        update(bytesRead, contentLength, done)
    }

    /**
     * Thread-safely updates fractional progress for a direct multi-part chunk.
     */
    fun updatePartProgress(partIndex: Int, downloaded: Long, partTotal: Long) {
        val ratio = if (partTotal > 0L) {
            (downloaded.toDouble() / partTotal).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        partProgress[partIndex] = ratio
    }

    /**
     * Thread-safely updates completion state for an HLS/DASH segment and recounts completed segments.
     */
    fun updateSegmentProgress(
        segmentIndex: Int,
        completed: Boolean = true,
        totalSegmentsCount: Int = totalSegments,
    ) {
        if (totalSegmentsCount > 0 && totalSegments != totalSegmentsCount) {
            totalSegments = totalSegmentsCount
        }
        segmentProgress[segmentIndex] = completed
        downloadedSegments = segmentProgress.values.count { it }
    }

    /**
     * Atomically updates resolved stream metadata fields.
     */
    fun updateMetadata(
        engineType: String? = this.engineType,
        totalSize: Long = this.totalSize,
        useRange: Boolean? = this.useRange,
        etag: String? = this.etag,
        lastModified: String? = this.lastModified,
    ) {
        synchronized(metadataLock) {
            this.engineType = engineType
            this.totalSize = totalSize
            this.useRange = useRange
            this.etag = etag
            this.lastModified = lastModified
        }
    }

    /**
     * Advances [urlEpoch] when re-resolving an expired stream URL and optionally clears stale validators.
     */
    fun advanceUrlEpoch(clearValidators: Boolean = true): Int {
        return synchronized(metadataLock) {
            urlEpoch += 1
            if (clearValidators) {
                etag = null
                lastModified = null
                useRange = null
            }
            urlEpoch
        }
    }
    // ANZ <--

    fun clearProgress() {
        progress = 0
        speed = ""
        eta = ""
        downloadedSize = ""
        downloadedSegments = 0
        totalSegments = 0
        activeThreads = 0
        partProgress.clear()
        segmentProgress.clear()
        // ANZ -->
        downloadedBytes = 0L
        downloadProgressFraction = 0.0
        lastUpdateTime.set(System.currentTimeMillis())
        lastBytesRead.set(0)
        lastSpeedBytes.set(0)
        totalBytesAccumulator.set(0)
        synchronized(speedLock) {
            speedSamples.clear()
        }
        // ANZ <--
    }

    private fun calculateSpeed(speedBytesRead: Long, displayBytes: Long) {
        // ANZ -->
        val now = System.currentTimeMillis()
        val initialDiff = (now - lastUpdateTime.get()) / MILLIS_PER_SECOND
        if (initialDiff < SPEED_UPDATE_INTERVAL_SECONDS) return

        synchronized(speedLock) {
            // SMOOTHING: Only calculate metrics every 500ms to avoid CPU thrashing
            val timeDiff = (now - lastUpdateTime.get()) / MILLIS_PER_SECOND
            if (timeDiff < SPEED_UPDATE_INTERVAL_SECONDS) return

            val prevBytes = lastSpeedBytes.getAndSet(speedBytesRead)
            lastBytesRead.set(displayBytes)
            val bytesDiff = speedBytesRead - prevBytes
            if (bytesDiff < 0L) {
                speedSamples.clear()
                speed = ""
                eta = ""
                downloadedSize = formatSize(displayBytes)
                if (totalSize > displayBytes) {
                    downloadedSize += " / " + formatSize(totalSize)
                }
                lastUpdateTime.set(now)
                return
            }

            val currentSpeed = bytesDiff / timeDiff
            speedSamples.add(currentSpeed)
            if (speedSamples.size > MAX_SPEED_SAMPLES) {
                speedSamples.removeAt(0)
            }
            val smoothSpeed = speedSamples.average()

            speed = when {
                smoothSpeed > BYTES_PER_MIB -> "%.2f MB/s".format(smoothSpeed / BYTES_PER_MIB)
                smoothSpeed > BYTES_PER_KIB -> "%.1f KB/s".format(smoothSpeed / BYTES_PER_KIB)
                else -> "${smoothSpeed.toLong()} B/s"
            }

            // Update Downloaded Size String
            downloadedSize = formatSize(displayBytes)
            // Only display total size when totalSize is strictly greater than displayBytes
            if (totalSize > displayBytes) {
                downloadedSize += " / " + formatSize(totalSize)
            }

            // Calculate ETA
            val fractionOverride = downloadProgressFraction
            if (totalSize > displayBytes && smoothSpeed > 0) {
                val remainingBytes = totalSize - displayBytes
                val remainingSeconds = (remainingBytes / smoothSpeed).toLong().coerceAtLeast(0L)
                eta = formatRemainingTime(remainingSeconds)
            } else if (totalDuration > 0 && (fractionOverride > 0.0 || progress > 0) && smoothSpeed > 0) {
                val rawFraction = if (fractionOverride > 0.0) fractionOverride else progress / PERCENT_DIVISOR
                val downloadedFraction = rawFraction.coerceIn(MIN_PROGRESS_FRACTION, 1.0)
                val estimatedTotal = displayBytes / downloadedFraction
                val remainingBytes = (estimatedTotal - displayBytes).toLong().coerceAtLeast(0L)
                val remainingSeconds = (remainingBytes / smoothSpeed).toLong().coerceAtLeast(0L)
                eta = formatRemainingTime(remainingSeconds)
            } else {
                eta = ""
            }

            lastUpdateTime.set(now)
        }
        // ANZ <--
    }

    private fun formatRemainingTime(seconds: Long): String {
        return when {
            seconds >= 3600 -> "%dh %dm %ds".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60)
            seconds >= 60 -> "%dm %ds".format(seconds / 60, seconds % 60)
            else -> "%ds".format(seconds)
        }
    }

    private fun formatSize(bytes: Long): String {
        return when {
            bytes >= 1024 * 1024 * 1024 -> "%.2f GB".format(bytes.toDouble() / (1024 * 1024 * 1024))
            bytes >= 1024 * 1024 -> "%.1f MB".format(bytes.toDouble() / (1024 * 1024))
            bytes >= 1024 -> "%.1f KB".format(bytes.toDouble() / 1024)
            else -> "$bytes B"
        }
    }

    enum class State(val value: Int) {
        NOT_DOWNLOADED(0),
        QUEUE(1),
        DOWNLOADING(2),
        DOWNLOADED(3),
        ERROR(4),
        PAUSED(5),
        MERGING(6),
        DECRYPTING(7),
        FINALIZING(8),
    }

    companion object {
        // ANZ -->
        private const val PERCENT_MAX = 100
        private const val PERCENT_DIVISOR = 100.0
        private const val MIN_PROGRESS_FRACTION = 0.01
        private const val MILLIS_PER_SECOND = 1000.0
        private const val SPEED_UPDATE_INTERVAL_SECONDS = 0.5
        private const val MAX_SPEED_SAMPLES = 2
        private const val BYTES_PER_KIB = 1024.0
        private const val BYTES_PER_MIB = 1024.0 * 1024.0
        // ANZ <--

        suspend fun fromEpisodeId(
            episodeId: Long,
            getEpisode: GetEpisode = Injekt.get(),
            getAnime: GetAnime = Injekt.get(),
            sourceManager: SourceManager = Injekt.get(),
        ): Download? {
            val episode = getEpisode.await(episodeId) ?: return null
            val anime = getAnime.await(episode.animeId) ?: return null
            val source = sourceManager.get(anime.source) as? HttpSource ?: return null

            return Download(source, anime, episode)
        }
    }
}
