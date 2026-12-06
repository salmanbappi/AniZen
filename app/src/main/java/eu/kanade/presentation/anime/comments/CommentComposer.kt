package eu.kanade.presentation.anime.comments

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.GifBox
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.data.comments.CommentMentionMatcher
import eu.kanade.tachiyomi.data.comments.CommentProfanityFilter
import eu.kanade.tachiyomi.data.comments.CommentsUiState
import eu.kanade.tachiyomi.data.comments.model.CommentAttachment
import eu.kanade.tachiyomi.data.comments.model.CommentMentionSuggestion
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class CommentComposerCallbacks(
    val onSubmit: (String) -> Unit,
    val onAttachImageUri: (Uri) -> Unit,
    // ANZ -->
    val onRetryAttachment: (String) -> Unit,
    // ANZ <--
    val onGifClick: () -> Unit,
    val onRemoveAttachment: (String) -> Unit,
    val onCancelContext: () -> Unit,
    // ANZ -->
    val onSetEpisodeTag: (Int?) -> Unit,
    // ANZ <--
)

private val QUICK_EMOJIS = listOf("❤️", "😂", "🎉", "😢", "😮", "😅", "😊")

// ANZ -->
private val TOUCH_TARGET_SIZE = 48.dp
private val ATTACHMENT_SLOT_WIDTH = 76.dp
private val ATTACHMENT_SLOT_HEIGHT = 72.dp
private val ATTACHMENT_THUMB_SIZE = 64.dp
private val ATTACHMENT_ERROR_MIN_WIDTH = 156.dp
private val ATTACHMENT_ERROR_MAX_WIDTH = 228.dp
private val ATTACHMENT_REMOVE_BADGE_SIZE = 20.dp
private val SEND_BUTTON_VISUAL_SIZE = 36.dp
private val EMOJI_TOUCH_WIDTH = 44.dp
private const val MAX_COMPOSER_LINES = 5
private const val SPOILER_PREFIX = "~!"
private const val SPOILER_WORD = "spoiler"
private const val SPOILER_SUFFIX = "!~"
private val MARKDOWN_IMAGE_TAG_REGEX = Regex("""!\[[^\]]*]\([^)]+\)""")
private val SPOILER_PREVIEW_REGEX = Regex("""~!(.+?)!~|\|\|(.+?)\|\|""", RegexOption.DOT_MATCHES_ALL)
private val WHITESPACE_COLLAPSE_REGEX = Regex("""\s+""")
// ANZ <--

// ANZ -->
@Composable
fun CommentComposerArea(
    uiState: CommentsUiState,
    callbacks: CommentComposerCallbacks,
    modifier: Modifier = Modifier,
    textFieldState: TextFieldState = rememberTextFieldState(),
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var isFocused by remember { mutableStateOf(false) }
    var forceExpanded by remember { mutableStateOf(false) }
    var showEmojiStrip by remember { mutableStateOf(true) }
    var autoInsertedReplyPrefix by remember { mutableStateOf<String?>(null) }
    var lastClearNonce by remember { mutableIntStateOf(uiState.composerClearNonce) }
    var lastRestoreNonce by remember { mutableIntStateOf(uiState.composerRestoreNonce) }
    val imeVisible = WindowInsets.isImeVisible

    val pickImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            callbacks.onAttachImageUri(uri)
            forceExpanded = true
        }
    }

    LaunchedEffect(uiState.composerClearNonce) {
        if (uiState.composerClearNonce != lastClearNonce) {
            lastClearNonce = uiState.composerClearNonce
            autoInsertedReplyPrefix = null
            textFieldState.setTextAndPlaceCursorAtEnd("")
            forceExpanded = false
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }

    LaunchedEffect(uiState.composerRestoreNonce) {
        if (uiState.composerRestoreNonce > 0 && uiState.composerRestoreNonce != lastRestoreNonce) {
            lastRestoreNonce = uiState.composerRestoreNonce
            val restoredText = uiState.composerRestoreText ?: return@LaunchedEffect
            autoInsertedReplyPrefix = null
            textFieldState.setTextAndPlaceCursorAtEnd(restoredText)
            forceExpanded = true
            focusRequester.requestFocus()
        }
    }

    LaunchedEffect(uiState.replyingTo?.commentId) {
        val target = uiState.replyingTo
        if (target == null) {
            autoInsertedReplyPrefix = null
            return@LaunchedEffect
        }
        if (target.parentCommentId != null) {
            val prefix = "@${target.resolvedUsername} "
            val currentText = textFieldState.text.toString()
            if (currentText.isEmpty() || currentText == autoInsertedReplyPrefix) {
                textFieldState.setTextAndPlaceCursorAtEnd(prefix)
                autoInsertedReplyPrefix = prefix
            } else {
                autoInsertedReplyPrefix = null
            }
        } else {
            autoInsertedReplyPrefix = null
        }
        forceExpanded = true
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    LaunchedEffect(uiState.editingComment?.commentId) {
        val editing = uiState.editingComment ?: return@LaunchedEffect
        autoInsertedReplyPrefix = null
        textFieldState.setTextAndPlaceCursorAtEnd(editing.content)
        forceExpanded = true
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    val hasActiveContext = uiState.replyingTo != null || uiState.editingComment != null
    val hasDraftContent = uiState.attachments.isNotEmpty() || textFieldState.text.isNotBlank()
    val isComposerFocusedOrVisible = isFocused || imeVisible || forceExpanded
    val isExpanded = isComposerFocusedOrVisible || hasActiveContext || hasDraftContent

    val receiveContentListener = remember(callbacks.onAttachImageUri) {
        ReceiveContentListener { transferable ->
            if (!transferable.hasMediaType(MediaType.Image)) {
                return@ReceiveContentListener transferable
            }
            transferable.consume { item ->
                val uri = item.uri
                if (uri != null) {
                    callbacks.onAttachImageUri(uri)
                    true
                } else {
                    false
                }
            }
        }
    }

    val hasUploadingAttachment = uiState.attachments.any { it.isUploading }
    val hasFailedAttachment = uiState.attachments.any { it.errorMessage != null }
    val hasSendableContent = textFieldState.text.isNotBlank() || uiState.attachments.any { it.uploadedUrl != null }
    val canSend = hasSendableContent &&
        !hasUploadingAttachment &&
        !hasFailedAttachment &&
        !uiState.isSubmitting

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 4.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            ) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                AnimatedVisibility(
                    visible = hasActiveContext,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                ) {
                    val label = when {
                        uiState.editingComment != null -> "Editing comment"
                        uiState.replyingTo != null -> "Replying to @${uiState.replyingTo.resolvedUsername}"
                        else -> ""
                    }
                    val preview = uiState.replyingTo?.let { target ->
                        formatReplyPreview(target.content, uiState.filter.blurProfanity).takeIf { it.isNotEmpty() }
                    }
                    ContextBannerRow(
                        label = label,
                        preview = preview,
                        isEditing = uiState.editingComment != null,
                        onCancel = {
                            if (uiState.editingComment != null) {
                                textFieldState.setTextAndPlaceCursorAtEnd("")
                            } else if (uiState.replyingTo != null) {
                                val current = textFieldState.text.toString()
                                val inserted = autoInsertedReplyPrefix
                                if (inserted != null && (current == inserted || current == inserted.trimEnd())) {
                                    textFieldState.setTextAndPlaceCursorAtEnd("")
                                }
                            }
                            autoInsertedReplyPrefix = null
                            callbacks.onCancelContext()
                        },
                    )
                }

                val showEpisodeTagStrip = uiState.editingComment == null &&
                    (uiState.composerEpisodeTag != null || (isExpanded && uiState.currentWatchingEpisode != null))
                AnimatedVisibility(visible = showEpisodeTagStrip) {
                    ComposerEpisodeTagStrip(
                        activeTag = uiState.composerEpisodeTag,
                        currentEpisode = uiState.currentWatchingEpisode,
                        onSetTag = callbacks.onSetEpisodeTag,
                    )
                }

                AnimatedVisibility(visible = isExpanded && showEmojiStrip) {
                    QuickEmojiStrip(
                        onEmojiClick = { emoji -> insertAtCursor(textFieldState, emoji) },
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = if (isExpanded) 8.dp else 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = if (isExpanded) Alignment.Top else Alignment.CenterVertically,
                ) {
                    CommentAvatar(
                        avatarUrl = uiState.currentUser?.profilePictureUrl,
                        size = 32.dp,
                        modifier = Modifier.padding(top = if (isExpanded) 6.dp else 0.dp),
                    )

                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(if (isExpanded) 16.dp else 24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = 14.dp,
                                    end = if (isExpanded) 12.dp else 2.dp,
                                    top = if (isExpanded) 10.dp else 0.dp,
                                    bottom = if (isExpanded) 10.dp else 0.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AnimatedVisibility(
                                visible = uiState.attachments.isNotEmpty(),
                                enter = fadeIn() + scaleIn(initialScale = 0.92f),
                                exit = fadeOut() + scaleOut(targetScale = 0.92f),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    AttachmentPreviewStrip(
                                        attachments = uiState.attachments,
                                        onRetry = callbacks.onRetryAttachment,
                                        onRemove = callbacks.onRemoveAttachment,
                                    )
                                    if (hasFailedAttachment) {
                                        Text(
                                            text = "Tap failed attachment to retry or remove before sending",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = if (isExpanded) 0.dp else 12.dp),
                                ) {
                                    BasicTextField(
                                        state = textFieldState,
                                        lineLimits = TextFieldLineLimits.MultiLine(
                                            minHeightInLines = 1,
                                            maxHeightInLines = MAX_COMPOSER_LINES,
                                        ),
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(focusRequester)
                                            .onFocusChanged { focusState ->
                                                isFocused = focusState.isFocused
                                                onFocusChanged(focusState.isFocused)
                                                if (focusState.isFocused) {
                                                    forceExpanded = true
                                                }
                                            }
                                            .contentReceiver(receiveContentListener),
                                        decorator = { innerTextField ->
                                            if (textFieldState.text.isEmpty()) {
                                                Text(
                                                    text = if (uiState.replyingTo != null) "Reply..." else "Add comment...",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            innerTextField()
                                        },
                                    )
                                }

                                if (!isExpanded) {
                                    CompactComposerIcons(
                                        onImageClick = {
                                            pickImageLauncher.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                            )
                                        },
                                        onGifClick = callbacks.onGifClick,
                                        onEmojiClick = {
                                            showEmojiStrip = true
                                            forceExpanded = true
                                            focusRequester.requestFocus()
                                            keyboardController?.show()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = isExpanded) {
                    ExpandedComposerToolbar(
                        canSend = canSend,
                        isSubmitting = uiState.isSubmitting,
                        isEmojiStripVisible = showEmojiStrip,
                        onImageClick = {
                            pickImageLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        onGifClick = callbacks.onGifClick,
                        onEmojiClick = { showEmojiStrip = !showEmojiStrip },
                        onSpoilerClick = { insertSpoiler(textFieldState) },
                        onMentionClick = { insertAtCursor(textFieldState, "@") },
                        onSendClick = {
                            callbacks.onSubmit(textFieldState.text.toString())
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun CommentMentionPopupHost(
    textFieldState: TextFieldState,
    uiState: CommentsUiState,
    isComposerActive: Boolean,
    maxPopupHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val activeMentionToken by remember(textFieldState) {
        derivedStateOf {
            CommentMentionMatcher.findActiveToken(
                text = textFieldState.text.toString(),
                cursor = textFieldState.selection.end,
            )
        }
    }

    val mentionSuggestions by remember(
        textFieldState,
        uiState.episodeOptions,
        uiState.currentWatchingEpisode,
        uiState.replyingTo,
        uiState.threads,
    ) {
        derivedStateOf {
            val token = activeMentionToken ?: return@derivedStateOf persistentListOf()
            CommentMentionMatcher.filterSuggestions(
                query = token.query,
                episodes = uiState.episodeOptions,
                currentEpisodeNumber = uiState.currentWatchingEpisode,
                replyTargetUsername = uiState.replyingTo?.resolvedUsername,
                threads = uiState.threads,
            )
        }
    }
    var lastMentionSuggestions by remember {
        mutableStateOf<ImmutableList<CommentMentionSuggestion>>(persistentListOf())
    }
    if (mentionSuggestions.isNotEmpty()) {
        lastMentionSuggestions = mentionSuggestions
    }

    AnimatedVisibility(
        visible = isComposerActive && mentionSuggestions.isNotEmpty(),
        enter = fadeIn() + slideInVertically { it / 4 },
        exit = fadeOut() + slideOutVertically { it / 4 },
        modifier = modifier,
    ) {
        MentionSuggestionPopup(
            suggestions = mentionSuggestions.ifEmpty { lastMentionSuggestions },
            maxHeight = maxPopupHeight,
            onSelect = { suggestion ->
                val token = activeMentionToken ?: return@MentionSuggestionPopup
                val (updated, newCursor) = CommentMentionMatcher.replaceToken(
                    text = textFieldState.text.toString(),
                    token = token,
                    insertText = suggestion.insertText,
                )
                textFieldState.edit {
                    replace(0, length, updated)
                    selection = TextRange(newCursor)
                }
            },
        )
    }
}

@Composable
private fun MentionSuggestionPopup(
    suggestions: ImmutableList<CommentMentionSuggestion>,
    maxHeight: Dp,
    onSelect: (CommentMentionSuggestion) -> Unit,
) {
    // Prevent scrolling the mention dropdown from bubbling into sheet pull-to-dismiss.
    val absorbSheetPull = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset = Offset(0f, available.y)

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                Velocity(0f, available.y)
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .nestedScroll(absorbSheetPull),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .animateContentSize(),
        ) {
            items(suggestions, key = { it.id }) { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = TOUCH_TARGET_SIZE)
                        .clickable { onSelect(item) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.primaryLabel,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (item.isCurrentEpisode) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!item.secondaryLabel.isNullOrBlank()) {
                            Text(
                                text = item.secondaryLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (item.isCurrentEpisode) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = "Watching",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
// ANZ <--

// ANZ -->
@Composable
private fun ComposerEpisodeTagStrip(
    activeTag: Int?,
    currentEpisode: Int?,
    onSetTag: (Int?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (activeTag != null) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = TOUCH_TARGET_SIZE)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button) { onSetTag(null) },
                contentAlignment = Alignment.CenterStart,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tag,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Posting to: Ep $activeTag",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear episode tag",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        } else if (currentEpisode != null) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = TOUCH_TARGET_SIZE)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button) { onSetTag(currentEpisode) },
                contentAlignment = Alignment.CenterStart,
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Tag Ep $currentEpisode",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AttachmentPreviewStrip(
    attachments: ImmutableList<CommentAttachment>,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(attachments, key = { it.id }) { attachment ->
            if (attachment.errorMessage != null) {
                Surface(
                    modifier = Modifier
                        .height(ATTACHMENT_SLOT_HEIGHT)
                        .widthIn(min = ATTACHMENT_ERROR_MIN_WIDTH, max = ATTACHMENT_ERROR_MAX_WIDTH),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = TOUCH_TARGET_SIZE)
                                .clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
                                .clickable(role = Role.Button) { onRetry(attachment.id) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = "Retry upload",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Upload failed",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "Tap to retry",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                                    maxLines = 1,
                                )
                            }
                        }
                        IconButton(onClick = { onRemove(attachment.id) }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remove failed attachment",
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier.size(width = ATTACHMENT_SLOT_WIDTH, height = ATTACHMENT_SLOT_HEIGHT),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .size(ATTACHMENT_THUMB_SIZE)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    ) {
                        if (attachment.previewUri != null) {
                            AsyncImage(
                                model = attachment.previewUri,
                                contentDescription = attachment.fileName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        if (attachment.isUploading) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.45f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(TOUCH_TARGET_SIZE)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { onRemove(attachment.id) },
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp, end = 2.dp)
                                .size(ATTACHMENT_REMOVE_BADGE_SIZE)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.78f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remove attachment",
                                tint = Color.White,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextBannerRow(
    label: String,
    preview: String?,
    isEditing: Boolean,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (isEditing) Icons.Outlined.Edit else Icons.AutoMirrored.Outlined.Reply,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!preview.isNullOrBlank()) {
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onCancel) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Cancel",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuickEmojiStrip(
    onEmojiClick: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QUICK_EMOJIS.forEach { emoji ->
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = EMOJI_TOUCH_WIDTH, minHeight = TOUCH_TARGET_SIZE)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { onEmojiClick(emoji) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = emoji,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}
// ANZ <--

// ANZ -->
@Composable
private fun CompactComposerIcons(
    onImageClick: () -> Unit,
    onGifClick: () -> Unit,
    onEmojiClick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onEmojiClick) {
            Icon(
                imageVector = Icons.Outlined.EmojiEmotions,
                contentDescription = "Emoji",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = onImageClick) {
            Icon(
                imageVector = Icons.Outlined.Image,
                contentDescription = "Attach image",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = onGifClick) {
            Icon(
                imageVector = Icons.Outlined.GifBox,
                contentDescription = "Attach GIF",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun ExpandedComposerToolbar(
    canSend: Boolean,
    isSubmitting: Boolean,
    isEmojiStripVisible: Boolean,
    onImageClick: () -> Unit,
    onGifClick: () -> Unit,
    onEmojiClick: () -> Unit,
    onSpoilerClick: () -> Unit,
    onMentionClick: () -> Unit,
    onSendClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 8.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onImageClick) {
                Icon(
                    imageVector = Icons.Outlined.Image,
                    contentDescription = "Attach image",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onGifClick) {
                Icon(
                    imageVector = Icons.Outlined.GifBox,
                    contentDescription = "Attach GIF",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onEmojiClick) {
                Icon(
                    imageVector = Icons.Outlined.EmojiEmotions,
                    contentDescription = if (isEmojiStripVisible) "Hide quick emoji" else "Show quick emoji",
                    tint = if (isEmojiStripVisible) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onSpoilerClick) {
                Icon(
                    imageVector = Icons.Outlined.VisibilityOff,
                    contentDescription = "Insert spoiler tag",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onMentionClick) {
                Icon(
                    imageVector = Icons.Outlined.AlternateEmail,
                    contentDescription = "Mention episode or user",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .size(TOUCH_TARGET_SIZE)
                .clip(CircleShape)
                .clickable(enabled = canSend, role = Role.Button, onClick = onSendClick),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.size(SEND_BUTTON_VISUAL_SIZE),
                shape = CircleShape,
                color = if (canSend) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send comment",
                            tint = if (canSend) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}
// ANZ <--

private fun insertAtCursor(state: TextFieldState, insertion: String) {
    state.edit {
        val start = selection.min
        val end = selection.max
        replace(start, end, insertion)
        selection = TextRange(start + insertion.length)
    }
}

// ANZ -->
private fun insertSpoiler(state: TextFieldState) {
    val currentText = state.text.toString()
    state.edit {
        val start = selection.min.coerceIn(0, length)
        val end = selection.max.coerceIn(start, length)
        if (start != end) {
            val selectedText = currentText.substring(start, end)
            val wrapped = "$SPOILER_PREFIX$selectedText$SPOILER_SUFFIX"
            replace(start, end, wrapped)
            selection = TextRange(start + wrapped.length)
        } else {
            val placeholder = "$SPOILER_PREFIX$SPOILER_WORD$SPOILER_SUFFIX"
            replace(start, end, placeholder)
            selection = TextRange(
                start + SPOILER_PREFIX.length,
                start + SPOILER_PREFIX.length + SPOILER_WORD.length,
            )
        }
    }
}

private fun formatReplyPreview(content: String, blurProfanity: Boolean): String {
    val masked = if (blurProfanity) CommentProfanityFilter.maskForDisplay(content) else content
    return MARKDOWN_IMAGE_TAG_REGEX.replace(masked, "[Image]")
        .replace(SPOILER_PREVIEW_REGEX, "[Spoiler]")
        .replace(WHITESPACE_COLLAPSE_REGEX, " ")
        .trim()
}
// ANZ <--
