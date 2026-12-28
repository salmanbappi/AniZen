package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.os.SystemClock
import androidx.core.net.toUri
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.data.database.models.Episode
import eu.kanade.tachiyomi.data.database.models.toDomainEpisode
import eu.kanade.tachiyomi.torrentServer.TorrentServerUtils
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.getChangedAt
import eu.kanade.tachiyomi.ui.player.domain.TrackSelect
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.source.service.SourceManager
import java.util.concurrent.atomic.AtomicReference

// ANZ -->
/**
 * Owns next-episode preloading, `prefetch-playlist` append state, `playlist-next` handoff,
 * settle-window tracking, HTTP preload server lifetime, and single-shot recovery.
 *
 * Extracted from [PlayerViewModel] so episode-transition logic is isolated and easier to reason
 * about without altering audio (`aid`) or subtitle (`sid`) track selection behavior.
 */
internal class EpisodePreloadController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val session: MpvSessionController,
    private val sourceManager: SourceManager,
    private val playerPreferences: PlayerPreferences,
    private val audioPreferences: AudioPreferences,
    private val subtitlePreferences: SubtitlePreferences,
    private val trackSelect: TrackSelect,
    private val coreIdle: Flow<Boolean?>,
    private val seeking: Flow<Boolean?>,
    private val pausedForCache: Flow<Boolean?>,
    private val _handoffState: MutableStateFlow<EpisodeHandoff>,
    private val _isHandoffSettling: MutableStateFlow<Boolean>,
    private val _nextEpisodeState: MutableStateFlow<PreloadState>,
    val pendingPreparedFileLoadedEntryId: AtomicReference<Long?>,
    private val getCurrentAnime: () -> Anime?,
    private val getCurrentSource: () -> AnimeSource?,
    private val getCurrentPlaylist: () -> List<Episode>,
    private val getCurrentHosterList: () -> List<Hoster>?,
    private val getSelectedHosterVideoIndex: () -> Pair<Int, Int>,
    private val getAdjacentEpisodeId: (previous: Boolean) -> Long,
    private val getEffectiveDefaultStreamSelector: () -> String,
    private val hasLoadedTracks: () -> Boolean,
    // ANZ -->
    private val isPaused: () -> Boolean,
    // ANZ <--
    private val saveCurrentProgress: () -> Unit,
    private val onCommitEpisode: (EpisodeHandoff.Switching) -> Unit,
    private val onEnsureTracksLoaded: suspend () -> Unit,
    private val onRestartCompleted: (EpisodeHandoff.Switching) -> Unit,
    private val onRecoverViaReplace: (failedEpisodeId: Long) -> Unit,
) {
    private val handoffSettleJob = AtomicReference<Job?>(null)

    private var metadataOnlyPreload: PreloadedEpisodeData? = null
    private var pendingPreloadForReplace: PreloadedEpisodeData? = null
    private var preloadJob: Job? = null
    private var prefetchedEpisodeId: Long? = null
    private var lastPreloadFailAtMs: Long = 0L

    private var playlistNextFailedRecoveryUsed: Boolean = false
    private var pendingPostTransitionSwitching: EpisodeHandoff.Switching? = null

    private var preloadHttpServer: HttpServer? = null
    private var activePreloadHttpServer: HttpServer? = null

    fun consumePendingPreloadForReplace(): PreloadedEpisodeData? {
        val preloaded = pendingPreloadForReplace
        pendingPreloadForReplace = null
        return preloaded
    }

    fun prepareForEpisodeLoad(episodeId: Long?): PreloadedEpisodeData? {
        val matchedPreload = takePreloadForReplace(episodeId)
        if (matchedPreload == null && _handoffState.value is EpisodeHandoff.Ready) {
            clearPreload(clearMpvPlaylist = true)
        } else {
            preloadJob?.cancel()
            preloadJob = null
            if (matchedPreload != null) {
                stopActivePreloadHttpServer()
                activePreloadHttpServer = preloadHttpServer
                preloadHttpServer = null
            } else {
                stopPreloadHttpServer()
            }
            if (_handoffState.value !is EpisodeHandoff.Recovering) {
                _handoffState.value = EpisodeHandoff.Idle
            }
        }
        pendingPreloadForReplace = matchedPreload
        prefetchedEpisodeId = null
        return matchedPreload
    }

    fun promotePreloadHttpServer() {
        stopActivePreloadHttpServer()
        activePreloadHttpServer = preloadHttpServer
        preloadHttpServer = null
    }

    fun markPostTransitionSwitching(switching: EpisodeHandoff.Switching) {
        pendingPostTransitionSwitching = switching
    }

    fun stopPreloadHttpServer() {
        val server = preloadHttpServer
        preloadHttpServer = null
        if (server != null) {
            scope.launchIO {
                runCatching { server.stop() }
            }
        }
    }

    fun stopActivePreloadHttpServer() {
        val server = activePreloadHttpServer
        activePreloadHttpServer = null
        if (server != null) {
            scope.launchIO {
                runCatching { server.stop() }
            }
        }
    }

    private fun takePreloadForReplace(targetEpisodeId: Long?): PreloadedEpisodeData? {
        val ready = _handoffState.value as? EpisodeHandoff.Ready
        val preload = ready?.preload ?: metadataOnlyPreload
        metadataOnlyPreload = null
        if (ready != null) {
            _handoffState.value = EpisodeHandoff.Idle
        }
        _nextEpisodeState.value = PreloadState.None
        if (targetEpisodeId == null || preload == null || preload.episodeId != targetEpisodeId) {
            return null
        }
        return preload
    }

    private fun startHandoffSettleWindow() {
        _isHandoffSettling.value = true
        val job = scope.launch {
            withTimeoutOrNull(HANDOFF_SETTLE_MAX_MS) {
                combine(coreIdle, seeking, pausedForCache) { idle, isSeek, pfc ->
                    idle == false && isSeek == false && pfc == false
                }.first { it }
            }
            _isHandoffSettling.value = false
        }
        handoffSettleJob.getAndSet(job)?.cancel()
    }

    fun clearHandoffSettleWindow() {
        handoffSettleJob.getAndSet(null)?.cancel()
        _isHandoffSettling.value = false
    }

    fun clearPreload(clearMpvPlaylist: Boolean = true) {
        preloadJob?.cancel()
        preloadJob = null
        val wasAppended = _handoffState.value is EpisodeHandoff.Ready ||
            _handoffState.value is EpisodeHandoff.Switching
        metadataOnlyPreload = null
        clearHandoffSettleWindow()
        _handoffState.value = EpisodeHandoff.Idle
        prefetchedEpisodeId = null
        pendingPreparedFileLoadedEntryId.set(null)
        pendingPostTransitionSwitching = null
        _nextEpisodeState.value = PreloadState.None
        stopPreloadHttpServer()
        if (clearMpvPlaylist && wasAppended) {
            session.command("playlist-clear")
        }
    }

    fun consumePreparedHandoffFileLoaded(): Boolean {
        val switching = _handoffState.value as? EpisodeHandoff.Switching
        if (switching != null) {
            onCommitEpisode(switching)
        }
        val entryId = pendingPreparedFileLoadedEntryId.getAndSet(null) ?: return false
        logcat { "Preload: Consumed prepared handoff file-loaded for playlistEntryId=$entryId" }
        return true
    }

    fun onMpvStartFile(playlistEntryId: Long?): Boolean {
        val switching = _handoffState.value as? EpisodeHandoff.Switching ?: return false
        if (playlistEntryId != null && playlistEntryId != switching.playlistEntryId) {
            return false
        }
        pendingPreparedFileLoadedEntryId.set(switching.playlistEntryId)
        onCommitEpisode(switching)
        return true
    }

    fun onMpvPlaybackRestart() {
        val switching = (_handoffState.value as? EpisodeHandoff.Switching)
            ?: pendingPostTransitionSwitching
            ?: return
        onCommitEpisode(switching)
        pendingPreparedFileLoadedEntryId.set(null)
        startHandoffSettleWindow()
        _handoffState.value = EpisodeHandoff.Idle
        pendingPostTransitionSwitching = null
        if (!hasLoadedTracks()) {
            scope.launchIO {
                onEnsureTracksLoaded()
            }
        }
        onRestartCompleted(switching)
    }

    fun tryRecoverPlaylistNextError(playlistEntryId: Long? = null): Boolean {
        val state = _handoffState.value
        if (state is EpisodeHandoff.Ready && playlistEntryId != null && state.playlistEntryId == playlistEntryId) {
            logcat(LogPriority.WARN) {
                "Preload: Prefetched entry failed in background (entryId=$playlistEntryId); clearing Ready state"
            }
            clearPreload(clearMpvPlaylist = true)
            return true
        }

        val switching = state as? EpisodeHandoff.Switching ?: return false
        if (playlistEntryId != null && playlistEntryId != switching.playlistEntryId) return false
        if (playlistNextFailedRecoveryUsed) return false
        if (!playerPreferences.preloadNextEpisode().get()) return false

        val failedEpisodeId = switching.episodeId
        playlistNextFailedRecoveryUsed = true
        pendingPreparedFileLoadedEntryId.set(null)
        clearHandoffSettleWindow()
        metadataOnlyPreload = null
        _handoffState.value = EpisodeHandoff.Recovering(failedEpisodeId, "playlist-next error")
        prefetchedEpisodeId = null
        _nextEpisodeState.value = PreloadState.None
        stopPreloadHttpServer()
        session.command("playlist-clear")
        logcat(LogPriority.WARN) {
            "Preload: playlist-next failed (entryId=$playlistEntryId); recovering via fresh replace for episode=$failedEpisodeId"
        }
        onRecoverViaReplace(failedEpisodeId)
        return true
    }

    fun tryPlaylistNextHandoff(targetEpisodeId: Long?): Boolean {
        if (targetEpisodeId == null) return false
        val ready = _handoffState.value as? EpisodeHandoff.Ready ?: return false
        if (ready.episodeId != targetEpisodeId || ready.preload.video == null) {
            return false
        }

        val anime = getCurrentAnime() ?: return false
        val chosenEpisode = getCurrentPlaylist().firstOrNull { it.id == targetEpisodeId } ?: return false
        if (!session.isActive) return false

        saveCurrentProgress()

        metadataOnlyPreload = null
        pendingPreloadForReplace = null
        prefetchedEpisodeId = null
        pendingPreparedFileLoadedEntryId.set(ready.playlistEntryId)
        pendingPostTransitionSwitching = null
        _nextEpisodeState.value = PreloadState.None
        playlistNextFailedRecoveryUsed = false

        _handoffState.value = EpisodeHandoff.Switching(
            episodeId = targetEpisodeId,
            playlistEntryId = ready.playlistEntryId,
            preload = ready.preload,
            targetEpisode = chosenEpisode,
            source = getCurrentSource(),
            startedAtMs = SystemClock.elapsedRealtime(),
        )

        logcat {
            "Preload: Instant playlist-next handoff to episode=${chosenEpisode.name} (${anime.title}, entryId=${ready.playlistEntryId})"
        }
        session.command("playlist-next")
        return true
    }

    fun onTick(progress: Double, remainingSeconds: Double) {
        if (!playerPreferences.preloadNextEpisode().get()) return

        val isWithinLeadWindow = progress > PRELOAD_LEAD_PROGRESS || remainingSeconds <= PRELOAD_LEAD_SECONDS
        // ANZ -->
        if (!isWithinLeadWindow || !session.isActive || isPaused()) return
        // ANZ <--

        val nextEpisodeId = getAdjacentEpisodeId(false)
        if (nextEpisodeId == -1L) {
            if (_nextEpisodeState.value != PreloadState.Unavailable) {
                _nextEpisodeState.value = PreloadState.Unavailable
            }
            return
        }

        if (prefetchedEpisodeId == nextEpisodeId || preloadJob?.isActive == true) return
        if (_nextEpisodeState.value == PreloadState.Failed &&
            SystemClock.elapsedRealtime() - lastPreloadFailAtMs < PRELOAD_RETRY_BACKOFF_MS
        ) {
            return
        }

        preloadNextEpisode(nextEpisodeId)
    }

    private fun preloadNextEpisode(nextEpisodeId: Long) {
        val anime = getCurrentAnime() ?: return
        val nextEpisode = getCurrentPlaylist().firstOrNull { it.id == nextEpisodeId } ?: return
        val source = sourceManager.getOrStub(anime.source)

        prefetchedEpisodeId = nextEpisodeId
        _handoffState.value = EpisodeHandoff.Preparing(nextEpisodeId)
        _nextEpisodeState.value = PreloadState.MetadataLoading

        preloadJob = scope.launchIO {
            try {
                logcat { "Preload: Fetching hosters for next episode=${nextEpisode.name}" }
                val hosterList = EpisodeLoader.getHosters(
                    nextEpisode.toDomainEpisode()!!,
                    anime,
                    source,
                )
                if (hosterList.isEmpty()) {
                    _handoffState.value = EpisodeHandoff.Idle
                    _nextEpisodeState.value = PreloadState.Unavailable
                    return@launchIO
                }

                var resolvedStates: List<HosterState>? = null
                var resolvedVideo: Video? = null
                var resolvedHosterIdx = -1
                var resolvedVideoIdx = -1
                var playlistEntryId: Long? = null

                run {
                    _nextEpisodeState.value = PreloadState.PreloadingBuffer
                    val mutableStates = hosterList.map { hoster ->
                        when {
                            hoster.lazy -> HosterState.Idle(hoster.hosterName)
                            hoster.videoList == null -> HosterState.Loading(hoster.hosterName)
                            else -> {
                                val videos = hoster.videoList!!
                                HosterState.Ready(hoster.hosterName, videos, List(videos.size) { Video.State.QUEUE })
                            }
                        }
                    }.toMutableList()

                    val activeHosterName = getCurrentHosterList()
                        ?.getOrNull(getSelectedHosterVideoIndex().first)
                        ?.hosterName
                    val candidateIndices = buildList {
                        if (activeHosterName != null) {
                            val matchIdx = hosterList.indexOfFirst {
                                it.hosterName.equals(activeHosterName, ignoreCase = true)
                            }
                            if (matchIdx >= 0) add(matchIdx)
                        }
                        hosterList.indices.forEach { idx ->
                            if (idx !in this && !hosterList[idx].lazy) add(idx)
                        }
                    }

                    val defaultSelector = getEffectiveDefaultStreamSelector()
                    for (idx in candidateIndices) {
                        val state = (mutableStates[idx] as? HosterState.Ready)
                            ?: EpisodeLoader.loadHosterVideos(source, hosterList[idx]).also {
                                mutableStates[idx] = it
                            }
                        if (state !is HosterState.Ready) continue

                        val (localHIdx, vIdx) = HosterLoader.selectBestVideo(listOf(state), defaultSelector)
                        if (localHIdx < 0 || vIdx < 0) continue

                        val candidate = state.videoList.getOrNull(vIdx) ?: continue
                        val resolved = HosterLoader.getResolvedVideo(source, candidate)
                        if (resolved != null && resolved.videoUrl.isNotBlank()) {
                            resolvedVideo = resolved
                            resolvedHosterIdx = idx
                            resolvedVideoIdx = vIdx
                            mutableStates[idx] = state.getChangedAt(vIdx, resolved, Video.State.READY)
                            break
                        }
                    }
                    resolvedStates = mutableStates
                }

                if (resolvedVideo != null) {
                    if (resolvedVideo.usesHttpServer()) {
                        val httpSource = source as? AnimeHttpSource
                        val server = httpSource?.let {
                            runCatching { it.createHttpServer()?.also { s -> s.start() } }.getOrNull()
                        }
                        val port = server?.listeningPort ?: 0
                        if (server != null && port > 0) {
                            stopPreloadHttpServer()
                            preloadHttpServer = server
                            resolvedVideo = resolvedVideo.copyHttpServer(port)
                        } else {
                            runCatching { server?.stop() }
                        }
                    }
                    val preservePos = playerPreferences.preserveWatchingPosition().get()
                    val startMs = if (nextEpisode.seen && !preservePos) 0L else nextEpisode.last_second_seen
                    val resolvedUrl = resolvedVideo.videoUrl.toUri().resolveUri(context) ?: resolvedVideo.videoUrl
                    if (canAppendToMpv(resolvedVideo)) {
                        val preferredExternalSub = resolvedVideo.subtitleTracks
                            .distinctBy { it.url }
                            .mapIndexed { idx, track -> VideoTrack.External(track, idx) }
                            .takeIf { it.isNotEmpty() }
                            ?.let { trackSelect.getPreferredTrackIndex(it, subtitle = true) as? VideoTrack.External }
                        val preferredExternalAudio = resolvedVideo.audioTracks
                            .distinctBy { it.url }
                            .mapIndexed { idx, track -> VideoTrack.External(track, idx) }
                            .takeIf { it.isNotEmpty() }
                            ?.let { trackSelect.getPreferredTrackIndex(it, subtitle = false) as? VideoTrack.External }

                        val appendOptions = buildAppendMpvOptions(
                            context = context,
                            resolvedUrl = resolvedUrl,
                            video = resolvedVideo,
                            source = source,
                            startSeconds = startMs / PRELOAD_MS_PER_SECOND,
                            sid = "auto",
                            aid = "auto",
                            alang = trackSelect.toMpvLangCodes(audioPreferences.preferredAudioLanguages().get()),
                            slang = trackSelect.toMpvLangCodes(subtitlePreferences.preferredSubLanguages().get()),
                            preferredSubtitleUrl = preferredExternalSub?.data?.url,
                            preferredAudioUrl = preferredExternalAudio?.data?.url,
                        )
                        val resultNode = session.commandNode("loadfile", resolvedUrl, "append", "-1", appendOptions)
                        playlistEntryId = resultNode?.get("playlist_entry_id")?.asInt()?.takeIf { it > 0L }
                        logcat {
                            "Preload: Appended next episode to mpv prefetch playlist (entryId=$playlistEntryId, start=${startMs / PRELOAD_MS_PER_SECOND}s)"
                        }
                    }
                }

                val preloadData = PreloadedEpisodeData(
                    episodeId = nextEpisodeId,
                    hosterList = hosterList,
                    hosterStates = resolvedStates,
                    video = resolvedVideo,
                    hosterIndex = resolvedHosterIdx,
                    videoIndex = resolvedVideoIdx,
                )
                if (playlistEntryId != null) {
                    metadataOnlyPreload = null
                    _handoffState.value = EpisodeHandoff.Ready(
                        episodeId = nextEpisodeId,
                        playlistEntryId = playlistEntryId,
                        preload = preloadData,
                    )
                    _nextEpisodeState.value = PreloadState.BufferReady
                } else {
                    metadataOnlyPreload = preloadData
                    _handoffState.value = EpisodeHandoff.Idle
                    _nextEpisodeState.value = if (resolvedVideo != null) {
                        PreloadState.MetadataReady
                    } else {
                        PreloadState.Unavailable
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Preload: Failed for episode=$nextEpisodeId" }
                lastPreloadFailAtMs = SystemClock.elapsedRealtime()
                prefetchedEpisodeId = null
                _handoffState.value = EpisodeHandoff.Idle
                _nextEpisodeState.value = PreloadState.Failed
            }
        }
    }

    private fun isTorrentUrl(url: String): Boolean =
        url.startsWith(TorrentServerUtils.hostUrl) ||
            url.startsWith("magnet") ||
            url.endsWith(".torrent")

    private fun canAppendToMpv(next: Video): Boolean =
        next.videoUrl.isNotBlank() && !isTorrentUrl(next.videoUrl)

    companion object {
        private const val PRELOAD_RETRY_BACKOFF_MS = 60_000L
        private const val HANDOFF_SETTLE_MAX_MS = 1_000L
        private const val PRELOAD_LEAD_PROGRESS = 0.75
        private const val PRELOAD_LEAD_SECONDS = 180.0
        private const val PRELOAD_MS_PER_SECOND = 1000F
    }
}
// ANZ <--
