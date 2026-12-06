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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GifBox
import androidx.compose.material.icons.outlined.Image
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.data.comments.CommentMentionMatcher
import eu.kanade.tachiyomi.data.comments.CommentsUiState
import eu.kanade.tachiyomi.data.comments.model.CommentAttachment
import eu.kanade.tachiyomi.data.comments.model.CommentMentionSuggestion
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

@Immutable
data class CommentComposerCallbacks(
    val onSubmit: (String) -> Unit,
    val onAttachImageUri: (Uri) -> Unit,
    val onGifClick: () -> Unit,
    val onRemoveAttachment: (String) -> Unit,
    val onCancelContext: () -> Unit,
)

private val QUICK_EMOJIS = listOf("❤️", "😂", "🎉", "😢", "😮", "😅", "😊")
private val ATTACHMENT_THUMB_SIZE = 58.dp
private const val MAX_COMPOSER_LINES = 5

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
    val imeVisible = WindowInsets.isImeVisible

    val pickImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            callbacks.onAttachImageUri(uri)
            forceExpanded = true
        }
    }

    LaunchedEffect(uiState.replyingTo?.commentId) {
        val target = uiState.replyingTo ?: return@LaunchedEffect
        if (target.parentCommentId != null) {
            val prefix = "@${target.resolvedUsername} "
            if (!textFieldState.text.toString().startsWith(prefix)) {
                textFieldState.setTextAndPlaceCursorAtEnd(prefix)
            }
        }
        forceExpanded = true
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    LaunchedEffect(uiState.editingComment?.commentId) {
        val editing = uiState.editingComment ?: return@LaunchedEffect
        textFieldState.setTextAndPlaceCursorAtEnd(editing.content)
        forceExpanded = true
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    val isExpanded = isFocused ||
        imeVisible ||
        forceExpanded ||
        uiState.replyingTo != null ||
        uiState.editingComment != null ||
        uiState.attachments.isNotEmpty() ||
        textFieldState.text.isNotBlank()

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

    val canSend = (textFieldState.text.isNotBlank() || uiState.attachments.any { it.uploadedUrl != null }) &&
        uiState.attachments.none { it.isUploading } &&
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
                    visible = uiState.replyingTo != null || uiState.editingComment != null,
                    enter = fadeIn() + slideInVertically { it / 2 },
                    exit = fadeOut() + slideOutVertically { it / 2 },
                ) {
                    val label = when {
                        uiState.editingComment != null -> "Editing comment"
                        uiState.replyingTo != null -> "Replying to @${uiState.replyingTo.resolvedUsername}"
                        else -> ""
                    }
                    ContextBannerRow(
                        label = label,
                        onCancel = {
                            if (uiState.editingComment != null) {
                                textFieldState.setTextAndPlaceCursorAtEnd("")
                            }
                            callbacks.onCancelContext()
                        },
                    )
                }

                AnimatedVisibility(visible = isExpanded) {
                    QuickEmojiStrip(
                        onEmojiClick = { emoji -> insertAtCursor(textFieldState, emoji) },
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
                                    horizontal = 12.dp,
                                    vertical = if (isExpanded) 10.dp else 6.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AnimatedVisibility(
                                visible = uiState.attachments.isNotEmpty(),
                                enter = fadeIn() + scaleIn(initialScale = 0.92f),
                                exit = fadeOut() + scaleOut(targetScale = 0.92f),
                            ) {
                                AttachmentPreviewStrip(
                                    attachments = uiState.attachments,
                                    onRemove = callbacks.onRemoveAttachment,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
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
                                            forceExpanded = true
                                            focusRequester.requestFocus()
                                            keyboardController?.show()
                                        },
                                        onMentionClick = {
                                            insertAtCursor(textFieldState, "@")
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
                        onImageClick = {
                            pickImageLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        onGifClick = callbacks.onGifClick,
                        onSpoilerClick = { insertAtCursor(textFieldState, "~!spoiler!~") },
                        onMentionClick = { insertAtCursor(textFieldState, "@") },
                        onSendClick = {
                            val content = textFieldState.text.toString()
                            callbacks.onSubmit(content)
                            textFieldState.setTextAndPlaceCursorAtEnd("")
                            forceExpanded = false
                            focusManager.clearFocus()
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

@Composable
private fun AttachmentPreviewStrip(
    attachments: ImmutableList<CommentAttachment>,
    onRemove: (String) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(attachments, key = { it.id }) { attachment ->
            Box(
                modifier = Modifier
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
                } else if (attachment.errorMessage != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ErrorOutline,
                            contentDescription = attachment.errorMessage,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .clickable { onRemove(attachment.id) },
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

@Composable
private fun ContextBannerRow(
    label: String,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = "Cancel",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .clickable(onClick = onCancel),
        )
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
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QUICK_EMOJIS.forEach { emoji ->
            Text(
                text = emoji,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onEmojiClick(emoji) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

// ANZ -->
@Composable
private fun CompactComposerIcons(
    onImageClick: () -> Unit,
    onGifClick: () -> Unit,
    onEmojiClick: () -> Unit,
    onMentionClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconButton(onClick = onImageClick, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = Icons.Outlined.Image,
                contentDescription = "Attach image",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(onClick = onGifClick, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = Icons.Outlined.GifBox,
                contentDescription = "Attach GIF",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(onClick = onEmojiClick, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = Icons.Outlined.EmojiEmotions,
                contentDescription = "Emoji",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(onClick = onMentionClick, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = Icons.Outlined.AlternateEmail,
                contentDescription = "Mention episode",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ExpandedComposerToolbar(
    canSend: Boolean,
    isSubmitting: Boolean,
    onImageClick: () -> Unit,
    onGifClick: () -> Unit,
    onSpoilerClick: () -> Unit,
    onMentionClick: () -> Unit,
    onSendClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onImageClick, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Image,
                    contentDescription = "Attach image",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onGifClick, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Outlined.GifBox,
                    contentDescription = "Attach GIF",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onSpoilerClick, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Outlined.VisibilityOff,
                    contentDescription = "Insert spoiler tag",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onMentionClick, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Outlined.AlternateEmail,
                    contentDescription = "Mention episode",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        // ANZ <--

        Surface(
            onClick = { if (canSend) onSendClick() },
            enabled = canSend,
            shape = CircleShape,
            color = if (canSend) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest
            },
        ) {
            Box(
                modifier = Modifier.size(36.dp),
                contentAlignment = Alignment.Center,
            ) {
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

private fun insertAtCursor(state: TextFieldState, insertion: String) {
    state.edit {
        val start = selection.min
        val end = selection.max
        replace(start, end, insertion)
        selection = TextRange(start + insertion.length)
    }
}
