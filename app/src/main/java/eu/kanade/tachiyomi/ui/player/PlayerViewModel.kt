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

/*
 * Code is a mix between PlayerViewModel from mpvKt and the former
 * PlayerViewModel from Aniyomi.
 */

package eu.kanade.tachiyomi.ui.player

import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.model.HttpServer
import eu.kanade.tachiyomi.animesource.model.ThumbnailInfo
import eu.kanade.tachiyomi.animesource.model.TileInfo
import eu.kanade.tachiyomi.data.filler.AnimeFillerListFetcher
import eu.kanade.tachiyomi.ui.player.utils.DefaultStreamPreferenceStore
import eu.kanade.tachiyomi.ui.player.utils.DefaultStreamSelector
import eu.kanade.tachiyomi.util.episode.EpisodeSeasonUtils
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn


import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import animiru.feature.mpvfiles.MpvConfig.Companion.MPV_DIR
import com.yubyf.truetypeparser.TTFFile
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.anime.interactor.SetAnimeViewerFlags
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.episode.model.toDbEpisode
import eu.kanade.domain.sync.SyncPreferences
import eu.kanade.domain.track.interactor.TrackEpisode
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.domain.ui.UiPreferences
import androidx.core.net.toUri
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.torrentServer.TorrentServerUtils
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.animesource.model.Track
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.database.models.Episode
import eu.kanade.tachiyomi.data.database.models.toDomainEpisode
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.data.saver.Image
import eu.kanade.tachiyomi.data.saver.ImageSaver
import eu.kanade.tachiyomi.data.saver.Location
import eu.kanade.tachiyomi.data.sync.SyncDataJob
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.player.controls.components.IndexedSegment
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.getChangedAt
import eu.kanade.tachiyomi.ui.player.domain.AudioManager
import eu.kanade.tachiyomi.ui.player.domain.BrightnessManager
import eu.kanade.tachiyomi.ui.player.domain.TrackSelect
import eu.kanade.tachiyomi.ui.player.loader.EpisodeLoader
import eu.kanade.tachiyomi.ui.player.loader.HosterLoader
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.DecoderPreferences
import eu.kanade.tachiyomi.ui.player.settings.GesturePreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.ui.player.utils.AniSkipApi
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils
import eu.kanade.tachiyomi.ui.player.utils.ChapterUtils.Companion.getStringRes
import eu.kanade.tachiyomi.ui.reader.SaveImageNotifier
import eu.kanade.tachiyomi.util.editCover
import eu.kanade.tachiyomi.util.lang.byteSize
import eu.kanade.tachiyomi.util.lang.takeBytes
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.storage.cacheImageDir
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.Utils
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.interactor.GetAnime
import tachiyomi.domain.anime.interactor.GetCustomAnimeInfo
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.custombuttons.interactor.GetCustomButtons
import tachiyomi.domain.custombuttons.model.CustomButton
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.episode.interactor.UpdateEpisode
import tachiyomi.domain.episode.model.EpisodeUpdate
import tachiyomi.domain.episode.service.getEpisodeSort
import tachiyomi.domain.history.interactor.GetNextEpisodes
import tachiyomi.domain.history.interactor.UpsertHistory
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.i18n.MR

import eu.kanade.tachiyomi.util.episode.filterDownloadedEpisodes
import tachiyomi.domain.anime.model.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.InputStream
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException
import tachiyomi.domain.episode.model.Episode as DomainEpisode

class PlayerViewModel @JvmOverloads constructor(
    private val context: Application,
    private val savedState: SavedStateHandle,
    private val json: Json = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val downloadManager: DownloadManager = Injekt.get(),
    private val storageManager: StorageManager = Injekt.get(),
    private val imageSaver: ImageSaver = Injekt.get(),
    private val downloadPreferences: DownloadPreferences = Injekt.get(),
    private val trackPreferences: TrackPreferences = Injekt.get(),
    private val trackEpisode: TrackEpisode = Injekt.get(),
    private val getAnime: GetAnime = Injekt.get(),
    // ANZ -->
    private val getCustomAnimeInfo: GetCustomAnimeInfo = Injekt.get(),
    // ANZ <--
    private val getNextEpisodes: GetNextEpisodes = Injekt.get(),
    private val getEpisodesByAnimeId: GetEpisodesByAnimeId = Injekt.get(),
    private val getCategories: GetCategories = Injekt.get(),
    private val getTracks: GetTracks = Injekt.get(),
    private val upsertHistory: UpsertHistory = Injekt.get(),
    private val updateEpisode: UpdateEpisode = Injekt.get(),
    private val setAnimeViewerFlags: SetAnimeViewerFlags = Injekt.get(),
    internal val playerPreferences: PlayerPreferences = Injekt.get(),
    private val audioPreferences: AudioPreferences = Injekt.get(),
    private val subtitlePreferences: SubtitlePreferences = Injekt.get(),
    internal val gesturePreferences: GesturePreferences = Injekt.get(),
    private val basePreferences: BasePreferences = Injekt.get(),
    // ANZ -->
    private val getIncognitoState: eu.kanade.domain.source.interactor.GetIncognitoState = Injekt.get(),
    // ANZ <--
    private val getCustomButtons: GetCustomButtons = Injekt.get(),
    private val trackSelect: TrackSelect = Injekt.get(),
    private val audioManager: AudioManager = Injekt.get(),
    brightnessManager: BrightnessManager = Injekt.get(),
    uiPreferences: UiPreferences = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    private val syncPreferences: SyncPreferences = Injekt.get(),
    // ANZ -->
    private val animeFillerListFetcher: AnimeFillerListFetcher = AnimeFillerListFetcher(),
    private val decoderPreferences: DecoderPreferences = Injekt.get(),
    // ANZ <--
) : AndroidViewModel(context) {

    val cachePath: String = context.applicationContext.cacheDir.path
    val mpv = MPV(context.applicationContext) {
        it.setOptionString("config", "yes")
        it.setOptionString("config-dir", context.filesDir.resolve(MPV_DIR).toString())
        it.setOptionString("gpu-shader-cache-dir", cachePath)
        it.setOptionString("icc-cache-dir", cachePath)
        // ANZ -->
        val preloadActive = playerPreferences.preloadNextEpisode().get()
        it.setOptionString("keep-open", if (preloadActive) "always" else "yes")
        if (preloadActive) {
            it.setOptionString("prefetch-playlist", "yes")
        }
        // ANZ <--
        // ANZ -->
        it.setOptionString("volume-max", (audioPreferences.volumeBoostCap().get() + 100).toString())
        // Start the engine at the remembered speed. This must happen here, as a pre-init option,
        // rather than as a property write after initialization: `playbackSpeed` snapshots the
        // "speed" property once when the flow is created, and the library's backing SharedFlow has
        // replay 0 with a lazily started upstream, so a speed applied after that snapshot is
        // emitted to zero subscribers and silently dropped. The player would then run at the saved
        // speed while the controls kept displaying the stale 1x default.
        it.setOptionString("speed", playerPreferences.playerSpeed().get().toString())
        // ANZ <--
    }

    private val _isStopped = MutableStateFlow(false)
    val isStopped = _isStopped.asStateFlow()

    private val _currentPlaylist = MutableStateFlow<ImmutableList<Episode>>(persistentListOf())
    val currentPlaylist = _currentPlaylist.asStateFlow()

    private val _hasPreviousEpisode = MutableStateFlow(false)
    val hasPreviousEpisode = _hasPreviousEpisode.asStateFlow()

    private val _hasNextEpisode = MutableStateFlow(false)
    val hasNextEpisode = _hasNextEpisode.asStateFlow()

    private val _currentEpisode = MutableStateFlow<Episode?>(null)
    val currentEpisode = _currentEpisode.asStateFlow()

    private val _currentAnime = MutableStateFlow<Anime?>(null)
    val currentAnime = _currentAnime.asStateFlow()

    /**
     * The anime loaded in the player. It can be null when instantiated for a short time.
     */
    val anime: Anime?
        get() = currentAnime.value

    private val _currentSource = MutableStateFlow<AnimeSource?>(null)
    val currentSource = _currentSource.asStateFlow()

    private val _isEpisodeOnline = MutableStateFlow(false)
    val isEpisodeOnline = _isEpisodeOnline.asStateFlow()

    private val _isLoadingEpisode = MutableStateFlow(false)
    val isLoadingEpisode = _isLoadingEpisode.asStateFlow()

    val mediaTitle = MutableStateFlow("")
    val animeTitle = MutableStateFlow("")

    // ANZ -->
    val isLoading = MutableStateFlow(false)

    private val _handoffState = MutableStateFlow<EpisodeHandoff>(EpisodeHandoff.Idle)
    internal val handoffState = _handoffState.asStateFlow()
    private val _isHandoffSettling = MutableStateFlow(false)
    private val handoffSettleJob = AtomicReference<Job?>(null)
    // ANZ <--
    val hasLoadedTracks = MutableStateFlow(false)
    val hasLoadedSubs = MutableStateFlow(false)
    val hasLoadedAudio = MutableStateFlow(false)
    // ANZ -->
    private val trackLifecycleLock = Any()
    private val pendingPreparedFileLoadedEntryId = AtomicReference<Long?>(null)

    @Volatile
    private var pendingPreferredSubIndex: Int? = null

    @Volatile
    private var pendingPreferredAudioIndex: Int? = null
    // ANZ <--

    private val _externalSubtitleTracks = MutableStateFlow<List<VideoTrack.External>>(emptyList())
    val externalSubtitleTracks = _externalSubtitleTracks.asStateFlow()

    private val _externalAudioTracks = MutableStateFlow<List<VideoTrack.External>>(emptyList())
    val externalAudioTracks = _externalAudioTracks.asStateFlow()

    val isCasting = MutableStateFlow(false)
    // ANZ -->
    private var hasTriggeredWatching = false
    // ANZ <--
    // ANK -->
    private var castPos: Int = 0
    // ANK <--

    private val _hosterList = MutableStateFlow<List<Hoster>>(emptyList())
    val hosterList = _hosterList.asStateFlow()
    private val _isLoadingHosters = MutableStateFlow(true)
    val isLoadingHosters = _isLoadingHosters.asStateFlow()
    private val _hosterState = MutableStateFlow<List<HosterState>>(emptyList())
    val hosterState = _hosterState.asStateFlow()
    private val _hosterExpandedList = MutableStateFlow<List<Boolean>>(emptyList())
    val hosterExpandedList = _hosterExpandedList.asStateFlow()
    private val _selectedHosterVideoIndex = MutableStateFlow(Pair(-1, -1))
    val selectedHosterVideoIndex = _selectedHosterVideoIndex.asStateFlow()
    private val _currentVideo = MutableStateFlow<Video?>(null)
    val currentVideo = _currentVideo.asStateFlow()

    private val _pausedState = MutableStateFlow<Boolean?>(false)
    val pausedState = _pausedState.asStateFlow()

    private val netflixTimeout = MutableStateFlow<Int?>(null)

    // Start mpvKt

    private val _customButtons = MutableStateFlow<ImmutableList<CustomButton>>(persistentListOf())
    val customButtons = _customButtons.asStateFlow()

    private val _primaryButtonTitle = MutableStateFlow("")
    val primaryButtonTitle = _primaryButtonTitle.asStateFlow()

    private val _primaryButton = MutableStateFlow<CustomButton?>(null)
    val primaryButton = _primaryButton.asStateFlow()

    val paused: kotlinx.coroutines.flow.StateFlow<Boolean?> = mpv.propFlow<Boolean>("pause")
    val pos: kotlinx.coroutines.flow.StateFlow<Int?> = mpv.propFlow<Int>("time-pos")
    val duration: kotlinx.coroutines.flow.StateFlow<Int?> = mpv.propFlow<Int>("duration")
    // ANZ -->
    val demuxerCacheTime: kotlinx.coroutines.flow.StateFlow<Float?> = mpv.propFlow<Float>("demuxer-cache-time")
    // ANZ <--

    val currentVolume = MutableStateFlow(audioManager.getVolume())
    // ANZ -->
    val isPaused: Boolean get() = paused.value ?: false

    val selectedSubtitles = mpv.propFlow<String>("sid").combine(mpv.propFlow<String>("secondary-sid")) { sid, secSid ->
        Pair(sid?.toIntOrNull() ?: -1, secSid?.toIntOrNull() ?: -1)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, Pair(-1, -1))

    val selectedAudio = mpv.propFlow<String>("aid").map {
        it?.toIntOrNull() ?: -1
    }.stateIn(viewModelScope, SharingStarted.Eagerly, -1)

    // ANZ -->
    private val _manualDecoder = MutableStateFlow<Decoder?>(null)
    val currentDecoder = combine(
        mpv.propFlow<String>("hwdec-current"),
        _manualDecoder,
    ) { hwdecCurrent, manual ->
        manual ?: when (hwdecCurrent) {
            "mediacodec" -> Decoder.HWPlus
            "mediacodec-copy" -> Decoder.HW
            "no" -> Decoder.SW
            else -> {
                val configured = mpv.getPropertyString("hwdec")
                when (configured) {
                    "mediacodec" -> Decoder.HWPlus
                    "mediacodec-copy" -> Decoder.HW
                    "no" -> Decoder.SW
                    "auto-copy" -> Decoder.AutoCopy
                    else -> if (decoderPreferences.tryHWDecoding().get()) Decoder.HWPlus else Decoder.SW
                }
            }
        }
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        if (decoderPreferences.tryHWDecoding().get()) Decoder.HWPlus else Decoder.SW,
    )
    // ANZ <--
    val currentMPVVolume = MutableStateFlow(100)
    val isSeekingUI = MutableStateFlow(false)
    val seekPosition = MutableStateFlow(0f)
    val isLongPressing = MutableStateFlow(false)
    // ANZ -->
    val playbackSpeed: kotlinx.coroutines.flow.StateFlow<Float?> = mpv.propFlow<Float>("speed")
    private val isMpvClosed = AtomicBoolean(false)
    private val mpvLifecycleLock = Any()
    private val mpvCommandDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val speedChannel = Channel<Float>(Channel.CONFLATED)
    private var isHighSpeedMode = playerPreferences.playerSpeed().get() > HIGH_SPEED_THRESHOLD
    // ANZ <--
    val readAhead = MutableStateFlow(0f)
    val videoZoom = MutableStateFlow(0f)
    val videoPanX = MutableStateFlow(0f)
    val videoPanY = MutableStateFlow(0f)
    private val _videoAspectOverride = MutableStateFlow(-1.0)
    val videoAspectOverride = _videoAspectOverride.asStateFlow()

    // ANZ -->
    fun updateVideo(video: Video) {
        _currentVideo.update { video }
    }
    // ANZ <--

    val chapters = mpv.propFlow<MPVNode>("chapter-list")
        .map { (it?.toObject<List<ChapterNode>>(json) ?: persistentListOf()).map { it.toSegment() }.toImmutableList() }
        // ANZ -->
        .flowOn(Dispatchers.Default)
        // ANZ <--

    val currentChapter = chapters.combine(mpv.propFlow<Int>("chapter")) { list, idx ->
        idx?.let { list.getOrNull(it) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val pausedForCache: kotlinx.coroutines.flow.StateFlow<Boolean?> = mpv.propFlow<Boolean>("paused-for-cache")
    val coreIdle: kotlinx.coroutines.flow.StateFlow<Boolean?> = mpv.propFlow<Boolean>("core-idle")
    // ANZ -->
    val seeking: kotlinx.coroutines.flow.StateFlow<Boolean?> = mpv.propFlow<Boolean>("seeking")

    // ANZ -->
    val presentationState: kotlinx.coroutines.flow.StateFlow<PlayerPresentation> = combine(
        _handoffState,
        isLoadingEpisode,
        pausedForCache,
        coreIdle,
        seeking,
        isSeekingUI,
        paused,
        isStopped,
        _isHandoffSettling,
    ) { values ->
        val handoff = values[0] as EpisodeHandoff
        val loadingEp = values[1] as Boolean
        val pfc = values[2] as Boolean?
        val idle = values[3] as Boolean?
        val isSeek = values[4] as Boolean?
        val seekUi = values[5] as Boolean
        val isPaused = values[6] as Boolean?
        val stopped = values[7] as Boolean
        val handoffSettling = values[8] as Boolean
        val buffering = (pfc == true) ||
            (isSeek == true && !seekUi) ||
            (idle == true && isPaused == false && !seekUi)
        when {
            handoff is EpisodeHandoff.Switching -> PlayerPresentation.PreparedHandoff
            loadingEp -> PlayerPresentation.InitialLoading
            handoffSettling && !stopped -> PlayerPresentation.PreparedHandoff
            buffering && !stopped -> PlayerPresentation.Rebuffering
            stopped -> PlayerPresentation.Error
            else -> PlayerPresentation.Active
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PlayerPresentation.InitialLoading)
    // ANZ <--
    // ANZ <--
    val isLoadingTracks = MutableStateFlow(false)

    private val _thumbnailImage = MutableStateFlow<ImageBitmap?>(null)
    val thumbnailImage = _thumbnailImage.asStateFlow()
    private val thumbnailInfo = MutableStateFlow<ThumbnailInfo?>(null)
    // ANZ -->
    private val thumbnailTileCache = LruCache<Int, Bitmap>(MAX_CACHED_THUMBNAIL_TILES)
    private var thumbnailFetchJob: Job? = null
    private var lastProgressSaveMs: Long = 0L
    private var lastDownloadCheckMs: Long = 0L
    // ANZ <--

    private var fillerEpisodes: Set<Float> = emptySet()
    val relativeTime: Boolean = uiPreferences.relativeTime().get()
    val dateFormat: java.time.format.DateTimeFormatter = UiPreferences.dateFormat(uiPreferences.dateFormat().get())
    // ANZ: normalize mpv volume-max (100 + cap) to boost cap amount
    private val volumeBoostCap by mpv.propFlow<Int>("volume-max")
        .map { (it?.minus(100))?.coerceAtLeast(0) }
        .collectAsState(viewModelScope, initialValue = audioPreferences.volumeBoostCap().get()) // ANZ
    // ANZ <--

    // ANZ -->
    private fun videoTrackUrls(tracks: List<Track>): Set<String> =
        buildSet {
            tracks.forEach { track ->
                add(track.url)
                track.url.toUri().resolveUri(context)?.let(::add)
            }
        }

    private fun TrackNode.isManagedExternalTrack(knownUrls: Set<String>): Boolean {
        if (title?.startsWith(VideoTrack.TRACK_TITLE_TAG) == true) return true
        return external == true && externalFilename != null && externalFilename in knownUrls
    }

    private fun buildExternalTracks(
        tracks: List<Track>,
        externalNodes: List<TrackNode>,
    ): List<VideoTrack.External> =
        tracks.distinctBy { it.url }
            .mapIndexed { idx, track ->
                val resolvedUrl = track.url.toUri().resolveUri(context) ?: track.url
                val matched = externalNodes.firstOrNull {
                    it.externalFilename == resolvedUrl || it.externalFilename == track.url
                }
                VideoTrack.External(
                    track,
                    idx,
                    id = matched?.id,
                    state = if (matched != null) TrackState.Loaded else TrackState.Idle,
                )
            }

    val subtitleTracks = combine(
        mpv.propFlow<MPVNode>("track-list"),
        _currentVideo,
        _handoffState,
    ) { node, video, handoff ->
        val switchingVideo = (handoff as? EpisodeHandoff.Switching)?.preload?.video
        val knownUrls = videoTrackUrls(
            video?.subtitleTracks.orEmpty() + switchingVideo?.subtitleTracks.orEmpty(),
        )
        (
            node?.toObject<List<TrackNode>>(json)
                ?.filter { it.isSubtitle }
                ?.filterNot { it.isManagedExternalTrack(knownUrls) }
                ?: persistentListOf()
            ).toImmutableList()
    }
        .flowOn(Dispatchers.Default)

    val audioTracks = combine(
        mpv.propFlow<MPVNode>("track-list"),
        _currentVideo,
        _handoffState,
    ) { node, video, handoff ->
        val switchingVideo = (handoff as? EpisodeHandoff.Switching)?.preload?.video
        val knownUrls = videoTrackUrls(
            video?.audioTracks.orEmpty() + switchingVideo?.audioTracks.orEmpty(),
        )
        (
            node?.toObject<List<TrackNode>>(json)
                ?.filter { it.isAudio }
                ?.filterNot { it.isManagedExternalTrack(knownUrls) }
                ?: persistentListOf()
            ).toImmutableList()
    }
        .flowOn(Dispatchers.Default)
    // ANZ <--

    private val _skipIntroText = MutableStateFlow<String?>(null)
    val skipIntroText = _skipIntroText.asStateFlow()

    private val _controlsShown = MutableStateFlow(!playerPreferences.hideControls().get())
    val controlsShown = _controlsShown.asStateFlow()
    private val _seekBarShown = MutableStateFlow(!playerPreferences.hideControls().get())
    val seekBarShown = _seekBarShown.asStateFlow()
    private val _areControlsLocked = MutableStateFlow(false)
    val areControlsLocked = _areControlsLocked.asStateFlow()

    val playerUpdate = MutableStateFlow<PlayerUpdates>(PlayerUpdates.None)
    val isBrightnessSliderShown = MutableStateFlow(false)
    val isVolumeSliderShown = MutableStateFlow(false)
    val currentBrightness = MutableStateFlow(brightnessManager.getCurrentBrightness())

    val sheetShown = MutableStateFlow(Sheets.None)
    val panelShown = MutableStateFlow(Panels.None)
    val dialogShown = MutableStateFlow<Dialogs>(Dialogs.None)
    private val _dismissSheet = MutableStateFlow(false)
    val dismissSheet = _dismissSheet.asStateFlow()

    // Pair(startingPosition, seekAmount)
    val gestureSeekAmount = MutableStateFlow<Pair<Int, Int>?>(null)

    private val _seekText = MutableStateFlow<String?>(null)
    val seekText = _seekText.asStateFlow()
    private val _doubleTapSeekAmount = MutableStateFlow(0)
    val doubleTapSeekAmount = _doubleTapSeekAmount.asStateFlow()
    private val _isSeekingForwards = MutableStateFlow(false)
    val isSeekingForwards = _isSeekingForwards.asStateFlow()

    private var timerJob: Job? = null
    private val _remainingTime = MutableStateFlow(0)
    val remainingTime = _remainingTime.asStateFlow()

    private val _fontList = MutableStateFlow<ImmutableList<String>>(persistentListOf())
    val fontList = _fontList.asStateFlow()

    init {
        viewModelScope.launchIO {
            subtitlePreferences.subtitleSystemFonts().changes().collectLatest {
                _fontList.update { _ -> fetchFonts(it).toPersistentList() }
            }
        }

        // ANZ -->
        pos.filterNotNull()
            .map { it.toLong() }
            .onEach(::onSecondReached)
            .launchIn(viewModelScope)
        // ANZ <--

        mpv.propFlow<Int>("chapter")
            .onEach(::onChapterChanged)
            .launchIn(viewModelScope)

        mpv.propFlow<String>("sid")
            .onEach { onSubtitleTrackSelectChange() }
            .launchIn(viewModelScope)

        mpv.propFlow<String>("secondary-sid")
            .onEach { onSubtitleTrackSelectChange() }
            .launchIn(viewModelScope)

        // ANZ -->
        mpv.propFlow<String>("aid")
            .onEach { onAudioTrackSelectChange() }
            .launchIn(viewModelScope)
        // ANZ <--

        mpv.propFlow<Long>("user-data/current-anime/intro-length")
            .filterNotNull()
            .onEach(::setAnimeSkipIntroLength)
            .launchIn(viewModelScope)

        mpv.propFlow<MPVNode>("track-list")
            .filterNotNull()
            .onEach { onTrackListChanged(it) }
            .launchIn(viewModelScope)

        // ANZ -->
        viewModelScope.launchIO {
            try {
                currentAnime.collect { anime ->
                    if (anime != null && fillerEpisodes.isEmpty()) {
                        fillerEpisodes = animeFillerListFetcher.getFillerEpisodes(anime.title)
                    }
                }
            } catch (_: Exception) {}
        }
        // ANZ <--

        // ANK -->
        // Loaded here rather than from initPlayer(): the buttons are independent of the episode
        // being opened, so they must survive a needsInit() short-circuit, and a database failure
        // must cost only the buttons instead of failing playback.
        viewModelScope.launchIO {
            try {
                setCustomButtons(getCustomButtons.getAll())
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to load custom buttons" }
            }
        }
        // ANK <--
        // ANZ -->
        mpv.setPropertyInt("user-data/current-anime/intro-length", getAnimeSkipIntroLength())
        viewModelScope.launch(Dispatchers.IO) {
            for (targetSpeed in speedChannel) {
                synchronized(mpvLifecycleLock) {
                    if (!isMpvClosed.get() && mpv.isInitialized) {
                        if (targetSpeed > HIGH_SPEED_THRESHOLD) {
                            if (!isHighSpeedMode) {
                                isHighSpeedMode = true
                                if (mpv.getPropertyString("hwdec-current") == "no") {
                                    mpv.setPropertyString("framedrop", "decoder+vo")
                                }
                                if (decoderPreferences.videoDebanding().get() == Debanding.CPU) {
                                    mpv.setPropertyString(
                                        "vf",
                                        buildVFChain(decoderPreferences, bypassCpuDeband = true),
                                    )
                                }
                                if (decoderPreferences.smoothMotion().get()) {
                                    mpv.setPropertyString("interpolation", "no")
                                    mpv.setPropertyString("video-sync", "audio")
                                }
                            }
                            mpv.setPropertyDouble("speed", targetSpeed.toDouble())
                        } else {
                            mpv.setPropertyDouble("speed", targetSpeed.toDouble())
                            if (isHighSpeedMode) {
                                isHighSpeedMode = false
                                mpv.setPropertyString("framedrop", "vo")
                                if (decoderPreferences.videoDebanding().get() == Debanding.CPU) {
                                    mpv.setPropertyString(
                                        "vf",
                                        buildVFChain(decoderPreferences, bypassCpuDeband = false),
                                    )
                                }
                                if (decoderPreferences.smoothMotion().get()) {
                                    mpv.setPropertyString("video-sync", "display-resample")
                                    mpv.setPropertyString(
                                        "tscale",
                                        decoderPreferences.interpolationMode().get().value,
                                    )
                                    mpv.setPropertyString("interpolation", "yes")
                                }
                            }
                        }
                    }
                }
            }
        }
        // ANZ <--
    }

    /**
     * Starts a sleep timer/cancels the current timer if [seconds] is less than 1.
     */
    fun startTimer(seconds: Int) {
        timerJob?.cancel()
        _remainingTime.value = seconds
        if (seconds < 1) return
        timerJob = viewModelScope.launch {
            for (time in seconds downTo 0) {
                _remainingTime.value = time
                delay(1000)
            }
            mpv.setPropertyBoolean("pause", true)
            eventChannel.send(Event.ShowToast(MR.strings.toast_sleep_timer_ended))
        }
    }

    fun fetchFonts(includeSystemFonts: Boolean): List<String> {
        // ANK -->
        val fontFiles = mutableListOf(subtitlePreferences.subtitleFont().defaultValue())
        // ANK <--

        storageManager.getFontsDirectory()?.listFiles()?.filter { file ->
            file.name?.lowercase()?.matches(FONT_EXTENSION_REGEX) == true
        }?.mapNotNull {
            try {
                // ANK -->
                it.openInputStream().use { s -> TTFFile.open(s) }.families.values.first()
                // ANK <--
            } catch (_: Exception) {
                null
            }
        }?.let {
            fontFiles.addAll(it)
        }

        if (!includeSystemFonts) {
            return fontFiles.distinct()
        }

        val fontDirectories = listOf(
            "/system/fonts/",
            "/product/fonts/",
        )

        for (directory in fontDirectories) {
            val dir = File(directory)
            if (dir.exists() && dir.isDirectory) {
                val files = dir.listFiles()
                files?.filter { file ->
                    file.isFile && file.name.lowercase().matches(FONT_EXTENSION_REGEX)
                }?.forEach { file ->
                    try {
                        fontFiles.add(
                            // ANK -->
                            file.inputStream().use { s -> TTFFile.open(s) }.families.values.first(),
                            // ANK <--
                        )
                    } catch (_: Exception) { }
                }
            }
        }

        return fontFiles.distinct()
    }

    private fun setCustomButtons(buttons: List<CustomButton>) {
        _customButtons.update { _ -> buttons.toPersistentList() }
        buttons.firstOrNull { it.isFavorite }?.let {
            _primaryButton.update { _ -> it }
            if (primaryButtonTitle.value.isEmpty()) {
                setPrimaryCustomButtonTitle(it)
            }
        }
    }

    fun isEpisodeOnline(): Boolean? {
        val anime = anime ?: return null
        val episode = currentEpisode.value ?: return null
        val source = currentSource.value ?: return null
        return source is HttpSource &&
            !EpisodeLoader.isDownload(
                episode.toDomainEpisode()!!,
                anime,
            )
    }

    fun clearTracks() {
        // ANZ -->
        synchronized(trackLifecycleLock) {
            _manualDecoder.update { null }
            // ANZ <--
            hasLoadedTracks.update { _ -> false }
            // ANK -->
            clearLoadedTrackStates()
            // ANK <--
            _externalAudioTracks.update { _ -> emptyList() }
            _externalSubtitleTracks.update { _ -> emptyList() }
            // ANZ -->
        }
        // ANZ <--
    }

    // ANK -->
    /**
     * `hasLoadedSubs`/`hasLoadedAudio` only ever move false -> true, so they have to be cleared
     * whenever a new file starts loading. Otherwise the next file inherits the previous one's
     * "tracks are ready" state and [checkFileLoaded] releases the pause before this file's
     * external subs/audio have been fetched.
     */
    private fun clearLoadedTrackStates() {
        hasLoadedSubs.update { _ -> false }
        hasLoadedAudio.update { _ -> false }
        // ANZ -->
        pendingPreferredSubIndex = null
        pendingPreferredAudioIndex = null
        // ANZ <--
    }
    // ANK <--

    fun updateIsLoadingEpisode(value: Boolean) {
        // ANK -->
        // Clear first, so `isLoadingEpisode` is never true while the flags still describe the
        // outgoing file -- `loadVideo()` resolves the video over the network before it gets to
        // `clearTracks()`, which would leave that window wide open.
        if (value) {
            clearLoadedTrackStates()
            // ANZ -->
            clearHandoffSettleWindow()
            // ANZ <--
        }
        // ANK <--
        _isLoadingEpisode.update { _ -> value }
    }

    private fun updateEpisodeList(episodeList: List<Episode>) {
        _currentPlaylist.update { _ ->
            // ANK -->
            episodeList.toPersistentList()
            // ANK <--
        }
    }

    /**
     * When all subtitle/audio tracks are loaded, select the preferred one based on preferences,
     * or select the first one in the list if trackSelect fails.
     */
    fun onTrackListChanged(tracks: MPVNode) {
        // ANZ -->
        if (pendingPreparedFileLoadedEntryId.get() != null) return
        val parsedTracks = tracks.toObject<List<TrackNode>>(json).ifEmpty { return }
        synchronized(trackLifecycleLock) {
            if (pendingPreparedFileLoadedEntryId.get() != null) return
            if (hasLoadedTracks.compareAndSet(expect = false, update = true)) {
                onTracksLoaded(parsedTracks)
            } else {
                onTrackAdded(parsedTracks)
            }
        }
        // ANZ <--
    }

    private fun onTrackAdded(tracks: List<TrackNode>) {
        // ANZ -->
        tracks.filter { it.isSubtitle && it.external == true }.forEach { track ->
            val tagIdx = if (track.title?.startsWith(VideoTrack.TRACK_TITLE_TAG) == true) {
                track.title.split("=").getOrNull(1)?.toIntOrNull()
            } else {
                null
            }
            val currentList = externalSubtitleTracks.value
            val idx = tagIdx ?: currentList.indexOfFirst { ext ->
                val resolvedUrl = ext.data.url.toUri().resolveUri(context) ?: ext.data.url
                track.externalFilename == resolvedUrl || track.externalFilename == ext.data.url
            }
            val external = currentList
                // ANK -->
                .getOrNull(idx) ?: return@forEach
            // ANK <--

            if (external.id != null) {
                // External subtitle has already been added
                return@forEach
            }

            updateSubtitleTrackAt(idx) {
                it.copy(id = track.id, state = TrackState.Loaded)
            }
            if (tagIdx != null || pendingPreferredSubIndex == idx) {
                if (pendingPreferredSubIndex == idx) {
                    pendingPreferredSubIndex = null
                }
                setSubTrackId(track.id)
                hasLoadedSubs.update { _ -> true }
                checkFileLoaded()
            } else {
                onSubtitleTrackSelectChange()
            }
        }

        tracks.filter { it.isAudio && it.external == true }.forEach { track ->
            val tagIdx = if (track.title?.startsWith(VideoTrack.TRACK_TITLE_TAG) == true) {
                track.title.split("=").getOrNull(1)?.toIntOrNull()
            } else {
                null
            }
            val currentList = externalAudioTracks.value
            val idx = tagIdx ?: currentList.indexOfFirst { ext ->
                val resolvedUrl = ext.data.url.toUri().resolveUri(context) ?: ext.data.url
                track.externalFilename == resolvedUrl || track.externalFilename == ext.data.url
            }
            val external = currentList
                // ANK -->
                .getOrNull(idx) ?: return@forEach
            // ANK <--

            if (external.id != null) {
                // External audio has already been added
                return@forEach
            }

            updateAudioTrackAt(idx) {
                it.copy(id = track.id, state = TrackState.Loaded)
            }
            if (tagIdx != null || pendingPreferredAudioIndex == idx) {
                if (pendingPreferredAudioIndex == idx) {
                    pendingPreferredAudioIndex = null
                }
                setAudioTrackId(track.id)
                hasLoadedAudio.update { _ -> true }
                checkFileLoaded()
            } else {
                onAudioTrackSelectChange()
            }
        }
        // ANZ <--
    }

    /**
     * Called when embedded tracks are first loaded
     */
    private fun onTracksLoaded(tracks: List<TrackNode>) {
        // ANK -->
        // Drop whatever selection mpv carried over from the previous file before choosing this
        // file's tracks, instead of calling `selectAudio`/`selectSub` with a `force` flag:
        // selectSubById()/selectAudioById() toggle a track off when it is already the selected
        // one, so a carried-over id would turn the track below off instead of on -- as would the
        // onTrackAdded() selections that follow each `sub-add`/`audio-add` for this file.
        //
        // This has to happen here, on the file whose tracks are being selected, and not before
        // the `loadfile`: these properties change the `selected` field of the *outgoing* file's
        // track list, so mpv emits a `track-list` event for it that races the `loadfile`. Losing
        // that race routes the outgoing file's tracks into this function while hasLoadedTracks is
        // still false, and the new file's own list then arrives at onTrackAdded() and never gets
        // a preferred-track selection at all.
        // ANK <--
        val embeddedSubs = tracks.filter { it.isSubtitle && it.external != true }
        val embeddedAudio = tracks.filter { it.isAudio && it.external != true }
        // ANZ -->
        val externalSubNodes = tracks.filter { it.isSubtitle && it.external == true }
        val externalAudioNodes = tracks.filter { it.isAudio && it.external == true }
        val externalSubs = buildExternalTracks(
            currentVideo.value?.subtitleTracks.orEmpty(),
            externalSubNodes,
        )
        val externalAudio = buildExternalTracks(
            currentVideo.value?.audioTracks.orEmpty(),
            externalAudioNodes,
        )
        // ANZ <--

        _externalSubtitleTracks.update { _ -> externalSubs }
        _externalAudioTracks.update { _ -> externalAudio }

        selectPreferredTracks(
            embeddedSubs = embeddedSubs,
            externalSubs = externalSubs,
            embeddedAudio = embeddedAudio,
            externalAudio = externalAudio,
        )

        // ANK -->
        // Nothing is waiting on an external track when neither branch above started a load, and
        // `track-list` can arrive after `file-loaded`, so this is the last chance to release the
        // episode-loading state. No-op while an external sub/audio load is still pending.
        checkFileLoaded()
        // ANK <--
    }

    // ANZ -->
    private fun selectPreferredTracks(
        embeddedSubs: List<TrackNode>,
        externalSubs: List<VideoTrack.External>,
        embeddedAudio: List<TrackNode>,
        externalAudio: List<VideoTrack.External>,
    ) {
        val preferredSubtitle = trackSelect.getPreferredTrackIndex(
            tracks = embeddedSubs.map { VideoTrack.Internal(it) } + externalSubs,
            subtitle = true,
        )
        val currentSid = mpv.getPropertyInt("sid")
        val currentSecondarySid = mpv.getPropertyInt("secondary-sid")
        val preferredSubId = when (preferredSubtitle) {
            is VideoTrack.Internal -> preferredSubtitle.data.id
            is VideoTrack.External -> preferredSubtitle.id
            null -> null
        }
        if (preferredSubId != null && currentSid == preferredSubId) {
            if (currentSecondarySid != null) {
                mpv.setPropertyBoolean("secondary-sid", false)
            }
            hasLoadedSubs.update { _ -> true }
        } else if (preferredSubtitle != null) {
            selectSubInternal(preferredSubtitle, toggle = false)
        } else {
            if ((embeddedSubs.isNotEmpty() || externalSubs.isNotEmpty()) &&
                (currentSid != null || currentSecondarySid != null)
            ) {
                mpv.setPropertyBoolean("sid", false)
                mpv.setPropertyBoolean("secondary-sid", false)
            }
            hasLoadedSubs.update { _ -> true }
        }
        onSubtitleTrackSelectChange()

        val preferredAudio = trackSelect.getPreferredTrackIndex(
            tracks = embeddedAudio.map { VideoTrack.Internal(it) } + externalAudio,
            subtitle = false,
        )
        val currentAid = mpv.getPropertyInt("aid")
        val preferredAudioId = when (preferredAudio) {
            is VideoTrack.Internal -> preferredAudio.data.id
            is VideoTrack.External -> preferredAudio.id
            null -> null
        }
        if (preferredAudioId != null && currentAid == preferredAudioId) {
            hasLoadedAudio.update { _ -> true }
        } else if (preferredAudio != null) {
            selectAudioInternal(preferredAudio, toggle = false)
        } else {
            hasLoadedAudio.update { _ -> true }
        }
        onAudioTrackSelectChange()
    }
    // ANZ <--

    fun addAudio(uri: Uri) {
        val url = uri.toString()
        val isContentUri = url.startsWith("content://")
        val path = (if (isContentUri) uri.openContentFd(context.applicationContext) else url)
            ?: return
        val name = if (isContentUri) uri.getFileName(context.applicationContext) else null
        if (name == null) {
            mpv.command("audio-add", path, "cached")
        } else {
            mpv.command("audio-add", path, "cached", name)
        }
    }

    fun addSubtitle(uri: Uri) {
        val url = uri.toString()
        val isContentUri = url.startsWith("content://")
        val path = (if (isContentUri) uri.openContentFd(context.applicationContext) else url)
            ?: return
        val name = if (isContentUri) uri.getFileName(context.applicationContext) else null
        if (name == null) {
            mpv.command("sub-add", path, "cached")
        } else {
            mpv.command("sub-add", path, "cached", name)
        }
    }

    fun selectSub(track: VideoTrack) {
        // ANZ -->
        selectSubInternal(track, toggle = true)
        // ANZ <--
    }

    // ANZ -->
    private fun selectSubInternal(track: VideoTrack, toggle: Boolean) {
        when (track) {
            is VideoTrack.External -> {
                if (track.id == null) {
                    pendingPreferredSubIndex = if (toggle) null else track.index
                    updateSubtitleTrackAt(track.index) {
                        it.copy(state = TrackState.Loading)
                    }
                    viewModelScope.launchIO {
                        mpv.command(
                            "sub-add",
                            track.data.url,
                            "auto",
                            "${VideoTrack.TRACK_TITLE_TAG}=${track.index}",
                        )
                    }
                } else {
                    pendingPreferredSubIndex = null
                    hasLoadedSubs.update { _ -> true }
                    checkFileLoaded()
                    if (toggle) {
                        selectSubById(track.id)
                    } else {
                        setSubTrackId(track.id)
                    }
                }
            }
            is VideoTrack.Internal -> {
                pendingPreferredSubIndex = null
                hasLoadedSubs.update { _ -> true }
                checkFileLoaded()
                if (toggle) {
                    selectSubById(track.data.id)
                } else {
                    setSubTrackId(track.data.id)
                }
            }
        }
    }
    // ANZ <--

    fun selectAudio(track: VideoTrack) {
        // ANZ -->
        selectAudioInternal(track, toggle = true)
        // ANZ <--
    }

    // ANZ -->
    private fun selectAudioInternal(track: VideoTrack, toggle: Boolean) {
        when (track) {
            is VideoTrack.External -> {
                if (track.id == null) {
                    pendingPreferredAudioIndex = if (toggle) null else track.index
                    updateAudioTrackAt(track.index) {
                        it.copy(state = TrackState.Loading)
                    }
                    viewModelScope.launchIO {
                        mpv.command(
                            "audio-add",
                            track.data.url,
                            "auto",
                            "${VideoTrack.TRACK_TITLE_TAG}=${track.index}",
                        )
                    }
                } else {
                    pendingPreferredAudioIndex = null
                    hasLoadedAudio.update { _ -> true }
                    checkFileLoaded()
                    if (toggle) {
                        selectAudioById(track.id)
                    } else {
                        setAudioTrackId(track.id)
                    }
                }
            }
            is VideoTrack.Internal -> {
                pendingPreferredAudioIndex = null
                hasLoadedAudio.update { _ -> true }
                checkFileLoaded()
                if (toggle) {
                    selectAudioById(track.data.id)
                } else {
                    setAudioTrackId(track.data.id)
                }
            }
        }
    }
    // ANZ <--

    fun onTrackLoadedFailure(url: String) {
        val subtitleIdx = externalSubtitleTracks.value.indexOfFirst {
            it.data.url == url
        }
        if (subtitleIdx != -1) {
            // ANZ -->
            if (pendingPreferredSubIndex == subtitleIdx) {
                pendingPreferredSubIndex = null
            }
            // ANZ <--
            updateSubtitleTrackAt(subtitleIdx) {
                it.copy(state = TrackState.Error)
            }
            hasLoadedSubs.update { _ -> true }
            checkFileLoaded()
        }
        val audioIdx = externalAudioTracks.value.indexOfFirst {
            it.data.url == url
        }
        if (audioIdx != -1) {
            // ANZ -->
            if (pendingPreferredAudioIndex == audioIdx) {
                pendingPreferredAudioIndex = null
            }
            // ANZ <--
            updateAudioTrackAt(audioIdx) {
                it.copy(state = TrackState.Error)
            }
            hasLoadedAudio.update { _ -> true }
            checkFileLoaded()
        }
    }

    fun onSubtitleTrackSelectChange() {
        val id = mpv.getPropertyInt("sid")
        val sid = mpv.getPropertyInt("secondary-sid")

        _externalSubtitleTracks.update { subtitleTracks ->
            subtitleTracks.map {
                it.copy(
                    mainSelection = when (it.id) {
                        null -> -1
                        id -> 0
                        sid -> 1
                        else -> -1
                    },
                )
            }
        }
    }

    // ANZ -->
    fun onAudioTrackSelectChange() {
        val id = mpv.getPropertyInt("aid")

        _externalAudioTracks.update { audioTracks ->
            audioTracks.map {
                it.copy(
                    mainSelection = if (it.id != null && it.id == id) 0 else -1,
                )
            }
        }
    }
    // ANZ <--

    private fun selectSubById(id: Int) {
        val selectedSubs = Pair(mpv.getPropertyInt("sid"), mpv.getPropertyInt("secondary-sid"))
        when (id) {
            selectedSubs.first -> Pair(selectedSubs.second, null)
            selectedSubs.second -> Pair(selectedSubs.first, null)
            else -> if (selectedSubs.first != null) Pair(selectedSubs.first, id) else Pair(id, null)
        }.let {
            it.second?.let { mpv.setPropertyInt("secondary-sid", it) }
                ?: mpv.setPropertyBoolean("secondary-sid", false)
            it.first?.let { mpv.setPropertyInt("sid", it) } ?: mpv.setPropertyBoolean("sid", false)
        }
    }

    // ANZ -->
    private fun setSubTrackId(id: Int) {
        mpv.setPropertyBoolean("secondary-sid", false)
        mpv.setPropertyInt("sid", id)
    }

    private fun setAudioTrackId(id: Int) {
        mpv.setPropertyInt("aid", id)
    }

    fun ensureTracksLoadedIfNeeded() {
        if (pendingPreparedFileLoadedEntryId.get() != null || hasLoadedTracks.value || !isMpvActive()) return
        val liveTrackList = mpv.getPropertyNode("track-list") ?: return
        onTrackListChanged(liveTrackList)
    }
    // ANZ <--

    private fun selectAudioById(id: Int) {
        // ANK: `force` was removed since we reset audio ID in `onTracksLoaded()`
        if (id == mpv.getPropertyInt("aid")) {
            mpv.setPropertyBoolean("aid", false)
        } else {
            mpv.setPropertyInt("aid", id)
        }
    }

    private fun updateSubtitleTrackAt(index: Int, transform: (VideoTrack.External) -> VideoTrack.External) {
        _externalSubtitleTracks.update { externalSubtitles ->
            externalSubtitles.toMutableList().apply {
                this[index] = transform(this[index])
            }
        }
    }

    private fun updateAudioTrackAt(index: Int, transform: (VideoTrack.External) -> VideoTrack.External) {
        _externalAudioTracks.update { externalAudio ->
            externalAudio.toMutableList().apply {
                this[index] = transform(this[index])
            }
        }
    }

    fun getChapterCount(): Int {
        return mpv.getPropertyInt("chapter-list/count") ?: 0
    }

    fun addTimestamps(timestamps: List<TimeStamp>) {
        if (timestamps.isEmpty()) return
        val current = (
            mpv.getPropertyNode("chapter-list")
                ?.toObject<List<ChapterNode>>(json) ?: emptyList()
            )
            .map {
                IndexedSegment(
                    name = it.chapterTitle,
                    start = it.time,
                    index = 0,
                    // ANK -->
                    chapterType = it.chapterType,
                    // ANK <--
                )
            }
        val merged = ChapterUtils.mergeChapters(current, timestamps, duration.value)

        val node = MPVNode.ArrayNode(
            merged.map { c ->
                MPVNode.MapNode(
                    value = mapOf(
                        "time" to MPVNode.DoubleNode(c.start.toDouble()),
                        "title" to MPVNode.StringNode(c.name),
                    ),
                )
            }.toTypedArray(),
        )
        mpv.setPropertyNode("chapter-list", node)
    }

    private fun updatePausedState() {
        if (pausedState.value == null) {
            _pausedState.update { _ -> paused.value }
        }
    }

    /**
     * Check when file has loaded and see if the player can be (un)paused.
     *
     * If external subs/audio tracks was selected, wait until mpv has fetched them.
     */
    fun checkFileLoaded() {
        // ANK -->
        if (!hasLoadedSubs.value || !hasLoadedAudio.value) return
        // Track-load callbacks arrive on mpv's event thread, so a read-then-write on
        // isLoadingEpisode would let a subtitle and an audio event both pass the guard and
        // (un)pause twice. The CAS makes exactly one caller win.
        if (!_isLoadingEpisode.compareAndSet(expect = true, update = false)) return
        _pausedState.getAndUpdate { null }?.let {
            if (it) {
                pause()
            } else {
                unpause()
            }
        }
        // ANK <--
    }

    // ANZ -->
    private fun runMpvAsync(block: () -> Unit) {
        if (isMpvClosed.get() || !mpv.isInitialized) return
        viewModelScope.launch(mpvCommandDispatcher) {
            synchronized(mpvLifecycleLock) {
                if (!isMpvClosed.get() && mpv.isInitialized) {
                    runCatching(block)
                }
            }
        }
    }

    fun pauseUnpause() {
        runMpvAsync { mpv.command("cycle", "pause") }
    }
    fun pause() {
        runMpvAsync { mpv.setPropertyBoolean("pause", true) }
    }
    fun unpause() {
        runMpvAsync { mpv.setPropertyBoolean("pause", false) }
    }

    fun setAudioChannels(channels: eu.kanade.tachiyomi.ui.player.settings.AudioChannels) {
        runMpvAsync {
            if (channels == eu.kanade.tachiyomi.ui.player.settings.AudioChannels.ReverseStereo) {
                mpv.setPropertyString(
                    eu.kanade.tachiyomi.ui.player.settings.AudioChannels.AutoSafe.property,
                    eu.kanade.tachiyomi.ui.player.settings.AudioChannels.AutoSafe.value,
                )
            } else {
                mpv.setPropertyString(
                    eu.kanade.tachiyomi.ui.player.settings.AudioChannels.ReverseStereo.property,
                    "",
                )
            }
            mpv.setPropertyString(channels.property, channels.value)
        }
    }

    fun updateStatsPage(page: Int, wasInternalPage: Boolean) {
        runMpvAsync {
            val isInternalPage = page in 1..5
            if (isInternalPage) {
                if (!wasInternalPage) {
                    mpv.command("script-binding", "stats/display-stats-toggle")
                }
                mpv.command("script-binding", "stats/display-page-$page")
            } else if (page == 0 && wasInternalPage) {
                mpv.command("script-binding", "stats/display-stats-toggle")
            }
        }
    }

    fun setSpeed(speed: Float) {
        if (isMpvClosed.get() || !mpv.isInitialized) return
        speedChannel.trySend(speed)
    }
    // ANZ <--

    private val showStatusBar = playerPreferences.showSystemStatusBar().get()
    fun showControls() {
        if (sheetShown.value != Sheets.None ||
            panelShown.value != Panels.None ||
            dialogShown.value != Dialogs.None
        ) {
            return
        }
        if (showStatusBar) {
            viewModelScope.launch {
                eventChannel.send(Event.SetStatusBar(true))
            }
        }
        _controlsShown.update { true }
        _seekBarShown.update { true }
    }

    fun hideControls() {
        viewModelScope.launch {
            eventChannel.send(Event.SetStatusBar(false))
        }
        _controlsShown.update { false }
        _seekBarShown.update { false }
    }

    fun hideSeekBar() {
        _seekBarShown.update { false }
    }

    fun showSeekBar() {
        if (sheetShown.value != Sheets.None) return
        _seekBarShown.update { true }
    }

    fun lockControls() {
        _areControlsLocked.update { true }
    }

    fun unlockControls() {
        _areControlsLocked.update { false }
    }

    fun dismissSheet() {
        _dismissSheet.update { _ -> true }
    }

    private fun resetDismissSheet() {
        _dismissSheet.update { _ -> false }
    }

    fun showSheet(sheet: Sheets) {
        sheetShown.update { sheet }
        if (sheet == Sheets.None) {
            resetDismissSheet()
            showControls()
        } else {
            hideControls()
            panelShown.update { Panels.None }
            dialogShown.update { Dialogs.None }
        }
    }

    fun showPanel(panel: Panels) {
        panelShown.update { panel }
        if (panel == Panels.None) {
            showControls()
        } else {
            hideControls()
            sheetShown.update { Sheets.None }
            dialogShown.update { Dialogs.None }
        }
    }

    fun showDialog(dialog: Dialogs) {
        dialogShown.update { dialog }
        if (dialog == Dialogs.None) {
            showControls()
        } else {
            hideControls()
            sheetShown.update { Sheets.None }
            panelShown.update { Panels.None }
        }
    }

    // ANZ -->
    fun seekBy(offset: Int, precise: Boolean = false) {
        runMpvAsync {
            mpv.command("seek", offset.toString(), if (precise) "relative+exact" else "relative")
        }
    }

    fun seekTo(position: Int, precise: Boolean = true) {
        runMpvAsync {
            if (position !in 0..(mpv.getPropertyInt("duration") ?: 0)) return@runMpvAsync
            mpv.command("seek", position.toString(), if (precise) "absolute" else "absolute+keyframes")
        }
    }
    // ANZ <--

    fun changeBrightnessTo(
        brightness: Float,
    ) {
        currentBrightness.update { _ -> brightness.coerceIn(-0.75f, 1f) }
        viewModelScope.launch {
            eventChannel.send(Event.SetBrightness(brightness.coerceIn(0f, 1f)))
        }
    }

    fun displayBrightnessSlider() {
        isBrightnessSliderShown.update { true }
    }

    val maxVolume = audioManager.getMaxVolume()
    fun changeVolumeBy(change: Int) {
        val mpvVolume = mpv.getPropertyInt("volume")
        if ((volumeBoostCap ?: audioPreferences.volumeBoostCap().get()) > 0 && currentVolume.value == maxVolume) {
            if (mpvVolume == 100 && change < 0) changeVolumeTo(currentVolume.value + change)
            val finalMPVVolume = (mpvVolume?.plus(change))?.coerceAtLeast(100)
                // ANK -->
                ?: (currentVolume.value + change)
            // ANK <--
            if (finalMPVVolume in 100..(volumeBoostCap ?: audioPreferences.volumeBoostCap().get()) + 100) {
                changeMPVVolumeTo(finalMPVVolume)
                return
            }
        }
        changeVolumeTo(currentVolume.value + change)
    }

    fun changeVolumeTo(volume: Int) {
        val newVolume = volume.coerceIn(0..maxVolume)
        audioManager.setVolume(newVolume)
        currentVolume.update { newVolume }
    }

    fun changeMPVVolumeTo(volume: Int) {
        currentMPVVolume.update { volume }
        // ANZ -->
        if (mpv.isInitialized) mpv.setPropertyInt("volume", volume)
        // ANZ <--
    }

    // ANZ -->
    fun setVolume(percent: Float) {
        val boostCap = (volumeBoostCap ?: audioPreferences.volumeBoostCap().get()).toFloat()
        val totalMax = 100f + boostCap
        val clamped = percent.coerceIn(0f, totalMax)
        if (clamped <= 100f) {
            val systemVol = Math.round(clamped / 100f * maxVolume)
            changeVolumeTo(systemVol)
            if (currentMPVVolume.value != 100) {
                changeMPVVolumeTo(100)
            }
        } else {
            if (currentVolume.value != maxVolume) {
                changeVolumeTo(maxVolume)
            }
            changeMPVVolumeTo(clamped.toInt())
        }
    }
    // ANZ <--

    fun displayVolumeSlider() {
        isVolumeSliderShown.update { true }
    }

    fun setAutoPlay(value: Boolean) {
        val textRes = if (value) {
            MR.strings.enable_auto_play
        } else {
            MR.strings.disable_auto_play
        }
        playerUpdate.update { PlayerUpdates.ShowTextResource(textRes) }
        playerPreferences.autoplayEnabled().set(value)
    }

    @Suppress("DEPRECATION")
    // ANZ -->
    fun changeVideoAspect(aspect: VideoAspect, showUpdate: Boolean = true) {
        viewModelScope.launch {
            eventChannel.send(Event.ChangeVideoAspect(aspect, showUpdate))
        }
    }
    // ANZ <--

    // ANZ -->
    /**
     * Applies an aspect ratio preset.
     *
     * @param showUpdate whether to announce the change with an on-screen label. Silent
     *   re-application — rotation, file load, or a `video-params` change — must pass `false`.
     *   Otherwise the label appears during ordinary playback: seeking re-triggers the
     *   `video-params/aspect` observer on some devices, which put "Fit to screen" on screen on
     *   every double-tap skip.
     */
    fun setAspect(aspect: VideoAspect, pan: Double, ratio: Double, showUpdate: Boolean = true) {
        mpv.setPropertyDouble("panscan", pan)
        mpv.setPropertyDouble("video-aspect-override", ratio)
        playerPreferences.aspectState().set(aspect)
        // A preset aspect is in effect now, so the aspect sheet must stop showing a custom
        // ratio as the selected one.
        _videoAspectOverride.value = if (aspect == VideoAspect.Stretch) -1.0 else ratio
        if (showUpdate) playerUpdate.update { PlayerUpdates.AspectRatio }
    }
    // ANZ <--

    fun cycleScreenRotations() {
        viewModelScope.launch {
            eventChannel.send(Event.CycleRotations)
        }
    }

    fun handleLuaInvocation(property: String, value: String) {
        val data = value
            .removePrefix("\"")
            .removeSuffix("\"")
            .ifEmpty { return }

        when (property.substringAfterLast("/")) {
            "show_text" -> playerUpdate.update { PlayerUpdates.ShowText(data) }
            "toggle_ui" -> {
                when (data) {
                    "show" -> showControls()
                    "toggle" -> {
                        if (controlsShown.value) hideControls() else showControls()
                    }
                    "hide" -> {
                        sheetShown.update { Sheets.None }
                        panelShown.update { Panels.None }
                        dialogShown.update { Dialogs.None }
                        hideControls()
                    }
                }
            }
            "show_panel" -> {
                when (data) {
                    "subtitle_settings" -> showPanel(Panels.SubtitleSettings)
                    "subtitle_delay" -> showPanel(Panels.SubtitleDelay)
                    "audio_delay" -> showPanel(Panels.AudioDelay)
                    "video_filters" -> showPanel(Panels.VideoFilters)
                }
            }
            "set_button_title" -> {
                _primaryButtonTitle.update { _ -> data }
            }
            "reset_button_title" -> {
                _customButtons.value.firstOrNull { it.isFavorite }?.let {
                    setPrimaryCustomButtonTitle(it)
                }
            }
            "switch_episode" -> {
                when (data) {
                    "n" -> changeEpisode(false)
                    "p" -> changeEpisode(true)
                }
            }
            "launch_int_picker" -> {
                val (title, nameFormat, start, stop, step, pickerProperty) = data.split("|")
                val defaultValue = mpv.getPropertyInt(pickerProperty)
                    // ANK -->
                    ?: return
                // ANK <--
                showDialog(
                    Dialogs.IntegerPicker(
                        defaultValue = defaultValue,
                        minValue = start.toInt(),
                        maxValue = stop.toInt(),
                        step = step.toInt(),
                        nameFormat = nameFormat,
                        title = title,
                        onChange = { mpv.setPropertyInt(pickerProperty, it) },
                        onDismissRequest = { showDialog(Dialogs.None) },
                    ),
                )
            }
            "show_seek_text" -> {
                val (forward, text) = data.split("|", limit = 2)
                showSeekText(forward == "true", text)
            }
            "pause" -> {
                when (data) {
                    "pause" -> pause()
                    "unpause" -> unpause()
                    "pauseunpause" -> pauseUnpause()
                }
            }
            "seek_to_with_text" -> {
                val (seekValue, text) = data.split("|", limit = 2)
                seekToWithText(seekValue.toInt(), text)
            }
            "seek_by_with_text" -> {
                val (seekValue, text) = data.split("|", limit = 2)
                seekByWithText(seekValue.toInt(), text)
            }
            "seek_by" -> seekByWithText(data.toInt(), null)
            "seek_to" -> seekToWithText(data.toInt(), null)
            "toggle_button" -> {
                fun showButton() {
                    if (_primaryButton.value == null) {
                        _primaryButton.update {
                            customButtons.value.firstOrNull { it.isFavorite }
                        }
                    }
                }

                when (data) {
                    "show" -> showButton()
                    "hide" -> _primaryButton.update { null }
                    "toggle" -> if (_primaryButton.value == null) showButton() else _primaryButton.update { null }
                }
            }
            "software_keyboard" -> {
                viewModelScope.launch {
                    when (data) {
                        "show" -> eventChannel.send(Event.SetKeyboard(true))
                        "hide" -> eventChannel.send(Event.SetKeyboard(false))
                        "toggle" -> eventChannel.send(Event.ToggleKeyboard)
                    }
                }
            }
        }

        mpv.setPropertyString(property, "")
    }

    private operator fun <T> List<T>.component6(): T = get(5)

    private val doubleTapToSeekDuration = gesturePreferences.skipLengthPreference().get()
    private val preciseSeek = gesturePreferences.playerSmoothSeek().get()
    private val showSeekBar = gesturePreferences.showSeekBar().get()

    private fun showSeekText(isForward: Boolean, text: String) {
        _seekText.update { _ -> text }
        _isSeekingForwards.update { _ -> isForward }
        _doubleTapSeekAmount.update { _ -> if (isForward) 1 else -1 }
        if (showSeekBar) showSeekBar()
    }

    private fun seekToWithText(seekValue: Int, text: String?) {
        _isSeekingForwards.value = seekValue > 0
        _doubleTapSeekAmount.value = seekValue - (pos.value ?: return)
        _seekText.update { _ -> text }
        seekTo(seekValue, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    private fun seekByWithText(value: Int, text: String?) {
        _doubleTapSeekAmount.update {
            if ((value < 0 && it < 0) || (pos.value ?: return) + value > (duration.value ?: return)) 0 else it + value
        }
        _seekText.update { text }
        _isSeekingForwards.value = value > 0
        seekBy(value, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    fun updateSeekAmount(amount: Int) {
        _doubleTapSeekAmount.update { _ -> amount }
    }

    fun updateSeekText(value: String?) {
        _seekText.update { _ -> value }
    }

    fun leftSeek() {
        if ((pos.value ?: return) > 0) _doubleTapSeekAmount.value -= doubleTapToSeekDuration
        _isSeekingForwards.value = false
        seekBy(-doubleTapToSeekDuration, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    fun rightSeek() {
        if ((pos.value ?: return) < (duration.value ?: return)) {
            _doubleTapSeekAmount.value += doubleTapToSeekDuration
        }
        _isSeekingForwards.value = true
        seekBy(doubleTapToSeekDuration, preciseSeek)
        if (showSeekBar) showSeekBar()
    }

    fun resetHosterState() {
        _pausedState.update { _ -> false }
        _hosterState.update { _ -> emptyList() }
        _hosterList.update { _ -> emptyList() }
        _hosterExpandedList.update { _ -> emptyList() }
        _selectedHosterVideoIndex.update { _ -> Pair(-1, -1) }
        // ANZ -->
        thumbnailFetchJob?.cancel()
        _thumbnailImage.update { null }
        thumbnailInfo.update { null }
        thumbnailTileCache.evictAll()
        lastProgressSaveMs = 0L
        lastDownloadCheckMs = 0L
        // ANZ <--
    }

    fun changeEpisode(previous: Boolean, autoPlay: Boolean = false) {
        viewModelScope.launch {
            if (previous && !hasPreviousEpisode.value) {
                eventChannel.send(Event.ShowToast(MR.strings.no_prev_episode))
                return@launch
            }

            if (!previous && !hasNextEpisode.value) {
                eventChannel.send(Event.ShowToast(MR.strings.no_next_episode))
                return@launch
            }

            eventChannel.send(
                Event.ChangeEpisode(
                    episodeId = getAdjacentEpisodeId(previous = previous),
                    autoPlay = autoPlay,
                ),
            )
        }
    }

    fun handleLeftDoubleTap() {
        when (gesturePreferences.leftDoubleTapGesture().get()) {
            SingleActionGesture.Seek -> {
                leftSeek()
            }
            SingleActionGesture.PlayPause -> {
                pauseUnpause()
            }
            SingleActionGesture.Custom -> {
                mpv.command("keypress", CustomKeyCodes.DoubleTapLeft.keyCode)
            }
            SingleActionGesture.None -> {}
            SingleActionGesture.Switch -> changeEpisode(true)
        }
    }

    fun handleCenterDoubleTap() {
        when (gesturePreferences.centerDoubleTapGesture().get()) {
            SingleActionGesture.PlayPause -> {
                pauseUnpause()
            }
            SingleActionGesture.Custom -> {
                mpv.command("keypress", CustomKeyCodes.DoubleTapCenter.keyCode)
            }
            SingleActionGesture.Seek -> {}
            SingleActionGesture.None -> {}
            SingleActionGesture.Switch -> {}
        }
    }

    fun handleRightDoubleTap() {
        when (gesturePreferences.rightDoubleTapGesture().get()) {
            SingleActionGesture.Seek -> {
                rightSeek()
            }
            SingleActionGesture.PlayPause -> {
                pauseUnpause()
            }
            SingleActionGesture.Custom -> {
                mpv.command("keypress", CustomKeyCodes.DoubleTapRight.keyCode)
            }
            SingleActionGesture.None -> {}
            SingleActionGesture.Switch -> changeEpisode(false)
        }
    }

    override fun onCleared() {
        if (currentEpisode.value != null) {
            saveWatchingProgress(currentEpisode.value!!)
            episodeToDownload?.let {
                downloadManager.addDownloadsToStartOfQueue(listOf(it))
            }
        }

        // ANK -->
        // `mpv` is owned by this (potentially retained) ViewModel, so it must only be
        // closed when the ViewModel itself is cleared, not on every activity destruction
        // (e.g. config changes), otherwise a recreated activity gets a dead MPV instance.
        // ANZ -->
        stopPreloadHttpServer()
        stopActivePreloadHttpServer()
        speedChannel.close()
        isMpvClosed.set(true)
        val mpvToClose = mpv
        val lifecycleLock = mpvLifecycleLock
        // Destroy native MPV off the main thread so pthread_join during demux/network
        // teardown cannot trigger an ANR in Activity.performDestroy().
        Thread(
            {
                synchronized(lifecycleLock) {
                    try {
                        mpvToClose.close()
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e) { "Failed to close MPV instance" }
                    }
                }
            },
            "mpv-destroy",
        ).apply {
            isDaemon = true
            start()
        }
        // ANZ <--
        // ANK <--
    }

    fun updateCastProgress(position: Float) {
        // ANK -->
        castPos = position.toInt()
        // ANK <--
    }

    fun resumeFromCast() {
        // ANK -->
        val lastPosition = castPos
        // ANK <--

        logcat { "Reanudando el video local desde: $lastPosition segundos" }

        if (lastPosition > 0) {
            seekTo(lastPosition) // Move the local player to the last position
        }
    }

    // ====== OLD ======

    private val eventChannel = Channel<Event>()
    val eventFlow = eventChannel.receiveAsFlow()

    // ANZ -->
    val incognitoMode: Boolean get() = getIncognitoState.await(currentAnime.value?.source)
    // ANZ <--
    private val downloadAheadAmount = downloadPreferences.autoDownloadWhileReading().get()

    /**
     * The position in the current video. Used to restore from process kill.
     */
    private var episodePosition = savedState.get<Long>("episode_position")
        set(value) {
            savedState["episode_position"] = value
            field = value
        }

    /**
     * The current video's quality index. Used to restore from process kill.
     */
    private var qualityIndex = savedState.get<Pair<Int, Int>>("quality_index") ?: Pair(-1, -1)
        set(value) {
            savedState["quality_index"] = value
            field = value
        }

    /**
     * The episode id of the currently loaded episode. Used to restore from process kill.
     */
    private var episodeId = savedState.get<Long>("episode_id") ?: -1L
        set(value) {
            savedState["episode_id"] = value
            field = value
        }

    private var episodeToDownload: Download? = null

    private fun filterEpisodeList(
        // ANK -->
        anime: Anime,
        episodes: List<DomainEpisode>,
        animeMap: Map<Long, Anime>?,
        selectedEpisode: DomainEpisode,
    ): List<DomainEpisode> {
        fun isEpisodeDownloaded(episode: DomainEpisode): Boolean {
            val episodeAnime = animeMap?.get(episode.animeId) ?: anime
            return downloadManager.isEpisodeDownloaded(
                episodeName = episode.name,
                episodeScanlator = episode.scanlator,
                animeTitle = episodeAnime.ogTitle,
                sourceId = episodeAnime.source,
                // ANZ -->
                episodeUrl = episode.url,
                // ANZ <--
            )
        }

        // ANZ -->
        if (anime.seasonGroupingMode == LibraryPreferences.SeasonGrouping.Tabs) {
            val savedSeason = libraryPreferences.lastSelectedSeason(anime.id).get()
            if (savedSeason.isNotEmpty()) {
                val seasonFiltered = episodes.filter {
                    val epSeason = EpisodeSeasonUtils.getSeasonName(it)
                    val effectiveSeason = when {
                        epSeason != null && epSeason != "Season 0" -> epSeason
                        EpisodeSeasonUtils.isSeasonZero(it) -> "Specials"
                        else -> "Extras"
                    }
                    effectiveSeason == savedSeason
                }
                if (seasonFiltered.isNotEmpty()) {
                    return seasonFiltered
                }
            }
        }
        // ANZ <--
        val skipSeen = playerPreferences.skipSeen().get()
        val skipFiltered = playerPreferences.skipFiltered().get()

        return when {
            (skipSeen || skipFiltered) -> {
                // ANK <--
                val filteredEpisodes = episodes.filterNot {
                    // ANK -->
                    when {
                        skipSeen && it.seen -> true
                        skipFiltered -> {
                            // ANK <--
                            (anime.unseenFilterRaw == Anime.EPISODE_SHOW_SEEN && !it.seen) ||
                                (anime.unseenFilterRaw == Anime.EPISODE_SHOW_UNSEEN && it.seen) ||
                                // SY -->
                                (anime.downloadedFilterRaw == Anime.EPISODE_SHOW_DOWNLOADED && !isEpisodeDownloaded(it)) ||
                                (anime.downloadedFilterRaw == Anime.EPISODE_SHOW_NOT_DOWNLOADED && isEpisodeDownloaded(it)) ||
                                // SY <--
                                (anime.bookmarkedFilterRaw == Anime.EPISODE_SHOW_BOOKMARKED && !it.bookmark) ||
                                (anime.bookmarkedFilterRaw == Anime.EPISODE_SHOW_NOT_BOOKMARKED && it.bookmark) ||
                                (anime.fillermarkedFilterRaw == Anime.EPISODE_SHOW_FILLERMARKED && !it.fillermark) ||
                                (anime.fillermarkedFilterRaw == Anime.EPISODE_SHOW_NOT_FILLERMARKED && it.fillermark)
                            // ANK -->
                        }
                        else -> false
                    }
                }

                if (filteredEpisodes.any { it.id == selectedEpisode.id }) {
                    filteredEpisodes
                } else {
                    filteredEpisodes + listOf(selectedEpisode)
                }
            }
            else -> episodes
        }
        // ANK <--
    }

    fun getCurrentEpisodeIndex(): Int {
        return currentPlaylist.value.indexOfFirst { currentEpisode.value?.id == it.id }
    }

    private fun getAdjacentEpisodeId(previous: Boolean): Long {
        // ANZ -->
        val playlist = currentPlaylist.value
        val skipFiller = playerPreferences.skipFillerEpisodes().get()
        var newIndex = if (previous) getCurrentEpisodeIndex() - 1 else getCurrentEpisodeIndex() + 1

        if (!previous && skipFiller) {
            while (newIndex <= playlist.lastIndex && (fillerEpisodes.contains(playlist[newIndex].episode_number) || playlist[newIndex].fillermark)) {
                newIndex++
            }
        }

        return when {
            previous && newIndex < 0 -> -1L
            !previous && newIndex > playlist.lastIndex -> -1L
            else -> playlist.getOrNull(newIndex)?.id ?: -1L
        }
        // ANZ <--
    }

    fun updateHasNextEpisode(value: Boolean) {
        _hasNextEpisode.update { _ -> value }
    }

    fun updateHasPreviousEpisode(value: Boolean) {
        _hasPreviousEpisode.update { _ -> value }
    }

    fun showEpisodeListDialog() {
        if (anime != null) {
            showDialog(Dialogs.EpisodeList)
        }
    }

    /**
     * Called when the activity is saved and not changing configurations. It updates the database
     * to persist the current progress of the active episode.
     */
    fun onSaveInstanceStateNonConfigurationChange() {
        val currentEpisode = currentEpisode.value ?: return
        viewModelScope.launchNonCancellable {
            saveEpisodeProgress(currentEpisode)
        }
    }

    // ====== Initialize anime, episode, hoster, and video list ======

    fun updateIsLoadingHosters(value: Boolean) {
        _isLoadingHosters.update { _ -> value }
    }

    /**
     * Whether this viewModel is initialized with the correct episode.
     */
    private fun needsInit(animeId: Long, episodeId: Long): Boolean {
        return anime?.id != animeId || currentEpisode.value?.id != episodeId
    }

    data class InitResult(
        val hosterList: List<Hoster>?,
        val videoIndex: Pair<Int, Int>,
        val position: Long?,
    )

    private var currentHosterList: List<Hoster>? = null

    class ExceptionWithStringResource(
        message: String,
        val stringResource: StringResource,
    ) : Exception(message)

    // ANZ -->
    /**
     * Loads an anime with the user's edit overlay attached.
     *
     * `Anime.title` (and author/artist/thumbnail/description/genre/status) is a derived property
     * of the overlay: `customAnimeInfo?.title ?: ogTitle`. The repository row returned by
     * [GetAnime.await] carries no overlay, so reading it directly silently falls back to the
     * source's original title — which is why an anime renamed in the edit dialog still showed its
     * original name in the player.
     */
    private suspend fun getAnimeWithEdits(animeId: Long): Anime? =
        getAnime.await(animeId)?.copy(customAnimeInfo = getCustomAnimeInfo.get(animeId))
    // ANZ <--

    suspend fun init(
        animeId: Long,
        initialEpisodeId: Long,
        hostList: String,
        hostIndex: Int,
        vidIndex: Int,
    ): Pair<InitResult, Result<Boolean>> {
        val defaultResult = InitResult(currentHosterList, qualityIndex, null)
        if (!needsInit(animeId, initialEpisodeId)) {
            // ANZ -->
            // The activity is reused for the same episode (onNewIntent), so nothing is re-read.
            // Refresh the overlay anyway, otherwise an edit made while the player was in the
            // background/PiP never reaches the controls.
            getAnimeWithEdits(animeId)?.let { refreshed ->
                _currentAnime.update { _ -> refreshed }
                animeTitle.update { _ -> refreshed.title }
            }
            // ANZ <--
            return Pair(defaultResult, Result.success(true))
        }
        return try {
            // ANZ -->
            val anime = getAnimeWithEdits(animeId)
            // ANZ <--
            if (anime != null) {
                // ANZ -->
                val isDifferentAnime = this.anime?.id != animeId
                // ANZ <--
                sourceManager.isInitialized.first { it }
                val source = sourceManager.getOrStub(anime.source)
                _currentAnime.update { _ -> anime }
                animeTitle.update { _ -> anime.title }
                episodeId = initialEpisodeId

                updateEpisodeList(initEpisodeList(anime))

                val episode = currentPlaylist.value.first { it.id == episodeId }

                _currentEpisode.update { _ -> episode }
                // ANZ -->
                hasTriggeredWatching = false
                // ANZ <--
                _currentSource.update { _ -> source }

                updateEpisode(episode)

                _hasPreviousEpisode.update { _ -> getCurrentEpisodeIndex() != 0 }
                _hasNextEpisode.update { _ -> getCurrentEpisodeIndex() != currentPlaylist.value.size - 1 }

                // ANZ -->
                if (isDifferentAnime) {
                    val defaultSpeed = playerPreferences.playerSpeed().get()
                    setSpeed(defaultSpeed)
                }
                // ANZ <--

                // Write to mpv table
                // ANZ -->
                val parentTitle = anime.parentId?.let { getAnimeWithEdits(it)?.title } ?: ""
                // ANZ <--
                mpv.setPropertyString("user-data/current-anime/anime-title", anime.title)
                mpv.setPropertyString("user-data/current-anime/parent-title", parentTitle)
                mpv.setPropertyInt("user-data/current-anime/intro-length", getAnimeSkipIntroLength())
                mpv.setPropertyString(
                    "user-data/current-anime/category",
                    getCategories.await(anime.id).joinToString {
                        it.name
                    },
                )

                val currentEp = currentEpisode.value
                    ?: throw ExceptionWithStringResource("No episode loaded", MR.strings.no_episode_loaded)
                if (hostList.isNotBlank()) {
                    currentHosterList = hostList.toHosterList().ifEmpty {
                        currentHosterList = null
                        throw ExceptionWithStringResource(
                            "Hoster selected from empty list",
                            MR.strings.select_hoster_from_empty_list,
                        )
                    }
                    qualityIndex = Pair(hostIndex, vidIndex)
                } else {
                    EpisodeLoader.getHosters(
                        episode = currentEp.toDomainEpisode()!!,
                        anime = anime,
                        source = source,
                    )
                        .takeIf { it.isNotEmpty() }
                        ?.also { currentHosterList = it }
                        ?: run {
                            currentHosterList = null
                            throw ExceptionWithStringResource("Hoster list is empty", MR.strings.no_hosters)
                        }
                }

                val result = InitResult(
                    hosterList = currentHosterList,
                    videoIndex = qualityIndex,
                    position = episodePosition,
                )
                Pair(result, Result.success(true))
            } else {
                // Unlikely but okay
                Pair(defaultResult, Result.success(false))
            }
        } catch (e: Throwable) {
            Pair(defaultResult, Result.failure(e))
        }
    }

    private fun updateEpisode(episode: Episode) {
        mediaTitle.update { _ -> episode.name }
        _isEpisodeOnline.update { _ -> isEpisodeOnline() == true }
        mpv.setPropertyDouble("user-data/current-anime/episode-number", episode.episode_number.toDouble())
    }

    /**
     * Episode list for the active anime. It's retrieved lazily and should be accessed for the first
     * time in a background thread to avoid blocking the UI.
     */
    // ANZ -->
    private suspend fun initEpisodeList(anime: Anime): List<Episode> {
        val episodes = getEpisodesByAnimeId.await(anime.id)
    // ANZ <--

        return episodes
            .sortedWith(getEpisodeSort(anime, sortDescending = false))
            .run {
                if (basePreferences.downloadedOnly().get()) {
                    filterDownloadedEpisodes(anime)
                } else {
                    this
                }
            }
            .map { it.toDbEpisode() }
    }

    private var getHosterVideoLinksJob: Job? = null

    fun cancelHosterVideoLinksJob() {
        getHosterVideoLinksJob?.cancel()
    }

    // ANK -->
    /**
     * Set when a video selection had to be postponed because every ready candidate was
     * exhausted while some hosters were still resolving. The selection is retried as
     * those hosters settle, so playback doesn't stay idle forever.
     */
    private val hasPendingVideoFallback = AtomicBoolean(false)

    /**
     * Serializes the pending fallback attempts, which can be triggered concurrently by
     * every hoster that finishes resolving.
     */
    private val pendingVideoFallbackMutex = Mutex()

    /**
     * Postpone a video selection until the hosters that are still resolving have settled.
     *
     * @return true if the fallback was recorded, false if there is nothing left to wait
     * for and the caller has to handle the failure itself.
     */
    private fun recordPendingVideoFallback(source: AnimeSource?): Boolean {
        if (_hosterState.value.none { it is HosterState.Loading }) return false

        hasPendingVideoFallback.set(true)
        // The hoster may have settled between the check above and the flag being set,
        // so always kick off an attempt instead of relying on a later notification.
        viewModelScope.launchIO { retryPendingVideoFallback(source) }
        return true
    }

    /**
     * Retry a selection recorded by [recordPendingVideoFallback]. Called whenever a
     * hoster finishes resolving; once none are left, the failure is surfaced to the
     * player instead of being postponed again.
     */
    private suspend fun retryPendingVideoFallback(source: AnimeSource?) {
        pendingVideoFallbackMutex.withLock {
            if (!hasPendingVideoFallback.get()) return

            // ANZ -->
            val (hosterIdx, videoIdx) = HosterLoader.selectBestVideo(hosterState.value, getEffectiveDefaultStreamSelector())
            // ANZ <--
            val loaded = if (hosterIdx == -1) {
                false
            } else {
                val video = (hosterState.value[hosterIdx] as HosterState.Ready).videoList[videoIdx]
                try {
                    loadVideo(source, video, hosterIdx, videoIdx)
                } catch (e: ExceptionWithStringResource) {
                    hasPendingVideoFallback.set(false)
                    eventChannel.send(Event.SetVideoLoadError(e))
                    return
                }
            }

            when {
                loaded -> hasPendingVideoFallback.set(false)
                // Some hosters haven't settled yet, so keep waiting for them
                _hosterState.value.any { it is HosterState.Loading } -> {}
                else -> {
                    hasPendingVideoFallback.set(false)
                    eventChannel.send(
                        Event.SetVideoLoadError(
                            ExceptionWithStringResource("No available videos", MR.strings.no_available_videos),
                        ),
                    )
                }
            }
        }
    }
    // ANK <--

    /**
     * Set the video list for hosters.
     */
    fun loadHosters(source: AnimeSource, hosterList: List<Hoster>, hosterIndex: Int, videoIndex: Int) {
        val hasFoundPreferredVideo = AtomicBoolean(false)
        // ANK --> Don't carry a postponed selection over from the previous episode
        hasPendingVideoFallback.set(false)
        // ANK <--
        // ANZ -->
        val preloaded = pendingPreloadForReplace
        pendingPreloadForReplace = null
        // ANZ <--

        _hosterList.update { _ -> hosterList }
        _hosterExpandedList.update { _ ->
            List(hosterList.size) { true }
        }

        getHosterVideoLinksJob?.cancel()
        getHosterVideoLinksJob = viewModelScope.launchIO {
            // ANZ -->
            val preloadedStates = preloaded?.hosterStates
            if (preloadedStates != null && preloadedStates.size == hosterList.size) {
                _hosterState.update { _ -> preloadedStates }
            } else {
                // ANZ <--
                _hosterState.update { _ ->
                    hosterList.map { hoster ->
                        if (hoster.lazy) {
                            HosterState.Idle(hoster.hosterName)
                        } else if (hoster.videoList == null) {
                            HosterState.Loading(hoster.hosterName)
                        } else {
                            val videoList = hoster.videoList!!
                            HosterState.Ready(
                                hoster.hosterName,
                                videoList,
                                List(videoList.size) { Video.State.QUEUE },
                            )
                        }
                    }
                }
                // ANZ -->
            }

            val preloadedVideo = preloaded?.video
            if (
                preloadedVideo != null &&
                preloaded.hosterIndex >= 0 &&
                preloaded.videoIndex >= 0 &&
                hosterIndex == -1
            ) {
                if (hasFoundPreferredVideo.compareAndSet(false, true)) {
                    val success = loadVideo(
                        source = source,
                        video = preloadedVideo,
                        hosterIndex = preloaded.hosterIndex,
                        videoIndex = preloaded.videoIndex,
                    )
                    if (!success) {
                        hasFoundPreferredVideo.set(false)
                    }
                }
            }
            // ANZ <--

            // ANZ -->
            val defaultSelector = if (hosterIndex == -1) {
                getEffectiveDefaultStreamSelector()
            } else {
                ""
            }
            // ANZ <--

            try {
                coroutineScope {
                    hosterList.mapIndexed { hosterIdx, hoster ->
                        async {
                            // ANZ -->
                            if (preloadedStates?.getOrNull(hosterIdx) is HosterState.Ready && hasFoundPreferredVideo.get()) {
                                return@async
                            }
                            // ANZ <--
                            val hosterState = EpisodeLoader.loadHosterVideos(source, hoster)

                            _hosterState.updateAt(hosterIdx, hosterState)

                            if (hosterState is HosterState.Ready) {
                                // ANZ -->
                                try {
                                    // ANZ <--
                                    if (hosterIdx == hosterIndex) {
                                        hosterState.videoList.getOrNull(videoIndex)?.let {
                                            hasFoundPreferredVideo.set(true)
                                            val success = loadVideo(source, it, hosterIndex, videoIndex)
                                            if (!success) {
                                                hasFoundPreferredVideo.set(false)
                                            }
                                        }
                                    }

                                    // ANZ -->
                                    if (hosterIndex == -1) {
                                        if (defaultSelector.isNotBlank()) {
                                            val ranked = DefaultStreamSelector.findRankedInHosters(defaultSelector, listOf(hosterState))
                                            ranked.firstOrNull()?.let { (_, vIdx) ->
                                                hosterState.videoList.getOrNull(vIdx)?.let { video ->
                                                    if (hasFoundPreferredVideo.compareAndSet(false, true)) {
                                                        val success = loadVideo(source, video, hosterIdx, vIdx)
                                                        if (!success) {
                                                            hasFoundPreferredVideo.set(false)
                                                        }
                                                    }
                                                }
                                            }
                                        } else {
                                            // Only auto-select during parallel loading if the extension explicitly marked a video as preferred.
                                            // Otherwise wait for all hosters so HosterLoader.selectBestVideo can respect hoster order.
                                            val prefIndex = hosterState.videoList.indexOfFirst { it.preferred }
                                            if (prefIndex != -1) {
                                                if (hasFoundPreferredVideo.compareAndSet(false, true)) {
                                                    if (selectedHosterVideoIndex.value == Pair(-1, -1)) {
                                                        val success =
                                                            loadVideo(
                                                                source,
                                                                hosterState.videoList[prefIndex],
                                                                hosterIdx,
                                                                prefIndex,
                                                            )
                                                        if (!success) {
                                                            hasFoundPreferredVideo.set(false)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    // ANZ -->
                                } catch (e: ExceptionWithStringResource) {
                                    eventChannel.send(Event.SetVideoLoadError(e))
                                }
                                // ANZ <--
                            }

                            // ANK --> A postponed selection may be waiting on this hoster
                            retryPendingVideoFallback(source)
                            // ANK <--
                        }
                    }.awaitAll()

                    if (hasFoundPreferredVideo.compareAndSet(false, true)) {
                        // ANZ -->
                        try {
                            val (hosterIdx, videoIdx) = HosterLoader.selectBestVideo(hosterState.value, defaultSelector)
                            if (hosterIdx == -1) {
                                throw ExceptionWithStringResource("No available videos", MR.strings.no_available_videos)
                            }

                            val video = (hosterState.value[hosterIdx] as HosterState.Ready).videoList[videoIdx]

                            loadVideo(source, video, hosterIdx, videoIdx)
                        } catch (e: ExceptionWithStringResource) {
                            eventChannel.send(Event.SetVideoLoadError(e))
                        }
                        // ANZ <--
                    }

                    // ANK --> Nothing left to wait for; resolve any postponed selection
                    retryPendingVideoFallback(source)
                    // ANK <--
                }
            } catch (e: CancellationException) {
                _hosterState.update { _ ->
                    hosterList.map { HosterState.Idle(it.hosterName) }
                }

                throw e
            }
        }
    }

    fun setIsStopped(value: Boolean) {
        _isStopped.update { _ -> value }
    }

    fun setCurrentVideoError() {
        // ANZ -->
        val (hosterIdx, videoIdx) = selectedHosterVideoIndex.value
        val currentHosterState = (hosterState.value.getOrNull(hosterIdx) as? HosterState.Ready) ?: return
        val currentVideo = currentHosterState.videoList.getOrNull(videoIdx) ?: return
        // ANZ <--

        _hosterState.updateAt(
            hosterIdx,
            currentHosterState.getChangedAt(
                videoIdx,
                currentVideo,
                // ANK -->
                Video.State.ERROR,
                // ANK <--
            ),
        )
    }

    fun loadBestVideo(): Boolean {
        val source = currentSource.value ?: return false
        // ANZ -->
        val (hosterIdx, videoIdx) = HosterLoader.selectBestVideo(hosterState.value, getEffectiveDefaultStreamSelector())
        // ANZ <--
        if (hosterIdx == -1) {
            // ANK -->
            // A hoster still resolving (Loading) might still produce a usable candidate,
            // so postpone the selection instead of reporting failure. Returning true
            // without recording it would leave playback idle forever, since loadHosters()
            // already made its own selection and won't make another one.
            return recordPendingVideoFallback(source)
            // ANK <--
        }
        val newVideo = (hosterState.value[hosterIdx] as HosterState.Ready).videoList[videoIdx]
        viewModelScope.launchIO {
            // ANK -->
            // loadVideo() can still exhaust every fallback candidate deep in its own
            // recursion and throw; make sure that surfaces as a graceful close instead
            // of an uncaught exception in this coroutine.
            try {
                if (!loadVideo(source, newVideo, hosterIdx, videoIdx)) {
                    // loadVideo() bailed out because other hosters are still resolving
                    recordPendingVideoFallback(source)
                }
            } catch (e: ExceptionWithStringResource) {
                eventChannel.send(Event.SetVideoLoadError(e))
            }
            // ANK <--
        }
        return true
    }

    private suspend fun loadVideo(source: AnimeSource?, video: Video, hosterIndex: Int, videoIndex: Int): Boolean {
        val selectedHosterState = (_hosterState.value[hosterIndex] as? HosterState.Ready) ?: return false
        updateIsLoadingEpisode(true)

        val oldSelectedIndex = _selectedHosterVideoIndex.value
        _selectedHosterVideoIndex.update { _ -> Pair(hosterIndex, videoIndex) }

        _hosterState.updateAt(
            hosterIndex,
            selectedHosterState.getChangedAt(videoIndex, video, Video.State.LOAD_VIDEO),
        )

        // Pause until everything has loaded
        updatePausedState()
        pause()

        val resolvedVideo = if (selectedHosterState.videoState[videoIndex] != Video.State.READY) {
            HosterLoader.getResolvedVideo(source, video)
        } else {
            video
        }

        if (resolvedVideo == null || resolvedVideo.videoUrl.isEmpty()) {
            if (currentVideo.value == null) {
                _hosterState.updateAt(
                    hosterIndex,
                    selectedHosterState.getChangedAt(videoIndex, video, Video.State.ERROR),
                )

                // ANZ -->
                val (newHosterIdx, newVideoIdx) = HosterLoader.selectBestVideo(
                    hosterState.value,
                    getEffectiveDefaultStreamSelector(),
                )
                // ANZ <--
                if (newHosterIdx == -1) {
                    if (_hosterState.value.any { it is HosterState.Loading }) {
                        _selectedHosterVideoIndex.update { _ -> Pair(-1, -1) }
                        return false
                    } else {
                        throw ExceptionWithStringResource("No available videos", MR.strings.no_available_videos)
                    }
                }

                val newVideo = (hosterState.value[newHosterIdx] as HosterState.Ready).videoList[newVideoIdx]

                return loadVideo(source, newVideo, newHosterIdx, newVideoIdx)
            } else {
                _selectedHosterVideoIndex.update { _ -> oldSelectedIndex }
                _hosterState.updateAt(
                    hosterIndex,
                    selectedHosterState.getChangedAt(videoIndex, video, Video.State.ERROR),
                )
                return false
            }
        }

        _hosterState.updateAt(
            hosterIndex,
            selectedHosterState.getChangedAt(videoIndex, resolvedVideo, Video.State.READY),
        )

        _currentVideo.update { _ -> resolvedVideo }
        if (hasLoadedTracks.value) {
            clearTracks()
        }

        qualityIndex = Pair(hosterIndex, videoIndex)

        // ANZ -->
        viewModelScope.launchIO {
            loadThumbnails(resolvedVideo, source)
        }
        // ANZ <--

        // ANK --> Playback resumed, so drop any postponed selection
        hasPendingVideoFallback.set(false)
        // ANK <--

        eventChannel.send(Event.SetVideo(resolvedVideo))
        return true
    }

    fun onVideoClicked(hosterIndex: Int, videoIndex: Int) {
        // ANZ -->
        setDefaultStreamSelector(hosterIndex, videoIndex)
        // ANZ <--
        val hosterState = _hosterState.value[hosterIndex] as? HosterState.Ready
        val video = hosterState?.videoList
            ?.getOrNull(videoIndex)
            ?: return // Shouldn't happen, but just in case™

        val videoState = hosterState.videoState
            .getOrNull(videoIndex)
            ?: return

        if (videoState == Video.State.ERROR) {
            return
        }

        viewModelScope.launchIO {
            val success = loadVideo(currentSource.value, video, hosterIndex, videoIndex)
            if (success) {
                if (sheetShown.value == Sheets.QualityTracks) {
                    dismissSheet()
                }
            }
        }
    }

    fun onHosterClicked(index: Int) {
        when (hosterState.value[index]) {
            is HosterState.Ready -> {
                _hosterExpandedList.updateAt(index, !_hosterExpandedList.value[index])
            }
            is HosterState.Idle -> {
                val hosterName = hosterList.value[index].hosterName
                _hosterState.updateAt(index, HosterState.Loading(hosterName))

                viewModelScope.launchIO {
                    val hosterState = EpisodeLoader.loadHosterVideos(
                        source = currentSource.value!!,
                        hoster = hosterList.value[index],
                        // ANZ -->
                        force = true,
                        // ANZ <--
                    )
                    _hosterState.updateAt(index, hosterState)

                    // ANK --> A postponed selection may be waiting on this hoster
                    retryPendingVideoFallback(currentSource.value)
                    // ANK <--
                }
            }
            is HosterState.Loading, is HosterState.Error -> {}
        }
    }

    private fun <T> MutableStateFlow<List<T>>.updateAt(index: Int, newValue: T) {
        this.update { values ->
            values.toMutableList().apply {
                this[index] = newValue
            }
        }
    }

    data class EpisodeLoadResult(
        val hosterList: List<Hoster>?,
        val episodeTitle: String,
        val source: AnimeSource,
    )

    suspend fun loadEpisode(episodeId: Long?): EpisodeLoadResult? {
        val anime = anime ?: return null
        val source = sourceManager.getOrStub(anime.source)

        val chosenEpisode = currentPlaylist.value.firstOrNull { ep -> ep.id == episodeId } ?: return null

        // ANZ -->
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
        // ANZ <--

        _currentEpisode.update { _ -> chosenEpisode }
        // ANZ -->
        hasTriggeredWatching = false
        // ANZ <--
        updateEpisode(chosenEpisode)
        // ANZ -->
        _hasPreviousEpisode.update { _ -> getCurrentEpisodeIndex() != 0 }
        _hasNextEpisode.update { _ -> getCurrentEpisodeIndex() != currentPlaylist.value.size - 1 }
        // ANZ <--

        return withIOContext {
            try {
                val currentEpisode =
                    currentEpisode.value
                        ?: throw ExceptionWithStringResource("No episode loaded", MR.strings.no_episode_loaded)
                // ANZ -->
                currentHosterList = if (matchedPreload != null) {
                    logcat { "Preload: Reusing preloaded hoster list for episode=${currentEpisode.name}" }
                    matchedPreload.hosterList
                } else {
                    EpisodeLoader.getHosters(
                        currentEpisode.toDomainEpisode()!!,
                        anime,
                        source,
                    )
                }
                // ANZ <--

                this@PlayerViewModel.episodeId = currentEpisode.id!!
            } catch (e: Exception) {
                // ANZ -->
                if (e is CancellationException) throw e
                // ANZ <--
                logcat(LogPriority.ERROR, e) { e.message ?: "Error getting links" }
            }

            EpisodeLoadResult(
                hosterList = currentHosterList,
                episodeTitle = anime.title + " - " + chosenEpisode.name,
                source = source,
            )
        }
    }

    /**
     * Called every time a second is reached in the player. Used to mark the flag of episode being
     * seen, update tracking services, enqueue downloaded episode deletion and download next episode.
     */
    fun onSecondReached(position: Long) {
        if (isLoadingEpisode.value) return
        val currentEp = currentEpisode.value ?: return
        if (episodeId == -1L) return
        val dur = duration.value ?: return
        if (dur == 0) return

        // Set netflix-style timeout
        netflixTimeout.value?.let {
            if (it > 0) {
                netflixTimeout.value = it - 1
            } else {
                onSkipIntro()
            }
        }

        val seconds = position * 1000L
        val totalSeconds = dur * 1000L
        currentEp.total_seconds = totalSeconds

        episodePosition = seconds

        // ANZ -->
        if (
            position > 15L &&
            !hasTriggeredWatching &&
            !incognitoMode &&
            trackPreferences.localTrackerEnabled().get() &&
            trackPreferences.autoTrackWhenWatching().get()
        ) { // ANZ
            hasTriggeredWatching = true
            val anime = currentAnime.value
            if (anime != null) {
                viewModelScope.launchNonCancellable {
                    trackEpisode.trackStatus(Injekt.get<Application>(), anime.id, eu.kanade.tachiyomi.data.track.local.LocalTracker.WATCHING)
                }
            }
        }
        val nowMs = SystemClock.elapsedRealtime()
        // ANZ <--

        // ANK -->
        if (!incognitoMode) {
            // Save last second seen and mark as seen if needed
            val wasAlreadySeen = currentEp.seen
            currentEp.last_second_seen = seconds

            val progress = playerPreferences.progressPreference().get()
            val newlyCompleted = !wasAlreadySeen && seconds >= totalSeconds * progress
            if (newlyCompleted) {
                updateEpisodeProgressOnComplete(currentEp)

                // SY -->
                // Check if syncing is enabled for episode seen:
                if (syncPreferences.isSyncEnabled() && syncPreferences.getSyncTriggerOptions().syncOnEpisodeSeen) {
                    SyncDataJob.startNow(Injekt.get<Application>())
                }
                // SY <--
            }
            // ANK <--

            // ANZ -->
            if (newlyCompleted || seconds == 0L || nowMs - lastProgressSaveMs >= PROGRESS_SAVE_INTERVAL_MS) {
                saveWatchingProgress(currentEp)
            }
            // ANZ <--

            // SY -->
            // Check if syncing is enabled for episode open:
            if (
                currentEp.last_second_seen == 0L &&
                syncPreferences.isSyncEnabled() &&
                syncPreferences.getSyncTriggerOptions().syncOnEpisodeOpen
            ) {
                SyncDataJob.startNow(Injekt.get<Application>())
            }
            // SY <--
        }

        val inDownloadRange = seconds.toDouble() / totalSeconds > 0.35
        // ANZ -->
        if (inDownloadRange && nowMs - lastDownloadCheckMs >= DOWNLOAD_CHECK_INTERVAL_MS) {
            lastDownloadCheckMs = nowMs
            downloadNextEpisodes()
        }

        handleNextEpisodePreloadTick(
            progress = seconds.toDouble() / totalSeconds,
            remainingSeconds = (totalSeconds - seconds) / 1000.0,
        )
        // ANZ <--
    }

    // ANZ -->
    private val _nextEpisodeState = MutableStateFlow(PreloadState.None)
    val nextEpisodeState = _nextEpisodeState.asStateFlow()

    private var metadataOnlyPreload: PreloadedEpisodeData? = null
    private var pendingPreloadForReplace: PreloadedEpisodeData? = null
    private var preloadJob: Job? = null
    private var prefetchedEpisodeId: Long? = null
    private var lastPreloadFailAtMs: Long = 0L

    private var playlistNextFailedRecoveryUsed: Boolean = false
    private var pendingPostTransitionSwitching: EpisodeHandoff.Switching? = null

    private var preloadHttpServer: HttpServer? = null
    private var activePreloadHttpServer: HttpServer? = null

    private fun stopPreloadHttpServer() {
        val server = preloadHttpServer
        preloadHttpServer = null
        if (server != null) {
            viewModelScope.launchIO {
                runCatching { server.stop() }
            }
        }
    }

    fun stopActivePreloadHttpServer() {
        val server = activePreloadHttpServer
        activePreloadHttpServer = null
        if (server != null) {
            viewModelScope.launchIO {
                runCatching { server.stop() }
            }
        }
    }

    private fun isMpvActive(): Boolean = !isMpvClosed.get() && mpv.isInitialized

    private fun safeMpvCommand(vararg args: String) {
        if (isMpvActive()) {
            runCatching { mpv.command(*args) }
        }
    }

    private fun safeMpvCommandNode(vararg args: String): MPVNode? {
        if (!isMpvActive()) return null
        return runCatching { mpv.commandNode(*args) }.getOrNull()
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
        val job = viewModelScope.launch {
            withTimeoutOrNull(HANDOFF_SETTLE_MAX_MS) {
                combine(coreIdle, seeking, pausedForCache) { idle, isSeek, pfc ->
                    idle == false && isSeek == false && pfc == false
                }.first { it }
            }
            _isHandoffSettling.value = false
        }
        handoffSettleJob.getAndSet(job)?.cancel()
    }

    private fun clearHandoffSettleWindow() {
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
            safeMpvCommand("playlist-clear")
        }
    }

    fun consumePreparedHandoffFileLoaded(): Boolean {
        val switching = _handoffState.value as? EpisodeHandoff.Switching
        if (switching != null) {
            commitSwitchingEpisode(switching)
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
        commitSwitchingEpisode(switching)
        return true
    }

    fun onMpvPlaybackRestart() {
        val switching = (_handoffState.value as? EpisodeHandoff.Switching)
            ?: pendingPostTransitionSwitching
            ?: return
        commitSwitchingEpisode(switching)
        pendingPreparedFileLoadedEntryId.set(null)
        startHandoffSettleWindow()
        _handoffState.value = EpisodeHandoff.Idle
        pendingPostTransitionSwitching = null
        if (!hasLoadedTracks.value) {
            viewModelScope.launchIO {
                ensureTracksLoadedIfNeeded()
            }
        }
        // ANZ -->
        // Clear loading flag and stale global start only after the new episode actually restarts
        // so late time-pos ticks from the outgoing episode cannot overwrite the new episode's progress.
        updateIsLoadingEpisode(false)
        if (isMpvActive()) {
            runCatching { mpv.setPropertyString("start", "0") }
        }
        // ANZ <--
        runPostTransitionWork(switching)
    }

    private fun commitSwitchingEpisode(switching: EpisodeHandoff.Switching) {
        if (this.episodeId == switching.episodeId && _currentVideo.value == switching.preload.video) {
            return
        }
        val preload = switching.preload
        val chosenEpisode = switching.targetEpisode
        val source = switching.source

        stopActivePreloadHttpServer()
        activePreloadHttpServer = preloadHttpServer
        preloadHttpServer = null

        // ANZ -->
        // Keep isLoadingEpisode true until onMpvPlaybackRestart() so outgoing time-pos ticks
        // between START_FILE and PLAYBACK_RESTART cannot corrupt the new episode's saved position.
        updateIsLoadingHosters(false)
        cancelHosterVideoLinksJob()
        isLoading.update { _ -> false }
        setIsStopped(false)
        // keep-open=always sets pause=yes on eof-reached; resume playback for the new episode
        unpause()

        val preservePos = playerPreferences.preserveWatchingPosition().get()
        episodePosition = if (chosenEpisode.seen && !preservePos) 0L else chosenEpisode.last_second_seen
        // ANZ <--

        _currentEpisode.update { _ -> chosenEpisode }
        hasTriggeredWatching = false
        updateEpisode(chosenEpisode)
        _hasPreviousEpisode.update { _ -> getCurrentEpisodeIndex() != 0 }
        _hasNextEpisode.update { _ -> getCurrentEpisodeIndex() != currentPlaylist.value.size - 1 }

        currentHosterList = preload.hosterList
        _hosterList.update { _ -> preload.hosterList }
        _hosterExpandedList.update { _ -> List(preload.hosterList.size) { true } }
        preload.hosterStates?.let { states ->
            _hosterState.update { _ -> states }
        }
        if (preload.hosterIndex >= 0 && preload.videoIndex >= 0) {
            _selectedHosterVideoIndex.update { _ -> Pair(preload.hosterIndex, preload.videoIndex) }
            qualityIndex = Pair(preload.hosterIndex, preload.videoIndex)
        }
        _currentVideo.update { _ -> preload.video }
        this.episodeId = switching.episodeId

        // ANZ -->
        // Reset track state so the incoming episode follows the same onTracksLoaded() contract
        // as normal loadFile() without selecting against a stale outgoing track-list at START_FILE.
        // Heavy background work (thumbnails, remaining hosters) is deferred until playback
        // restarts after the transition completes; unselected external tracks stay lazy on tap.
        clearTracks()
        pendingPostTransitionSwitching = switching
        // ANZ <--
    }

    // ANZ -->
    private fun runPostTransitionWork(switching: EpisodeHandoff.Switching) {
        val preload = switching.preload
        val source = switching.source
        val video = preload.video

        if (video != null) {
            viewModelScope.launchIO {
                loadThumbnails(video, source)
            }
        }

        val states = preload.hosterStates
        val pendingIndices = if (states != null && states.size == preload.hosterList.size) {
            states.indices.filter { states[it] is HosterState.Loading }
        } else {
            emptyList()
        }
        if (source != null && pendingIndices.isNotEmpty()) {
            getHosterVideoLinksJob = viewModelScope.launchIO {
                coroutineScope {
                    pendingIndices.map { hosterIdx ->
                        async {
                            val hosterState = EpisodeLoader.loadHosterVideos(source, preload.hosterList[hosterIdx])
                            _hosterState.updateAt(hosterIdx, hosterState)
                        }
                    }.awaitAll()
                }
            }
        }
    }
    // ANZ <--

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
        safeMpvCommand("playlist-clear")
        logcat(LogPriority.WARN) {
            "Preload: playlist-next failed (entryId=$playlistEntryId); recovering via fresh replace for episode=$failedEpisodeId"
        }
        viewModelScope.launch {
            eventChannel.send(Event.ChangeEpisode(episodeId = failedEpisodeId, autoPlay = true))
        }
        return true
    }

    fun tryPlaylistNextHandoff(targetEpisodeId: Long?): Boolean {
        if (targetEpisodeId == null) return false
        val ready = _handoffState.value as? EpisodeHandoff.Ready ?: return false
        if (ready.episodeId != targetEpisodeId || ready.preload.video == null) {
            return false
        }

        val anime = currentAnime.value ?: return false
        val chosenEpisode = currentPlaylist.value.firstOrNull { it.id == targetEpisodeId } ?: return false
        if (!isMpvActive()) return false

        // Persist outgoing episode's final watch progress before switching
        saveCurrentEpisodeWatchingProgress()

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
            source = currentSource.value,
            startedAtMs = SystemClock.elapsedRealtime(),
        )

        logcat {
            "Preload: Instant playlist-next handoff to episode=${chosenEpisode.name} (${anime.title}, entryId=${ready.playlistEntryId})"
        }
        safeMpvCommand("playlist-next")
        return true
    }

    private fun handleNextEpisodePreloadTick(progress: Double, remainingSeconds: Double) {
        if (!playerPreferences.preloadNextEpisode().get()) return

        val isWithinLeadWindow = progress > PRELOAD_LEAD_PROGRESS || remainingSeconds <= PRELOAD_LEAD_SECONDS
        if (!isWithinLeadWindow || !isMpvActive() || mpv.getPropertyBoolean("pause") == true) return

        val nextEpisodeId = getAdjacentEpisodeId(previous = false)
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
        val anime = currentAnime.value ?: return
        val nextEpisode = currentPlaylist.value.firstOrNull { it.id == nextEpisodeId } ?: return
        val source = sourceManager.getOrStub(anime.source)

        prefetchedEpisodeId = nextEpisodeId
        _handoffState.value = EpisodeHandoff.Preparing(nextEpisodeId)
        _nextEpisodeState.value = PreloadState.MetadataLoading

        preloadJob = viewModelScope.launchIO {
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

                    // Resolve hosters sequentially (preferred/active hoster first) and stop once a playable
                    // video is found so Cloudflare-protected extensions don't burst concurrent WebView fetches.
                    val activeHosterName = currentHosterList
                        ?.getOrNull(selectedHosterVideoIndex.value.first)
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
                            startSeconds = startMs / MS_PER_SECOND,
                            sid = "auto",
                            aid = "auto",
                            alang = trackSelect.toMpvLangCodes(audioPreferences.preferredAudioLanguages().get()),
                            slang = trackSelect.toMpvLangCodes(subtitlePreferences.preferredSubLanguages().get()),
                            preferredSubtitleUrl = preferredExternalSub?.data?.url,
                            preferredAudioUrl = preferredExternalAudio?.data?.url,
                        )
                        val resultNode = safeMpvCommandNode("loadfile", resolvedUrl, "append", "-1", appendOptions)
                        playlistEntryId = resultNode?.get("playlist_entry_id")?.asInt()?.takeIf { it > 0L }
                        logcat {
                            "Preload: Appended next episode to mpv prefetch playlist (entryId=$playlistEntryId, start=${startMs / MS_PER_SECOND}s)"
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
    // ANZ <--

    private fun updateEpisodeProgressOnComplete(currentEp: Episode) {
        currentEp.seen = true
        updateTrackEpisodeSeen(currentEp)
        deleteEpisodeIfNeeded(currentEp)

        // ANZ -->
        val markDuplicateAsSeen = libraryPreferences.markDuplicateSeenEpisodeAsSeen().get()
            .contains(LibraryPreferences.MARK_DUPLICATE_EPISODE_SEEN_EXISTING)
        if (!markDuplicateAsSeen) return

        val anime = currentAnime.value ?: return
        viewModelScope.launchNonCancellable {
            val duplicateUnseenEpisodes = getEpisodesByAnimeId.await(anime.id)
                .mapNotNull { episode ->
                    if (
                        !episode.seen &&
                        episode.isRecognizedNumber &&
                        episode.episodeNumber.toFloat() == currentEp.episode_number
                    ) {
                        EpisodeUpdate(id = episode.id, seen = true)
                    } else {
                        null
                    }
                }
            if (duplicateUnseenEpisodes.isNotEmpty()) {
                updateEpisode.awaitAll(duplicateUnseenEpisodes)
            }
        }
        // ANZ <--
    }

    private fun downloadNextEpisodes() {
        if (downloadAheadAmount == 0) return
        val anime = currentAnime.value ?: return

        // Only download ahead if current + next episode is already downloaded too to avoid jank
        val currentIdx = getCurrentEpisodeIndex()
        val playlist = currentPlaylist.value
        if (currentIdx !in 0 until playlist.lastIndex) return
        val currentEpisode = currentEpisode.value ?: return

        val nextEpisode = playlist[currentIdx + 1]

        // ANZ -->
        viewModelScope.launchIO {
            val episodesAreDownloaded =
                EpisodeLoader.isDownload(currentEpisode.toDomainEpisode()!!, anime) &&
                    EpisodeLoader.isDownload(nextEpisode.toDomainEpisode()!!, anime)
            if (!episodesAreDownloaded) {
                return@launchIO
            }
            val episodesToDownload = getNextEpisodes.await(anime.id, nextEpisode.id!!)
                .take(downloadAheadAmount)
                .filterNot { EpisodeLoader.isDownload(it, anime) }
            downloadManager.downloadEpisodes(anime, episodesToDownload)
        }
        // ANZ <--
    }

    /**
     * Determines if deleting option is enabled and nth to last episode actually exists.
     * If both conditions are satisfied enqueues episode for delete.
     *
     * This deletes chapters from reading list (filtered, unduplicated if any set).
     *
     * @param chosenEpisode current episode, which is going to be marked as seen.
     */
    private fun deleteEpisodeIfNeeded(chosenEpisode: Episode) {
        // Determine which episode should be deleted and enqueue
        val currentEpisodePosition = currentPlaylist.value.indexOf(chosenEpisode)
        val removeAfterSeenSlots = downloadPreferences.removeAfterReadSlots().get()
        val episodeToDelete = currentPlaylist.value.getOrNull(
            currentEpisodePosition - removeAfterSeenSlots,
        )
        // If episode is completely seen no need to download it
        episodeToDownload = null

        // Check if deleting option is enabled and episode exists
        if (removeAfterSeenSlots != -1 && episodeToDelete != null) {
            enqueueDeleteSeenEpisodes(episodeToDelete)
        }
    }

    // KMK -->
    /**
     * Deletes duplicate chapters when `removeAfterReadSlots` = "Last read chapter" (0).
     *
     * Ignore the case where `removeAfterReadSlots` > 0 while `skipDupe` = true as we don't know
     * where the chapters to be deleted are in the filtered [filterEpisodeList].
     *
     * For the case where `skipDupe` = false, chapters at should be deleted normally by [deleteEpisodeIfNeeded]
     * based on the `removeAfterReadSlots` offset while the user is reading sequentially.
     */
    private fun deleteDupChapterIfNeeded(chosenEpisode: Episode) {
        val removeAfterSeenSlots = downloadPreferences.removeAfterReadSlots().get()
        if (removeAfterSeenSlots != 0) return
        enqueueDeleteSeenEpisodes(chosenEpisode)
    }
    // KMK <--

    fun saveCurrentEpisodeWatchingProgress() {
        currentEpisode.value?.let { saveWatchingProgress(it) }
    }

    /**
     * Called when episode is changed in player or when activity is paused.
     */
    private fun saveWatchingProgress(episode: Episode) {
        // ANZ -->
        lastProgressSaveMs = SystemClock.elapsedRealtime()
        // ANZ <--
        viewModelScope.launchNonCancellable {
            saveEpisodeProgress(episode)
            saveEpisodeHistory(episode)
        }
    }

    /**
     * Saves this [episode] progress (last second seen and whether it's seen).
     * If incognito mode isn't on
     */
    private suspend fun saveEpisodeProgress(episode: Episode) {
        if (!incognitoMode) {
            updateEpisode.await(
                EpisodeUpdate(
                    id = episode.id!!,
                    seen = episode.seen,
                    bookmark = episode.bookmark,
                    fillermark = episode.fillermark,
                    lastSecondSeen = episode.last_second_seen,
                    totalSeconds = episode.total_seconds,
                ),
            )
        }
    }

    /**
     * Saves this [episode] last seen history if incognito mode isn't on.
     */
    private suspend fun saveEpisodeHistory(episode: Episode) {
        if (!incognitoMode) {
            val episodeId = episode.id!!
            val seenAt = Date()
            upsertHistory.await(
                HistoryUpdate(episodeId, seenAt, 0),
            )
        }
    }

    /**
     * Bookmarks the currently active episode.
     */
    fun bookmarkEpisode(episodeId: Long?, bookmarked: Boolean) {
        viewModelScope.launchNonCancellable {
            updateEpisode.await(
                EpisodeUpdate(
                    id = episodeId!!,
                    bookmark = bookmarked,
                ),
            )
        }
    }

    /**
     * Fillermarks the currently active episode.
     */
    fun fillermarkEpisode(episodeId: Long?, fillermarked: Boolean) {
        viewModelScope.launchNonCancellable {
            updateEpisode.await(
                EpisodeUpdate(
                    id = episodeId!!,
                    fillermark = fillermarked,
                ),
            )
        }
    }

    fun takeScreenshot(cachePath: String, showSubtitles: Boolean): InputStream? {
        val filename = cachePath + "/${System.currentTimeMillis()}_mpv_screenshot_tmp.png"
        val subtitleFlag = if (showSubtitles) "subtitles" else "video"

        mpv.command("screenshot-to-file", filename, subtitleFlag)
        val tempFile = File(filename).takeIf { it.exists() } ?: return null
        val newFile = File("$cachePath/mpv_screenshot.png")

        newFile.delete()
        tempFile.renameTo(newFile)
        return newFile.takeIf { it.exists() }?.inputStream()
    }

    /**
     * Saves the screenshot on the pictures directory and notifies the UI of the result.
     * There's also a notification to allow sharing the image somewhere else or deleting it.
     */
    fun saveImage(imageStream: () -> InputStream, timePos: Int?) {
        val anime = anime ?: return

        val context = Injekt.get<Application>()
        val notifier = SaveImageNotifier(context)
        notifier.onClear()

        val seconds = timePos?.let { Utils.prettyTime(it) } ?: return
        val filename = generateFilename(anime, seconds) ?: return

        // Pictures directory.
        val relativePath = if (playerPreferences.folderPerAnime().get()) {
            DiskUtil.buildValidFilename(anime.title)
        } else {
            ""
        }

        // Copy file in background.
        viewModelScope.launchNonCancellable {
            try {
                val uri = imageSaver.save(
                    image = Image.Page(
                        inputStream = imageStream,
                        name = filename,
                        location = Location.Pictures.create(relativePath),
                    ),
                )
                notifier.onComplete(uri)
                eventChannel.send(Event.SavedImage(SaveImageResult.Success(uri)))
            } catch (e: Throwable) {
                notifier.onError(e.message)
                eventChannel.send(Event.SavedImage(SaveImageResult.Error(e)))
            }
        }
    }

    /**
     * Shares the screenshot and notifies the UI with the path of the file to share.
     * The image must be first copied to the internal partition because there are many possible
     * formats it can come from, like a zipped chapter, in which case it's not possible to directly
     * get a path to the file, and it has to be decompressed somewhere first. Only the last shared
     * image will be kept so it won't be taking lots of internal disk space.
     */
    fun shareImage(imageStream: () -> InputStream, timePos: Int?) {
        val anime = anime ?: return

        val context = Injekt.get<Application>()
        val destDir = context.cacheImageDir

        val seconds = timePos?.let { Utils.prettyTime(it) } ?: return
        val filename = generateFilename(anime, seconds) ?: return

        try {
            viewModelScope.launchIO {
                destDir.deleteRecursively()
                val uri = imageSaver.save(
                    image = Image.Page(
                        inputStream = imageStream,
                        name = filename,
                        location = Location.Cache,
                    ),
                )
                eventChannel.send(Event.ShareImage(uri, seconds))
            }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e)
        }
    }

    /**
     * Sets the screenshot as art and notifies the UI of the result.
     */
    fun setAsCover(imageStream: () -> InputStream) {
        val anime = currentAnime.value ?: return

        viewModelScope.launchNonCancellable {
            val result = try {
                anime.editCover(Injekt.get(), imageStream())
                if (anime.isLocal() || anime.favorite) {
                    SetAsCover.Success
                } else {
                    SetAsCover.AddToLibraryFirst
                }
            } catch (e: Exception) {
                SetAsCover.Error
            }
            eventChannel.send(Event.SetCoverResult(result, ArtType.Cover))
        }
    }

    /**
     * Results of the save image feature.
     */
    sealed class SaveImageResult {
        class Success(val uri: Uri) : SaveImageResult()
        class Error(val error: Throwable) : SaveImageResult()
    }

    private fun updateTrackEpisodeSeen(episode: Episode) {
        if (incognitoMode) return
        if (!trackPreferences.autoUpdateTrack().get()) return

        val anime = currentAnime.value ?: return
        val context = Injekt.get<Application>()

        viewModelScope.launchNonCancellable {
            trackEpisode.await(context, anime.id, episode.episode_number.toDouble())
        }
    }

    /**
     * Enqueues this [episode] to be deleted when [deletePendingEpisodes] is called. The download
     * manager handles persisting it across process deaths.
     */
    private fun enqueueDeleteSeenEpisodes(episode: Episode) {
        if (!episode.seen) return
        val anime = anime ?: return
        viewModelScope.launchNonCancellable {
            downloadManager.enqueueEpisodesToDelete(listOf(episode.toDomainEpisode()!!), anime)
        }
    }

    /**
     * Deletes all the pending episodes. This operation will run in a background thread and errors
     * are ignored.
     */
    fun deletePendingEpisodes() {
        viewModelScope.launchNonCancellable {
            downloadManager.deletePendingEpisodes()
        }
    }

    /**
     * Returns the skipIntroLength used by this anime or the default one.
     */
    private fun getAnimeSkipIntroLength(): Int {
        val default = gesturePreferences.defaultIntroLength().get()
        val anime = anime ?: return default
        val skipIntroLength = anime.skipIntroLength
        val skipIntroDisable = anime.skipIntroDisable
        return when {
            skipIntroDisable -> 0
            skipIntroLength <= 0 -> default
            else -> anime.skipIntroLength
        }
    }

    /**
     * Updates the skipIntroLength for the open anime.
     */
    fun setAnimeSkipIntroLength(skipIntroLength: Long) {
        val anime = anime ?: return
        if (!anime.favorite) return
        // Skip unnecessary database operation
        if (skipIntroLength == getAnimeSkipIntroLength().toLong()) return
        viewModelScope.launchIO {
            setAnimeViewerFlags.awaitSetSkipIntroLength(anime.id, skipIntroLength)
            // ANZ -->
            // Re-attach the edit overlay, otherwise this refresh reverts the title to the original.
            _currentAnime.update { _ -> getAnimeWithEdits(anime.id) }
            // ANZ <--
        }
    }

    /**
     * Generate a filename for the given [anime] and [timePos]
     */
    private fun generateFilename(
        anime: Anime,
        timePos: String,
    ): String? {
        val episode = currentEpisode.value ?: return null
        val filenameSuffix = " - $timePos"
        return DiskUtil.buildValidFilename(
            "${anime.title} - ${episode.name}".takeBytes(
                DiskUtil.MAX_FILE_NAME_BYTES - filenameSuffix.byteSize(),
            ),
        ) + filenameSuffix
    }

    /**
     * Returns the response of the AniSkipApi for this episode.
     * just works if tracking is enabled.
     */
    suspend fun aniSkipResponse(playerDuration: Int?): List<TimeStamp>? {
        val animeId = anime?.id ?: return null
        val trackerManager = Injekt.get<TrackerManager>()
        var malId: Long?
        val episodeNumber = currentEpisode.value?.episode_number?.toInt() ?: return null
        if (getTracks.await(animeId).isEmpty()) {
            logcat { "AniSkip: No tracks found for anime $animeId" }
            return null
        }

        getTracks.await(animeId).forEach { track ->
            val tracker = trackerManager.get(track.trackerId)
            malId = when (tracker) {
                is MyAnimeList -> track.remoteId
                is Anilist -> AniSkipApi().getMalIdFromAL(track.remoteId)
                else -> null
            }
            val duration = playerDuration ?: return null
            return malId?.let {
                AniSkipApi().getResult(it.toInt(), episodeNumber, duration.toLong())
            }
        }
        return null
    }

    val introSkipEnabled = playerPreferences.enableSkipIntro().get()
    private val autoSkip = playerPreferences.autoSkipIntro().get()
    private val netflixStyle = playerPreferences.enableNetflixStyleIntroSkip().get()

    private val defaultWaitingTime = playerPreferences.waitingTimeIntroSkip().get()

    fun onChapterChanged(chapterIndex: Int?) {
        if (chapterIndex == null) return
        if (!introSkipEnabled) return

        val chapterList = (mpv.getPropertyNode("chapter-list")?.toObject<List<ChapterNode>>(json) ?: emptyList())
        val chapter = chapterList.getOrNull(chapterIndex) ?: return
        val chapterType = chapter.chapterType

        if (chapterType == ChapterType.Other) {
            _skipIntroText.update { _ -> null }
            netflixTimeout.update { _ -> null }
        } else {
            if (netflixStyle) {
                // show a toast with the seconds before the skip
                eventChannel.trySend(
                    Event.ShowToastString(
                        "Skip Intro: ${context.applicationContext.stringResource(
                            MR.strings.player_aniskip_dontskip_toast,
                            chapter.chapterTitle,
                            defaultWaitingTime,
                        )}",
                    ),
                )
                _skipIntroText.update { _ ->
                    context.applicationContext.stringResource(MR.strings.player_aniskip_dontskip)
                }
                netflixTimeout.update { _ -> defaultWaitingTime }
            } else if (autoSkip) {
                skipIntro(chapter.chapterTitle)
            } else {
                updateSkipIntroButton(chapterType)
            }
        }
    }

    private fun skipIntro(chapterName: String) {
        mpv.command("add", "chapter", "1")
        showSeekText(true, context.applicationContext.stringResource(MR.strings.player_intro_skipped, chapterName))
    }

    private fun updateSkipIntroButton(chapterType: ChapterType) {
        val skipButtonString = chapterType.getStringRes()

        _skipIntroText.update { _ ->
            skipButtonString?.let {
                context.applicationContext.stringResource(
                    MR.strings.player_skip_action,
                    context.applicationContext.stringResource(skipButtonString),
                )
            }
        }
    }

    fun onSkipIntro() {
        val chapterIndex = mpv.getPropertyInt("chapter") ?: return
        val chapterList = (mpv.getPropertyNode("chapter-list")?.toObject<List<ChapterNode>>(json) ?: emptyList())
        val chapter = chapterList.getOrNull(chapterIndex) ?: return

        if ((netflixTimeout.value ?: 0) > 0 && netflixStyle) {
            netflixTimeout.update { _ -> null }
            updateSkipIntroButton(chapter.chapterType)
            return
        }

        netflixTimeout.update { _ -> null }
        skipIntro(chapter.chapterTitle)
    }

    fun setPrimaryCustomButtonTitle(button: CustomButton) {
        _primaryButtonTitle.update { _ -> button.name }
    }

    sealed class Event {
        data class SetCoverResult(val result: SetAsCover, val artType: ArtType) : Event()
        data class SavedImage(val result: SaveImageResult) : Event()
        data class ShareImage(val uri: Uri, val seconds: String) : Event()
        data class ShowToast(val stringResource: StringResource) : Event()
        data class ShowToastString(val string: String) : Event()
        data class ChangeEpisode(val episodeId: Long, val autoPlay: Boolean) : Event()
        data class SetVideo(val video: Video?) : Event()
        data class SetStatusBar(val show: Boolean) : Event()
        data class SetBrightness(val brightness: Float) : Event()
        // ANZ -->
        data class ChangeVideoAspect(val aspect: VideoAspect, val showUpdate: Boolean = true) : Event()
        // ANZ <--
        data object CycleRotations : Event()
        data object ToggleKeyboard : Event()
        data class SetKeyboard(val show: Boolean) : Event()
        // ANK -->
        data class SetVideoLoadError(val error: Throwable) : Event()
        // ANK <--
    }
    // ANZ -->
    fun setDefaultStreamSelector(hosterIndex: Int, videoIndex: Int) {
        val hoster = _hosterState.value.getOrNull(hosterIndex)
        val video = (hoster as? HosterState.Ready)
            ?.videoList
            ?.getOrNull(videoIndex)
            ?: return
        val currentComposite = getEffectiveDefaultStreamSelector()
        val newComposite = DefaultStreamSelector.updateCompositeSelector(
            currentComposite,
            hoster.name,
            DefaultStreamSelector.selectorFor(video, hoster.name)
        )
        DefaultStreamPreferenceStore(playerPreferences).setSelector(
            animeId = currentAnime.value?.id,
            selector = newComposite,
        )
    }

    fun getEffectiveDefaultStreamSelector(): String {
        return DefaultStreamPreferenceStore(playerPreferences).getEffectiveSelector(currentAnime.value?.id)
    }

    // ANZ -->
    fun updateDecoder(decoder: Decoder) {
        _manualDecoder.update { decoder }
        mpv.setPropertyString("hwdec", decoder.value)
    }

    fun getDecoder() {
        val active = mpv.getPropertyString("hwdec-current") ?: "no"
        _manualDecoder.update { getDecoderFromValue(active) }
    }
    // ANZ <--

    fun updateReadAhead(value: Long) {
        val floatVal = value.toFloat()
        if (readAhead.value != floatVal) {
            readAhead.update { floatVal }
        }
    }

    // ANZ -->
    fun updateIsSeeking(value: Boolean) {
        isSeekingUI.update { value }
        if (!value) {
            thumbnailFetchJob?.cancel()
            _thumbnailImage.update { null }
        }
    }

    fun updateSeekPos(value: Float) {
        seekPosition.update { value }
        fetchThumbnailTile(value)
    }
    // ANZ <--

    fun selectChapter(index: Int) {
        mpv.command("set", "chapter", index.toString())
    }

    fun setVideoZoom(zoom: Float) {
        videoZoom.value = zoom
        mpv.setPropertyDouble("video-zoom", zoom.toDouble())
    }

    fun setVideoPan(x: Float, y: Float) {
        videoPanX.value = x
        videoPanY.value = y
        mpv.setPropertyDouble("video-pan-x", x.toDouble())
        mpv.setPropertyDouble("video-pan-y", y.toDouble())
    }

    fun resetVideoZoomAndPan() {
        setVideoZoom(0f)
        setVideoPan(0f, 0f)
    }

    fun setCustomVideoAspect(ratio: Double, label: String) {
        _videoAspectOverride.value = ratio
        mpv.setPropertyDouble("panscan", 0.0)
        mpv.setPropertyDouble("video-aspect-override", ratio)
        playerPreferences.aspectState().set(VideoAspect.Fit)
        playerPreferences.lastAspectRatio().set(ratio.toFloat())
        val currentAnimeId = currentAnime.value?.id ?: -1L
        playerPreferences.lastAspectRatioAnimeId().set(currentAnimeId)

        playerUpdate.update {
            if (ratio == -1.0) {
                PlayerUpdates.ShowTextResource(MR.strings.video_fit_screen)
            } else {
                PlayerUpdates.ShowText(label)
            }
        }
    }

    // ANZ -->
    /**
     * Re-applies the aspect ratio the user last chose for this session/anime.
     *
     * This is the single entry point for "make mpv match the stored aspect intent" and must be
     * called whenever the video params become known, a file finishes loading, playback restarts,
     * or the configuration changes. Rotation previously reset `video-aspect-override` by calling
     * [changeVideoAspect] with the stored [VideoAspect], which wiped any custom ratio.
     */
    // ANZ <--
    fun restoreAspectRatio() {
        val aspect = playerPreferences.aspectState().get()
        val lastRatio = playerPreferences.lastAspectRatio().get().toDouble()
        val lastRatioAnimeId = playerPreferences.lastAspectRatioAnimeId().get()
        val rememberAspectRatio = playerPreferences.rememberAspectRatio().get()
        val currentAnimeId = currentAnime.value?.id ?: -1L

        if (aspect == VideoAspect.Stretch) {
            // ANZ -->
            changeVideoAspect(VideoAspect.Stretch, showUpdate = false)
            // ANZ <--
        } else if (lastRatio != -1.0 && (rememberAspectRatio || lastRatioAnimeId == currentAnimeId)) {
            _videoAspectOverride.value = lastRatio
            mpv.setPropertyDouble("panscan", 0.0)
            mpv.setPropertyDouble("video-aspect-override", lastRatio)
            playerPreferences.aspectState().set(VideoAspect.Fit)
        } else {
            // ANZ -->
            // Only drop the stored ratio once the playing anime is known: clearing it while
            // currentAnime is still unresolved would erase another anime's saved ratio.
            if (lastRatio != -1.0 && currentAnimeId != -1L) {
                playerPreferences.lastAspectRatio().set(-1f)
                playerPreferences.lastAspectRatioAnimeId().set(-1L)
            }
            _videoAspectOverride.value = -1.0
            // ANZ <--
            // ANZ -->
            changeVideoAspect(aspect, showUpdate = false)
            // ANZ <--
        }
    }

    fun setMPVVolume(volume: Int) {
        if (volume != currentMPVVolume.value) isVolumeSliderShown.update { true }
        currentMPVVolume.update { volume }
    }

    fun setPropertyDouble(property: String, value: Double) {
        mpv.setPropertyDouble(property, value)
    }

    fun ensureHosterExpanded(index: Int) {
        if (index in _hosterExpandedList.value.indices && !_hosterExpandedList.value[index]) {
            _hosterExpandedList.updateAt(index, true)
        }
    }

    fun handleMpvLogFailure(text: String) {
        if (text.startsWith(PlayerObserver.TRACK_LOAD_FAILURE)) {
            val url = text.removePrefix(PlayerObserver.TRACK_LOAD_FAILURE).substringBeforeLast(".")
            onTrackLoadedFailure(url)
        }
    }

    // ANZ -->
    suspend fun loadThumbnails(video: Video, source: AnimeSource?) {
        thumbnailFetchJob?.cancel()
        _thumbnailImage.update { null }
        thumbnailInfo.update { null }
        thumbnailTileCache.evictAll()
        if (source is AnimeHttpSource) {
            try {
                val thumbInfo = source.getVideoThumbnails(video)
                if (thumbInfo != null) {
                    thumbnailInfo.update {
                        ThumbnailInfo(
                            tileInfo = thumbInfo.tileInfo.sortedBy { it.timeMs },
                            imageTileUrls = thumbInfo.imageTileUrls,
                        )
                    }

                    // Preload first 2 tilemaps
                    thumbInfo.imageTileUrls.take(2).forEachIndexed { index, tileUrl ->
                        val bitmap = source.getImageTile(tileUrl)
                        if (bitmap != null) {
                            thumbnailTileCache.put(index, bitmap)
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Failed to fetch thumbnails" }
            }
        }
    }

    fun fetchThumbnailTile(pos: Float) {
        val thumbInfo = thumbnailInfo.value ?: return
        val posMs = (pos * 1000).toLong()
        val info = thumbInfo.tileInfo.lastOrNull { it.timeMs <= posMs } ?: thumbInfo.tileInfo.firstOrNull() ?: return
        val source = currentSource.value as? AnimeHttpSource ?: return

        val tileBitmap = thumbnailTileCache.get(info.imageIndex)
        if (tileBitmap != null) {
            thumbnailFetchJob?.cancel()
            thumbnailFetchJob = viewModelScope.launchIO {
                try {
                    val cropped = Bitmap.createBitmap(
                        tileBitmap,
                        info.x,
                        info.y,
                        info.width,
                        info.height,
                    )
                    _thumbnailImage.update { cropped.asImageBitmap() }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    logcat(LogPriority.ERROR, e) { "Failed to crop cached thumbnail" }
                }
            }
        } else {
            val tileUrl = thumbInfo.imageTileUrls.getOrNull(info.imageIndex) ?: return
            thumbnailFetchJob?.cancel()
            thumbnailFetchJob = viewModelScope.launchIO {
                delay(150)
                try {
                    val bitmap = source.getImageTile(tileUrl)
                    if (bitmap != null) {
                        thumbnailTileCache.put(info.imageIndex, bitmap)
                        val cropped = Bitmap.createBitmap(
                            bitmap,
                            info.x,
                            info.y,
                            info.width,
                            info.height,
                        )
                        _thumbnailImage.update { cropped.asImageBitmap() }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    logcat(LogPriority.ERROR, e) { "Failed to fetch thumbnail tile" }
                }
            }
        }
    }
    // ANZ <--

}

// ANZ -->
private const val PROGRESS_SAVE_INTERVAL_MS = 5_000L
private const val DOWNLOAD_CHECK_INTERVAL_MS = 10_000L
private const val MAX_CACHED_THUMBNAIL_TILES = 12
private const val PRELOAD_RETRY_BACKOFF_MS = 60_000L
private const val HANDOFF_SETTLE_MAX_MS = 1_000L
private const val PRELOAD_LEAD_PROGRESS = 0.75
private const val PRELOAD_LEAD_SECONDS = 180.0
private const val MS_PER_SECOND = 1000F
// ANZ <--

private val FONT_EXTENSION_REGEX = Regex($$""".*\.[ot]tf$""")

fun CustomButton.execute(mpv: MPV) {
    mpv.command("script-message", "call_button_$id")
}

fun CustomButton.executeLongPress(mpv: MPV) {
    mpv.command("script-message", "call_button_${id}_long")
}

fun Float.normalize(inMin: Float, inMax: Float, outMin: Float, outMax: Float): Float {
    return (this - inMin) * (outMax - outMin) / (inMax - inMin) + outMin
}
