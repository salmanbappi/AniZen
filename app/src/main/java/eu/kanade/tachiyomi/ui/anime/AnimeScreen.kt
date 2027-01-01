package eu.kanade.tachiyomi.ui.anime

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.net.toUri
import androidx.lifecycle.compose.LocalLifecycleOwner
// ANZ -->
import androidx.lifecycle.compose.LifecycleResumeEffect
// ANZ <--
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.core.util.ifSourcesLoaded
import eu.kanade.domain.anime.model.hasCustomCover
import eu.kanade.domain.connections.service.ConnectionsPreferences
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.anime.AnimeScreen
// ANZ -->
import eu.kanade.presentation.anime.comments.AnimeCommentsOverlay
import eu.kanade.presentation.anime.comments.AnimeCommentsOverlayActions
// ANZ <--
import eu.kanade.presentation.anime.DuplicateAnimeDialog
import eu.kanade.presentation.anime.EditCoverAction
import eu.kanade.presentation.anime.EpisodeOptionsDialogScreen
import eu.kanade.presentation.anime.EpisodeSettingsDialog
import eu.kanade.presentation.anime.components.AnimeCoverDialog
import eu.kanade.presentation.anime.components.ClearAnimeDialog
import eu.kanade.presentation.anime.components.DeleteEpisodesDialog
import eu.kanade.presentation.anime.components.ScanlatorFilterDialog
import eu.kanade.presentation.anime.components.SetIntervalDialog
import eu.kanade.presentation.category.components.ChangeCategoryDialog
import eu.kanade.presentation.components.NavigatorAdaptiveSheet
import eu.kanade.presentation.more.settings.screen.player.PlayerSettingsGesturesScreen.SkipIntroLengthDialog
import eu.kanade.presentation.util.AssistContentScreen
import eu.kanade.presentation.util.Screen
import eu.kanade.presentation.util.formatEpisodeNumber
import eu.kanade.presentation.util.isTabletUi
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.data.connections.discord.DiscordRPCService
// ANZ -->
import eu.kanade.tachiyomi.data.comments.CommentAuthStep
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.AnilistApi
import eu.kanade.tachiyomi.util.system.openInBrowser
// ANZ <--
import eu.kanade.tachiyomi.data.torrentServer.service.TorrentServerService
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.isLocalOrStub
import eu.kanade.tachiyomi.source.isSourceForTorrents
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.torrentServer.TorrentServerUtils
import eu.kanade.tachiyomi.ui.anime.AnimeCoverScreenModel
import eu.kanade.tachiyomi.ui.anime.merged.EditMergedSettingsDialog
import eu.kanade.tachiyomi.ui.anime.notes.AnimeNotesScreen
import eu.kanade.tachiyomi.ui.anime.track.TrackInfoDialogHomeScreen
import eu.kanade.tachiyomi.ui.browse.extension.details.SourcePreferencesScreen
import eu.kanade.tachiyomi.ui.browse.migration.search.MigrateDialog
import eu.kanade.tachiyomi.ui.browse.migration.search.MigrateDialogScreenModel
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreen
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.GlobalSearchScreen
import eu.kanade.tachiyomi.ui.category.CategoryScreen
import eu.kanade.tachiyomi.ui.home.HomeScreen
import eu.kanade.tachiyomi.ui.library.LibraryTab
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.setting.SettingsScreen
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toast
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.feature.migration.config.MigrationConfigScreen
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.anime.model.toSAnime
import tachiyomi.domain.episode.model.Episode
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy

class AnimeScreen(
    private val animeId: Long,
    val fromSource: Boolean = false,
) : Screen(), AssistContentScreen {

    private var assistUrl: String? = null

    override fun onProvideAssistUrl() = assistUrl

    @Composable
    @Suppress("MagicNumber", "LongMethod", "CyclomaticComplexMethod")
    override fun Content() {
        val uiPreferences = remember { Injekt.get<UiPreferences>() }

        if (!ifSourcesLoaded()) {
            LoadingScreen()
            return
        }

        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val haptic = LocalHapticFeedback.current
        val scope = rememberCoroutineScope()
        val lifecycleOwner = LocalLifecycleOwner.current
        val screenModel =
            rememberScreenModel { AnimeScreenModel(context, lifecycleOwner.lifecycle, animeId, fromSource) }

        val state by screenModel.state.collectAsStateWithLifecycle()

        val successState = state as? AnimeScreenModel.State.Success
        if (successState == null) {
            LoadingScreen()
            return
        }

        val isHttpSource = remember { successState.source is HttpSource }
        val isConfigurableSource = remember { successState.source is ConfigurableAnimeSource }

        LaunchedEffect(successState.isRefreshingData) {
            if (successState.isRefreshingData) {
                screenModel.fetchAllFromSource(manualFetch = false)
            }
        }

        LaunchedEffect(successState.anime, screenModel.source) {
            val connectionsPreferences: ConnectionsPreferences by injectLazy()
            if (connectionsPreferences.enableDiscordRPC().get()) {
                DiscordRPCService.setAnimeScreen(
                    context = context,
                    discordScreen = eu.kanade.tachiyomi.data.connections.discord.DiscordScreen.APP,
                )
            }
            if (isHttpSource) {
                try {
                    withIOContext {
                        assistUrl = getAnimeUrl(screenModel.anime, screenModel.source)
                    }
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to get anime URL" }
                }
            }
        }

        val onBackClicked = remember(navigator) {
            {
                navigator.pop()
                Unit
            }
        }
        val onEpisodeClicked = remember(scope, context, successState.source, screenModel) {
            { episode: Episode, alt: Boolean ->
                scope.launchIO {
                    if (successState.source.isSourceForTorrents()) {
                        TorrentServerService.start()
                        TorrentServerService.wait(10)
                        TorrentServerUtils.setTrackersList()
                    }
                    val extPlayer = screenModel.alwaysUseExternalPlayer != alt
                    openEpisode(context, episode, extPlayer)
                }
                Unit
            }
        }
        val onAddToLibraryClicked = remember(screenModel) { { screenModel.toggleFavorite() } }
        val onWebViewClicked = remember(navigator, screenModel) {
            { openAnimeInWebView(navigator, screenModel.anime, screenModel.source) }
        }.takeIf { isHttpSource }
        val onWebViewLongClicked = remember(context, screenModel) {
            { copyAnimeUrl(context, screenModel.anime, screenModel.source) }
        }.takeIf { isHttpSource }
        val onTrackingClicked = remember(navigator, screenModel, successState.hasLoggedInTrackers) {
            {
                if (!successState.hasLoggedInTrackers) {
                    navigator.push(SettingsScreen(SettingsScreen.Destination.Tracking))
                } else {
                    screenModel.showTrackDialog()
                }
            }
        }
        val onTagSearch = remember(scope, navigator, screenModel) {
            { tag: String ->
                scope.launch { performGenreSearch(navigator, tag, screenModel.source!!) }
                Unit
            }
        }
        val onContinueWatching = remember(scope, context, screenModel) {
            { season: tachiyomi.domain.anime.model.SeasonAnime? ->
                scope.launchIO {
                    val extPlayer = screenModel.alwaysUseExternalPlayer
                    val episode = if (season != null) {
                        screenModel.getNextUnseenEpisode(season)
                    } else {
                        screenModel.getNextUnseenEpisode()
                    }
                    continueWatching(context, episode, extPlayer)
                }
                Unit
            }
        }
        val onSearch = remember(scope, navigator) {
            { query: String, global: Boolean ->
                scope.launch { performSearch(navigator, query, global) }
                Unit
            }
        }
        val onShareClicked = remember(context, screenModel) {
            { shareAnime(context, screenModel.anime, screenModel.source) }
        }.takeIf { isHttpSource }
        val onEditNotesClicked = remember(navigator, successState.anime) {
            // ANZ -->
            {
                navigator.push(
                    AnimeNotesScreen(
                        animeId = successState.anime.id,
                        animeTitle = successState.anime.title,
                        initialNote = successState.anime.note.orEmpty(),
                    ),
                )
            }
            // ANZ <--
        }.takeIf { successState.anime.favorite } ?: {}
        val onMigrateClicked = remember(navigator, successState.anime.id) {
            { navigator.push(MigrationConfigScreen(successState.anime.id)) }
        }.takeIf { successState.anime.favorite }
        val onOpenAnimeFolderClicked = remember(screenModel, successState.source, successState.anime) {
            { screenModel.openAnimeFolder(successState.source, successState.anime) }
        }
        val onSettingsClicked = remember(navigator, successState.source.id) {
            { navigator.push(SourcePreferencesScreen(successState.source.id)) }
        }.takeIf { isConfigurableSource }
        // ANZ -->
        val commentsState by screenModel.commentsController.state.collectAsStateWithLifecycle()
        val trackerManager: TrackerManager = remember { Injekt.get() }
        var jumpToEpisodeNumber by remember { mutableStateOf<Int?>(null) }

        LifecycleResumeEffect(commentsState.isOpen, commentsState.authStep) {
            if (commentsState.isOpen &&
                commentsState.authStep == CommentAuthStep.NEEDS_ANILIST_LOGIN &&
                trackerManager.aniList.isLoggedIn
            ) {
                screenModel.commentsController.syncAnilistAuth()
            }
            onPauseOrDispose { }
        }

        // ANZ -->
        val commentsActions = remember(screenModel, context) {
            AnimeCommentsOverlayActions(
                onDismiss = screenModel.commentsController::close,
                onAnilistLogin = {
                    context.openInBrowser(
                        AnilistApi.authUrl(),
                        forceDefaultBrowser = true,
                    )
                },
                onSyncAuth = screenModel.commentsController::syncAnilistAuth,
                onAcceptRules = screenModel.commentsController::acceptRules,
                onRefresh = screenModel.commentsController::refreshFeed,
                onLoadMore = screenModel.commentsController::loadNextPage,
                onRetryLoadMore = screenModel.commentsController::retryLoadMore,
                onApplyFilter = screenModel.commentsController::applyFilter,
                onSearchQuery = screenModel.commentsController::setSearchQuery,
                onSearchMedia = screenModel.commentsController::searchMediaCandidates,
                onSelectMedia = screenModel.commentsController::selectMediaOverride,
                onVote = screenModel.commentsController::vote,
                onReply = { screenModel.commentsController.setComposerContext(replyingTo = it) },
                onEdit = { screenModel.commentsController.setComposerContext(editingComment = it) },
                onDelete = screenModel.commentsController::deleteComment,
                onBan = screenModel.commentsController::banUser,
                onReport = screenModel.commentsController::reportComment,
                onToggleReplies = { screenModel.commentsController.loadReplies(it, loadNextPage = false) },
                onLoadMoreReplies = { screenModel.commentsController.loadReplies(it, loadNextPage = true) },
                onRetryReplies = screenModel.commentsController::retryReplies,
                onAttachImageUri = screenModel.commentsController::attachImageUri,
                onRetryAttachment = screenModel.commentsController::retryAttachmentUpload,
                onSearchGifs = screenModel.commentsController::searchGifs,
                onAttachGifUrl = screenModel.commentsController::attachGifUrl,
                onRemoveAttachment = screenModel.commentsController::removeAttachment,
                onCancelComposerContext = { screenModel.commentsController.setComposerContext() },
                onSetComposerEpisodeTag = screenModel.commentsController::setComposerEpisodeTag,
                onEpisodeMentionAdded = screenModel.commentsController::onEpisodeMentionAdded,
                onSubmit = screenModel.commentsController::submit,
                onDismissWarning = screenModel.commentsController::clearTransientAlerts,
                onClearStatusMessage = screenModel.commentsController::clearStatusMessage,
                onOpenNotifications = { screenModel.commentsController.loadNotifications(markSeen = true) },
                onRefreshNotifications = { screenModel.commentsController.loadNotifications(markSeen = true) },
                onSelectNotification = screenModel.commentsController::openNotification,
                onCloseFocusedThread = screenModel.commentsController::closeFocusedThread,
                onRetryFocusedThread = screenModel.commentsController::retryFocusedThread,
                onShowStatusMessage = screenModel.commentsController::showStatusMessage,
                onEpisodeJump = { epNumber ->
                    screenModel.commentsController.close()
                    jumpToEpisodeNumber = epNumber
                },
            )
        }
        // ANZ <--

        val onSeasonClicked = remember(navigator) {
            { item: tachiyomi.domain.anime.model.SeasonAnime ->
                navigator.push(AnimeScreen(item.anime.id, fromSource = !item.anime.favorite))
            }
        }
        // ANZ <--

        AnimeScreen(
            state = successState,
            snackbarHostState = screenModel.snackbarHostState,
            nextUpdate = successState.anime.expectedNextUpdate,
            isTabletUi = isTabletUi(),
            episodeSwipeStartAction = screenModel.episodeSwipeStartAction,
            episodeSwipeEndAction = screenModel.episodeSwipeEndAction,
            showNextEpisodeAirTime = screenModel.showNextEpisodeAirTime,
            alwaysUseExternalPlayer = screenModel.alwaysUseExternalPlayer,
            showFileSize = screenModel.showFileSize,
            onBackClicked = onBackClicked,
            onEpisodeClicked = onEpisodeClicked,
            onDownloadEpisode = screenModel::runEpisodeDownloadActions.takeIf { !successState.source.isLocalOrStub() },
            onAddToLibraryClicked = onAddToLibraryClicked,
            onWebViewClicked = onWebViewClicked,
            onWebViewLongClicked = onWebViewLongClicked,
            onTrackingClicked = onTrackingClicked,
            onTagSearch = onTagSearch,
            onFilterButtonClicked = screenModel::showSettingsDialog,
            onRefresh = screenModel::fetchAllFromSource,
            onContinueWatching = onContinueWatching,
            onSearch = onSearch,
            onCoverClicked = screenModel::showCoverDialog,
            onShareClicked = onShareClicked,
            onDownloadActionClicked = screenModel::runDownloadAction.takeIf { !successState.source.isLocalOrStub() },
            onEditCategoryClicked = screenModel::showChangeCategoryDialog.takeIf { successState.anime.favorite },
            onEditNotesClicked = onEditNotesClicked,
            onMigrateClicked = onMigrateClicked,
            changeAnimeSkipIntro = screenModel::showAnimeSkipIntroDialog.takeIf { successState.anime.favorite },
            onEditInfoClicked = screenModel::showEditAnimeInfoDialog,
            onClearAnimeClicked = screenModel::showClearAnimeDialog,
            onOpenAnimeFolderClicked = onOpenAnimeFolderClicked,
            onMergeClicked = screenModel::showEditMergedSettings.takeIf { successState.source.id == MERGED_SOURCE_ID },
            onMultiBookmarkClicked = screenModel::bookmarkEpisodes,
            // AM (FILLERMARK) -->
            onMultiFillermarkClicked = screenModel::fillermarkEpisodes,
            // <-- AM (FILLERMARK)
            onMultiMarkAsSeenClicked = screenModel::markEpisodesSeen,
            onMarkPreviousAsSeenClicked = screenModel::markPreviousEpisodeSeen,
            onMultiDeleteClicked = screenModel::showDeleteEpisodeDialog,
            onEpisodeSwipe = screenModel::episodeSwipe,
            onEpisodeSelected = screenModel::toggleSelection,
            onAllEpisodeSelected = screenModel::toggleAllSelection,
            onInvertSelection = screenModel::invertSelection,
            // ANZ -->
            onLocalScoreClicked = screenModel::showLocalScoreDialog,
            onCommentsClicked = screenModel::openCommentsOverlay,
            jumpToEpisodeNumber = jumpToEpisodeNumber,
            onJumpEpisodeConsumed = { jumpToEpisodeNumber = null },
            commentsOverlay = {
                AnimeCommentsOverlay(
                    animeTitle = successState.anime.title,
                    uiState = commentsState,
                    hasAnilistAccount = trackerManager.aniList.isLoggedIn,
                    actions = commentsActions,
                )
            },
            // ANZ <--
            onEditIntervalClicked = screenModel::showSetAnimeFetchIntervalDialog.takeIf { successState.anime.favorite },
            onToggleDiscoveryExpansion = screenModel::toggleDiscoveryExpansion,
            onSettingsClicked = onSettingsClicked,
            onSeasonSelected = screenModel::onSeasonSelected,
            // AY -->
            onSeasonClicked = onSeasonClicked,
            // <-- AY
        )
        var showScanlatorsDialog by remember { mutableStateOf(false) }

        if (showScanlatorsDialog) {
            ScanlatorFilterDialog(
                availableScanlators = successState.availableScanlators.toSet(),
                excludedScanlators = successState.excludedScanlators.toSet(),
                onDismissRequest = { showScanlatorsDialog = false },
                onConfirm = screenModel::setExcludedScanlators,
            )
        }

        val onDismissRequest = {
            screenModel.dismissDialog()
        }
        when (val dialog = successState.dialog) {
            null -> {}
            is AnimeScreenModel.Dialog.ChangeCategory -> {
                ChangeCategoryDialog(
                    initialSelection = dialog.initialSelection,
                    onDismissRequest = onDismissRequest,
                    onEditCategories = { navigator.push(CategoryScreen) },
                    onConfirm = { include, _ ->
                        screenModel.moveAnimeToCategoriesAndAddToLibrary(dialog.anime, include)
                    },
                )
            }
            is AnimeScreenModel.Dialog.DeleteEpisodes -> {
                DeleteEpisodesDialog(
                    onDismissRequest = onDismissRequest,
                    onConfirm = {
                        screenModel.toggleAllSelection(false)
                        screenModel.deleteEpisodes(dialog.episodes)
                    },
                )
            }

            is AnimeScreenModel.Dialog.DuplicateAnime -> {
                DuplicateAnimeDialog(
                    onDismissRequest = onDismissRequest,
                    onConfirm = { screenModel.toggleFavorite(checkDuplicate = false) },
                    onOpenAnime = { navigator.push(AnimeScreen(dialog.duplicate.id)) },
                    onMigrate = {
                        screenModel.showMigrateDialog(dialog.duplicate)
                    },
                )
            }

            is AnimeScreenModel.Dialog.Migrate -> {
                val oldAnime = dialog.oldAnime
                val newAnime = dialog.newAnime
                eu.kanade.tachiyomi.ui.browse.migration.search.MigrateDialog(
                    oldAnime = oldAnime,
                    newAnime = newAnime,
                    screenModel = rememberScreenModel {
                        eu.kanade.tachiyomi.ui.browse.migration.search.MigrateDialogScreenModel(
                            oldAnime.id,
                        )
                    },
                    onDismissRequest = onDismissRequest,
                    onClickTitle = { navigator.push(AnimeScreen(newAnime.id)) },
                    onPopScreen = {
                        navigator.popUntil { it is BrowseSourceScreen || it is HomeScreen }
                    },
                )
            }

            is AnimeScreenModel.Dialog.SetAnimeFetchInterval -> {
                SetIntervalDialog(
                    interval = dialog.anime.fetchInterval,
                    nextUpdate = dialog.anime.expectedNextUpdate,
                    onDismissRequest = onDismissRequest,
                    onValueChanged = { interval: Int ->
                        screenModel.setFetchInterval(
                            dialog.anime,
                            interval,
                        )
                    },
                )
            }

            is AnimeScreenModel.Dialog.ShowQualities -> {
                EpisodeOptionsDialogScreen.onDismissDialog = onDismissRequest
                val episodeTitle = if (dialog.anime.displayMode == Anime.EPISODE_DISPLAY_NUMBER) {
                    stringResource(
                        MR.strings.display_mode_episode,
                        formatEpisodeNumber(dialog.episode.episodeNumber),
                    )
                } else {
                    dialog.episode.name
                }
                NavigatorAdaptiveSheet(
                    screen = EpisodeOptionsDialogScreen(
                        useExternalDownloader = screenModel.useExternalDownloader,
                        episodeTitle = episodeTitle,
                        episodeId = dialog.episode.id,
                        animeId = dialog.anime.id,
                        sourceId = dialog.source.id,
                    ),
                    onDismissRequest = onDismissRequest,
                )
            }

            is AnimeScreenModel.Dialog.FullCover -> {
                val sm = rememberScreenModel { AnimeCoverScreenModel(successState.anime.id) }
                val getContent =
                    rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) {
                        if (it != null) {
                            sm.editCover(context, it)
                        }
                    }
                AnimeCoverDialog(
                    anime = successState.anime,
                    isCustomCover = successState.anime.hasCustomCover(),
                    snackbarHostState = sm.snackbarHostState,
                    onShareClick = { sm.shareCover(context) },
                    onSaveClick = { sm.saveCover(context) },
                    onEditClick = {
                        when (it) {
                            EditCoverAction.EDIT -> getContent.launch("image/*")
                            EditCoverAction.DELETE -> sm.deleteCustomCover(context)
                        }
                    },
                    onDismissRequest = onDismissRequest,
                )
            }

            is AnimeScreenModel.Dialog.EditAnimeInfo -> {
                EditAnimeDialog(
                    anime = dialog.anime,
                    onDismissRequest = screenModel::dismissDialog,
                    onPositiveClick = { title, author, artist, thumbnailUrl, description, tags, status ->
                        screenModel.updateAnimeInfo(
                            title,
                            author,
                            artist,
                            thumbnailUrl,
                            description,
                            tags,
                            status,
                            null,
                            null,
                        )
                    },
                )
            }

            // ANZ -->
            is AnimeScreenModel.Dialog.LocalScorePicker -> { // ANZ
                LocalScoreDialog(
                    score = dialog.score,
                    status = dialog.status,
                    onDismissRequest = screenModel::dismissDialog,
                    onConfirm = { newScore, newStatus ->
                        screenModel.setLocalTrack(score = newScore, status = newStatus)
                    },
                )
            }
            // ANZ <--

            is AnimeScreenModel.Dialog.EditMergedAnimeSettings -> {
                EditMergedSettingsDialog(
                    onDismissRequest = screenModel::dismissDialog,
                    mergedAnimes = dialog.data.anime.values.toList(),
                    mergedReferences = dialog.data.references,
                    onDeleteClick = screenModel::deleteMergedEntry,
                    onPositiveClick = screenModel::updateMergedSettings,
                    onOpenEntryClick = { navigator.push(AnimeScreen(it.animeId!!)) },
                )
            }

            is AnimeScreenModel.Dialog.ClearAnime -> {
                ClearAnimeDialog(
                    onDismissRequest = onDismissRequest,
                    onConfirm = { deleteDownloads, deleteFromDatabase ->
                        screenModel.clearAnime(deleteDownloads, deleteFromDatabase)
                    },
                )
            }

            is AnimeScreenModel.Dialog.SeasonSettingsSheet -> {
                eu.kanade.presentation.anime.SeasonSettingsDialog(
                    onDismissRequest = onDismissRequest,
                    anime = successState.anime,
                    onDownloadFilterChanged = screenModel::setSeasonDownloadedFilter,
                    onUnseenFilterChanged = screenModel::setSeasonUnseenFilter,
                    onStartedFilterChanged = screenModel::setSeasonStartedFilter,
                    onCompletedFilterChanged = screenModel::setSeasonCompletedFilter,
                    onBookmarkedFilterChanged = screenModel::setSeasonBookmarkedFilter,
                    onFillermarkedFilterChanged = screenModel::setSeasonFillermarkedFilter,
                    onSortModeChanged = screenModel::setSeasonSorting,
                    onDisplayGridModeChanged = screenModel::setSeasonDisplayGridMode,
                    onDisplayGridSizeChanged = screenModel::setSeasonDisplayGridSize,
                    onOverlayDownloadedChanged = screenModel::setSeasonDownloadOverlay,
                    onOverlayUnseenChanged = screenModel::setSeasonUnseenOverlay,
                    onOverlayLocalChanged = screenModel::setSeasonLocalOverlay,
                    onOverlayLangChanged = screenModel::setSeasonLangOverlay,
                    onOverlayContinueChanged = screenModel::setSeasonContinueOverlay,
                    onDisplayModeChanged = screenModel::setSeasonDisplayMode,
                    onSetAsDefault = screenModel::setSeasonCurrentSettingsAsDefault,
                )
            }

            is AnimeScreenModel.Dialog.EpisodeSettingsSheet -> {
                EpisodeSettingsDialog(
                    onDismissRequest = onDismissRequest,
                    anime = successState.anime,
                    onDownloadFilterChanged = screenModel::setDownloadedFilter,
                    onUnseenFilterChanged = screenModel::setUnseenFilter,
                    onBookmarkedFilterChanged = screenModel::setBookmarkedFilter,
                    onFillermarkedFilterChanged = screenModel::setFillermarkedFilter,
                    onSortModeChanged = screenModel::setSorting,
                    onDisplayModeChanged = screenModel::setDisplayMode,
                    onShowPreviewsEnabled = screenModel::setShowEpisodeThumbnail,
                    onShowSummariesEnabled = screenModel::setShowEpisodeSummary,
                    // ANZ -->
                    onSetThumbnailSize = screenModel::setEpisodeThumbnailSize,
                    // ANZ <--
                    onSetAsDefault = screenModel::setCurrentSettingsAsDefault,
                    scanlatorFilterActive = successState.scanlatorFilterActive,
                    onScanlatorFilterClicked = { showScanlatorsDialog = true },
                )
            }

            is AnimeScreenModel.Dialog.SettingsSheet -> {
                EpisodeSettingsDialog(
                    onDismissRequest = onDismissRequest,
                    anime = successState.anime,
                    onDownloadFilterChanged = screenModel::setDownloadedFilter,
                    onUnseenFilterChanged = screenModel::setUnseenFilter,
                    onBookmarkedFilterChanged = screenModel::setBookmarkedFilter,
                    onFillermarkedFilterChanged = screenModel::setFillermarkedFilter,
                    onSortModeChanged = screenModel::setSorting,
                    onDisplayModeChanged = screenModel::setDisplayMode,
                    onShowPreviewsEnabled = screenModel::setShowEpisodeThumbnail,
                    onShowSummariesEnabled = screenModel::setShowEpisodeSummary,
                    // ANZ -->
                    onSetThumbnailSize = screenModel::setEpisodeThumbnailSize,
                    // ANZ <--
                    onSetAsDefault = screenModel::setCurrentSettingsAsDefault,
                    scanlatorFilterActive = successState.scanlatorFilterActive,
                    onScanlatorFilterClicked = { showScanlatorsDialog = true },
                )
            }

            is AnimeScreenModel.Dialog.TrackSheet -> {
                NavigatorAdaptiveSheet(
                    screen = TrackInfoDialogHomeScreen(
                        animeId = successState.anime.id,
                        animeTitle = successState.anime.title,
                        sourceId = successState.source.id,
                    ),
                    onDismissRequest = onDismissRequest,
                )
            }
            // SY <--
            is AnimeScreenModel.Dialog.ChangeAnimeSkipIntro -> {
                fun updateSkipIntroLength(newLength: Long) {
                    scope.launchIO {
                        screenModel.setAnimeViewerFlags.awaitSetSkipIntroLength(
                            animeId,
                            newLength,
                        )
                    }
                }
                SkipIntroLengthDialog(
                    initialSkipIntroLength = if (successState.anime.skipIntroLength == 0) {
                        screenModel.gesturePreferences.defaultIntroLength().get().toInt()
                    } else {
                        successState.anime.skipIntroLength
                    },
                    onDismissRequest = onDismissRequest,
                    onValueChanged = {
                        updateSkipIntroLength(it.toLong())
                        onDismissRequest()
                    },
                )
            }
        }
    }

    private suspend fun continueWatching(
        context: Context,
        unseenEpisode: Episode?,
        useExternalPlayer: Boolean,
    ) {
        if (unseenEpisode != null) openEpisode(context, unseenEpisode, useExternalPlayer)
    }

    private suspend fun openEpisode(context: Context, episode: Episode, useExternalPlayer: Boolean) {
        withIOContext {
            MainActivity.startPlayerActivity(
                context,
                episode.animeId,
                episode.id,
                useExternalPlayer,
            )
        }
    }

    private fun getAnimeUrl(anime_: Anime?, source_: Source?): String? {
        val anime = anime_ ?: return null
        val httpSource = source_ as? HttpSource ?: return null

        return runCatching {
            httpSource.getAnimeUrl(anime.toSAnime())
        }.getOrElse {
            val url = anime.url
            when {
                url.startsWith("http://") || url.startsWith("https://") -> url
                url.isNotBlank() -> {
                    val base = httpSource.baseUrl.trimEnd('/')
                    val path = url.trimStart('/')
                    "$base/$path"
                }
                else -> null
            }
        }
    }

    private fun openAnimeInWebView(navigator: Navigator, anime_: Anime?, source_: Source?) {
        getAnimeUrl(anime_, source_)?.let { url ->
            navigator.push(
                WebViewScreen(
                    url = url,
                    initialTitle = anime_?.title,
                    sourceId = source_?.id,
                ),
            )
        }
    }

    private fun shareAnime(context: Context, anime_: Anime?, source_: Source?) {
        try {
            getAnimeUrl(anime_, source_)?.let { url ->
                val intent = url.toUri().toShareIntent(context, type = "text/plain")
                context.startActivity(
                    Intent.createChooser(
                        intent,
                        context.stringResource(MR.strings.action_share),
                    ),
                )
            }
        } catch (e: Exception) {
            context.toast(e.message)
        }
    }

    /**
     * Perform a search using the provided query.
     *
     * @param query the search query to the parent controller
     */
    private suspend fun performSearch(navigator: Navigator, query: String, global: Boolean) {
        if (global) {
            navigator.push(GlobalSearchScreen(query))
            return
        }

        if (navigator.size < 2) {
            return
        }

        when (val previousController = navigator.items[navigator.size - 2]) {
            is HomeScreen -> {
                navigator.pop()
                LibraryTab.search(query)
            }
            is BrowseSourceScreen -> {
                navigator.pop()
                previousController.search(query)
            }
        }
    }

    /**
     * Performs a genre search using the provided genre name.
     *
     * @param genreName the search genre to the parent controller
     */
    private suspend fun performGenreSearch(
        navigator: Navigator,
        genreName: String,
        source: Source,
    ) {
        if (navigator.size < 2) {
            return
        }

        val previousController = navigator.items[navigator.size - 2]
        if (previousController is BrowseSourceScreen && source is HttpSource) {
            navigator.pop()
            previousController.searchGenre(genreName)
        } else {
            performSearch(navigator, genreName, global = false)
        }
    }

    /**
     * Copy Anime URL to Clipboard
     */
    private fun copyAnimeUrl(context: Context, anime_: Anime?, source_: Source?) {
        getAnimeUrl(anime_, source_)?.let { url ->
            context.copyToClipboard(url, url)
        }
    }
}
