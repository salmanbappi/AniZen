package eu.kanade.presentation.anime.comments

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.presentation.anime.components.MarkdownRender
import eu.kanade.tachiyomi.data.comments.CommentProfanityFilter

private const val COLLAPSED_LINE_LIMIT = 5
private const val COLLAPSED_CHAR_THRESHOLD = 260
private const val EP_SCHEME_PREFIX = "anizen://comment-ep/"

private val MARKDOWN_IMAGE_REGEX = Regex("""!\[([^\]]*)]\((https?://[^)\s]+)\)""")
private val SPOILER_REGEX = Regex("""~!(.+?)!~|\|\|(.+?)\|\|""", RegexOption.DOT_MATCHES_ALL)
private val EPISODE_MENTION_REGEX = Regex("""(?<!\[)@((?:ep|episode)\s*(\d+))\b""", RegexOption.IGNORE_CASE)

private sealed interface CommentSegment {
    data class MarkdownBlock(val text: String) : CommentSegment
    data class SpoilerBlock(val text: String) : CommentSegment
}

@Composable
fun CommentMarkdownBody(
    rawContent: String,
    blurProfanity: Boolean,
    onEpisodeMentionClick: (Int) -> Unit,
    onImageClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val processed = remember(rawContent, blurProfanity) {
        if (blurProfanity) CommentProfanityFilter.maskForDisplay(rawContent) else rawContent
    }
    val imageUrls = remember(processed) {
        MARKDOWN_IMAGE_REGEX.findAll(processed).map { it.groupValues[2] }.distinct().toList()
    }
    val textWithoutImages = remember(processed) {
        MARKDOWN_IMAGE_REGEX.replace(processed, "").trim()
    }
    val isLongText = remember(textWithoutImages) {
        textWithoutImages.length > COLLAPSED_CHAR_THRESHOLD ||
            textWithoutImages.count { it == '\n' } >= COLLAPSED_LINE_LIMIT
    }
    var expanded by remember(rawContent) { mutableStateOf(false) }

    val parentUriHandler = LocalUriHandler.current
    val commentUriHandler = remember(parentUriHandler, onEpisodeMentionClick) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (uri.startsWith(EP_SCHEME_PREFIX)) {
                    val epNum = uri.removePrefix(EP_SCHEME_PREFIX).toIntOrNull()
                    if (epNum != null) {
                        onEpisodeMentionClick(epNum)
                        return
                    }
                }
                parentUriHandler.openUri(uri)
            }
        }
    }

    Column(
        modifier = modifier.animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (textWithoutImages.isNotEmpty()) {
            val displayText = remember(textWithoutImages, expanded, isLongText) {
                if (!isLongText || expanded) {
                    textWithoutImages
                } else {
                    truncateForPreview(textWithoutImages)
                }
            }
            val segments = remember(displayText) { splitSegments(displayText) }
            CompositionLocalProvider(LocalUriHandler provides commentUriHandler) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    segments.forEach { segment ->
                        when (segment) {
                            is CommentSegment.MarkdownBlock -> {
                                val linkedText = remember(segment.text) {
                                    linkifyEpisodeMentions(segment.text)
                                }
                                MarkdownRender(
                                    content = linkedText,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            is CommentSegment.SpoilerBlock -> {
                                SpoilerChipBlock(
                                    content = segment.text,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            if (isLongText) {
                Text(
                    text = if (expanded) "Show less" else "Read more",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clickable { expanded = !expanded }
                        .padding(vertical = 2.dp),
                )
            }
        }

        if (imageUrls.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                imageUrls.forEach { url ->
                    AsyncImage(
                        model = url,
                        contentDescription = "Comment image",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .widthIn(max = 260.dp)
                            .heightIn(min = 96.dp, max = 220.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .clickable { onImageClick(url) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SpoilerChipBlock(
    content: String,
    modifier: Modifier = Modifier,
) {
    var revealed by remember(content) { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { revealed = !revealed },
        color = if (revealed) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        shape = RoundedCornerShape(8.dp),
    ) {
        if (revealed) {
            Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                MarkdownRender(content = linkifyEpisodeMentions(content))
            }
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "Spoiler · Tap to reveal",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun splitSegments(text: String): List<CommentSegment> {
    val segments = mutableListOf<CommentSegment>()
    var cursor = 0
    for (match in SPOILER_REGEX.findAll(text)) {
        if (match.range.first > cursor) {
            val prose = text.substring(cursor, match.range.first).trim()
            if (prose.isNotEmpty()) segments += CommentSegment.MarkdownBlock(prose)
        }
        val spoilerBody = (match.groupValues[1].ifEmpty { match.groupValues[2] }).trim()
        if (spoilerBody.isNotEmpty()) {
            segments += CommentSegment.SpoilerBlock(spoilerBody)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        val tail = text.substring(cursor).trim()
        if (tail.isNotEmpty()) segments += CommentSegment.MarkdownBlock(tail)
    }
    return segments
}

private fun linkifyEpisodeMentions(text: String): String {
    return EPISODE_MENTION_REGEX.replace(text) { match ->
        val display = "@${match.groupValues[1]}"
        val epNum = match.groupValues[2]
        "[$display]($EP_SCHEME_PREFIX$epNum)"
    }
}

private fun truncateForPreview(text: String): String {
    val lines = text.lines()
    val byLines = if (lines.size > COLLAPSED_LINE_LIMIT) {
        lines.take(COLLAPSED_LINE_LIMIT).joinToString("\n")
    } else {
        text
    }
    return if (byLines.length > COLLAPSED_CHAR_THRESHOLD) {
        byLines.take(COLLAPSED_CHAR_THRESHOLD).trimEnd() + "…"
    } else {
        byLines
    }
}
