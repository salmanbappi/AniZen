package eu.kanade.presentation.anime.comments

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.presentation.components.relativeDateTimeText
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import java.time.Instant

@Immutable
data class CommentRowCallbacks(
    val onVote: (Long, Int) -> Unit,
    val onReply: (DantotsuComment) -> Unit,
    val onEdit: (DantotsuComment) -> Unit,
    val onDelete: (Long) -> Unit,
    val onCopy: (String) -> Unit,
    val onReport: (DantotsuComment) -> Unit,
    val onToggleReplies: (Long) -> Unit,
    val onLoadMoreReplies: (Long) -> Unit,
    val onEpisodeMentionClick: (Int) -> Unit,
    val onImageClick: (String) -> Unit,
)

private val PARENT_AVATAR_SIZE = 34.dp
private val REPLY_AVATAR_SIZE = 24.dp
private val THREAD_GUTTER_WIDTH = 34.dp

@Composable
fun CommentThreadItem(
    thread: CommentThreadUi,
    currentUserId: String?,
    blurProfanity: Boolean,
    callbacks: CommentRowCallbacks,
    modifier: Modifier = Modifier,
) {
    val hasThreadBranch = thread.comment.replyCount > 0 || thread.replies.isNotEmpty() || thread.isLoadingReplies
    val lineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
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
                            strokeWidth = 1.5.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                CommentNodeContent(
                    comment = thread.comment,
                    currentUserId = currentUserId,
                    blurProfanity = blurProfanity,
                    callbacks = callbacks,
                )
            }
        }

        if (thread.repliesExpanded) {
            thread.replies.forEachIndexed { idx, reply ->
                val isLast = idx == thread.replies.lastIndex &&
                    !thread.isLoadingReplies &&
                    thread.repliesPage >= thread.repliesTotalPages
                ThreadedReplyRow(
                    reply = reply,
                    isLastBranch = isLast,
                    lineColor = lineColor,
                    currentUserId = currentUserId,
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
                    ThreadBranchLine(isLast = true, lineColor = lineColor)
                    CommentRepliesSkeleton(
                        modifier = Modifier
                            .weight(1f)
                            .padding(top = 6.dp, bottom = 4.dp),
                    )
                }
            }

            if (thread.repliesError != null) {
                Text(
                    text = thread.repliesError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 46.dp, top = 4.dp),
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

@Composable
private fun ThreadedReplyRow(
    reply: DantotsuComment,
    isLastBranch: Boolean,
    lineColor: Color,
    currentUserId: String?,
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
            modifier = Modifier
                .weight(1f)
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CommentAvatar(
                avatarUrl = reply.resolvedAvatarUrl,
                size = REPLY_AVATAR_SIZE,
            )
            Column(modifier = Modifier.weight(1f)) {
                CommentNodeContent(
                    comment = reply,
                    currentUserId = currentUserId,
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
        val strokePx = 1.5.dp.toPx()
        val centerX = size.width / 2f
        val curveY = 20.dp.toPx()
        val path = Path().apply {
            moveTo(centerX, 0f)
            lineTo(centerX, curveY - 6.dp.toPx())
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
                start = Offset(centerX, curveY - 6.dp.toPx()),
                end = Offset(centerX, size.height),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )
        }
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
            modifier = Modifier
                .weight(1f)
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!thread.repliesExpanded) {
                val count = thread.comment.replyCount.coerceAtLeast(thread.replies.size)
                val label = if (count == 1) "View 1 reply" else "View $count replies"
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggle)
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else {
                if (thread.repliesPage < thread.repliesTotalPages && !thread.isLoadingReplies) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onLoadMore)
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "More replies",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            imageVector = Icons.Outlined.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggle)
                        .padding(vertical = 4.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Hide replies",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CommentNodeContent(
    comment: DantotsuComment,
    currentUserId: String?,
    blurProfanity: Boolean,
    callbacks: CommentRowCallbacks,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isPending = comment.commentId <= 0L
    val isOwner = currentUserId != null && currentUserId == comment.userId
    val formattedDate = if (isPending) "Sending…" else rememberCommentTimestamp(comment.timestamp)

    Column(
        modifier = Modifier.alpha(if (isPending) 0.72f else 1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "@${comment.resolvedUsername}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                    )
                }
            }

            if (!comment.isDeleted && !isPending) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "Comment actions",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("Copy text") },
                            onClick = {
                                menuExpanded = false
                                callbacks.onCopy(comment.content)
                            },
                        )
                        if (isOwner) {
                            DropdownMenuItem(
                                text = { Text("Edit") },
                                onClick = {
                                    menuExpanded = false
                                    callbacks.onEdit(comment)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                onClick = {
                                    menuExpanded = false
                                    callbacks.onDelete(comment.commentId)
                                },
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Report") },
                                onClick = {
                                    menuExpanded = false
                                    callbacks.onReport(comment)
                                },
                            )
                        }
                    }
                }
            }
        }

        if (comment.isDeleted) {
            Text(
                text = "[deleted]",
                style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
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
    }
}

@Composable
private fun CommentActionsRow(
    comment: DantotsuComment,
    enabled: Boolean,
    onVote: (Long, Int) -> Unit,
    onReply: () -> Unit,
) {
    val isUpvoted = comment.userVoteType == DantotsuComment.VOTE_UP
    val isDownvoted = comment.userVoteType == DantotsuComment.VOTE_DOWN

    Row(
        modifier = Modifier.padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = enabled) { onVote(comment.commentId, DantotsuComment.VOTE_UP) }
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = if (isUpvoted) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                contentDescription = "Upvote",
                tint = if (isUpvoted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            if (comment.upvotes > 0) {
                Text(
                    text = comment.upvotes.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isUpvoted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = enabled) { onVote(comment.commentId, DantotsuComment.VOTE_DOWN) }
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = if (isDownvoted) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                contentDescription = "Downvote",
                tint = if (isDownvoted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            if (comment.downvotes > 0) {
                Text(
                    text = comment.downvotes.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isDownvoted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = enabled, onClick = onReply)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Comment,
                contentDescription = "Reply",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "Reply",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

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
                imageVector = Icons.Outlined.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.6f),
            )
        }
    }
}

@Composable
private fun RolePill(label: String) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun EpisodePill(
    episodeNumber: Int,
    onClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
        shape = RoundedCornerShape(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = "Ep $episodeNumber",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

@Composable
private fun rememberCommentTimestamp(isoTimestamp: String): String {
    val epochMillis = remember(isoTimestamp) {
        runCatching { Instant.parse(isoTimestamp).toEpochMilli() }.getOrDefault(0L)
    }
    return if (epochMillis > 0L) relativeDateTimeText(epochMillis) else ""
}
