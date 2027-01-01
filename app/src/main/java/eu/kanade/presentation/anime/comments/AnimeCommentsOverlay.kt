package eu.kanade.presentation.anime.comments

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import eu.kanade.tachiyomi.data.comments.CommentAuthStep
import eu.kanade.tachiyomi.data.comments.CommentsUiState
import eu.kanade.tachiyomi.data.comments.KlipyGifItem
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.DantotsuReplyNotification
import eu.kanade.tachiyomi.data.comments.model.ResolvedCommentMedia
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.automirroredrounded.Sort
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.icons.materialsymbols.rounded.Image
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.rounded.Search
import mihon.icons.materialsymbols.rounded.Tune
import mihon.icons.materialsymbols.roundedfilled.Warning

private const val INITIAL_SHEET_FRACTION = 0.72f
private const val EXPANDED_SHEET_FRACTION = 0.95f
private const val SHEET_ANIM_MS = 240
private const val DISMISS_ANIM_MS = 170

// ANZ -->
private const val MAX_LIGHTBOX_ZOOM = 4f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val MIN_ACTIVE_ZOOM = 1.01f
private const val DOUBLE_TAP_THRESHOLD = 1.05f
private const val PREFETCH_REMAINING_ITEMS = 3
private val DISMISS_DRAG_THRESHOLD_DP = 64.dp
private val COLLAPSE_DRAG_THRESHOLD_DP = 44.dp
private val EXPAND_DRAG_THRESHOLD_DP = 40.dp
private val DISMISS_FLING_VELOCITY_DP = 450.dp
private val COLLAPSE_FLING_VELOCITY_DP = 350.dp
private val EXPAND_FLING_VELOCITY_DP = 350.dp
private val DRAG_HANDLE_TOP_PADDING = 10.dp
private val DRAG_HANDLE_BOTTOM_PADDING = 4.dp
private val DRAG_HANDLE_HORIZONTAL_PADDING = 18.dp
private val DRAG_HANDLE_PILL_WIDTH = 36.dp
private val DRAG_HANDLE_PILL_HEIGHT = 4.dp
private val HEADER_ICON_BUTTON_SIZE = 40.dp
private val UNREAD_ICON_BOX_SIZE = 24.dp
private val UNREAD_DOT_SIZE = 7.dp
private val MEDIA_CHIP_MAX_WIDTH = 132.dp
private val WARNING_BANNER_BG_ALPHA = 0.45f
private val SEARCH_CHIP_MAX_WIDTH = 160.dp
private val SEARCH_PILL_MIN_HEIGHT = 42.dp
private val TOUCH_TARGET_MIN_HEIGHT = 48.dp
private val MENTION_POPUP_MAX_HEIGHT = 260.dp
private val MENTION_POPUP_TOP_MARGIN = 8.dp
// ANZ <--

@Immutable
data class AnimeCommentsOverlayActions(
    val onDismiss: () -> Unit,
    val onAnilistLogin: () -> Unit,
    val onSyncAuth: () -> Unit,
    val onAcceptRules: () -> Unit,
    val onRefresh: () -> Unit,
    val onLoadMore: () -> Unit,
    // ANZ -->
    val onRetryLoadMore: () -> Unit,
    // ANZ <--
    val onApplyFilter: (CommentSort, List<Int>, Boolean) -> Unit,
    val onSearchQuery: (String) -> Unit,
    val onSearchMedia: suspend (String) -> List<ResolvedCommentMedia>,
    val onSelectMedia: (ResolvedCommentMedia) -> Unit,
    val onVote: (Long, Int) -> Unit,
    val onReply: (DantotsuComment) -> Unit,
    val onEdit: (DantotsuComment) -> Unit,
    val onDelete: (Long) -> Unit,
    // ANZ -->
    val onBan: (String, String) -> Unit,
    // ANZ <--
    val onReport: (DantotsuComment) -> Unit,
    val onToggleReplies: (Long) -> Unit,
    val onLoadMoreReplies: (Long) -> Unit,
    // ANZ -->
    val onRetryReplies: (Long) -> Unit,
    // ANZ <--
    val onAttachImageUri: (Uri) -> Unit,
    // ANZ -->
    val onRetryAttachment: (String) -> Unit,
    // ANZ <--
    val onSearchGifs: suspend (String) -> Result<List<KlipyGifItem>>,
    val onAttachGifUrl: (String) -> Unit,
    val onRemoveAttachment: (String) -> Unit,
    val onCancelComposerContext: () -> Unit,
    // ANZ -->
    val onSetComposerEpisodeTag: (Int?) -> Unit,
    val onEpisodeMentionAdded: () -> Unit,
    // ANZ <--
    val onSubmit: (String, Boolean) -> Unit,
    val onDismissWarning: () -> Unit,
    // ANZ -->
    val onClearStatusMessage: () -> Unit,
    val onOpenNotifications: () -> Unit,
    val onRefreshNotifications: () -> Unit,
    val onSelectNotification: (DantotsuReplyNotification) -> Unit,
    val onCloseFocusedThread: () -> Unit,
    val onRetryFocusedThread: () -> Unit,
    val onShowStatusMessage: (String) -> Unit,
    // ANZ <--
    val onEpisodeJump: (Int) -> Unit,
)

// ANZ -->
@Immutable
private data class SheetOverlayTriggers(
    val onToggleExpandSheet: () -> Unit,
    val onSearchExpandedChange: (Boolean) -> Unit,
    val onOpenFilter: () -> Unit,
    val onOpenMediaPicker: () -> Unit,
    val onOpenGifPicker: () -> Unit,
    val onOpenRules: () -> Unit,
    val onOpenNotifications: () -> Unit,
    val onRequestDelete: (DantotsuComment) -> Unit,
    val onRequestBan: (DantotsuComment) -> Unit,
    val onRequestReport: (DantotsuComment) -> Unit,
    val onOpenImage: (String) -> Unit,
)
// ANZ <--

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
    // ANZ -->
    var isSearchExpanded by remember { mutableStateOf(false) }
    // ANZ <--
    var showMediaPicker by remember { mutableStateOf(false) }
    var showGifPicker by remember { mutableStateOf(false) }
    var showRulesInfo by remember { mutableStateOf(false) }
    // ANZ -->
    var showNotifications by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<DantotsuComment?>(null) }
    var pendingBan by remember { mutableStateOf<DantotsuComment?>(null) }
    // ANZ <--
    var pendingReport by remember { mutableStateOf<DantotsuComment?>(null) }
    var lightboxUrl by remember { mutableStateOf<String?>(null) }
    // ANZ -->
    val hasFocusedThread = uiState.focusedThread != null ||
        uiState.isLoadingFocusedThread ||
        uiState.focusedThreadError != null
    // ANZ <--

    // Layer 3 -> Layer 2 -> Layer 1 BackHandler unwinding
    BackHandler(enabled = uiState.isOpen) {
        when {
            lightboxUrl != null -> lightboxUrl = null
            // ANZ -->
            pendingDelete != null -> pendingDelete = null
            pendingBan != null -> pendingBan = null
            // ANZ <--
            pendingReport != null -> pendingReport = null
            showGifPicker -> showGifPicker = false
            showRulesInfo -> showRulesInfo = false
            showMediaPicker -> showMediaPicker = false
            // ANZ -->
            hasFocusedThread -> actions.onCloseFocusedThread()
            showNotifications -> showNotifications = false
            showFilterDialog -> showFilterDialog = false
            uiState.pendingWarning != null -> actions.onDismissWarning()
            isSearchExpanded -> isSearchExpanded = false
            // ANZ <--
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
            val effectiveExpanded = sheetExpanded
            val listState = rememberLazyListState()
            val composerTextState = rememberTextFieldState()
            var isComposerFocused by remember { mutableStateOf(false) }
            var composerHeightPx by remember { mutableIntStateOf(0) }
            val isComposerActive = isComposerFocused ||
                imeVisible ||
                uiState.replyingTo != null ||
                uiState.editingComment != null
            val hasComposer = uiState.authStep == CommentAuthStep.READY && uiState.resolvedMedia != null
            val peekHeightPx = with(density) { (maxHeight * INITIAL_SHEET_FRACTION).toPx() }.coerceAtLeast(1f)
            val expandedHeightPx = with(density) { (maxHeight * EXPANDED_SHEET_FRACTION).toPx() }.coerceAtLeast(1f)
            val latestPeekHeightPx by rememberUpdatedState(peekHeightPx)
            val latestExpandedHeightPx by rememberUpdatedState(expandedHeightPx)
            val latestSheetExpanded by rememberUpdatedState(sheetExpanded)
            val latestImeVisible by rememberUpdatedState(imeVisible)
            val dismissThresholdPx = with(density) { DISMISS_DRAG_THRESHOLD_DP.toPx() }
            val collapseThresholdPx = with(density) { COLLAPSE_DRAG_THRESHOLD_DP.toPx() }
            val expandThresholdPx = with(density) { EXPAND_DRAG_THRESHOLD_DP.toPx() }
            val dismissVelocityPx = with(density) { DISMISS_FLING_VELOCITY_DP.toPx() }
            val collapseVelocityPx = with(density) { COLLAPSE_FLING_VELOCITY_DP.toPx() }
            val expandVelocityPx = with(density) { EXPAND_FLING_VELOCITY_DP.toPx() }
            var sheetPositionPx by remember { mutableFloatStateOf(peekHeightPx) }
            var settleJob by remember { mutableStateOf<Job?>(null) }
            var isDraggingSheet by remember { mutableStateOf(false) }
            var allowNestedPullToDismiss by remember { mutableStateOf(false) }

            val animateSheetTo: (Float, Float, (() -> Unit)?) -> Unit = { target, velocityY, onFinished ->
                settleJob?.cancel()
                settleJob = scope.launch {
                    animate(
                        initialValue = sheetPositionPx,
                        targetValue = target,
                        initialVelocity = -velocityY,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    ) { value, _ ->
                        sheetPositionPx = value
                    }
                    onFinished?.invoke()
                }
            }

            LaunchedEffect(uiState.isOpen) {
                if (uiState.isOpen) {
                    settleJob?.cancel()
                    sheetExpanded = false
                    isSearchExpanded = false
                    isDraggingSheet = false
                    allowNestedPullToDismiss = false
                    sheetPositionPx = latestPeekHeightPx
                }
            }

            LaunchedEffect(effectiveExpanded, peekHeightPx, expandedHeightPx) {
                if (!isDraggingSheet && settleJob?.isActive != true) {
                    val target = if (effectiveExpanded) expandedHeightPx else peekHeightPx
                    if (sheetPositionPx != target) {
                        animateSheetTo(target, 0f, null)
                    }
                }
            }

            val settleSheet: (Float) -> Unit = { velocityY ->
                isDraggingSheet = false
                val peek = latestPeekHeightPx
                val expanded = latestExpandedHeightPx
                val current = sheetPositionPx
                when {
                    current < peek -> {
                        val shouldDismiss = (peek - current) >= dismissThresholdPx || velocityY >= dismissVelocityPx
                        if (shouldDismiss) {
                            animateSheetTo(0f, velocityY) { actions.onDismiss() }
                        } else {
                            sheetExpanded = false
                            animateSheetTo(peek, velocityY, null)
                        }
                    }
                    velocityY >= collapseVelocityPx && !latestImeVisible -> {
                        sheetExpanded = false
                        animateSheetTo(peek, velocityY, null)
                    }
                    velocityY <= -expandVelocityPx -> {
                        sheetExpanded = true
                        animateSheetTo(expanded, velocityY, null)
                    }
                    latestSheetExpanded || latestImeVisible -> {
                        val shouldCollapse = !latestImeVisible && (expanded - current) >= collapseThresholdPx
                        if (shouldCollapse) {
                            sheetExpanded = false
                            animateSheetTo(peek, velocityY, null)
                        } else {
                            sheetExpanded = true
                            animateSheetTo(expanded, velocityY, null)
                        }
                    }
                    else -> {
                        val shouldExpand = (current - peek) >= expandThresholdPx
                        if (shouldExpand) {
                            sheetExpanded = true
                            animateSheetTo(expanded, velocityY, null)
                        } else {
                            sheetExpanded = false
                            animateSheetTo(peek, velocityY, null)
                        }
                    }
                }
            }

            val sheetNestedScroll = remember(
                dismissThresholdPx,
                collapseThresholdPx,
                expandThresholdPx,
                dismissVelocityPx,
                collapseVelocityPx,
                expandVelocityPx,
            ) {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (source != NestedScrollSource.UserInput) return Offset.Zero
                        val dy = available.y
                        val peek = latestPeekHeightPx
                        if (dy < 0f && sheetPositionPx < peek) {
                            settleJob?.cancel()
                            isDraggingSheet = true
                            val next = (sheetPositionPx - dy).coerceAtMost(peek)
                            val consumedUp = next - sheetPositionPx
                            sheetPositionPx = next
                            return Offset(0f, -consumedUp)
                        }
                        if (dy > 0f && sheetPositionPx < peek) {
                            settleJob?.cancel()
                            isDraggingSheet = true
                            val next = (sheetPositionPx - dy).coerceAtLeast(0f)
                            val consumedDown = sheetPositionPx - next
                            sheetPositionPx = next
                            return Offset(0f, consumedDown)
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
                            settleJob?.cancel()
                            isDraggingSheet = true
                            val next = (sheetPositionPx - dy).coerceIn(0f, latestExpandedHeightPx)
                            val consumedDown = sheetPositionPx - next
                            sheetPositionPx = next
                            return Offset(0f, consumedDown)
                        }
                        return Offset.Zero
                    }

                    override suspend fun onPreFling(available: Velocity): Velocity {
                        val atRest = sheetPositionPx == latestPeekHeightPx || sheetPositionPx == latestExpandedHeightPx
                        if (isDraggingSheet || !atRest) {
                            settleSheet(available.y)
                            return available
                        }
                        return Velocity.Zero
                    }

                    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                        val flingThreshold = if (latestSheetExpanded && !latestImeVisible) {
                            collapseVelocityPx
                        } else {
                            dismissVelocityPx
                        }
                        val atRest = sheetPositionPx == latestPeekHeightPx || sheetPositionPx == latestExpandedHeightPx
                        val canFlingSettle = isDraggingSheet ||
                            !atRest ||
                            (allowNestedPullToDismiss && available.y >= flingThreshold)
                        if (canFlingSettle) {
                            settleSheet(available.y)
                            return available
                        }
                        return Velocity.Zero
                    }
                }
            }

            val scrimFactor = (sheetPositionPx / peekHeightPx).coerceIn(0f, 1f)
            val visibleHeightDp = with(density) { sheetPositionPx.coerceAtLeast(peekHeightPx).toDp() }
            val dismissTranslationY = (peekHeightPx - sheetPositionPx).coerceAtLeast(0f)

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
                    .height(visibleHeightDp)
                    .graphicsLayer { translationY = dismissTranslationY }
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
                            settleJob?.cancel()
                            isDraggingSheet = true
                            sheetPositionPx = (sheetPositionPx - delta).coerceIn(0f, latestExpandedHeightPx)
                        },
                        onDragStopped = { velocity ->
                            settleSheet(velocity)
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
                val triggers = remember {
                    SheetOverlayTriggers(
                        onToggleExpandSheet = { sheetExpanded = !sheetExpanded },
                        onSearchExpandedChange = { isSearchExpanded = it },
                        onOpenFilter = { showFilterDialog = true },
                        onOpenMediaPicker = { showMediaPicker = true },
                        onOpenGifPicker = { showGifPicker = true },
                        onOpenRules = { showRulesInfo = true },
                        onOpenNotifications = {
                            showNotifications = true
                            actions.onOpenNotifications()
                        },
                        onRequestDelete = { pendingDelete = it },
                        onRequestBan = { pendingBan = it },
                        onRequestReport = { pendingReport = it },
                        onOpenImage = { lightboxUrl = it },
                    )
                }
                CommentsSheetBody(
                    animeTitle = animeTitle,
                    uiState = uiState,
                    hasAnilistAccount = hasAnilistAccount,
                    isSearchExpanded = isSearchExpanded,
                    isSheetExpanded = effectiveExpanded,
                    listState = listState,
                    // ANZ -->
                    composerTextState = composerTextState,
                    onComposerFocusChanged = { isComposerFocused = it },
                    onComposerHeightChanged = { composerHeightPx = it },
                    // ANZ <--
                    actions = actions,
                    triggers = triggers,
                )
            }
            // ANZ <--

            // ANZ -->
            if (hasComposer && composerHeightPx > 0) {
                val statusBarTopDp = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
                val composerHeightDp = with(density) { composerHeightPx.toDp() }
                val availableAboveComposer = (maxHeight - statusBarTopDp - composerHeightDp - MENTION_POPUP_TOP_MARGIN)
                    .coerceAtLeast(0.dp)
                val popupMaxHeight = availableAboveComposer.coerceAtMost(MENTION_POPUP_MAX_HEIGHT)
                CommentMentionPopupHost(
                    textFieldState = composerTextState,
                    uiState = uiState,
                    isComposerActive = isComposerActive,
                    maxPopupHeight = popupMaxHeight,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .statusBarsPadding()
                        .widthIn(max = 620.dp)
                        .fillMaxWidth()
                        .padding(bottom = composerHeightDp)
                        .graphicsLayer { translationY = dismissTranslationY }
                        .animateEnterExit(
                            enter = slideInVertically(tween(SHEET_ANIM_MS, easing = FastOutSlowInEasing)) { it },
                            exit = slideOutVertically(tween(SHEET_ANIM_MS, easing = FastOutSlowInEasing)) { it },
                        ),
                )
            }
            // ANZ <--

            // Layer 2 Sub-Overlays
            if (showFilterDialog) {
                CommentFilterDialog(
                    currentFilter = uiState.filter,
                    episodeOptions = uiState.episodeOptions,
                    onApply = actions.onApplyFilter,
                    onDismiss = { showFilterDialog = false },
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

            // ANZ -->
            if (showNotifications) {
                CommentNotificationsModal(
                    notifications = uiState.notifications,
                    isLoading = uiState.isLoadingNotifications,
                    errorMessage = uiState.notificationsError,
                    onRefresh = actions.onRefreshNotifications,
                    onSelectNotification = { notif ->
                        showNotifications = false
                        actions.onSelectNotification(notif)
                    },
                    onDismiss = { showNotifications = false },
                )
            }

            if (hasFocusedThread) {
                val context = LocalContext.current
                val focusedCallbacks = remember(actions, context, uiState.resolvedMedia?.mediaId) {
                    CommentRowCallbacks(
                        onVote = actions.onVote,
                        onReply = { target ->
                            if (target.mediaId == uiState.resolvedMedia?.mediaId) {
                                actions.onCloseFocusedThread()
                                actions.onReply(target)
                            } else {
                                actions.onShowStatusMessage("Open that show to reply to this comment.")
                            }
                        },
                        onEdit = { target ->
                            if (target.mediaId == uiState.resolvedMedia?.mediaId) {
                                actions.onCloseFocusedThread()
                                actions.onEdit(target)
                            } else {
                                actions.onShowStatusMessage("Open that show to edit this comment.")
                            }
                        },
                        onDelete = { pendingDelete = it },
                        onBan = { pendingBan = it },
                        onCopy = { text -> context.copyToClipboard("Comment", text) },
                        onReport = { pendingReport = it },
                        onToggleReplies = actions.onToggleReplies,
                        onLoadMoreReplies = actions.onLoadMoreReplies,
                        onRetryReplies = actions.onRetryReplies,
                        onEpisodeMentionClick = { ep ->
                            actions.onCloseFocusedThread()
                            actions.onEpisodeJump(ep)
                        },
                        onImageClick = { lightboxUrl = it },
                    )
                }
                CommentFocusedThreadModal(
                    thread = uiState.focusedThread,
                    isLoading = uiState.isLoadingFocusedThread,
                    errorMessage = uiState.focusedThreadError,
                    currentUserId = uiState.currentUser?.userId,
                    canModerate = uiState.currentUser?.let { it.moderator || it.admin } == true,
                    blurProfanity = uiState.filter.blurProfanity,
                    callbacks = focusedCallbacks,
                    onRetry = actions.onRetryFocusedThread,
                    onDismiss = actions.onCloseFocusedThread,
                )
            }
            // ANZ <--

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

            // ANZ -->
            pendingDelete?.let { target ->
                CommentDeleteDialog(
                    comment = target,
                    isOwnComment = uiState.currentUser?.userId == target.userId,
                    onConfirmDelete = { actions.onDelete(target.commentId) },
                    onDismiss = { pendingDelete = null },
                )
            }
            pendingBan?.let { target ->
                CommentBanDialog(
                    comment = target,
                    onConfirmBan = { actions.onBan(target.userId, target.resolvedUsername) },
                    onDismiss = { pendingBan = null },
                )
            }
            // ANZ <--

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

// ANZ -->
@Composable
private fun CommentsSheetBody(
    animeTitle: String,
    uiState: CommentsUiState,
    hasAnilistAccount: Boolean,
    isSearchExpanded: Boolean,
    isSheetExpanded: Boolean,
    listState: LazyListState,
    composerTextState: TextFieldState,
    onComposerFocusChanged: (Boolean) -> Unit,
    onComposerHeightChanged: (Int) -> Unit,
    actions: AnimeCommentsOverlayActions,
    triggers: SheetOverlayTriggers,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var warningBannerDismissed by remember(uiState.currentUser?.warnings) { mutableStateOf(false) }

    LaunchedEffect(uiState.statusMessage) {
        val message = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        snackbarHostState.showSnackbar(
            message = message,
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
        actions.onClearStatusMessage()
    }

    val visibleThreads = remember(uiState.threads, uiState.filter.searchQuery) {
        filterThreadsByQuery(uiState.threads, uiState.filter.searchQuery)
    }

    val shouldLoadMore by remember(
        uiState.hasMorePages,
        uiState.isLoadingMore,
        uiState.loadMoreError,
        uiState.filter.searchQuery,
    ) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = listState.layoutInfo.totalItemsCount
            val canAutoPrefetch = uiState.hasMorePages &&
                !uiState.isLoadingMore &&
                uiState.loadMoreError == null &&
                uiState.filter.searchQuery.isBlank()
            canAutoPrefetch && total > 0 && lastVisible >= total - PREFETCH_REMAINING_ITEMS
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore && uiState.authStep == CommentAuthStep.READY && !uiState.isLoadingFeed) {
            actions.onLoadMore()
        }
    }

    var lastHandledScrollNonce by remember { mutableIntStateOf(uiState.scrollToTopNonce) }
    var wasLoadingFeed by remember { mutableStateOf(uiState.isLoadingFeed) }
    LaunchedEffect(uiState.scrollToTopNonce, uiState.isLoadingFeed) {
        if (uiState.isLoadingFeed) {
            wasLoadingFeed = true
        } else {
            if (uiState.scrollToTopNonce != lastHandledScrollNonce) {
                lastHandledScrollNonce = uiState.scrollToTopNonce
                if (wasLoadingFeed) {
                    listState.scrollToItem(0)
                } else {
                    listState.animateScrollToItem(0)
                }
            }
            wasLoadingFeed = false
        }
    }

    val rowCallbacks = remember(actions, context, triggers) {
        CommentRowCallbacks(
            onVote = actions.onVote,
            onReply = actions.onReply,
            onEdit = actions.onEdit,
            onDelete = triggers.onRequestDelete,
            onBan = triggers.onRequestBan,
            onCopy = { text -> context.copyToClipboard("Comment", text) },
            onReport = triggers.onRequestReport,
            onToggleReplies = actions.onToggleReplies,
            onLoadMoreReplies = actions.onLoadMoreReplies,
            onRetryReplies = actions.onRetryReplies,
            onEpisodeMentionClick = actions.onEpisodeJump,
            onImageClick = triggers.onOpenImage,
        )
    }

    val isReady = uiState.authStep == CommentAuthStep.READY
    val isFeedLoaded = isReady && !uiState.isLoadingFeed && uiState.feedError == null
    val showExactCount = isFeedLoaded &&
        !uiState.mediaResolveFailed &&
        uiState.isCountExact &&
        uiState.filter.searchQuery.isBlank()
    val hasComposer = isReady && uiState.resolvedMedia != null

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    Column(modifier = Modifier.fillMaxSize()) {
        SheetHeaderBar(
            uiState = uiState,
            showExactCount = showExactCount,
            visibleCount = visibleThreads.size,
            isSearchExpanded = isSearchExpanded,
            isSheetExpanded = isSheetExpanded,
            actions = actions,
            triggers = triggers,
        )

        if (isReady) {
            // ANZ -->
            Spacer(modifier = Modifier.height(4.dp))
            // ANZ <--
            QuickFilterBar(
                resolvedTitle = uiState.resolvedMedia?.title,
                uiState = uiState,
                onOpenMediaPicker = triggers.onOpenMediaPicker,
                onOpenFilter = triggers.onOpenFilter,
                onCycleSort = { nextSort ->
                    actions.onApplyFilter(
                        nextSort,
                        uiState.filter.selectedEpisodes,
                        uiState.filter.blurProfanity,
                    )
                },
                onSetEpisodes = { episodes ->
                    actions.onApplyFilter(
                        uiState.filter.sort,
                        episodes,
                        uiState.filter.blurProfanity,
                    )
                },
                onClearSearch = { actions.onSearchQuery("") },
            )
        }

        val warningCount = uiState.currentUser?.warnings ?: 0
        if (isReady && warningCount > 0 && !warningBannerDismissed) {
            AccountWarningBanner(
                warningCount = warningCount,
                onOpenRules = triggers.onOpenRules,
                onDismiss = { warningBannerDismissed = true },
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(focusManager, keyboardController) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press) {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                }
                            }
                        }
                    },
            ) {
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
                                onAction = triggers.onOpenMediaPicker,
                            )
                            uiState.feedError != null -> StatusPlaceholder(
                                title = "Unable to load comments",
                                subtitle = uiState.feedError,
                                actionLabel = "Retry",
                                onAction = actions.onRefresh,
                            )
                            visibleThreads.isEmpty() -> {
                                EmptyCommentsPlaceholder(
                                    uiState = uiState,
                                    onLoadMore = actions.onLoadMore,
                                    onRetryLoadMore = actions.onRetryLoadMore,
                                    onClearSearch = { actions.onSearchQuery("") },
                                    onResetFilters = {
                                        actions.onApplyFilter(CommentSort.NEWEST, emptyList(), uiState.filter.blurProfanity)
                                        actions.onSearchQuery("")
                                    },
                                )
                            }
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
                                        canModerate = uiState.currentUser?.let { it.moderator || it.admin } == true,
                                        blurProfanity = uiState.filter.blurProfanity,
                                        callbacks = rowCallbacks,
                                    )
                                }
                                when {
                                    uiState.isLoadingMore -> {
                                        item(key = "comments_footer_skeleton") {
                                            CommentFooterSkeleton()
                                        }
                                    }
                                    uiState.loadMoreError != null -> {
                                        item(key = "comments_footer_error") {
                                            CommentLoadMoreErrorFooter(
                                                message = uiState.loadMoreError.orEmpty(),
                                                onRetry = actions.onRetryLoadMore,
                                            )
                                        }
                                    }
                                    uiState.hasMorePages && uiState.filter.searchQuery.isNotBlank() -> {
                                        item(key = "comments_footer_search_more") {
                                            CommentSearchLoadMoreFooter(
                                                onLoadMore = actions.onLoadMore,
                                            )
                                        }
                                    }
                                    !uiState.hasMorePages && uiState.filter.searchQuery.isBlank() -> {
                                        item(key = "comments_footer_end") {
                                            CommentEndOfFeedFooter()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .then(if (!hasComposer) Modifier.navigationBarsPadding() else Modifier)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(12.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    actionColor = MaterialTheme.colorScheme.inversePrimary,
                    dismissActionContentColor = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        }

        if (hasComposer) {
            CommentComposerArea(
                uiState = uiState,
                textFieldState = composerTextState,
                onFocusChanged = onComposerFocusChanged,
                modifier = Modifier.onSizeChanged { onComposerHeightChanged(it.height) },
                callbacks = remember(actions, triggers) {
                    CommentComposerCallbacks(
                        onSubmit = { text -> actions.onSubmit(text, false) },
                        onAttachImageUri = actions.onAttachImageUri,
                        onRetryAttachment = actions.onRetryAttachment,
                        onGifClick = triggers.onOpenGifPicker,
                        onRemoveAttachment = actions.onRemoveAttachment,
                        onCancelContext = actions.onCancelComposerContext,
                        onSetEpisodeTag = actions.onSetComposerEpisodeTag,
                        onEpisodeMentionAdded = actions.onEpisodeMentionAdded,
                    )
                },
            )
        }
    }
}

@Composable
private fun SheetHeaderBar(
    uiState: CommentsUiState,
    showExactCount: Boolean,
    visibleCount: Int,
    isSearchExpanded: Boolean,
    isSheetExpanded: Boolean,
    actions: AnimeCommentsOverlayActions,
    triggers: SheetOverlayTriggers,
) {
    val isReady = uiState.authStep == CommentAuthStep.READY

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // ANZ -->
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (isSheetExpanded) "Collapse sheet" else "Expand sheet",
                    onClick = triggers.onToggleExpandSheet,
                )
                .padding(
                    start = DRAG_HANDLE_HORIZONTAL_PADDING,
                    top = DRAG_HANDLE_TOP_PADDING,
                    end = DRAG_HANDLE_HORIZONTAL_PADDING,
                    bottom = DRAG_HANDLE_BOTTOM_PADDING,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(width = DRAG_HANDLE_PILL_WIDTH, height = DRAG_HANDLE_PILL_HEIGHT)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
            )
        }
        // ANZ <--

        AnimatedContent(
            targetState = isReady && isSearchExpanded,
            transitionSpec = { fadeIn(tween(DISMISS_ANIM_MS)) togetherWith fadeOut(tween(DISMISS_ANIM_MS)) },
            label = "comments_header_search",
        ) { showingSearch ->
            if (showingSearch) {
                InlineSearchHeaderRow(
                    query = uiState.filter.searchQuery,
                    visibleCount = visibleCount,
                    onQueryChange = actions.onSearchQuery,
                    onCloseSearch = { triggers.onSearchExpandedChange(false) },
                )
            } else {
                // ANZ -->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Comments",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (showExactCount && uiState.threads.isNotEmpty()) {
                            Text(
                                text = "· ${uiState.threads.size}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isReady) {
                            var menuExpanded by remember { mutableStateOf(false) }
                            IconButton(
                                onClick = { triggers.onSearchExpandedChange(true) },
                                modifier = Modifier.size(HEADER_ICON_BUTTON_SIZE),
                            ) {
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.Search,
                                    contentDescription = "Search comments",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = triggers.onOpenNotifications,
                                modifier = Modifier.size(HEADER_ICON_BUTTON_SIZE),
                            ) {
                                Box(modifier = Modifier.size(UNREAD_ICON_BOX_SIZE)) {
                                    Icon(
                                        imageVector = if (uiState.hasUnreadNotifications) {
                                            Icons.Filled.Notifications
                                        } else {
                                            Icons.Outlined.NotificationsNone
                                        },
                                        contentDescription = "Reply notifications",
                                        tint = if (uiState.hasUnreadNotifications) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.align(Alignment.Center),
                                    )
                                    if (uiState.hasUnreadNotifications) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(UNREAD_DOT_SIZE)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.error),
                                        )
                                    }
                                }
                            }
                            Box {
                                IconButton(
                                    onClick = { menuExpanded = true },
                                    modifier = Modifier.size(HEADER_ICON_BUTTON_SIZE),
                                ) {
                                    Icon(
                                        imageVector = MaterialSymbols.Rounded.MoreVert,
                                        contentDescription = "More comment options",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Refresh") },
                                        enabled = !uiState.isLoadingFeed,
                                        leadingIcon = {
                                            Icon(
                                                imageVector = MaterialSymbols.Rounded.Refresh,
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            actions.onRefresh()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Community rules") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Gavel,
                                                contentDescription = null,
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            triggers.onOpenRules()
                                        },
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = actions.onDismiss,
                            modifier = Modifier.size(HEADER_ICON_BUTTON_SIZE),
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Close,
                                contentDescription = "Close comments",
                            )
                        }
                    }
                }
                // ANZ <--
            }
        }
    }
}

@Composable
private fun InlineSearchHeaderRow(
    query: String,
    visibleCount: Int,
    onQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var searchDraft by remember { mutableStateOf(query) }

    LaunchedEffect(query) {
        if (query != searchDraft.trim()) {
            searchDraft = query
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = {
                keyboardController?.hide()
                onCloseSearch()
            },
        ) {
            Icon(
                imageVector = MaterialSymbols.AutoMirroredRounded.ArrowBack,
                contentDescription = "Close search",
            )
        }

        Surface(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = SEARCH_PILL_MIN_HEIGHT),
            shape = RoundedCornerShape(SEARCH_PILL_MIN_HEIGHT / 2),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    BasicTextField(
                        value = searchDraft,
                        onValueChange = { updated ->
                            searchDraft = updated
                            onQueryChange(updated)
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = { keyboardController?.hide() },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                        decorationBox = { innerTextField ->
                            if (searchDraft.isEmpty()) {
                                Text(
                                    text = "Search loaded comments…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            innerTextField()
                        },
                    )
                }
                if (searchDraft.isNotBlank()) {
                    val matchLabel = if (visibleCount == 1) "1 match" else "$visibleCount matches"
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(
                            text = matchLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }

        if (searchDraft.isNotEmpty()) {
            IconButton(
                onClick = {
                    searchDraft = ""
                    onQueryChange("")
                },
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Close,
                    contentDescription = "Clear search",
                )
            }
        } else {
            Spacer(modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun QuickFilterBar(
    resolvedTitle: String?,
    uiState: CommentsUiState,
    onOpenMediaPicker: () -> Unit,
    onOpenFilter: () -> Unit,
    onCycleSort: (CommentSort) -> Unit,
    onSetEpisodes: (List<Int>) -> Unit,
    onClearSearch: () -> Unit,
) {
    val currentEp = uiState.currentWatchingEpisode
    val selectedEps = uiState.filter.selectedEpisodes
    val isCurrentEpOnly = currentEp != null && selectedEps.size == 1 && selectedEps.first() == currentEp

    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "chip_sort") {
            FilterChip(
                selected = uiState.filter.sort != CommentSort.NEWEST,
                onClick = { onCycleSort(uiState.filter.sort.next()) },
                leadingIcon = {
                    Icon(
                        imageVector = MaterialSymbols.AutoMirroredRounded.Sort,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text(uiState.filter.sort.displayLabel()) },
            )
        }

        if (currentEp != null) {
            item(key = "chip_current_ep") {
                FilterChip(
                    selected = isCurrentEpOnly,
                    onClick = {
                        onSetEpisodes(if (isCurrentEpOnly) emptyList() else listOf(currentEp))
                    },
                    label = { Text("Ep $currentEp") },
                )
            }
        }

        if (selectedEps.isNotEmpty() && !isCurrentEpOnly) {
            item(key = "chip_selected_eps") {
                val epLabel = if (selectedEps.size == 1) {
                    "Ep ${selectedEps.first()}"
                } else {
                    "${selectedEps.size} eps"
                }
                InputChip(
                    selected = true,
                    onClick = { onSetEpisodes(emptyList()) },
                    label = { Text(epLabel) },
                    trailingIcon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Close,
                            contentDescription = "Clear episode filter",
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )
            }
        }

        item(key = "chip_filters") {
            FilterChip(
                selected = !uiState.filter.isDefault,
                onClick = onOpenFilter,
                leadingIcon = {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.FilterList,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { Text("Filters") },
            )
        }

        if (uiState.filter.searchQuery.isNotBlank()) {
            item(key = "chip_search") {
                InputChip(
                    selected = true,
                    onClick = onClearSearch,
                    label = {
                        Text(
                            text = "\"${uiState.filter.searchQuery}\"",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = SEARCH_CHIP_MAX_WIDTH),
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Close,
                            contentDescription = "Clear search",
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )
            }
        }

        if (!resolvedTitle.isNullOrBlank()) {
            item(key = "chip_media") {
                InputChip(
                    selected = false,
                    onClick = onOpenMediaPicker,
                    label = {
                        Text(
                            text = resolvedTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = MEDIA_CHIP_MAX_WIDTH),
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Tune,
                            contentDescription = "Change matched AniList entry",
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun EmptyCommentsPlaceholder(
    uiState: CommentsUiState,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onClearSearch: () -> Unit,
    onResetFilters: () -> Unit,
) {
    val hasSearch = uiState.filter.searchQuery.isNotBlank()
    val hasEpisodeFilter = uiState.filter.selectedEpisodes.isNotEmpty()
    when {
        hasSearch && uiState.hasMorePages -> {
            val hasError = uiState.loadMoreError != null
            StatusPlaceholder(
                title = "No matches in loaded comments yet",
                subtitle = uiState.loadMoreError
                    ?: "Search checks the ${uiState.threads.size} loaded threads. Load more comments to keep searching.",
                actionLabel = if (hasError) "Retry loading" else "Load more comments",
                onAction = if (hasError) onRetryLoadMore else onLoadMore,
                isActionLoading = uiState.isLoadingMore,
                secondaryActionLabel = "Clear search",
                onSecondaryAction = onClearSearch,
            )
        }
        hasSearch -> {
            val hasOtherFilters = uiState.filter.sort != CommentSort.NEWEST || hasEpisodeFilter
            StatusPlaceholder(
                title = "No matching comments",
                subtitle = "No comments matched \"${uiState.filter.searchQuery}\".",
                actionLabel = if (hasOtherFilters) "Reset filters" else "Clear search",
                onAction = if (hasOtherFilters) onResetFilters else onClearSearch,
                actionIcon = MaterialSymbols.Rounded.Close,
            )
        }
        hasEpisodeFilter && uiState.hasMorePages -> {
            val hasError = uiState.loadMoreError != null
            StatusPlaceholder(
                title = "No matches in loaded comments yet",
                subtitle = uiState.loadMoreError
                    ?: "No comments matched the selected episodes yet. Load more comments to check older pages.",
                actionLabel = if (hasError) "Retry loading" else "Load more comments",
                onAction = if (hasError) onRetryLoadMore else onLoadMore,
                isActionLoading = uiState.isLoadingMore,
                secondaryActionLabel = "Reset filters",
                onSecondaryAction = onResetFilters,
            )
        }
        else -> {
            StatusPlaceholder(
                title = "No comments yet",
                subtitle = if (uiState.filter.isDefault) {
                    "Start the discussion below."
                } else {
                    "No comments found for the selected filters."
                },
                actionLabel = if (uiState.filter.isDefault) null else "Reset filters",
                onAction = if (uiState.filter.isDefault) null else onResetFilters,
            )
        }
    }
}

@Composable
private fun CommentSearchLoadMoreFooter(
    onLoadMore: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        OutlinedButton(onClick = onLoadMore) {
            Text("Load more comments")
        }
    }
}

private fun CommentSort.displayLabel(): String = when (this) {
    CommentSort.NEWEST -> "Newest"
    CommentSort.TOP -> "Top"
    CommentSort.OLDEST -> "Oldest"
    CommentSort.LOWEST_RATED -> "Lowest"
}

private fun CommentSort.next(): CommentSort = when (this) {
    CommentSort.NEWEST -> CommentSort.TOP
    CommentSort.TOP -> CommentSort.OLDEST
    CommentSort.OLDEST -> CommentSort.LOWEST_RATED
    CommentSort.LOWEST_RATED -> CommentSort.NEWEST
}

@Composable
private fun AccountWarningBanner(
    warningCount: Int,
    onOpenRules: () -> Unit,
    onDismiss: () -> Unit,
) {
    val label = if (warningCount == 1) "1 warning" else "$warningCount warnings"
    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = WARNING_BANNER_BG_ALPHA),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = MaterialSymbols.RoundedFilled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Your account has $label on Dantotsu Comment DB.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpenRules) {
                Text("Rules")
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(HEADER_ICON_BUTTON_SIZE),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Close,
                    contentDescription = "Dismiss warning notice",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
// ANZ <--

// ANZ -->
@Composable
private fun StatusPlaceholder(
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    actionIcon: ImageVector? = MaterialSymbols.Rounded.Refresh,
    isActionLoading: Boolean = false,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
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
            textAlign = TextAlign.Center,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onAction,
                enabled = !isActionLoading,
            ) {
                if (isActionLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                } else if (actionIcon != null) {
                    Icon(actionIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.size(6.dp))
                Text(actionLabel)
            }
        }
        if (secondaryActionLabel != null && onSecondaryAction != null) {
            TextButton(onClick = onSecondaryAction) {
                Text(secondaryActionLabel)
            }
        }
    }
}
// ANZ <--

@Composable
private fun CommentRulesModal(onDismiss: () -> Unit) {
    // ANZ -->
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .padding(20.dp)
                .widthIn(max = 460.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            CommentRulesGateCard(
                onAgree = onDismiss,
                onDecline = onDismiss,
                isReadOnly = true,
            )
        }
    }
    // ANZ <--
}

// ANZ -->
@Composable
private fun CommentImageLightbox(
    imageUrl: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var scale by remember(imageUrl) { mutableFloatStateOf(1f) }
    var offset by remember(imageUrl) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var retryNonce by remember(imageUrl) { mutableIntStateOf(0) }
    var imageState by remember(imageUrl, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val newScale = (scale * zoomChange).coerceIn(1f, MAX_LIGHTBOX_ZOOM)
        val maxOffsetX = (containerSize.width * (newScale - 1f)) / 2f
        val maxOffsetY = (containerSize.height * (newScale - 1f)) / 2f
        val updatedOffset = if (newScale > MIN_ACTIVE_ZOOM) {
            val candidate = offset + panChange
            Offset(
                x = candidate.x.coerceIn(-maxOffsetX, maxOffsetX),
                y = candidate.y.coerceIn(-maxOffsetY, maxOffsetY),
            )
        } else {
            Offset.Zero
        }
        scale = newScale
        offset = updatedOffset
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.94f))
            .onSizeChanged { containerSize = it }
            .pointerInput(imageUrl) {
                detectTapGestures(
                    onTap = {
                        if (scale <= MIN_ACTIVE_ZOOM) {
                            onDismiss()
                        } else {
                            scale = 1f
                            offset = Offset.Zero
                        }
                    },
                    onDoubleTap = { tapOffset ->
                        if (scale > DOUBLE_TAP_THRESHOLD) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val targetScale = DOUBLE_TAP_ZOOM
                            val centerX = containerSize.width / 2f
                            val centerY = containerSize.height / 2f
                            val maxOffsetX = (containerSize.width * (targetScale - 1f)) / 2f
                            val maxOffsetY = (containerSize.height * (targetScale - 1f)) / 2f
                            val dx = (centerX - tapOffset.x) * (targetScale - 1f)
                            val dy = (centerY - tapOffset.y) * (targetScale - 1f)
                            scale = targetScale
                            offset = Offset(
                                x = dx.coerceIn(-maxOffsetX, maxOffsetX),
                                y = dy.coerceIn(-maxOffsetY, maxOffsetY),
                            )
                        }
                    },
                )
            }
            .transformable(state = transformState),
        contentAlignment = Alignment.Center,
    ) {
        key(retryNonce) {
            val request = remember(context, imageUrl, retryNonce) {
                ImageRequest.Builder(context)
                    .data(imageUrl)
                    .memoryCachePolicy(if (retryNonce > 0) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = "Full image",
                contentScale = ContentScale.Fit,
                onState = { imageState = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
            )
        }

        when (imageState) {
            is AsyncImagePainter.State.Loading,
            is AsyncImagePainter.State.Empty,
            -> {
                CircularProgressIndicator(color = Color.White)
            }
            is AsyncImagePainter.State.Error -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .padding(24.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Image,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(32.dp),
                        )
                        Text(
                            text = "Failed to load image",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Button(
                            onClick = {
                                scale = 1f
                                offset = Offset.Zero
                                retryNonce++
                            },
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Retry")
                        }
                    }
                }
            }
            is AsyncImagePainter.State.Success -> Unit
        }

        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(12.dp)
                .defaultMinSize(minWidth = TOUCH_TARGET_MIN_HEIGHT, minHeight = TOUCH_TARGET_MIN_HEIGHT)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f)),
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Close,
                contentDescription = "Close image",
                tint = Color.White,
            )
        }
    }
}
// ANZ <--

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
