package eu.kanade.presentation.anime.comments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.presentation.components.relativeDateTimeText
import eu.kanade.presentation.components.rememberOverflowJumpState
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Block
import mihon.icons.materialsymbols.rounded.ContentCopy
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Edit
import mihon.icons.materialsymbols.rounded.Error
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.Person
import mihon.icons.materialsymbols.rounded.Refresh
import java.time.Instant

@Immutable
data class CommentRowCallbacks(
    val onVote: (Long, Int) -> Unit,
    val onReply: (DantotsuComment) -> Unit,
    val onEdit: (DantotsuComment) -> Unit,
    // ANZ -->
    val onDelete: (DantotsuComment) -> Unit,
    val onBan: (DantotsuComment) -> Unit,
    // ANZ <--
    val onCopy: (String) -> Unit,
    val onReport: (DantotsuComment) -> Unit,
    val onToggleReplies: (Long) -> Unit,
    val onLoadMoreReplies: (Long) -> Unit,
    // ANZ -->
    val onRetryReplies: (Long) -> Unit,
    // ANZ <--
    val onEpisodeMentionClick: (Int) -> Unit,
    val onImageClick: (String) -> Unit,
)

// ANZ -->
private val PARENT_AVATAR_SIZE = 36.dp
private val REPLY_AVATAR_SIZE = 24.dp
private val THREAD_GUTTER_WIDTH = 36.dp
private val MIN_TOUCH_TARGET = 48.dp
private val BRANCH_CURVE_Y = 24.dp
private val BRANCH_CURVE_RADIUS = 6.dp
private val BRANCH_STROKE_WIDTH = 1.5.dp
private val VOTE_COUNT_MIN_WIDTH = 12.dp
private const val THREAD_LINE_ALPHA = 0.7f
private const val PENDING_COMMENT_ALPHA = 0.72f
private const val TIMESTAMP_ALPHA = 0.78f
private const val DELETED_TEXT_ALPHA = 0.65f
private const val ZERO_VOTE_ALPHA = 0.6f
private const val OWNER_PILL_ALPHA = 0.12f
private const val EPISODE_PILL_ALPHA = 0.7f
private const val REPLY_ERROR_BG_ALPHA = 0.45f
private const val AVATAR_ICON_RATIO = 0.6f
// ANZ <--

@Composable
fun CommentThreadItem(
    thread: CommentThreadUi,
    currentUserId: String?,
    // ANZ -->
    canModerate: Boolean = false,
    // ANZ <--
    blurProfanity: Boolean,
    callbacks: CommentRowCallbacks,
    modifier: Modifier = Modifier,
) {
    // ANZ -->
    val hasThreadBranch = thread.comment.replyCount > 0 ||
        thread.replies.isNotEmpty() ||
        thread.isLoadingReplies ||
        thread.repliesError != null
    val lineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = THREAD_LINE_ALPHA)

    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.width(THREAD_GUTTER_WIDTH),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CommentAvatar(
                        avatarUrl = thread.comment.resolvedAvatarUrl,
                        size = PARENT_AVATAR_SIZE,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (hasThreadBranch) {
                        Canvas(
                            modifier = Modifier
                                .width(THREAD_GUTTER_WIDTH)
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(top = 4.dp),
                        ) {
                            val centerX = size.width / 2f
                            drawLine(
                                color = lineColor,
                                start = Offset(centerX, 0f),
                                end = Offset(centerX, size.height),
                                strokeWidth = BRANCH_STROKE_WIDTH.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    CommentNodeContent(
                        comment = thread.comment,
                        currentUserId = currentUserId,
                        // ANZ -->
                        canModerate = canModerate,
                        // ANZ <--
                        blurProfanity = blurProfanity,
                        callbacks = callbacks,
                    )
                }
            }

            if (thread.repliesExpanded) {
                thread.replies.forEach { reply ->
                    ThreadedReplyRow(
                        reply = reply,
                        isLastBranch = false,
                        lineColor = lineColor,
                        currentUserId = currentUserId,
                        // ANZ -->
                        canModerate = canModerate,
                        // ANZ <--
                        blurProfanity = blurProfanity,
                        callbacks = callbacks,
                    )
                }

                if (thread.isLoadingReplies) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ThreadBranchLine(isLast = false, lineColor = lineColor)
                        CommentRepliesSkeleton(
                            modifier = Modifier
                                .weight(1f)
                                .padding(top = 8.dp, bottom = 6.dp),
                        )
                    }
                }

                if (thread.repliesError != null) {
                    ReplyErrorRow(
                        errorMessage = thread.repliesError,
                        lineColor = lineColor,
                        onRetry = { callbacks.onRetryReplies(thread.comment.commentId) },
                    )
                }
            }

            if (hasThreadBranch) {
                ThreadExpandCollapseFooter(
                    thread = thread,
                    lineColor = lineColor,
                    onToggle = { callbacks.onToggleReplies(thread.comment.commentId) },
                    onLoadMore = { callbacks.onLoadMoreReplies(thread.comment.commentId) },
                )
            }
        }
    }
    // ANZ <--
}

// ANZ -->
@Composable
private fun ReplyErrorRow(
    errorMessage: String,
    lineColor: Color,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ThreadBranchLine(isLast = false, lineColor = lineColor)
        Surface(
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = REPLY_ERROR_BG_ALPHA),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Error,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = CircleShape,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Refresh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "Retry",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onErrorContainer,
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
private fun ThreadedReplyRow(
    reply: DantotsuComment,
    isLastBranch: Boolean,
    lineColor: Color,
    currentUserId: String?,
    // ANZ -->
    canModerate: Boolean,
    // ANZ <--
    blurProfanity: Boolean,
    callbacks: CommentRowCallbacks,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ThreadBranchLine(isLast = isLastBranch, lineColor = lineColor)
        Row(
            // ANZ -->
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CommentAvatar(
                avatarUrl = reply.resolvedAvatarUrl,
                size = REPLY_AVATAR_SIZE,
                modifier = Modifier.padding(top = 12.dp),
            )
            // ANZ <--
            Column(modifier = Modifier.weight(1f)) {
                CommentNodeContent(
                    comment = reply,
                    currentUserId = currentUserId,
                    // ANZ -->
                    canModerate = canModerate,
                    // ANZ <--
                    blurProfanity = blurProfanity,
                    callbacks = callbacks,
                )
            }
        }
    }
}

@Composable
private fun ThreadBranchLine(
    isLast: Boolean,
    lineColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .width(THREAD_GUTTER_WIDTH)
            .fillMaxHeight(),
    ) {
        // ANZ -->
        val strokePx = BRANCH_STROKE_WIDTH.toPx()
        val centerX = size.width / 2f
        val curveY = BRANCH_CURVE_Y.toPx()
        val curveRadius = BRANCH_CURVE_RADIUS.toPx()
        val path = Path().apply {
            moveTo(centerX, 0f)
            lineTo(centerX, curveY - curveRadius)
            quadraticTo(centerX, curveY, size.width, curveY)
        }
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
        if (!isLast) {
            drawLine(
                color = lineColor,
                start = Offset(centerX, curveY - curveRadius),
                end = Offset(centerX, size.height),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )
        }
        // ANZ <--
    }
}

@Composable
private fun ThreadExpandCollapseFooter(
    thread: CommentThreadUi,
    lineColor: Color,
    onToggle: () -> Unit,
    onLoadMore: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThreadBranchLine(isLast = true, lineColor = lineColor)
        Row(
            // ANZ -->
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!thread.repliesExpanded) {
                val count = thread.comment.replyCount.coerceAtLeast(thread.replies.size)
                val label = if (count == 1) "View 1 reply" else "View $count replies"
                ThreadFooterActionButton(
                    label = label,
                    icon = MaterialSymbols.Rounded.KeyboardArrowDown,
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = onToggle,
                )
            } else {
                if (thread.repliesError == null &&
                    !thread.repliesExhausted &&
                    thread.repliesPage < thread.repliesTotalPages &&
                    !thread.isLoadingReplies
                ) {
                    ThreadFooterActionButton(
                        label = "More replies",
                        icon = MaterialSymbols.Rounded.KeyboardArrowDown,
                        tint = MaterialTheme.colorScheme.primary,
                        onClick = onLoadMore,
                    )
                }
                ThreadFooterActionButton(
                    label = "Hide replies",
                    icon = MaterialSymbols.Rounded.KeyboardArrowUp,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = onToggle,
                )
            }
        }
        // ANZ <--
    }
}

// ANZ -->
@Composable
private fun ThreadFooterActionButton(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
        )
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
    }
}
// ANZ <--

@Composable
private fun CommentNodeContent(
    comment: DantotsuComment,
    currentUserId: String?,
    // ANZ -->
    canModerate: Boolean,
    // ANZ <--
    blurProfanity: Boolean,
    callbacks: CommentRowCallbacks,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isPending = comment.commentId <= 0L
    // ANZ -->
    val isOwner = !currentUserId.isNullOrBlank() && currentUserId == comment.userId
    // ANZ <--
    val formattedDate = if (isPending) "Sending…" else rememberCommentTimestamp(comment.timestamp)

    Column(
        // ANZ -->
        modifier = Modifier.alpha(if (isPending) PENDING_COMMENT_ALPHA else 1f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = MIN_TOUCH_TARGET),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "@${comment.resolvedUsername}",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isOwner) {
                    OwnerPill()
                }
                if (comment.admin || comment.moderator) {
                    RolePill(label = if (comment.admin) "ADMIN" else "MOD")
                }
                if (comment.tag != null) {
                    EpisodePill(
                        episodeNumber = comment.tag,
                        onClick = { callbacks.onEpisodeMentionClick(comment.tag) },
                    )
                }
                if (formattedDate.isNotBlank()) {
                    Text(
                        text = "· $formattedDate",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = TIMESTAMP_ALPHA),
                        maxLines = 1,
                    )
                }
            }

            if (!comment.isDeleted && !isPending) {
                CommentOverflowMenu(
                    comment = comment,
                    isOwner = isOwner,
                    // ANZ -->
                    canModerate = canModerate,
                    // ANZ <--
                    expanded = menuExpanded,
                    onExpandedChange = { menuExpanded = it },
                    callbacks = callbacks,
                )
            }
        }

        if (comment.isDeleted) {
            Text(
                text = "[deleted]",
                style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = DELETED_TEXT_ALPHA),
                modifier = Modifier.padding(bottom = 8.dp),
            )
        } else {
            CommentMarkdownBody(
                rawContent = comment.content,
                blurProfanity = blurProfanity,
                onEpisodeMentionClick = callbacks.onEpisodeMentionClick,
                onImageClick = callbacks.onImageClick,
            )

            CommentActionsRow(
                comment = comment,
                enabled = !isPending,
                onVote = callbacks.onVote,
                onReply = { callbacks.onReply(comment) },
            )
        }
        // ANZ <--
    }
}

// ANZ -->
@Composable
private fun CommentOverflowMenu(
    comment: DantotsuComment,
    isOwner: Boolean,
    canModerate: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    callbacks: CommentRowCallbacks,
) {
    // ANZ -->
    val overflowJump = rememberOverflowJumpState()
    // ANZ <--
    Box {
        IconButton(
            // ANZ -->
            onClick = {
                onExpandedChange(true)
                overflowJump.trigger()
            },
            // ANZ <--
            modifier = Modifier.defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET),
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.MoreVert,
                contentDescription = "Comment actions",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                // ANZ -->
                modifier = Modifier.size(18.dp).then(overflowJump.modifier()),
                // ANZ <--
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            DropdownMenuItem(
                text = { Text("Copy text") },
                leadingIcon = {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onExpandedChange(false)
                    callbacks.onCopy(comment.content)
                },
            )
            if (isOwner) {
                DropdownMenuItem(
                    text = { Text("Edit") },
                    leadingIcon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        onExpandedChange(false)
                        callbacks.onEdit(comment)
                    },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "Delete",
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        onExpandedChange(false)
                        callbacks.onDelete(comment)
                    },
                )
            } else {
                DropdownMenuItem(
                    text = { Text("Report") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Flag,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        onExpandedChange(false)
                        callbacks.onReport(comment)
                    },
                )
                if (canModerate) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "Delete",
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = MaterialSymbols.Rounded.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            onExpandedChange(false)
                            callbacks.onDelete(comment)
                        },
                    )
                    if (comment.userId.isNotBlank()) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Ban user",
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = MaterialSymbols.Rounded.Block,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                onExpandedChange(false)
                                callbacks.onBan(comment)
                            },
                        )
                    }
                }
            }
        }
    }
}
// ANZ <--

@Composable
private fun CommentActionsRow(
    comment: DantotsuComment,
    enabled: Boolean,
    onVote: (Long, Int) -> Unit,
    onReply: () -> Unit,
) {
    val isUpvoted = comment.userVoteType == DantotsuComment.VOTE_UP
    val isDownvoted = comment.userVoteType == DantotsuComment.VOTE_DOWN

    // ANZ -->
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        VoteActionChip(
            count = comment.upvotes,
            selected = isUpvoted,
            enabled = enabled,
            selectedIcon = Icons.Filled.ThumbUp,
            unselectedIcon = Icons.Outlined.ThumbUp,
            selectedTint = MaterialTheme.colorScheme.primary,
            contentDescription = "Upvote",
            alignStart = true,
            onClick = { onVote(comment.commentId, DantotsuComment.VOTE_UP) },
        )

        VoteActionChip(
            count = comment.downvotes,
            selected = isDownvoted,
            enabled = enabled,
            selectedIcon = Icons.Filled.ThumbDown,
            unselectedIcon = Icons.Outlined.ThumbDown,
            selectedTint = MaterialTheme.colorScheme.error,
            contentDescription = "Downvote",
            alignStart = false,
            onClick = { onVote(comment.commentId, DantotsuComment.VOTE_DOWN) },
        )

        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET)
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled, onClick = onReply)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Comment,
                    contentDescription = "Reply",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Reply",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    // ANZ <--
}

// ANZ -->
@Composable
private fun VoteActionChip(
    count: Int,
    selected: Boolean,
    enabled: Boolean,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    selectedTint: Color,
    contentDescription: String,
    alignStart: Boolean,
    onClick: () -> Unit,
) {
    val countColor = when {
        selected -> selectedTint
        count > 0 -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = ZERO_VOTE_ALPHA)
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (alignStart) 4.dp else 8.dp),
        contentAlignment = if (alignStart) Alignment.CenterStart else Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = if (selected) selectedIcon else unselectedIcon,
                contentDescription = contentDescription,
                tint = if (selected) selectedTint else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = countColor,
                modifier = Modifier.widthIn(min = VOTE_COUNT_MIN_WIDTH),
            )
        }
    }
}
// ANZ <--

@Composable
fun CommentAvatar(
    avatarUrl: String?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    if (!avatarUrl.isNullOrBlank()) {
        AsyncImage(
            model = avatarUrl,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MaterialSymbols.Rounded.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                // ANZ -->
                modifier = Modifier.size(size * AVATAR_ICON_RATIO),
                // ANZ <--
            )
        }
    }
}

// ANZ -->
@Composable
private fun OwnerPill() {
    Surface(
        color = MaterialTheme.colorScheme.primary.copy(alpha = OWNER_PILL_ALPHA),
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = "You",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}
// ANZ <--

@Composable
private fun RolePill(label: String) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        // ANZ -->
        shape = RoundedCornerShape(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
        // ANZ <--
    }
}

@Composable
private fun EpisodePill(
    episodeNumber: Int,
    onClick: () -> Unit,
) {
    // ANZ -->
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = EPISODE_PILL_ALPHA),
            shape = RoundedCornerShape(6.dp),
        ) {
            Text(
                text = "Ep $episodeNumber",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    // ANZ <--
}

@Composable
private fun rememberCommentTimestamp(isoTimestamp: String): String {
    val epochMillis = remember(isoTimestamp) {
        runCatching { Instant.parse(isoTimestamp).toEpochMilli() }.getOrDefault(0L)
    }
    return if (epochMillis > 0L) relativeDateTimeText(epochMillis) else ""
}
