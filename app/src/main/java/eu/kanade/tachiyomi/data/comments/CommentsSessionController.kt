package eu.kanade.tachiyomi.data.comments

import android.net.Uri
import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.data.comments.model.CommentAttachment
import eu.kanade.tachiyomi.data.comments.model.CommentEpisodeOption
import eu.kanade.tachiyomi.data.comments.model.CommentFilterState
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.DantotsuUser
import eu.kanade.tachiyomi.data.comments.model.ResolvedCommentMedia
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.ui.anime.track.TrackItem
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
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
)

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
    private val nextOptimisticId = AtomicLong(-1L)

    fun open(
        anime: Anime,
        trackItems: List<TrackItem>,
        episodeOptions: List<CommentEpisodeOption>,
        currentEpisode: Int?,
    ) {
        currentAnime = anime
        currentTrackItems = trackItems
        _state.update {
            it.copy(
                isOpen = true,
                authError = null,
                feedError = null,
                mediaResolveFailed = false,
                episodeOptions = episodeOptions.toImmutableList(),
                currentWatchingEpisode = currentEpisode,
                filter = it.filter.copy(blurProfanity = prefs.blurProfanity().get()),
            )
        }
        evaluateSessionAndLoad()
    }

    fun close() {
        _state.update {
            it.copy(
                isOpen = false,
                pendingWarning = null,
                pendingSubmitText = null,
                statusMessage = null,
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
                val auth = api.authenticate(anilistToken)
                prefs.saveSession(auth.authToken, auth.user)
                auth.user
            }.onSuccess { user ->
                applyAuthenticatedUser(user)
            }.onFailure { err ->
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

    fun loadNextPage() {
        val snapshot = _state.value
        if (snapshot.isLoadingFeed || snapshot.isLoadingMore || snapshot.page >= snapshot.totalPages) return
        val mediaId = snapshot.resolvedMedia?.mediaId ?: return
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        val nextPage = snapshot.page + 1

        scope.launch {
            _state.update { it.copy(isLoadingMore = true, feedError = null) }
            runCatching {
                feedLoader.fetchPageWithFilter(token, mediaId, nextPage, snapshot.filter)
            }.onSuccess { (items, totalPages) ->
                val merged = (_state.value.threads + items.map { CommentThreadUi(comment = it) })
                    .distinctBy { it.comment.commentId }
                    .toImmutableList()
                _state.update {
                    it.copy(
                        isLoadingMore = false,
                        threads = merged,
                        page = nextPage,
                        totalPages = totalPages.coerceAtLeast(nextPage),
                    )
                }
            }.onFailure { err ->
                handleApiError(err, isInitialLoad = false)
            }
        }
    }

    fun loadReplies(parentCommentId: Long, loadNextPage: Boolean = false) {
        val current = _state.value.threads.firstOrNull { it.comment.commentId == parentCommentId } ?: return
        if (!loadNextPage && current.repliesExpanded) {
            updateThread(parentCommentId) { it.copy(repliesExpanded = false) }
            return
        }
        if (!loadNextPage && current.replies.isNotEmpty()) {
            updateThread(parentCommentId) { it.copy(repliesExpanded = true) }
            return
        }
        val targetPage = if (loadNextPage) {
            if (current.isLoadingReplies || current.repliesPage >= current.repliesTotalPages) return
            current.repliesPage + 1
        } else {
            1
        }
        loadRepliesPage(parentCommentId, page = targetPage)
    }

    fun applyFilter(sort: CommentSort, selectedEpisodes: List<Int>, blurProfanity: Boolean) {
        prefs.blurProfanity().set(blurProfanity)
        val normalizedEpisodes = selectedEpisodes.distinct().sorted().toImmutableList()
        val prev = _state.value.filter
        val needsReload = prev.sort != sort || prev.selectedEpisodes != normalizedEpisodes
        _state.update {
            it.copy(
                filter = it.filter.copy(
                    sort = sort,
                    selectedEpisodes = normalizedEpisodes,
                    blurProfanity = blurProfanity,
                ),
            )
        }
        if (needsReload && _state.value.authStep == CommentAuthStep.READY) {
            resolveMediaAndLoadFirstPage(skipResolve = _state.value.resolvedMedia != null)
        }
    }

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
        val prevVote = CommentThreadMutations.findComment(prevThreads, commentId)?.userVoteType ?: DantotsuComment.VOTE_NONE
        val finalVote = if (prevVote == targetVote) DantotsuComment.VOTE_NONE else targetVote

        _state.update { state ->
            state.copy(threads = CommentThreadMutations.applyVote(state.threads, commentId, prevVote, finalVote))
        }

        scope.launch {
            runCatching {
                api.vote(token, commentId, finalVote)
            }.onFailure { err ->
                logcat(LogPriority.WARN, err)
                _state.update {
                    it.copy(
                        threads = prevThreads,
                        statusMessage = err.message ?: "Failed to update vote.",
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
                    statusMessage = result.exceptionOrNull()?.message,
                )
            }
        }
    }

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
        val replying = snapshot.replyingTo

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
                    api.editComment(token, editing.commentId, combinedContent)
                }.onSuccess {
                    _state.update { state ->
                        state.copy(
                            isSubmitting = false,
                            editingComment = null,
                            attachments = persistentListOf(),
                            threads = CommentThreadMutations.updateContent(
                                state.threads,
                                editing.commentId,
                                combinedContent,
                            ),
                        )
                    }
                }.onFailure { err ->
                    _state.update {
                        it.copy(isSubmitting = false, statusMessage = err.message ?: "Failed to edit comment.")
                    }
                }
            }
            return
        }

        // ANZ -->
        // Keep 2-level YouTube threading: replies to a nested reply anchor to its root parent
        val rootParentId = replying?.let { it.parentCommentId ?: it.commentId }
        val activeTag = snapshot.filter.selectedEpisodes.singleOrNull()
            ?: CommentThreadMutations.extractEpisodeTag(combinedContent)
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
                pendingWarning = null,
                pendingSubmitText = null,
                threads = updatedThreads,
                scrollToTopNonce = if (rootParentId == null) state.scrollToTopNonce + 1 else state.scrollToTopNonce,
            )
        }

        scope.launch {
            runCatching {
                api.postComment(
                    authToken = token,
                    userId = user.userId,
                    mediaId = mediaId,
                    content = combinedContent,
                    tag = activeTag,
                    parentCommentId = rootParentId,
                )
            }.onSuccess { created ->
                if (created != null) {
                    val confirmed = created.copy(
                        username = created.username?.takeIf { it.isNotBlank() } ?: user.username,
                        profilePictureUrl = created.profilePictureUrl ?: user.profilePictureUrl,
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
                _state.update { state ->
                    state.copy(
                        threads = CommentThreadMutations.removeOptimisticComment(state.threads, optimisticId),
                        statusMessage = err.message ?: "Failed to post comment.",
                    )
                }
            }
        }
        // ANZ <--
    }

    fun clearTransientAlerts() {
        _state.update { it.copy(pendingWarning = null, pendingSubmitText = null, statusMessage = null) }
    }

    fun deleteComment(commentId: Long) {
        if (commentId <= 0L) return
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        scope.launch {
            runCatching {
                api.deleteComment(token, commentId)
            }.onSuccess {
                _state.update { state ->
                    state.copy(threads = CommentThreadMutations.markDeleted(state.threads, commentId))
                }
            }.onFailure { err ->
                _state.update { it.copy(statusMessage = err.message ?: "Failed to delete comment.") }
            }
        }
    }

    fun reportComment(comment: DantotsuComment) {
        if (comment.commentId <= 0L) return
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        val reporter = _state.value.currentUser?.username ?: return
        val mediaName = _state.value.resolvedMedia?.title ?: currentAnime?.title ?: "Unknown"
        scope.launch {
            runCatching {
                api.reportComment(
                    authToken = token,
                    commentId = comment.commentId,
                    username = comment.resolvedUsername,
                    mediaName = mediaName,
                    reporter = reporter,
                    reportedId = comment.userId,
                )
            }.onSuccess {
                _state.update { it.copy(statusMessage = "Comment reported.") }
            }.onFailure { err ->
                _state.update { it.copy(statusMessage = err.message ?: "Failed to report comment.") }
            }
        }
    }

    private fun evaluateSessionAndLoad() {
        val cachedToken = prefs.authToken().get()
        val cachedUser = prefs.loadCachedUser()
        if (cachedToken.isNotBlank() && cachedUser != null) {
            applyAuthenticatedUser(cachedUser)
            scope.launch {
                runCatching { api.getCurrentUser(cachedToken) }
                    .onSuccess { fresh ->
                        prefs.saveUser(fresh)
                        if (fresh.banned) {
                            _state.update { it.copy(currentUser = fresh, authStep = CommentAuthStep.BANNED) }
                        } else {
                            _state.update { it.copy(currentUser = fresh) }
                        }
                    }
                    .onFailure { err ->
                        if (err is DantotsuUnauthorizedException) {
                            prefs.clearSession()
                            syncAnilistAuth()
                        }
                    }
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
        }
    }

    private fun resolveMediaAndLoadFirstPage(skipResolve: Boolean = false) {
        val anime = currentAnime ?: return
        loadJob?.cancel()
        loadJob = scope.launch {
            _state.update {
                it.copy(
                    isResolvingMedia = !skipResolve,
                    isLoadingFeed = true,
                    mediaResolveFailed = false,
                    feedError = null,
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
                    )
                }
                return@launch
            }
            _state.update { it.copy(isResolvingMedia = false, resolvedMedia = resolved) }
            val token = prefs.authToken().get()
            if (token.isBlank()) {
                _state.update { it.copy(isLoadingFeed = false, authStep = CommentAuthStep.NEEDS_ANILIST_LOGIN) }
                return@launch
            }
            runCatching {
                feedLoader.fetchPageWithFilter(token, resolved.mediaId, page = 1, filter = _state.value.filter)
            }.onSuccess { (items, totalPages) ->
                _state.update {
                    it.copy(
                        isLoadingFeed = false,
                        threads = items.map { c -> CommentThreadUi(comment = c) }.toImmutableList(),
                        page = 1,
                        totalPages = totalPages.coerceAtLeast(1),
                    )
                }
            }.onFailure { err ->
                handleApiError(err, isInitialLoad = true)
            }
        }
    }

    private fun loadRepliesPage(parentCommentId: Long, page: Int) {
        val token = prefs.authToken().get().takeIf { it.isNotBlank() } ?: return
        scope.launch {
            updateThread(parentCommentId) {
                it.copy(repliesExpanded = true, isLoadingReplies = true, repliesError = null)
            }
            runCatching {
                api.getReplies(token, parentCommentId, page)
            }.onSuccess { res ->
                updateThread(parentCommentId) { thread ->
                    val combined = if (page == 1) res.comments else thread.replies + res.comments
                    thread.copy(
                        replies = combined.distinctBy { it.commentId }.toImmutableList(),
                        repliesExpanded = true,
                        isLoadingReplies = false,
                        repliesPage = page,
                        repliesTotalPages = res.totalPages.coerceAtLeast(page),
                    )
                }
            }.onFailure { err ->
                updateThread(parentCommentId) {
                    it.copy(isLoadingReplies = false, repliesError = err.message ?: "Failed to load replies.")
                }
            }
        }
    }

    private fun handleApiError(err: Throwable, isInitialLoad: Boolean) {
        logcat(LogPriority.ERROR, err)
        if (err is DantotsuUnauthorizedException) {
            prefs.clearSession()
            _state.update {
                it.copy(
                    isLoadingFeed = false,
                    isLoadingMore = false,
                    authStep = CommentAuthStep.READY_TO_EXCHANGE,
                    authError = "Session expired. Reconnecting…",
                )
            }
            syncAnilistAuth()
            return
        }
        _state.update {
            it.copy(
                isLoadingFeed = false,
                isLoadingMore = false,
                feedError = if (isInitialLoad) err.message ?: "Failed to load comments." else it.feedError,
                statusMessage = if (!isInitialLoad) err.message else null,
            )
        }
    }

    private fun updateThread(parentId: Long, transform: (CommentThreadUi) -> CommentThreadUi) {
        _state.update { state ->
            state.copy(
                threads = state.threads.map { thread ->
                    if (thread.comment.commentId == parentId) transform(thread) else thread
                }.toImmutableList(),
            )
        }
    }
}
