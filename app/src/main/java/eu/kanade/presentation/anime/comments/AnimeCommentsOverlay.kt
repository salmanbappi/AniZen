package eu.kanade.presentation.anime.comments

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.data.comments.CommentAuthStep
import eu.kanade.tachiyomi.data.comments.CommentsUiState
import eu.kanade.tachiyomi.data.comments.KlipyGifItem
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.ResolvedCommentMedia
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.theme.active
import kotlin.math.roundToInt

private const val INITIAL_SHEET_FRACTION = 0.72f
private const val EXPANDED_SHEET_FRACTION = 0.95f
private const val SHEET_ANIM_MS = 240
private const val DISMISS_ANIM_MS = 170
private const val PREFETCH_REMAINING_ITEMS = 3
private val DISMISS_DRAG_THRESHOLD_DP = 64.dp
private val EXPAND_DRAG_THRESHOLD_DP = 40.dp
private val DISMISS_FLING_VELOCITY_DP = 450.dp

@Immutable
data class AnimeCommentsOverlayActions(
    val onDismiss: () -> Unit,
    val onAnilistLogin: () -> Unit,
    val onSyncAuth: () -> Unit,
    val onAcceptRules: () -> Unit,
    val onRefresh: () -> Unit,
    val onLoadMore: () -> Unit,
    val onApplyFilter: (CommentSort, List<Int>, Boolean) -> Unit,
    val onSearchQuery: (String) -> Unit,
    val onSearchMedia: suspend (String) -> List<ResolvedCommentMedia>,
    val onSelectMedia: (ResolvedCommentMedia) -> Unit,
    val onVote: (Long, Int) -> Unit,
    val onReply: (DantotsuComment) -> Unit,
    val onEdit: (DantotsuComment) -> Unit,
    val onDelete: (Long) -> Unit,
    val onReport: (DantotsuComment) -> Unit,
    val onToggleReplies: (Long) -> Unit,
    val onLoadMoreReplies: (Long) -> Unit,
    val onAttachImageUri: (Uri) -> Unit,
    val onSearchGifs: suspend (String) -> Result<List<KlipyGifItem>>,
    val onAttachGifUrl: (String) -> Unit,
    val onRemoveAttachment: (String) -> Unit,
    val onCancelComposerContext: () -> Unit,
    val onSubmit: (String, Boolean) -> Unit,
    val onDismissWarning: () -> Unit,
    val onEpisodeJump: (Int) -> Unit,
)

@Composable
fun AnimeCommentsOverlay(
    animeTitle: String,
    uiState: CommentsUiState,
    hasAnilistAccount: Boolean,
    actions: AnimeCommentsOverlayActions,
    modifier: Modifier = Modifier,
) {
    var sheetExpanded by remember { mutableStateOf(false) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showMediaPicker by remember { mutableStateOf(false) }
    var showGifPicker by remember { mutableStateOf(false) }
    var showRulesInfo by remember { mutableStateOf(false) }
    var pendingReport by remember { mutableStateOf<DantotsuComment?>(null) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }

    // Layer 3 -> Layer 2 -> Layer 1 BackHandler unwinding
    BackHandler(enabled = uiState.isOpen) {
        when {
            lightboxUrl != null -> lightboxUrl = null
            pendingReport != null -> pendingReport = null
            showGifPicker -> showGifPicker = false
            showRulesInfo -> showRulesInfo = false
            showMediaPicker -> showMediaPicker = false
            showSearchDialog -> showSearchDialog = false
            showFilterDialog -> showFilterDialog = false
            uiState.pendingWarning != null -> actions.onDismissWarning()
            else -> actions.onDismiss()
        }
    }

    AnimatedVisibility(
        visible = uiState.isOpen,
        enter = fadeIn(tween(SHEET_ANIM_MS)),
        exit = fadeOut(tween(SHEET_ANIM_MS)),
        modifier = modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            // ANZ -->
            val scope = rememberCoroutineScope()
            val density = LocalDensity.current
            val imeVisible = WindowInsets.isImeVisible
            val effectiveExpanded = sheetExpanded || imeVisible
            val listState = rememberLazyListState()
            val targetHeight by animateDpAsState(
                targetValue = maxHeight * if (effectiveExpanded) EXPANDED_SHEET_FRACTION else INITIAL_SHEET_FRACTION,
                animationSpec = tween(durationMillis = SHEET_ANIM_MS, easing = FastOutSlowInEasing),
                label = "comments_sheet_height",
            )
            val sheetHeightPx = with(density) { targetHeight.toPx() }.coerceAtLeast(1f)
            val latestSheetHeightPx by rememberUpdatedState(sheetHeightPx)
            val dismissThresholdPx = with(density) { DISMISS_DRAG_THRESHOLD_DP.toPx() }
            val expandThresholdPx = with(density) { EXPAND_DRAG_THRESHOLD_DP.toPx() }
            val dismissVelocityPx = with(density) { DISMISS_FLING_VELOCITY_DP.toPx() }
            val dismissOffset = remember { Animatable(0f) }
            var upwardDragAccumulated by remember { mutableFloatStateOf(0f) }
            var allowNestedPullToDismiss by remember { mutableStateOf(false) }

            LaunchedEffect(uiState.isOpen) {
                if (uiState.isOpen) {
                    dismissOffset.snapTo(0f)
                    upwardDragAccumulated = 0f
                    allowNestedPullToDismiss = false
                }
            }

            val settleOrDismiss: (Float) -> Unit = { velocityY ->
                scope.launch {
                    val shouldDismiss = dismissOffset.value >= dismissThresholdPx || velocityY >= dismissVelocityPx
                    if (shouldDismiss) {
                        dismissOffset.animateTo(
                            targetValue = latestSheetHeightPx,
                            animationSpec = tween(durationMillis = DISMISS_ANIM_MS, easing = FastOutSlowInEasing),
                        )
                        actions.onDismiss()
                    } else {
                        dismissOffset.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = DISMISS_ANIM_MS, easing = FastOutSlowInEasing),
                        )
                    }
                    upwardDragAccumulated = 0f
                }
            }

            val sheetNestedScroll = remember(dismissThresholdPx, dismissVelocityPx) {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (source != NestedScrollSource.UserInput) return Offset.Zero
                        val dy = available.y
                        if (dy < 0f && dismissOffset.value > 0f) {
                            val next = (dismissOffset.value + dy).coerceAtLeast(0f)
                            val consumed = next - dismissOffset.value
                            scope.launch { dismissOffset.snapTo(next) }
                            return Offset(0f, consumed)
                        }
                        return Offset.Zero
                    }

                    override fun onPostScroll(
                        consumed: Offset,
                        available: Offset,
                        source: NestedScrollSource,
                    ): Offset {
                        if (source != NestedScrollSource.UserInput) return Offset.Zero
                        if (consumed.y != 0f) {
                            // Child scrolled during this gesture; stop at top rather than pulling sheet down.
                            allowNestedPullToDismiss = false
                            return Offset.Zero
                        }
                        val dy = available.y
                        if (dy > 0f && allowNestedPullToDismiss) {
                            val next = (dismissOffset.value + dy).coerceAtLeast(0f)
                            scope.launch { dismissOffset.snapTo(next) }
                            return Offset(0f, dy)
                        }
                        return Offset.Zero
                    }

                    override suspend fun onPreFling(available: Velocity): Velocity {
                        if (dismissOffset.value > 0f) {
                            settleOrDismiss(available.y)
                            return available
                        }
                        return Velocity.Zero
                    }

                    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                        val canFlingDismiss = dismissOffset.value > 0f ||
                            (allowNestedPullToDismiss && available.y >= dismissVelocityPx)
                        if (canFlingDismiss) {
                            settleOrDismiss(available.y)
                            return available
                        }
                        return Velocity.Zero
                    }
                }
            }

            val scrimFactor = (1f - (dismissOffset.value / sheetHeightPx)).coerceIn(0f, 1f)

            // Layer 1 Scrim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.56f * scrimFactor))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = actions.onDismiss,
                    ),
            )

            // Layer 1 Bottom Sheet Overlay
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .statusBarsPadding()
                    .widthIn(max = 620.dp)
                    .fillMaxWidth()
                    .height(targetHeight)
                    .offset { IntOffset(0, dismissOffset.value.roundToInt()) }
                    .pointerInput(listState) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press && event.changes.count { it.pressed } == 1) {
                                    allowNestedPullToDismiss = !listState.canScrollBackward
                                }
                            }
                        }
                    }
                    .nestedScroll(sheetNestedScroll)
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { delta ->
                            if (delta > 0f || dismissOffset.value > 0f) {
                                upwardDragAccumulated = 0f
                                val next = (dismissOffset.value + delta).coerceAtLeast(0f)
                                scope.launch { dismissOffset.snapTo(next) }
                            } else if (delta < 0f && !effectiveExpanded) {
                                upwardDragAccumulated += delta
                                if (upwardDragAccumulated <= -expandThresholdPx) {
                                    sheetExpanded = true
                                    upwardDragAccumulated = 0f
                                }
                            }
                        },
                        onDragStopped = { velocity ->
                            if (dismissOffset.value > 0f || velocity >= dismissVelocityPx) {
                                settleOrDismiss(velocity)
                            }
                            upwardDragAccumulated = 0f
                        },
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .animateEnterExit(
                        enter = slideInVertically(tween(SHEET_ANIM_MS, easing = FastOutSlowInEasing)) { it },
                        exit = slideOutVertically(tween(SHEET_ANIM_MS, easing = FastOutSlowInEasing)) { it },
                    ),
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 3.dp,
            ) {
                CommentsSheetBody(
                    animeTitle = animeTitle,
                    uiState = uiState,
                    hasAnilistAccount = hasAnilistAccount,
                    listState = listState,
                    actions = actions,
                    onToggleExpandSheet = { sheetExpanded = !sheetExpanded },
                    onOpenFilter = { showFilterDialog = true },
                    onOpenSearch = { showSearchDialog = true },
                    onOpenMediaPicker = { showMediaPicker = true },
                    onOpenGifPicker = { showGifPicker = true },
                    onOpenRules = { showRulesInfo = true },
                    onRequestReport = { pendingReport = it },
                    onOpenImage = { lightboxUrl = it },
                )
            }
            // ANZ <--

            // Layer 2 Sub-Overlays
            if (showFilterDialog) {
                CommentFilterDialog(
                    currentFilter = uiState.filter,
                    episodeOptions = uiState.episodeOptions,
                    currentEpisode = uiState.currentWatchingEpisode,
                    onApply = actions.onApplyFilter,
                    onDismiss = { showFilterDialog = false },
                )
            }

            if (showSearchDialog) {
                CommentSearchDialog(
                    initialQuery = uiState.filter.searchQuery,
                    onSearch = actions.onSearchQuery,
                    onDismiss = { showSearchDialog = false },
                )
            }

            if (showMediaPicker) {
                CommentMediaPickerDialog(
                    initialQuery = uiState.resolvedMedia?.title ?: animeTitle,
                    onSearchMedia = actions.onSearchMedia,
                    onSelectMedia = actions.onSelectMedia,
                    onDismiss = { showMediaPicker = false },
                )
            }

            if (showRulesInfo) {
                CommentRulesModal(onDismiss = { showRulesInfo = false })
            }

            if (showGifPicker) {
                CommentGifPickerModal(
                    onSearchGifs = actions.onSearchGifs,
                    onSelectGif = actions.onAttachGifUrl,
                    onDismiss = { showGifPicker = false },
                )
            }

            uiState.pendingWarning?.let { warning ->
                CommentPreSubmitWarningDialog(
                    warning = warning,
                    onPostAnyway = {
                        actions.onSubmit(uiState.pendingSubmitText.orEmpty(), true)
                    },
                    onDismiss = actions.onDismissWarning,
                )
            }

            pendingReport?.let { target ->
                CommentReportDialog(
                    comment = target,
                    onConfirmReport = { actions.onReport(target) },
                    onDismiss = { pendingReport = null },
                )
            }

            // Layer 3 Fullscreen Image Lightbox
            AnimatedVisibility(
                visible = lightboxUrl != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                lightboxUrl?.let { url ->
                    CommentImageLightbox(
                        imageUrl = url,
                        onDismiss = { lightboxUrl = null },
                    )
                }
            }
        }
    }
}

@Composable
private fun CommentsSheetBody(
    animeTitle: String,
    uiState: CommentsUiState,
    hasAnilistAccount: Boolean,
    listState: LazyListState,
    actions: AnimeCommentsOverlayActions,
    onToggleExpandSheet: () -> Unit,
    onOpenFilter: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenMediaPicker: () -> Unit,
    onOpenGifPicker: () -> Unit,
    onOpenRules: () -> Unit,
    onRequestReport: (DantotsuComment) -> Unit,
    onOpenImage: (String) -> Unit,
) {
    val context = LocalContext.current
    // ANZ -->
    val composerTextState = rememberTextFieldState()
    var isComposerFocused by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    val isComposerActive = isComposerFocused ||
        imeVisible ||
        uiState.replyingTo != null ||
        uiState.editingComment != null
    // ANZ <--

    val visibleThreads = remember(uiState.threads, uiState.filter.searchQuery) {
        filterThreadsByQuery(uiState.threads, uiState.filter.searchQuery)
    }

    val shouldLoadMore by remember(uiState.page, uiState.totalPages, uiState.isLoadingMore) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            total > 0 && lastVisible >= total - PREFETCH_REMAINING_ITEMS && uiState.page < uiState.totalPages
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore && uiState.authStep == CommentAuthStep.READY && !uiState.isLoadingFeed) {
            actions.onLoadMore()
        }
    }

    // ANZ -->
    LaunchedEffect(uiState.scrollToTopNonce) {
        if (uiState.scrollToTopNonce > 0) {
            listState.animateScrollToItem(0)
        }
    }
    // ANZ <--

    val rowCallbacks = remember(actions, context) {
        CommentRowCallbacks(
            onVote = actions.onVote,
            onReply = actions.onReply,
            onEdit = actions.onEdit,
            onDelete = actions.onDelete,
            onCopy = { text -> context.copyToClipboard("Comment", text) },
            onReport = onRequestReport,
            onToggleReplies = actions.onToggleReplies,
            onLoadMoreReplies = actions.onLoadMoreReplies,
            onEpisodeMentionClick = actions.onEpisodeJump,
            onImageClick = onOpenImage,
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SheetHeaderBar(
            count = visibleThreads.size,
            isFilterActive = !uiState.filter.isDefault,
            isReady = uiState.authStep == CommentAuthStep.READY,
            onToggleExpand = onToggleExpandSheet,
            onOpenFilter = onOpenFilter,
            onOpenSearch = onOpenSearch,
            onOpenRules = onOpenRules,
            onDismiss = actions.onDismiss,
        )

        if (uiState.authStep == CommentAuthStep.READY) {
            ActiveChipsRow(
                resolvedTitle = uiState.resolvedMedia?.title,
                uiState = uiState,
                onOpenMediaPicker = onOpenMediaPicker,
                onClearEpisodes = {
                    actions.onApplyFilter(uiState.filter.sort, emptyList(), uiState.filter.blurProfanity)
                },
                onClearSearch = { actions.onSearchQuery("") },
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        // ANZ -->
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (uiState.authStep) {
                CommentAuthStep.CHECKING -> CommentFeedSkeleton(modifier = Modifier.padding(top = 12.dp))
                CommentAuthStep.NEEDS_ANILIST_LOGIN -> CommentAnilistAuthCard(
                    isChecking = false,
                    hasAnilistToken = false,
                    errorMessage = uiState.authError,
                    onLoginOrConnect = actions.onAnilistLogin,
                )
                CommentAuthStep.READY_TO_EXCHANGE -> CommentAnilistAuthCard(
                    isChecking = false,
                    hasAnilistToken = hasAnilistAccount,
                    errorMessage = uiState.authError,
                    onLoginOrConnect = actions.onSyncAuth,
                )
                CommentAuthStep.NEEDS_RULES_ACCEPTANCE -> CommentRulesGateCard(
                    onAgree = actions.onAcceptRules,
                    onDecline = actions.onDismiss,
                )
                CommentAuthStep.BANNED -> StatusPlaceholder(
                    title = "Account restricted",
                    subtitle = "This AniList account is currently restricted on Dantotsu Comment DB.",
                    actionLabel = null,
                    onAction = null,
                )
                CommentAuthStep.READY -> {
                    when {
                        uiState.isLoadingFeed -> CommentFeedSkeleton(modifier = Modifier.padding(top = 12.dp))
                        uiState.mediaResolveFailed -> StatusPlaceholder(
                            title = "Could not match \"$animeTitle\" on AniList",
                            subtitle = "Pick the matching AniList title manually to load comments.",
                            actionLabel = "Select AniList Entry",
                            onAction = onOpenMediaPicker,
                        )
                        uiState.feedError != null -> StatusPlaceholder(
                            title = "Unable to load comments",
                            subtitle = uiState.feedError,
                            actionLabel = "Retry",
                            onAction = actions.onRefresh,
                        )
                        visibleThreads.isEmpty() -> StatusPlaceholder(
                            title = if (uiState.filter.searchQuery.isNotBlank()) {
                                "No matching comments"
                            } else {
                                "No comments yet"
                            },
                            subtitle = if (uiState.filter.searchQuery.isNotBlank()) {
                                "Try clearing your search or episode filter."
                            } else {
                                "Start the discussion below."
                            },
                            actionLabel = if (uiState.filter.isDefault) null else "Reset filters",
                            onAction = {
                                actions.onApplyFilter(CommentSort.NEWEST, emptyList(), uiState.filter.blurProfanity)
                                actions.onSearchQuery("")
                            },
                        )
                        else -> LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 12.dp),
                        ) {
                            items(
                                items = visibleThreads,
                                key = { it.comment.commentId },
                                contentType = { "comment_thread" },
                            ) { thread ->
                                CommentThreadItem(
                                    thread = thread,
                                    currentUserId = uiState.currentUser?.userId,
                                    blurProfanity = uiState.filter.blurProfanity,
                                    callbacks = rowCallbacks,
                                )
                            }
                            if (uiState.isLoadingMore) {
                                item(key = "comments_footer_skeleton") {
                                    CommentFooterSkeleton()
                                }
                            }
                        }
                    }
                }
            }
            if (uiState.authStep == CommentAuthStep.READY && uiState.resolvedMedia != null) {
                val popupMaxHeight = (maxHeight * 0.48f).coerceIn(72.dp, 156.dp).coerceAtMost(maxHeight)
                CommentMentionPopupHost(
                    textFieldState = composerTextState,
                    uiState = uiState,
                    isComposerActive = isComposerActive,
                    maxPopupHeight = popupMaxHeight,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        if (uiState.authStep == CommentAuthStep.READY && uiState.resolvedMedia != null) {
            CommentComposerArea(
                uiState = uiState,
                textFieldState = composerTextState,
                onFocusChanged = { isComposerFocused = it },
                callbacks = remember(actions) {
                    CommentComposerCallbacks(
                        onSubmit = { text -> actions.onSubmit(text, false) },
                        onAttachImageUri = actions.onAttachImageUri,
                        onGifClick = onOpenGifPicker,
                        onRemoveAttachment = actions.onRemoveAttachment,
                        onCancelContext = actions.onCancelComposerContext,
                    )
                },
            )
        }
        // ANZ <--
    }
}

@Composable
private fun SheetHeaderBar(
    count: Int,
    isFilterActive: Boolean,
    isReady: Boolean,
    onToggleExpand: () -> Unit,
    onOpenFilter: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenRules: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 10.dp, bottom = 4.dp)
                .size(width = 36.dp, height = 4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                .clickable(onClick = onToggleExpand),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Comments",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
                if (isReady && count > 0) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isReady) {
                    IconButton(onClick = onOpenFilter) {
                        Icon(
                            imageVector = Icons.Outlined.FilterList,
                            contentDescription = "Filter comments",
                            tint = if (isFilterActive) {
                                MaterialTheme.colorScheme.active
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "Search comments",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onOpenRules) {
                        Icon(
                            imageVector = Icons.Outlined.Gavel,
                            contentDescription = "Community rules",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close comments",
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveChipsRow(
    resolvedTitle: String?,
    uiState: CommentsUiState,
    onOpenMediaPicker: () -> Unit,
    onClearEpisodes: () -> Unit,
    onClearSearch: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!resolvedTitle.isNullOrBlank()) {
            InputChip(
                selected = false,
                onClick = onOpenMediaPicker,
                label = {
                    Text(
                        text = resolvedTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Tune,
                        contentDescription = "Change matched AniList entry",
                        modifier = Modifier.size(14.dp),
                    )
                },
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (uiState.filter.selectedEpisodes.isNotEmpty()) {
            val epLabel = if (uiState.filter.selectedEpisodes.size == 1) {
                "Ep ${uiState.filter.selectedEpisodes.first()}"
            } else {
                "${uiState.filter.selectedEpisodes.size} eps"
            }
            InputChip(
                selected = true,
                onClick = onClearEpisodes,
                label = { Text(epLabel) },
                trailingIcon = {
                    Icon(Icons.Outlined.Close, contentDescription = "Clear episode filter", modifier = Modifier.size(14.dp))
                },
            )
        }
        if (uiState.filter.searchQuery.isNotBlank()) {
            InputChip(
                selected = true,
                onClick = onClearSearch,
                label = { Text("\"${uiState.filter.searchQuery}\"") },
                trailingIcon = {
                    Icon(Icons.Outlined.Close, contentDescription = "Clear search", modifier = Modifier.size(14.dp))
                },
            )
        }
    }
}

@Composable
private fun StatusPlaceholder(
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Button(onClick = onAction) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.size(6.dp))
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun CommentRulesModal(onDismiss: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 460.dp)
                .clickable(onClick = {}),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            CommentRulesGateCard(onAgree = onDismiss, onDecline = onDismiss)
        }
    }
}

@Composable
private fun CommentImageLightbox(
    imageUrl: String,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = imageUrl,
            contentDescription = "Full image",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        )
        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(12.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.5f)),
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Close image",
                tint = Color.White,
            )
        }
    }
}

private fun filterThreadsByQuery(
    threads: List<CommentThreadUi>,
    query: String,
): List<CommentThreadUi> {
    if (query.isBlank()) return threads
    return threads.filter { thread ->
        thread.comment.content.contains(query, ignoreCase = true) ||
            thread.comment.resolvedUsername.contains(query, ignoreCase = true) ||
            thread.replies.any {
                it.content.contains(query, ignoreCase = true) ||
                    it.resolvedUsername.contains(query, ignoreCase = true)
            }
    }
}
