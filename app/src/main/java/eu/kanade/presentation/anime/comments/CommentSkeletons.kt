package eu.kanade.presentation.anime.comments

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private const val SHIMMER_DURATION_MS = 1150
private const val SHIMMER_TARGET_OFFSET = 900f
private const val SKELETON_FEED_ROWS = 5
private const val SKELETON_REPLY_ROWS = 2

// ANZ -->
private const val SHIMMER_Y_FACTOR = 0.5f
private const val PARENT_AVATAR_DP = 36
private const val REPLY_AVATAR_DP = 24
private const val SKELETON_LINE_PRIMARY_WIDTH = 0.95f
private const val SKELETON_LINE_SECONDARY_WIDTH = 0.86f
private const val SKELETON_LINE_SHORT_WIDTH = 0.56f
private const val SKELETON_LINE_THIRD_WIDTH = 0.45f
private const val SKELETON_REPLY_BODY_WIDTH = 0.82f
private const val FOOTER_ERROR_ALPHA = 0.45f
private const val FOOTER_DIVIDER_ALPHA = 0.35f
private const val FOOTER_CAPTION_ALPHA = 0.72f
private const val MIN_TOUCH_TARGET_DP = 48
// ANZ <--

// ANZ -->
@Composable
internal fun rememberCommentShimmerBrush(): Brush {
    // ANZ <--
    val transition = rememberInfiniteTransition(label = "comment_shimmer")
    val translate by transition.animateFloat(
        initialValue = 0f,
        targetValue = SHIMMER_TARGET_OFFSET,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = SHIMMER_DURATION_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "comment_shimmer_translate",
    )
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val highlight = MaterialTheme.colorScheme.surfaceContainerLow
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset.Zero,
        // ANZ -->
        end = Offset(x = translate, y = translate * SHIMMER_Y_FACTOR),
        // ANZ <--
        tileMode = TileMode.Mirror,
    )
}

@Composable
fun CommentFeedSkeleton(
    modifier: Modifier = Modifier,
) {
    val brush = rememberCommentShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth(),
        // ANZ -->
        verticalArrangement = Arrangement.spacedBy(14.dp),
        // ANZ <--
    ) {
        repeat(SKELETON_FEED_ROWS) { index ->
            CommentSkeletonRow(
                brush = brush,
                showThirdLine = index % 2 == 0,
                showReplyHint = index == 0 || index == 2,
            )
        }
    }
}

@Composable
fun CommentRepliesSkeleton(
    modifier: Modifier = Modifier,
) {
    val brush = rememberCommentShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth(),
        // ANZ -->
        verticalArrangement = Arrangement.spacedBy(14.dp),
        // ANZ <--
    ) {
        repeat(SKELETON_REPLY_ROWS) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                // ANZ -->
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                // ANZ <--
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        // ANZ -->
                        .padding(top = 4.dp)
                        .size(REPLY_AVATAR_DP.dp)
                        // ANZ <--
                        .clip(CircleShape)
                        .background(brush),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    // ANZ -->
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    // ANZ <--
                ) {
                    // ANZ -->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(108.dp)
                                .height(11.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(brush),
                        )
                        Box(
                            modifier = Modifier
                                .width(34.dp)
                                .height(10.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(brush),
                        )
                    }
                    // ANZ <--
                    Box(
                        modifier = Modifier
                            // ANZ -->
                            .fillMaxWidth(SKELETON_REPLY_BODY_WIDTH)
                            // ANZ <--
                            .height(13.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(brush),
                    )
                }
            }
        }
    }
}

@Composable
fun CommentFooterSkeleton(
    modifier: Modifier = Modifier,
) {
    val brush = rememberCommentShimmerBrush()
    CommentSkeletonRow(
        brush = brush,
        showThirdLine = false,
        showReplyHint = false,
        modifier = modifier.padding(vertical = 8.dp),
    )
}

// ANZ -->
@Composable
fun CommentLoadMoreErrorFooter(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = FOOTER_ERROR_ALPHA),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = onRetry,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.defaultMinSize(
                    minWidth = MIN_TOUCH_TARGET_DP.dp,
                    minHeight = MIN_TOUCH_TARGET_DP.dp,
                ),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "Retry",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

@Composable
fun CommentEndOfFeedFooter(
    modifier: Modifier = Modifier,
    label: String = "End of discussion",
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = FOOTER_DIVIDER_ALPHA),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = FOOTER_CAPTION_ALPHA),
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = FOOTER_DIVIDER_ALPHA),
        )
    }
}
// ANZ <--

@Composable
private fun CommentSkeletonRow(
    brush: Brush,
    showThirdLine: Boolean,
    showReplyHint: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            // ANZ -->
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        // ANZ <--
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                // ANZ -->
                .padding(top = 4.dp)
                .size(PARENT_AVATAR_DP.dp)
                // ANZ <--
                .clip(CircleShape)
                .background(brush),
        )
        Column(
            modifier = Modifier.weight(1f),
            // ANZ -->
            verticalArrangement = Arrangement.spacedBy(9.dp),
            // ANZ <--
        ) {
            // ANZ -->
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(124.dp)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(brush),
                )
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(11.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(brush),
                )
            }
            // ANZ <--
            Box(
                modifier = Modifier
                    // ANZ -->
                    .fillMaxWidth(SKELETON_LINE_PRIMARY_WIDTH)
                    // ANZ <--
                    .height(13.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(brush),
            )
            Box(
                modifier = Modifier
                    // ANZ -->
                    .fillMaxWidth(if (showThirdLine) SKELETON_LINE_SECONDARY_WIDTH else SKELETON_LINE_SHORT_WIDTH)
                    // ANZ <--
                    .height(13.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(brush),
            )
            if (showThirdLine) {
                Box(
                    modifier = Modifier
                        // ANZ -->
                        .fillMaxWidth(SKELETON_LINE_THIRD_WIDTH)
                        // ANZ <--
                        .height(13.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(brush),
                )
            }
            // ANZ -->
            Row(
                modifier = Modifier.padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // ANZ <--
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(brush),
                )
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(brush),
                )
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(brush),
                )
            }
            if (showReplyHint) {
                Spacer(modifier = Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .width(96.dp)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(brush),
                )
            }
        }
    }
}
