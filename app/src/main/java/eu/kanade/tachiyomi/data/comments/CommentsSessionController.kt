package eu.kanade.tachiyomi.data.comments

import android.net.Uri
import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.data.comments.model.CommentAttachment
import eu.kanade.tachiyomi.data.comments.model.CommentEpisodeOption
import eu.kanade.tachiyomi.data.comments.model.CommentFilterState
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.DantotsuReplyNotification
import eu.kanade.tachiyomi.data.comments.model.DantotsuUser
import eu.kanade.tachiyomi.data.comments.model.ResolvedCommentMedia
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.ui.anime.track.TrackItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

enum class CommentAuthStep {
    CHECKING,
    NEEDS_ANILIST_LOGIN,
    READY_TO_EXCHANGE,
    NEEDS_RULES_ACCEPTANCE,
    BANNED,
    READY,
}

@Immutable
data class CommentsUiState(
    val isOpen: Boolean = false,
    val authStep: CommentAuthStep = CommentAuthStep.CHECKING,
    val authError: String? = null,
    val currentUser: DantotsuUser? = null,
    val resolvedMedia: ResolvedCommentMedia? = null,
    val isResolvingMedia: Boolean = false,
    val mediaResolveFailed: Boolean = false,
    val isLoadingFeed: Boolean = false,
    val isLoadingMore: Boolean = false,
    val feedError: String? = null,
    val threads: ImmutableList<CommentThreadUi> = persistentListOf(),
    val page: Int = 1,
    val totalPages: Int = 1,
    // ANZ -->
    val hasMorePages: Boolean = false,
    val isCountExact: Boolean = false,
    val loadMoreError: String? = null,
    // ANZ <--
    val filter: CommentFilterState = CommentFilterState(),
    val episodeOptions: ImmutableList<CommentEpisodeOption> = persistentListOf(),
    val currentWatchingEpisode: Int? = null,
    val replyingTo: DantotsuComment? = null,
    val editingComment: DantotsuComment? = null,
    val attachments: ImmutableList<CommentAttachment> = persistentListOf(),
    val isSubmitting: Boolean = false,
    val pendingWarning: CommentProfanityFilter.PreSubmitWarning? = null,
    val pendingSubmitText: String? = null,
    val statusMessage: String? = null,
    val scrollToTopNonce: Int = 0,
    // ANZ -->
    val composerEpisodeTag: Int? = null,
    val composerClearNonce: Int = 0,
    val composerRestoreText: String? = null,
    val composerRestoreNonce: Int = 0,
    val notifications: ImmutableList<DantotsuReplyNotification> = persistentListOf(),
    val isLoadingNotifications: Boolean = false,
    val notificationsError: String? = null,
    val hasUnreadNotifications: Boolean = false,
    val focusedThread: CommentThreadUi? = null,
    val isLoadingFocusedThread: Boolean = false,
    val focusedThreadError: String? = null,
    // ANZ <--
)

// ANZ -->
// ANZ <--
@Suppress("TooManyFunctions")
class CommentsSessionController(
    private val scope: CoroutineScope,
    private val api: DantotsuCommentsApi,
    private val prefs: CommentsPreferences,
    private val mediaResolver: CommentMediaResolver,
    private val imageUploader: CommentImageUploader,
    private val klipyGifClient: KlipyGifClient,
    private val trackerManager: TrackerManager,
) {

    private val feedLoader = CommentFeedLoader(api, prefs, trackerManager)

    private val _state = MutableStateFlow(
        CommentsUiState(
            filter = CommentFilterState(blurProfanity = prefs.blurProfanity().get()),
        ),
    )
    val state: StateFlow<CommentsUiState> = _state.asStateFlow()

    private var currentAnime: Anime? = null
    private var currentTrackItems: List<TrackItem> = emptyList()
    private var loadJob: Job? = null

    // ANZ -->
    private sealed interface AuthRefreshResult {
        data class Refreshed(val token: String) : AuthRefreshResult
        data object SessionCleared : AuthRefreshResult
        data object Banned : AuthRefreshResult
        data class Failed(val error: Throwable) : AuthRefreshResult
    }

    private class AuthSessionTransitionException : IOException("Comment session updated")

    private val authRefreshMutex = Mutex()
    private var loadMoreJob: Job? = null
    private var notificationsJob: Job? = null
    private var focusedThreadJob: Job? = null
    private var activeNotification: DantotsuReplyNotification? = null
    private var exhaustedEpisodeTags: Set<Int> = emptySet()
    private var hasExplicitComposerTag: Boolean = false

    // ANZ <--
    private val nextOptimisticId = AtomicLong(-1L)

    fun open(
        anime: Anime,
        trackItems: List<TrackItem>,
        episodeOptions: List<CommentEpisodeOption>,
        currentEpisode: Int?,
    ) {
        // ANZ -->
        val switchingAnime = currentAnime?.id != anime.id
        if (switchingAnime) {
            exhaustedEpisodeTags = emptySet()
        }
        hasExplicitComposerTag = false
        // ANZ <--
        currentAnime = anime
        currentTrackItems = trackItems
        _state.update {
            // ANZ -->
            val base = if (switchingAnime) {
                it.copy(
                    resolvedMedia = null,
                    threads = persistentListOf(),
                    page = 1,
                    totalPages = 1,
                    hasMorePages = false,
                    isCountExact = false,
                    replyingTo = null,
                    editingComment = null,
                    attachments = persistentListOf(),
                    composerEpisodeTag = null,
                    composerRestoreText = null,
                    focusedThread = null,
                    focusedThreadError = null,
                    isLoadingFocusedThread = false,
                )
            } else {
                it
            }
            base.copy(
                isOpen = true,
                authError = null,
                feedError = null,
                loadMoreError = null,
                mediaResolveFailed = false,
                episodeOptions = episodeOptions.toImmutableList(),
                currentWatchingEpisode = currentEpisode,
                composerEpisodeTag = base.filter.selectedEpisodes.singleOrNull() ?: currentEpisode,
                filter = it.filter.copy(blurProfanity = prefs.blurProfanity().get()),
            )
            // ANZ <--
        }
        evaluateSessionAndLoad()
    }

    fun close() {
        // ANZ -->
        notificationsJob?.cancel()
        focusedThreadJob?.cancel()
        activeNotification = null
        // ANZ <--
        _state.update {
            it.copy(
                isOpen = false,
                pendingWarning = null,
                pendingSubmitText = null,
                statusMessage = null,
                // ANZ -->
                composerRestoreText = null,
                focusedThread = null,
                focusedThreadError = null,
                isLoadingFocusedThread = false,
                // ANZ <--
            )
        }
    }

    fun syncAnilistAuth() {
        val anilistToken = feedLoader.loadAnilistAccessToken()
        if (anilistToken.isNullOrBlank()) {
            _state.update { it.copy(authStep = CommentAuthStep.NEEDS_ANILIST_LOGIN, authError = null) }
            return
        }
        scope.launch {
            _state.update { it.copy(authStep = CommentAuthStep.CHECKING, authError = null) }
            runCatching {
                // ANZ -->
                authRefreshMutex.withLock {
                    val auth = api.authenticate(anilistToken)
                    prefs.saveSession(auth.authToken, auth.user)
                    auth.user
                }
                // ANZ <--
            }.onSuccess { user ->
                applyAuthenticatedUser(user)
            }.onFailure { err ->
                // ANZ -->
                if (err is CancellationException) throw err
                // ANZ <--
                logcat(LogPriority.ERROR, err)
                _state.update {
                    it.copy(
                        authStep = CommentAuthStep.READY_TO_EXCHANGE,
                        authError = err.message ?: "Failed to connect to comment server.",
                    )
                }
            }
        }
    }

    fun acceptRules() {
        prefs.markRulesAccepted()
        _state.update { it.copy(authStep = CommentAuthStep.READY) }
        resolveMediaAndLoadFirstPage()
    }

    fun refreshFeed() {
        if (_state.value.authStep != CommentAuthStep.READY) {
            evaluateSessionAndLoad()
        } else {
            resolveMediaAndLoadFirstPage()
        }
    }

    // ANZ -->
    fun loadNextPage() {
        val snapshot = _state.value
        if (snapshot.isLoadingFeed || snapshot.isLoadingMore || snapshot.loadMoreError != null) return
        if (!snapshot.hasMorePages || snapshot.page >= snapshot.totalPages) return
        val mediaId = snapshot.resolvedMedia?.mediaId ?: return
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        val nextPage = snapshot.page + 1

        loadMoreJob?.cancel()
        loadMoreJob = scope.launch {
            _state.update { it.copy(isLoadingMore = true, loadMoreError = null) }
            runCatching {
                executeWithAuthRetry(token) { activeToken ->
                    feedLoader.fetchPageWithFilter(
                        token = activeToken,
                        mediaId = mediaId,
                        page = nextPage,
                        filter = snapshot.filter,
                        exhaustedTags = exhaustedEpisodeTags,
                    )
                }
            }.onSuccess { result ->
                val latest = _state.value
                if (latest.resolvedMedia?.mediaId != mediaId ||
                    latest.filter.sort != snapshot.filter.sort ||
                    latest.filter.selectedEpisodes != snapshot.filter.selectedEpisodes
                ) {
                    return@onSuccess
                }
                exhaustedEpisodeTags = result.perTagExhausted
                val isClientSideFiltered =
                    snapshot.filter.selectedEpisodes.size > CommentFeedLoader.MAX_DIRECT_MULTI_TAG_REQUESTS
                val merged = (latest.threads + result.comments.map { CommentThreadUi(comment = it) })
                    .distinctBy { it.comment.commentId }
                    .toImmutableList()
                val hasNewItems = merged.size > latest.threads.size
                if (result.comments.isEmpty() || !hasNewItems) {
                    if (isClientSideFiltered && result.hasMore) {
                        _state.update {
                            it.copy(
                                isLoadingMore = false,
                                page = nextPage,
                                totalPages = result.totalPages.coerceAtLeast(nextPage),
                                hasMorePages = true,
                                isCountExact = false,
                                loadMoreError = null,
                            )
                        }
                    } else {
                        _state.update {
                            it.copy(
                                isLoadingMore = false,
                                hasMorePages = false,
                                isCountExact = !isClientSideFiltered,
                                totalPages = snapshot.page,
                                loadMoreError = null,
                            )
                        }
                    }
                } else {
                    _state.update {
                        it.copy(
                            isLoadingMore = false,
                            threads = merged,
                            page = nextPage,
                            totalPages = result.totalPages.coerceAtLeast(nextPage),
                            hasMorePages = result.hasMore,
                            isCountExact = !result.hasMore && !isClientSideFiltered,
                            loadMoreError = null,
                        )
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                handleApiError(err, isInitialLoad = false)
            }
        }
    }

    fun retryLoadMore() {
        _state.update { it.copy(loadMoreError = null) }
        loadNextPage()
    }

    fun loadReplies(parentCommentId: Long, loadNextPage: Boolean = false) {
        val current = findThread(parentCommentId) ?: return
        if (!loadNextPage && current.repliesExpanded) {
            updateThread(parentCommentId) { it.copy(repliesExpanded = false) }
            return
        }
        if (current.isLoadingReplies) return
        if (!loadNextPage && current.replies.isNotEmpty()) {
            updateThread(parentCommentId) { it.copy(repliesExpanded = true) }
            return
        }
        val targetPage = if (loadNextPage) {
            if (current.repliesPage >= current.repliesTotalPages) return
            current.repliesPage + 1
        } else {
            1
        }
        loadRepliesPage(parentCommentId, page = targetPage)
    }

    fun retryReplies(parentCommentId: Long) {
        val current = findThread(parentCommentId) ?: return
        if (current.isLoadingReplies) return
        val targetPage = if (current.replies.isEmpty()) 1 else current.repliesPage + 1
        loadRepliesPage(parentCommentId, page = targetPage)
    }

    fun loadNotifications(markSeen: Boolean = false) {
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        if (_state.value.authStep != CommentAuthStep.READY) return
        notificationsJob?.cancel()
        notificationsJob = scope.launch {
            _state.update {
                it.copy(
                    isLoadingNotifications = true,
                    notificationsError = if (markSeen) null else it.notificationsError,
                )
            }
            runCatching {
                executeWithAuthRetry(token) { activeToken ->
                    api.getReplyNotifications(activeToken)
                }
            }.onSuccess { items ->
                val prevSeen = prefs.lastSeenNotificationCommentId().get()
                val latestId = items.maxOfOrNull { it.commentId } ?: 0L
                val hasUnread = if (markSeen) {
                    if (latestId > prevSeen) {
                        prefs.lastSeenNotificationCommentId().set(latestId)
                    }
                    false
                } else {
                    items.any { it.commentId > prevSeen }
                }
                _state.update {
                    it.copy(
                        notifications = items.toImmutableList(),
                        isLoadingNotifications = false,
                        notificationsError = null,
                        hasUnreadNotifications = hasUnread,
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (err is AuthSessionTransitionException) {
                    _state.update { it.copy(isLoadingNotifications = false) }
                    return@onFailure
                }
                logcat(LogPriority.WARN, err)
                _state.update {
                    it.copy(
                        isLoadingNotifications = false,
                        notificationsError = if (markSeen) {
                            err.message?.takeIf { msg -> msg.isNotBlank() } ?: "Failed to load notifications."
                        } else {
                            it.notificationsError
                        },
                    )
                }
            }
        }
    }

    fun openNotification(notification: DantotsuReplyNotification) {
        activeNotification = notification
        loadFocusedThread(notification)
    }

    fun retryFocusedThread() {
        activeNotification?.let { loadFocusedThread(it) }
    }

    fun closeFocusedThread() {
        focusedThreadJob?.cancel()
        activeNotification = null
        _state.update {
            it.copy(
                focusedThread = null,
                isLoadingFocusedThread = false,
                focusedThreadError = null,
            )
        }
    }

    fun showStatusMessage(message: String) {
        _state.update { it.copy(statusMessage = message) }
    }

    fun applyFilter(sort: CommentSort, selectedEpisodes: List<Int>, blurProfanity: Boolean) {
        prefs.blurProfanity().set(blurProfanity)
        val normalizedEpisodes = selectedEpisodes.distinct().sorted().toImmutableList()
        val prev = _state.value.filter
        val episodesChanged = prev.selectedEpisodes != normalizedEpisodes
        val needsReload = prev.sort != sort || episodesChanged
        _state.update {
            val nextComposerTag = if (episodesChanged && !hasExplicitComposerTag) {
                normalizedEpisodes.singleOrNull()
            } else {
                it.composerEpisodeTag
            }
            it.copy(
                filter = it.filter.copy(
                    sort = sort,
                    selectedEpisodes = normalizedEpisodes,
                    blurProfanity = blurProfanity,
                ),
                composerEpisodeTag = nextComposerTag,
            )
        }
        if (needsReload && _state.value.authStep == CommentAuthStep.READY) {
            resolveMediaAndLoadFirstPage(skipResolve = _state.value.resolvedMedia != null)
        }
    }
    // ANZ <--

    fun setSearchQuery(query: String) {
        _state.update { it.copy(filter = it.filter.copy(searchQuery = query.trim())) }
    }

    suspend fun searchMediaCandidates(query: String): List<ResolvedCommentMedia> {
        return mediaResolver.searchCandidates(query)
    }

    fun selectMediaOverride(media: ResolvedCommentMedia) {
        val anime = currentAnime ?: return
        mediaResolver.saveManualOverride(anime.id, media)
        _state.update {
            it.copy(
                resolvedMedia = media.copy(isManualOverride = true),
                mediaResolveFailed = false,
            )
        }
        resolveMediaAndLoadFirstPage(skipResolve = true)
    }

    fun vote(commentId: Long, targetVote: Int) {
        if (commentId <= 0L) return
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        val prevThreads = _state.value.threads
        // ANZ -->
        val prevFocused = _state.value.focusedThread
        val prevVote = CommentThreadMutations.findComment(prevThreads, commentId)?.userVoteType
            ?: prevFocused?.let { CommentThreadMutations.findComment(listOf(it), commentId)?.userVoteType }
            ?: DantotsuComment.VOTE_NONE
        // ANZ <--
        val finalVote = if (prevVote == targetVote) DantotsuComment.VOTE_NONE else targetVote

        _state.update { state ->
            // ANZ -->
            state.copy(
                threads = CommentThreadMutations.applyVote(state.threads, commentId, prevVote, finalVote),
                focusedThread = state.focusedThread?.let { focused ->
                    CommentThreadMutations.applyVote(persistentListOf(focused), commentId, prevVote, finalVote).single()
                },
            )
            // ANZ <--
        }

        scope.launch {
            runCatching {
                // ANZ -->
                executeWithAuthRetry(token) { activeToken ->
                    api.vote(activeToken, commentId, finalVote)
                }
                // ANZ <--
            }.onFailure { err ->
                // ANZ -->
                if (err is CancellationException) throw err
                // ANZ <--
                logcat(LogPriority.WARN, err)
                _state.update {
                    it.copy(
                        threads = prevThreads,
                        // ANZ -->
                        focusedThread = prevFocused,
                        statusMessage = if (err is AuthSessionTransitionException) {
                            null
                        } else {
                            err.message ?: "Failed to update vote."
                        },
                        // ANZ <--
                    )
                }
            }
        }
    }

    fun setComposerContext(
        replyingTo: DantotsuComment? = null,
        editingComment: DantotsuComment? = null,
    ) {
        if ((replyingTo != null && replyingTo.commentId <= 0L) ||
            (editingComment != null && editingComment.commentId <= 0L)
        ) {
            return
        }
        _state.update { it.copy(replyingTo = replyingTo, editingComment = editingComment) }
    }

    // ANZ -->
    fun setComposerEpisodeTag(tag: Int?) {
        hasExplicitComposerTag = tag != null
        _state.update { it.copy(composerEpisodeTag = tag) }
    }

    fun onEpisodeMentionAdded() {
        if (!hasExplicitComposerTag && _state.value.composerEpisodeTag != null) {
            _state.update { it.copy(composerEpisodeTag = null) }
        }
    }

    fun attachImageUri(uri: Uri) {
        val id = UUID.randomUUID().toString()
        val placeholder = CommentAttachment(
            id = id,
            fileName = "Image",
            mimeType = "image/*",
            previewUri = uri,
            isUploading = true,
        )
        _state.update { it.copy(attachments = (it.attachments + placeholder).toImmutableList()) }
        uploadAttachment(id, uri)
    }

    fun retryAttachmentUpload(id: String) {
        val target = _state.value.attachments.firstOrNull { it.id == id } ?: return
        if (target.isUploading) return
        val uri = target.previewUri ?: return
        _state.update { state ->
            state.copy(
                attachments = state.attachments.map { att ->
                    if (att.id == id) att.copy(isUploading = true, errorMessage = null) else att
                }.toImmutableList(),
            )
        }
        uploadAttachment(id, uri)
    }

    private fun uploadAttachment(id: String, uri: Uri) {
        scope.launch {
            val result = imageUploader.uploadFromUri(uri)
            _state.update { state ->
                val updated = state.attachments.map { att ->
                    if (att.id != id) {
                        att
                    } else {
                        result.fold(
                            onSuccess = { url ->
                                att.copy(uploadedUrl = url, isUploading = false, errorMessage = null)
                            },
                            onFailure = { err ->
                                att.copy(isUploading = false, errorMessage = err.message ?: "Upload failed")
                            },
                        )
                    }
                }.toImmutableList()
                state.copy(
                    attachments = updated,
                    statusMessage = result.exceptionOrNull()?.message ?: state.statusMessage,
                )
            }
        }
    }
    // ANZ <--

    fun attachGifUrl(url: String) {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) return
        val attachment = CommentAttachment(
            id = UUID.randomUUID().toString(),
            fileName = "GIF",
            mimeType = "image/gif",
            previewUri = Uri.parse(trimmed),
            uploadedUrl = trimmed,
            markdownAlt = "gif",
            isUploading = false,
        )
        _state.update { it.copy(attachments = (it.attachments + attachment).toImmutableList()) }
    }

    suspend fun searchGifs(query: String): Result<List<KlipyGifItem>> {
        return klipyGifClient.loadGifs(query)
    }

    fun removeAttachment(id: String) {
        _state.update { state ->
            state.copy(attachments = state.attachments.filterNot { it.id == id }.toImmutableList())
        }
    }

    fun submit(rawText: String, bypassWarning: Boolean = false) {
        val snapshot = _state.value
        if (snapshot.isSubmitting) return
        if (snapshot.attachments.any { it.isUploading }) {
            _state.update { it.copy(statusMessage = "Please wait for image upload to finish.") }
            return
        }
        // ANZ -->
        if (snapshot.attachments.any { it.errorMessage != null }) {
            _state.update { it.copy(statusMessage = "Remove or retry failed image attachments before posting.") }
            return
        }
        // ANZ <--

        val combinedContent = CommentThreadMutations.buildFinalContent(rawText, snapshot.attachments)
        if (combinedContent.isBlank()) return

        if (!bypassWarning) {
            val warning = CommentProfanityFilter.inspectBeforeSubmit(combinedContent)
            if (warning.hasAnyIssue) {
                _state.update {
                    it.copy(
                        pendingWarning = warning,
                        pendingSubmitText = rawText,
                    )
                }
                return
            }
        }

        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        val user = snapshot.currentUser ?: return
        val mediaId = snapshot.resolvedMedia?.mediaId ?: return
        val editing = snapshot.editingComment
        // ANZ -->
        val prevAttachments = snapshot.attachments
        val prevReplyingTo = snapshot.replyingTo
        val prevTag = snapshot.composerEpisodeTag
        val prevWasExplicitTag = hasExplicitComposerTag
        // ANZ <--

        if (editing != null) {
            scope.launch {
                _state.update {
                    it.copy(
                        isSubmitting = true,
                        pendingWarning = null,
                        pendingSubmitText = null,
                    )
                }
                runCatching {
                    // ANZ -->
                    executeWithAuthRetry(token) { activeToken ->
                        api.editComment(activeToken, editing.commentId, combinedContent)
                    }
                    // ANZ <--
                }.onSuccess {
                    _state.update { state ->
                        state.copy(
                            isSubmitting = false,
                            editingComment = null,
                            attachments = persistentListOf(),
                            // ANZ -->
                            composerClearNonce = state.composerClearNonce + 1,
                            composerRestoreText = null,
                            // ANZ <--
                            threads = CommentThreadMutations.updateContent(
                                state.threads,
                                editing.commentId,
                                combinedContent,
                            ),
                            // ANZ -->
                            focusedThread = state.focusedThread?.let { focused ->
                                CommentThreadMutations.updateContent(
                                    persistentListOf(focused),
                                    editing.commentId,
                                    combinedContent,
                                ).single()
                            },
                            // ANZ <--
                        )
                    }
                }.onFailure { err ->
                    // ANZ -->
                    if (err is CancellationException) throw err
                    _state.update {
                        it.copy(
                            isSubmitting = false,
                            statusMessage = if (err is AuthSessionTransitionException) {
                                null
                            } else {
                                err.message ?: "Failed to edit comment."
                            },
                        )
                    }
                    // ANZ <--
                }
            }
            return
        }

        // ANZ -->
        // Keep 2-level YouTube threading: replies to a nested reply anchor to its root parent
        val rootParentId = prevReplyingTo?.let { it.parentCommentId ?: it.commentId }
        val activeTag = if (prevReplyingTo != null) {
            null
        } else {
            prevTag ?: CommentThreadMutations.extractEpisodeTag(combinedContent)
        }
        val optimisticId = nextOptimisticId.getAndDecrement()
        val optimisticComment = DantotsuComment(
            commentId = optimisticId,
            userId = user.userId,
            mediaId = mediaId,
            parentCommentId = rootParentId,
            content = combinedContent,
            timestamp = Instant.now().toString(),
            tag = activeTag,
            username = user.username,
            profilePictureUrl = user.profilePictureUrl,
            isMod = user.isMod,
            isAdmin = user.isAdmin,
            totalVotes = user.totalVotes,
        )

        hasExplicitComposerTag = false

        // Insert optimistically right away (TikTok/YouTube/Discord feel) with no full-feed reload.
        _state.update { state ->
            val updatedThreads = if (rootParentId != null) {
                CommentThreadMutations.appendReply(state.threads, rootParentId, optimisticComment)
            } else {
                (listOf(CommentThreadUi(comment = optimisticComment)) + state.threads)
                    .distinctBy { it.comment.commentId }
                    .toImmutableList()
            }
            state.copy(
                replyingTo = null,
                attachments = persistentListOf(),
                composerEpisodeTag = prevTag ?: state.filter.selectedEpisodes.singleOrNull(),
                pendingWarning = null,
                pendingSubmitText = null,
                composerClearNonce = state.composerClearNonce + 1,
                composerRestoreText = null,
                threads = updatedThreads,
                scrollToTopNonce = if (rootParentId == null) state.scrollToTopNonce + 1 else state.scrollToTopNonce,
            )
        }

        scope.launch {
            runCatching {
                executeWithAuthRetry(token) { activeToken ->
                    api.postComment(
                        authToken = activeToken,
                        userId = user.userId,
                        mediaId = mediaId,
                        content = combinedContent,
                        tag = activeTag,
                        parentCommentId = rootParentId,
                    )
                }
            }.onSuccess { created ->
                if (created != null) {
                    val confirmed = created.copy(
                        username = created.username?.takeIf { it.isNotBlank() } ?: user.username,
                        profilePictureUrl = created.profilePictureUrl ?: user.profilePictureUrl,
                        tag = created.tag ?: activeTag,
                        isMod = if (created.isMod != 0) created.isMod else user.isMod,
                        isAdmin = if (created.isAdmin != 0) created.isAdmin else user.isAdmin,
                        totalVotes = if (created.totalVotes != 0) created.totalVotes else user.totalVotes,
                    )
                    _state.update { state ->
                        state.copy(
                            threads = CommentThreadMutations.replaceOptimisticComment(
                                state.threads,
                                optimisticId,
                                confirmed,
                            ),
                        )
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                hasExplicitComposerTag = prevWasExplicitTag
                _state.update { state ->
                    state.copy(
                        threads = CommentThreadMutations.removeOptimisticComment(state.threads, optimisticId),
                        composerRestoreText = rawText,
                        composerRestoreNonce = state.composerRestoreNonce + 1,
                        attachments = prevAttachments,
                        replyingTo = prevReplyingTo,
                        composerEpisodeTag = prevTag,
                        statusMessage = if (err is AuthSessionTransitionException) {
                            null
                        } else {
                            err.message ?: "Failed to post comment."
                        },
                    )
                }
            }
        }
        // ANZ <--
    }

    // ANZ -->
    fun clearStatusMessage() {
        _state.update { it.copy(statusMessage = null) }
    }
    // ANZ <--

    fun clearTransientAlerts() {
        _state.update { it.copy(pendingWarning = null, pendingSubmitText = null, statusMessage = null) }
    }

    fun deleteComment(commentId: Long) {
        if (commentId <= 0L) return
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        scope.launch {
            runCatching {
                // ANZ -->
                executeWithAuthRetry(token) { activeToken ->
                    api.deleteComment(activeToken, commentId)
                }
                // ANZ <--
            }.onSuccess {
                _state.update { state ->
                    // ANZ -->
                    state.copy(
                        threads = CommentThreadMutations.markDeleted(state.threads, commentId),
                        focusedThread = state.focusedThread?.let { focused ->
                            CommentThreadMutations.markDeleted(persistentListOf(focused), commentId).single()
                        },
                    )
                    // ANZ <--
                }
            }.onFailure { err ->
                // ANZ -->
                if (err is CancellationException) throw err
                if (err !is AuthSessionTransitionException) {
                    _state.update { it.copy(statusMessage = err.message ?: "Failed to delete comment.") }
                }
                // ANZ <--
            }
        }
    }

    // ANZ -->
    fun banUser(userId: String, username: String? = null) {
        val targetId = userId.trim()
        if (targetId.isBlank()) return
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        scope.launch {
            runCatching {
                executeWithAuthRetry(token) { activeToken ->
                    api.banUser(activeToken, targetId)
                }
            }.onSuccess {
                val label = username?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "User"
                _state.update { it.copy(statusMessage = "$label banned.") }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (err !is AuthSessionTransitionException) {
                    _state.update { it.copy(statusMessage = err.message ?: "Failed to ban user.") }
                }
            }
        }
    }
    // ANZ <--

    fun reportComment(comment: DantotsuComment) {
        if (comment.commentId <= 0L) return
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        val reporter = _state.value.currentUser?.username ?: return
        val mediaName = _state.value.resolvedMedia?.title ?: currentAnime?.title ?: "Unknown"
        scope.launch {
            runCatching {
                // ANZ -->
                executeWithAuthRetry(token) { activeToken ->
                    api.reportComment(
                        authToken = activeToken,
                        commentId = comment.commentId,
                        username = comment.resolvedUsername,
                        mediaName = mediaName,
                        reporter = reporter,
                        reportedId = comment.userId,
                    )
                }
                // ANZ <--
            }.onSuccess {
                _state.update { it.copy(statusMessage = "Comment reported.") }
            }.onFailure { err ->
                // ANZ -->
                if (err is CancellationException) throw err
                if (err !is AuthSessionTransitionException) {
                    _state.update { it.copy(statusMessage = err.message ?: "Failed to report comment.") }
                }
                // ANZ <--
            }
        }
    }

    private fun evaluateSessionAndLoad() {
        val cachedToken = prefs.authToken().get()
        val cachedUser = prefs.loadCachedUser()
        if (cachedToken.isNotBlank() && cachedUser != null) {
            applyAuthenticatedUser(cachedUser)
            scope.launch {
                // ANZ -->
                runCatching {
                    executeWithAuthRetry(cachedToken) { activeToken ->
                        api.getCurrentUser(activeToken)
                    }
                }.onSuccess { fresh ->
                    prefs.saveUser(fresh)
                    if (fresh.banned) {
                        _state.update { it.copy(currentUser = fresh, authStep = CommentAuthStep.BANNED) }
                    } else {
                        _state.update { it.copy(currentUser = fresh) }
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    if (err !is AuthSessionTransitionException) {
                        logcat(LogPriority.WARN, err)
                    }
                }
                // ANZ <--
            }
            return
        }

        val anilistToken = feedLoader.loadAnilistAccessToken()
        if (anilistToken.isNullOrBlank()) {
            _state.update { it.copy(authStep = CommentAuthStep.NEEDS_ANILIST_LOGIN) }
        } else {
            syncAnilistAuth()
        }
    }

    private fun applyAuthenticatedUser(user: DantotsuUser) {
        val step = when {
            user.banned -> CommentAuthStep.BANNED
            !prefs.hasAcceptedCurrentRules() -> CommentAuthStep.NEEDS_RULES_ACCEPTANCE
            else -> CommentAuthStep.READY
        }
        _state.update { it.copy(currentUser = user, authStep = step) }
        if (step == CommentAuthStep.READY) {
            resolveMediaAndLoadFirstPage()
            // ANZ -->
            loadNotifications(markSeen = false)
            // ANZ <--
        }
    }

    private fun resolveMediaAndLoadFirstPage(skipResolve: Boolean = false) {
        val anime = currentAnime ?: return
        loadJob?.cancel()
        // ANZ -->
        loadMoreJob?.cancel()
        exhaustedEpisodeTags = emptySet()
        // ANZ <--
        loadJob = scope.launch {
            _state.update {
                it.copy(
                    isResolvingMedia = !skipResolve,
                    isLoadingFeed = true,
                    // ANZ -->
                    isLoadingMore = false,
                    mediaResolveFailed = false,
                    feedError = null,
                    loadMoreError = null,
                    // ANZ <--
                )
            }
            val resolved = if (skipResolve) {
                _state.value.resolvedMedia
            } else {
                mediaResolver.resolve(anime, currentTrackItems)
            }
            if (resolved == null) {
                _state.update {
                    it.copy(
                        isResolvingMedia = false,
                        isLoadingFeed = false,
                        mediaResolveFailed = true,
                        resolvedMedia = null,
                        // ANZ -->
                        hasMorePages = false,
                        isCountExact = false,
                        // ANZ <--
                    )
                }
                return@launch
            }
            _state.update { it.copy(isResolvingMedia = false, resolvedMedia = resolved) }
            // ANZ -->
            if (_state.value.authStep != CommentAuthStep.READY) {
                _state.update { it.copy(isLoadingFeed = false) }
                return@launch
            }
            // ANZ <--
            val token = prefs.authToken().get()
            if (token.isBlank()) {
                _state.update { it.copy(isLoadingFeed = false, authStep = CommentAuthStep.NEEDS_ANILIST_LOGIN) }
                return@launch
            }
            // ANZ -->
            val activeFilter = _state.value.filter
            val isClientSideFiltered =
                activeFilter.selectedEpisodes.size > CommentFeedLoader.MAX_DIRECT_MULTI_TAG_REQUESTS
            runCatching {
                executeWithAuthRetry(token) { activeToken ->
                    feedLoader.fetchPageWithFilter(activeToken, resolved.mediaId, page = 1, filter = activeFilter)
                }
            }.onSuccess { result ->
                exhaustedEpisodeTags = result.perTagExhausted
                _state.update {
                    it.copy(
                        isLoadingFeed = false,
                        threads = result.comments.map { c -> CommentThreadUi(comment = c) }.toImmutableList(),
                        page = 1,
                        totalPages = result.totalPages.coerceAtLeast(1),
                        hasMorePages = result.hasMore,
                        isCountExact = !result.hasMore && !isClientSideFiltered,
                        loadMoreError = null,
                        scrollToTopNonce = it.scrollToTopNonce + 1,
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                handleApiError(err, isInitialLoad = true)
            }
            // ANZ <--
        }
    }

    // ANZ -->
    private fun loadRepliesPage(parentCommentId: Long, page: Int) {
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        scope.launch {
            updateThread(parentCommentId) {
                it.copy(repliesExpanded = true, isLoadingReplies = true, repliesError = null)
            }
            runCatching {
                executeWithAuthRetry(token) { activeToken ->
                    api.getReplies(activeToken, parentCommentId, page)
                }
            }.onSuccess { res ->
                updateThread(parentCommentId) { thread ->
                    if (res.comments.isEmpty()) {
                        thread.copy(
                            repliesExpanded = true,
                            isLoadingReplies = false,
                            repliesPage = page,
                            repliesTotalPages = page,
                            repliesError = null,
                            repliesExhausted = true,
                        )
                    } else {
                        val combined = (if (page == 1) res.comments else thread.replies + res.comments)
                            .distinctBy { it.commentId }
                            .toImmutableList()
                        val hasNewReplies = page == 1 || combined.size > thread.replies.size
                        val resolvedTotal = if (hasNewReplies) res.totalPages.coerceAtLeast(page) else page
                        thread.copy(
                            replies = combined,
                            repliesExpanded = true,
                            isLoadingReplies = false,
                            repliesPage = page,
                            repliesTotalPages = resolvedTotal,
                            repliesError = null,
                            repliesExhausted = !hasNewReplies || page >= resolvedTotal,
                        )
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                when {
                    err is DantotsuApiException && err.isNotFound -> {
                        updateThread(parentCommentId) { thread ->
                            thread.copy(
                                repliesExpanded = true,
                                isLoadingReplies = false,
                                repliesPage = page,
                                repliesTotalPages = page,
                                repliesError = null,
                                repliesExhausted = true,
                            )
                        }
                    }
                    err is AuthSessionTransitionException -> {
                        updateThread(parentCommentId) {
                            it.copy(isLoadingReplies = false, repliesError = null)
                        }
                    }
                    else -> {
                        updateThread(parentCommentId) {
                            it.copy(
                                isLoadingReplies = false,
                                repliesError = err.message?.takeIf { msg -> msg.isNotBlank() }
                                    ?: "Failed to load replies.",
                            )
                        }
                    }
                }
            }
        }
    }

    private fun isAuthRejection(err: Throwable): Boolean {
        return err is DantotsuUnauthorizedException || (err is DantotsuApiException && err.isForbidden)
    }

    private suspend fun <T> executeWithAuthRetry(
        initialToken: String,
        block: suspend (String) -> T,
    ): T {
        return runCatching {
            block(initialToken)
        }.getOrElse { err ->
            if (err is CancellationException || !isAuthRejection(err)) throw err
            when (val refresh = refreshSessionToken(initialToken)) {
                is AuthRefreshResult.Refreshed -> block(refresh.token)
                AuthRefreshResult.SessionCleared,
                AuthRefreshResult.Banned,
                -> throw AuthSessionTransitionException()
                is AuthRefreshResult.Failed -> {
                    if (isAuthRejection(refresh.error)) {
                        throw AuthSessionTransitionException()
                    }
                    throw refresh.error
                }
            }
        }
    }

    private suspend fun refreshSessionToken(failedToken: String): AuthRefreshResult = authRefreshMutex.withLock {
        val currentToken = prefs.authToken().get()
        if (currentToken.isNotBlank() && currentToken != failedToken) {
            return@withLock AuthRefreshResult.Refreshed(currentToken)
        }
        val currentStep = _state.value.authStep
        if (currentStep == CommentAuthStep.BANNED) {
            return@withLock AuthRefreshResult.Banned
        }
        if (currentToken.isBlank() &&
            (currentStep == CommentAuthStep.NEEDS_ANILIST_LOGIN || currentStep == CommentAuthStep.READY_TO_EXCHANGE)
        ) {
            return@withLock AuthRefreshResult.SessionCleared
        }
        val anilistToken = feedLoader.loadAnilistAccessToken()
        if (anilistToken.isNullOrBlank()) {
            prefs.clearSession()
            _state.update {
                it.copy(
                    currentUser = null,
                    isLoadingFeed = false,
                    isLoadingMore = false,
                    authStep = CommentAuthStep.NEEDS_ANILIST_LOGIN,
                    authError = null,
                )
            }
            return@withLock AuthRefreshResult.SessionCleared
        }
        runCatching {
            val auth = api.authenticate(anilistToken)
            prefs.saveSession(auth.authToken, auth.user)
            auth
        }.fold(
            onSuccess = { auth ->
                if (auth.user.banned) {
                    _state.update {
                        it.copy(
                            currentUser = auth.user,
                            isLoadingFeed = false,
                            isLoadingMore = false,
                            authStep = CommentAuthStep.BANNED,
                            authError = null,
                        )
                    }
                    AuthRefreshResult.Banned
                } else {
                    _state.update { it.copy(currentUser = auth.user, authError = null) }
                    AuthRefreshResult.Refreshed(auth.authToken)
                }
            },
            onFailure = { err ->
                if (err is CancellationException) throw err
                logcat(LogPriority.ERROR, err)
                if (isAuthRejection(err)) {
                    prefs.clearSession()
                    _state.update {
                        it.copy(
                            currentUser = null,
                            isLoadingFeed = false,
                            isLoadingMore = false,
                            authStep = CommentAuthStep.READY_TO_EXCHANGE,
                            authError = err.message ?: "Failed to connect to comment server.",
                        )
                    }
                }
                AuthRefreshResult.Failed(err)
            },
        )
    }

    private fun handleApiError(err: Throwable, isInitialLoad: Boolean) {
        if (err is AuthSessionTransitionException) {
            _state.update { it.copy(isLoadingFeed = false, isLoadingMore = false) }
            return
        }
        logcat(LogPriority.ERROR, err)
        _state.update {
            if (isInitialLoad) {
                it.copy(
                    isLoadingFeed = false,
                    isLoadingMore = false,
                    feedError = err.message?.takeIf { msg -> msg.isNotBlank() } ?: "Failed to load comments.",
                )
            } else {
                it.copy(
                    isLoadingFeed = false,
                    isLoadingMore = false,
                    loadMoreError = err.message?.takeIf { msg -> msg.isNotBlank() }
                        ?: "Couldn't load more comments.",
                )
            }
        }
    }
    // ANZ <--

    // ANZ -->
    private fun findThread(parentCommentId: Long): CommentThreadUi? {
        return _state.value.threads.firstOrNull { it.comment.commentId == parentCommentId }
            ?: _state.value.focusedThread?.takeIf { it.comment.commentId == parentCommentId }
    }

    private fun loadFocusedThread(notification: DantotsuReplyNotification) {
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        focusedThreadJob?.cancel()
        focusedThreadJob = scope.launch {
            _state.update {
                it.copy(
                    focusedThread = null,
                    isLoadingFocusedThread = true,
                    focusedThreadError = null,
                )
            }
            runCatching {
                executeWithAuthRetry(token) { activeToken ->
                    val targetId = notification.parentCommentId ?: notification.commentId
                    val initial = api.getCommentById(activeToken, targetId) ?: return@executeWithAuthRetry null
                    val root = initial.parentCommentId?.let { rootId ->
                        api.getCommentById(activeToken, rootId) ?: initial
                    } ?: initial
                    val repliesPage = runCatching {
                        api.getReplies(activeToken, root.commentId, 1)
                    }.getOrElse { err ->
                        if (err is CancellationException || isAuthRejection(err)) throw err
                        null
                    }
                    val replies = repliesPage?.comments.orEmpty().toImmutableList()
                    val resolvedTotal = repliesPage?.totalPages?.coerceAtLeast(1) ?: 1
                    CommentThreadUi(
                        comment = root,
                        replies = replies,
                        repliesExpanded = replies.isNotEmpty(),
                        repliesPage = if (repliesPage != null) 1 else 0,
                        repliesTotalPages = resolvedTotal,
                        repliesExhausted = repliesPage == null || replies.isEmpty() || 1 >= resolvedTotal,
                    )
                }
            }.onSuccess { thread ->
                if (thread == null) {
                    _state.update {
                        it.copy(
                            focusedThread = null,
                            isLoadingFocusedThread = false,
                            focusedThreadError = "This comment is no longer available.",
                        )
                    }
                } else {
                    _state.update {
                        it.copy(
                            focusedThread = thread,
                            isLoadingFocusedThread = false,
                            focusedThreadError = null,
                        )
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (err is AuthSessionTransitionException) {
                    _state.update { it.copy(isLoadingFocusedThread = false, focusedThreadError = null) }
                    return@onFailure
                }
                logcat(LogPriority.WARN, err)
                _state.update {
                    it.copy(
                        isLoadingFocusedThread = false,
                        focusedThreadError = err.message?.takeIf { msg -> msg.isNotBlank() }
                            ?: "Failed to load thread.",
                    )
                }
            }
        }
    }

    // ANZ <--
    private fun updateThread(parentId: Long, transform: (CommentThreadUi) -> CommentThreadUi) {
        _state.update { state ->
            state.copy(
                threads = state.threads.map { thread ->
                    if (thread.comment.commentId == parentId) transform(thread) else thread
                }.toImmutableList(),
                // ANZ -->
                focusedThread = state.focusedThread?.let { focused ->
                    if (focused.comment.commentId == parentId) transform(focused) else focused
                },
                // ANZ <--
            )
        }
    }
}
