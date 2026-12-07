package eu.kanade.presentation.anime.comments

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import eu.kanade.presentation.anime.components.MarkdownRender
import eu.kanade.tachiyomi.data.comments.CommentProfanityFilter

private const val COLLAPSED_LINE_LIMIT = 5
private const val COLLAPSED_CHAR_THRESHOLD = 260
private const val EP_SCHEME_PREFIX = "anizen://comment-ep/"

// ANZ -->
private const val USER_SCHEME_PREFIX = "anizen://comment-user/"
private const val SPOILER_CHIP_PREVIEW_CHARS = 32
private const val WORD_SNAP_WINDOW = 20
private const val MIN_TOUCH_TARGET_DP = 48
private const val IMAGE_CORNER_RADIUS_DP = 12
private const val IMAGE_MIN_WIDTH_DP = 64
private const val IMAGE_MIN_HEIGHT_DP = 64
private const val IMAGE_ERROR_MIN_WIDTH_DP = 180
private const val IMAGE_PLACEHOLDER_MIN_WIDTH_DP = 200
private const val IMAGE_PLACEHOLDER_MIN_HEIGHT_DP = 132
private const val IMAGE_MAX_WIDTH_DP = 280
private const val IMAGE_MAX_HEIGHT_DP = 240
private const val MAX_INLINE_UPSCALE = 2f
private const val IMAGE_BORDER_ALPHA = 0.45f
private const val GIF_BADGE_ALPHA = 0.72f
private const val GIF_BADGE_CORNER_DP = 6
private const val SPOILER_CORNER_DP = 6
// ANZ <--

private val MARKDOWN_IMAGE_REGEX = Regex("""!\[([^\]]*)]\(\s*(https?://[^)\s]+)(?:\s+"[^"]*")?\s*\)""")
private val SPOILER_REGEX = Regex("""~!(.+?)!~|\|\|(.+?)\|\|""", RegexOption.DOT_MATCHES_ALL)
private val EPISODE_MENTION_REGEX = Regex("""(?<!\[)@((?:ep|episode)\s*(\d+))\b""", RegexOption.IGNORE_CASE)

// ANZ -->
private val USER_MENTION_REGEX = Regex(
    """(?<![\w.\[/\\])@((?=[A-Za-z0-9_-]*[A-Za-z_])[A-Za-z0-9_](?:[A-Za-z0-9_-]{0,30}[A-Za-z0-9_])?)\b""",
)
private val PROTECTED_PROSE_REGEX = Regex(
    """```[\s\S]*?```|`[^`\n]+`|\[[^\n\]]+]\([^)\s]+\)|https?://\S+""",
)
private val INLINE_LINK_TOKEN_REGEX = Regex("""\[([^\n\]]+)]\((https?://[^)\s]+)\)""")
private val BARE_URL_TOKEN_REGEX = Regex("""https?://\S+""")
// ANZ <--

private sealed interface CommentSegment {
    data class MarkdownBlock(val text: String) : CommentSegment
    data class SpoilerBlock(val text: String) : CommentSegment
}

// ANZ -->
private data class ProtectedToken(
    val start: Int,
    val endExclusive: Int,
    val visibleLength: Int,
    val isMarkdownLink: Boolean,
    val linkLabel: String = "",
    val linkUrl: String = "",
)

private data class TruncateResult(
    val text: String,
    val truncated: Boolean,
    val consumedVisibleChars: Int,
    val consumedLines: Int,
)
// ANZ <--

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
    // ANZ -->
    val extractedContent = remember(processed) {
        extractImagesOutsideSpoilers(processed)
    }
    val imageUrls = extractedContent.first
    val textWithoutImages = extractedContent.second
    val allSegments = remember(textWithoutImages) { splitSegments(textWithoutImages) }
    val previewResult = remember(allSegments) { truncateSegmentsForPreview(allSegments) }
    val hasMoreContent = previewResult.second
    // ANZ <--
    var expanded by remember(rawContent) { mutableStateOf(false) }

    val parentUriHandler = LocalUriHandler.current
    val commentUriHandler = remember(parentUriHandler, onEpisodeMentionClick) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (uri.startsWith(EP_SCHEME_PREFIX)) {
                    val epNum = uri.removePrefix(EP_SCHEME_PREFIX).toIntOrNull()
                    if (epNum != null) {
                        onEpisodeMentionClick(epNum)
                    }
                    return
                }
                // ANZ -->
                if (uri.startsWith(USER_SCHEME_PREFIX)) {
                    return
                }
                // ANZ <--
                parentUriHandler.openUri(uri)
            }
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (textWithoutImages.isNotEmpty()) {
            // ANZ -->
            val segments = if (expanded || !hasMoreContent) allSegments else previewResult.first
            CompositionLocalProvider(LocalUriHandler provides commentUriHandler) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    segments.forEach { segment ->
                        when (segment) {
                            is CommentSegment.MarkdownBlock -> {
                                val linkedText = remember(segment.text) {
                                    linkifyMentions(segment.text)
                                }
                                MarkdownRender(
                                    content = linkedText,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            is CommentSegment.SpoilerBlock -> {
                                SpoilerChipBlock(
                                    content = segment.text,
                                    onImageClick = onImageClick,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            if (hasMoreContent) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = MIN_TOUCH_TARGET_DP.dp, minHeight = MIN_TOUCH_TARGET_DP.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = if (expanded) "Show less" else "Read more",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            // ANZ <--
        }

        if (imageUrls.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                imageUrls.forEach { url ->
                    // ANZ -->
                    CommentInlineImageThumbnail(
                        url = url,
                        onImageClick = onImageClick,
                    )
                    // ANZ <--
                }
            }
        }
    }
}

// ANZ -->
@Composable
private fun CommentInlineImageThumbnail(
    url: String,
    onImageClick: (String) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var retryNonce by remember(url) { mutableIntStateOf(0) }
    var imageState by remember(url, retryNonce) {
        mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty)
    }
    val isLoading = imageState is AsyncImagePainter.State.Empty ||
        imageState is AsyncImagePainter.State.Loading
    val isError = imageState is AsyncImagePainter.State.Error
    val isGif = remember(url) { isGifUrl(url) }
    val shape = RoundedCornerShape(IMAGE_CORNER_RADIUS_DP.dp)

    val maxWidthPx = with(density) { IMAGE_MAX_WIDTH_DP.dp.roundToPx() }
    val maxHeightPx = with(density) { IMAGE_MAX_HEIGHT_DP.dp.roundToPx() }
    val imageRequest = remember(context, url, retryNonce, maxWidthPx, maxHeightPx) {
        ImageRequest.Builder(context)
            .data(url)
            .size(maxWidthPx, maxHeightPx)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .memoryCachePolicy(if (retryNonce > 0) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
            .build()
    }

    val successSize = (imageState as? AsyncImagePainter.State.Success)?.let { success ->
        resolveFittedImageSize(success.painter.intrinsicSize, density.density)
    }
    val boxModifier = when {
        isLoading -> Modifier.size(
            width = IMAGE_PLACEHOLDER_MIN_WIDTH_DP.dp,
            height = IMAGE_PLACEHOLDER_MIN_HEIGHT_DP.dp,
        )
        isError -> Modifier.thumbnailBounds(
            minWidth = IMAGE_ERROR_MIN_WIDTH_DP.dp,
            minHeight = IMAGE_MIN_HEIGHT_DP.dp,
        )
        successSize != null -> Modifier.size(successSize)
        else -> Modifier.thumbnailBounds(
            minWidth = IMAGE_MIN_WIDTH_DP.dp,
            minHeight = IMAGE_MIN_HEIGHT_DP.dp,
        )
    }

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = IMAGE_BORDER_ALPHA),
        ),
        modifier = boxModifier
            .clip(shape)
            .clickable {
                if (isError) {
                    retryNonce++
                } else {
                    onImageClick(url)
                }
            },
    ) {
        Box(
            modifier = if (isError || (isLoading.not() && successSize == null)) {
                Modifier
            } else {
                Modifier.fillMaxSize()
            },
            contentAlignment = Alignment.Center,
        ) {
            if (!isError) {
                key(retryNonce) {
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = if (isGif) "Comment GIF" else "Comment image",
                        contentScale = ContentScale.Fit,
                        onState = { imageState = it },
                        modifier = if (isLoading || successSize != null) {
                            Modifier.fillMaxSize()
                        } else {
                            Modifier.thumbnailBounds(
                                minWidth = IMAGE_MIN_WIDTH_DP.dp,
                                minHeight = IMAGE_MIN_HEIGHT_DP.dp,
                            )
                        },
                    )
                }
            }

            if (isLoading) {
                CommentImageShimmerOverlay(modifier = Modifier.fillMaxSize())
            }

            if (isError) {
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = MIN_TOUCH_TARGET_DP.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BrokenImage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Image failed to load",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Retry",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            if (isGif && !isError) {
                Surface(
                    color = Color.Black.copy(alpha = GIF_BADGE_ALPHA),
                    shape = RoundedCornerShape(GIF_BADGE_CORNER_DP.dp),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp),
                ) {
                    Text(
                        text = "GIF",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

private fun resolveFittedImageSize(intrinsicSize: Size, density: Float): DpSize? {
    if (!intrinsicSize.isSpecified) return null
    val widthPx = intrinsicSize.width
    val heightPx = intrinsicSize.height
    if (!widthPx.isFinite() || !heightPx.isFinite() || widthPx <= 0f || heightPx <= 0f) return null
    val rawWidthDp = widthPx / density
    val rawHeightDp = heightPx / density
    val fitScale = minOf(
        IMAGE_MAX_WIDTH_DP / rawWidthDp,
        IMAGE_MAX_HEIGHT_DP / rawHeightDp,
        MAX_INLINE_UPSCALE,
    )
    val fittedWidth = (rawWidthDp * fitScale).coerceIn(IMAGE_MIN_WIDTH_DP.toFloat(), IMAGE_MAX_WIDTH_DP.toFloat())
    val fittedHeight = (rawHeightDp * fitScale).coerceIn(IMAGE_MIN_HEIGHT_DP.toFloat(), IMAGE_MAX_HEIGHT_DP.toFloat())
    return DpSize(fittedWidth.dp, fittedHeight.dp)
}

@Composable
private fun CommentImageShimmerOverlay(modifier: Modifier = Modifier) {
    val shimmerBrush = rememberCommentShimmerBrush()
    Box(modifier = modifier.background(shimmerBrush))
}

private fun Modifier.thumbnailBounds(minWidth: Dp, minHeight: Dp): Modifier {
    return widthIn(min = minWidth, max = IMAGE_MAX_WIDTH_DP.dp)
        .heightIn(min = minHeight, max = IMAGE_MAX_HEIGHT_DP.dp)
}
// ANZ <--

@Composable
private fun SpoilerChipBlock(
    content: String,
    onImageClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var revealed by remember(content) { mutableStateOf(false) }
    // ANZ -->
    val shape = RoundedCornerShape(SPOILER_CORNER_DP.dp)
    val extracted = remember(content) { extractAllMarkdownImages(content) }
    val spoilerImages = extracted.first
    val spoilerText = extracted.second
    val linkedSpoiler = remember(spoilerText) { linkifyMentions(spoilerText) }
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                color = if (revealed) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                shape = shape,
            )
            .clickable { revealed = !revealed }
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        if (revealed) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (linkedSpoiler.isNotEmpty()) {
                    MarkdownRender(
                        content = linkedSpoiler,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                spoilerImages.forEach { url ->
                    CommentInlineImageThumbnail(
                        url = url,
                        onImageClick = onImageClick,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.alpha(0f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (linkedSpoiler.isNotEmpty()) {
                    MarkdownRender(
                        content = linkedSpoiler,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (spoilerImages.isNotEmpty()) {
                    Spacer(
                        modifier = Modifier.size(
                            width = IMAGE_PLACEHOLDER_MIN_WIDTH_DP.dp,
                            height = IMAGE_PLACEHOLDER_MIN_HEIGHT_DP.dp,
                        ),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clickable { revealed = true },
            )
        }
    }
    // ANZ <--
}

// ANZ -->
private fun extractAllMarkdownImages(processed: String): Pair<List<String>, String> {
    return stripMatchedImages(processed, MARKDOWN_IMAGE_REGEX.findAll(processed).toList())
}

private fun extractImagesOutsideSpoilers(processed: String): Pair<List<String>, String> {
    val spoilerRanges = SPOILER_REGEX.findAll(processed).map { it.range }.toList()
    val outsideMatches = MARKDOWN_IMAGE_REGEX.findAll(processed)
        .filter { img ->
            spoilerRanges.none { sp -> img.range.first >= sp.first && img.range.last <= sp.last }
        }
        .toList()
    return stripMatchedImages(processed, outsideMatches)
}

private fun stripMatchedImages(
    processed: String,
    matches: List<MatchResult>,
): Pair<List<String>, String> {
    if (matches.isEmpty()) {
        return emptyList<String>() to processed.trim()
    }
    val urls = matches.map { it.groupValues[2] }.distinct()
    val cleanedText = buildString {
        var cursor = 0
        for (match in matches) {
            append(processed, cursor, match.range.first)
            cursor = match.range.last + 1
        }
        if (cursor < processed.length) {
            append(processed, cursor, processed.length)
        }
    }.trim()
    return urls to cleanedText
}

private fun isGifUrl(url: String): Boolean {
    val cleanPath = url.substringBefore('?').substringBefore('#')
    return cleanPath.endsWith(".gif", ignoreCase = true) ||
        url.contains("klipy", ignoreCase = true)
}
// ANZ <--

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

// ANZ -->
private fun linkifyMentions(text: String): String {
    val withEpisodes = transformProseOutsideCodeAndLinks(text) { prose ->
        EPISODE_MENTION_REGEX.replace(prose) { match ->
            val display = "@${match.groupValues[1]}"
            val epNum = match.groupValues[2]
            "[$display]($EP_SCHEME_PREFIX$epNum)"
        }
    }
    return transformProseOutsideCodeAndLinks(withEpisodes) { prose ->
        USER_MENTION_REGEX.replace(prose) { match ->
            val username = match.groupValues[1]
            "[@$username]($USER_SCHEME_PREFIX$username)"
        }
    }
}

private fun transformProseOutsideCodeAndLinks(
    text: String,
    transform: (String) -> String,
): String {
    val matches = PROTECTED_PROSE_REGEX.findAll(text).toList()
    if (matches.isEmpty()) return transform(text)
    return buildString(text.length) {
        var cursor = 0
        for (match in matches) {
            if (match.range.first > cursor) {
                append(transform(text.substring(cursor, match.range.first)))
            }
            append(match.value)
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            append(transform(text.substring(cursor)))
        }
    }
}

private fun truncateSegmentsForPreview(
    segments: List<CommentSegment>,
): Pair<List<CommentSegment>, Boolean> {
    var remainingChars = COLLAPSED_CHAR_THRESHOLD
    var remainingLines = COLLAPSED_LINE_LIMIT
    val preview = mutableListOf<CommentSegment>()
    var truncated = false

    for (segment in segments) {
        if (remainingChars <= 0 || remainingLines <= 0) {
            truncated = true
            break
        }
        when (segment) {
            is CommentSegment.MarkdownBlock -> {
                val res = truncateMarkdownSafe(segment.text, remainingChars, remainingLines)
                if (res.text.isNotEmpty()) {
                    preview += CommentSegment.MarkdownBlock(res.text)
                    remainingChars = (remainingChars - res.consumedVisibleChars).coerceAtLeast(0)
                    remainingLines = (remainingLines - res.consumedLines).coerceAtLeast(0)
                }
                if (res.truncated) {
                    truncated = true
                    break
                }
            }
            is CommentSegment.SpoilerBlock -> {
                if (remainingLines >= 1 && (remainingChars >= SPOILER_CHIP_PREVIEW_CHARS || preview.isEmpty())) {
                    preview += segment
                    remainingLines = (remainingLines - 1).coerceAtLeast(0)
                    remainingChars = (remainingChars - SPOILER_CHIP_PREVIEW_CHARS).coerceAtLeast(0)
                } else {
                    truncated = true
                    break
                }
            }
        }
    }

    if (truncated) {
        val last = preview.lastOrNull()
        if (last is CommentSegment.MarkdownBlock && !last.text.endsWith("…")) {
            preview[preview.lastIndex] = CommentSegment.MarkdownBlock(appendEllipsisSafely(last.text))
        }
    }
    return preview to truncated
}

private fun collectProtectedTokens(text: String): List<ProtectedToken> {
    val tokens = mutableListOf<ProtectedToken>()
    val occupied = mutableListOf<IntRange>()

    for (match in INLINE_LINK_TOKEN_REGEX.findAll(text)) {
        val label = match.groupValues[1]
        val url = match.groupValues[2]
        tokens += ProtectedToken(
            start = match.range.first,
            endExclusive = match.range.last + 1,
            visibleLength = label.length,
            isMarkdownLink = true,
            linkLabel = label,
            linkUrl = url,
        )
        occupied += match.range
    }

    addUnoccupiedTokens(text, EPISODE_MENTION_REGEX, occupied, tokens)
    addUnoccupiedTokens(text, USER_MENTION_REGEX, occupied, tokens)
    addUnoccupiedTokens(text, BARE_URL_TOKEN_REGEX, occupied, tokens)

    return tokens.sortedBy { it.start }
}

private fun addUnoccupiedTokens(
    text: String,
    regex: Regex,
    occupied: MutableList<IntRange>,
    tokens: MutableList<ProtectedToken>,
) {
    for (match in regex.findAll(text)) {
        if (occupied.none { match.range.first <= it.last && match.range.last >= it.first }) {
            tokens += ProtectedToken(
                start = match.range.first,
                endExclusive = match.range.last + 1,
                visibleLength = match.value.length,
                isMarkdownLink = false,
            )
            occupied += match.range
        }
    }
}

private fun truncateMarkdownSafe(
    text: String,
    maxVisibleChars: Int,
    maxLines: Int,
): TruncateResult {
    val tokens = collectProtectedTokens(text)
    val out = StringBuilder()
    var i = 0
    var tokenIdx = 0
    var visibleChars = 0
    var lines = 1
    var safeSnapFloor = 0

    while (i < text.length) {
        while (tokenIdx < tokens.size && tokens[tokenIdx].endExclusive <= i) {
            tokenIdx++
        }
        val token = tokens.getOrNull(tokenIdx)?.takeIf { it.start == i }
        if (token != null) {
            val tokenLines = token.linkLabel.count { it == '\n' }
            if (visibleChars + token.visibleLength <= maxVisibleChars && lines + tokenLines <= maxLines) {
                out.append(text, token.start, token.endExclusive)
                visibleChars += token.visibleLength
                lines += tokenLines
                safeSnapFloor = out.length
                i = token.endExclusive
                continue
            }
            return handleOverflowingToken(text, token, out, maxVisibleChars, visibleChars, lines)
        }

        val ch = text[i]
        if (ch == '\n') {
            if (lines >= maxLines) {
                return handleLineOverflow(text, i, out, visibleChars, lines)
            }
            out.append('\n')
            lines++
            visibleChars++
            safeSnapFloor = out.length
            i++
        } else if (visibleChars >= maxVisibleChars) {
            return handleCharOverflow(text, i, out, safeSnapFloor, visibleChars, lines)
        } else {
            out.append(ch)
            visibleChars++
            i++
        }
    }

    return TruncateResult(
        text = out.toString(),
        truncated = false,
        consumedVisibleChars = visibleChars,
        consumedLines = lines,
    )
}

private fun handleOverflowingToken(
    text: String,
    token: ProtectedToken,
    out: StringBuilder,
    maxVisibleChars: Int,
    visibleChars: Int,
    lines: Int,
): TruncateResult {
    if (token.isMarkdownLink && out.isEmpty()) {
        val remaining = (maxVisibleChars - visibleChars).coerceAtLeast(1)
        val shortLabel = token.linkLabel.take(remaining).trimEnd()
        out.append('[').append(shortLabel).append("…](").append(token.linkUrl).append(')')
        return TruncateResult(
            text = out.toString(),
            truncated = true,
            consumedVisibleChars = (visibleChars + shortLabel.length).coerceAtLeast(1),
            consumedLines = lines,
        )
    }
    val trimmed = out.toString().trimEnd()
    if (trimmed.isNotEmpty()) {
        return TruncateResult(
            text = appendEllipsisSafely(trimmed),
            truncated = true,
            consumedVisibleChars = visibleChars,
            consumedLines = lines,
        )
    }
    out.append(text, token.start, token.endExclusive)
    return TruncateResult(
        text = out.toString(),
        truncated = token.endExclusive < text.length,
        consumedVisibleChars = token.visibleLength,
        consumedLines = lines,
    )
}

private fun handleLineOverflow(
    text: String,
    index: Int,
    out: StringBuilder,
    visibleChars: Int,
    lines: Int,
): TruncateResult {
    val hasTrailing = text.substring(index).isNotBlank()
    val trimmed = out.toString().trimEnd()
    return TruncateResult(
        text = if (hasTrailing && trimmed.isNotEmpty()) appendEllipsisSafely(trimmed) else trimmed,
        truncated = hasTrailing,
        consumedVisibleChars = visibleChars,
        consumedLines = lines,
    )
}

private fun handleCharOverflow(
    text: String,
    index: Int,
    out: StringBuilder,
    safeSnapFloor: Int,
    visibleChars: Int,
    lines: Int,
): TruncateResult {
    if (text.substring(index).isBlank()) {
        return TruncateResult(
            text = out.toString().trimEnd(),
            truncated = false,
            consumedVisibleChars = visibleChars,
            consumedLines = lines,
        )
    }
    val raw = out.toString()
    val snapIdx = findWordBoundarySnap(raw, safeSnapFloor)
    val snapped = raw.substring(0, snapIdx).trimEnd()
    val finalBody = snapped.ifEmpty { raw.trimEnd() }
    return TruncateResult(
        text = appendEllipsisSafely(finalBody),
        truncated = true,
        consumedVisibleChars = visibleChars,
        consumedLines = lines,
    )
}

private fun appendEllipsisSafely(rawText: String): String {
    val trimmed = rawText.trimEnd()
    if (trimmed.isEmpty()) return ""
    if (trimmed.endsWith("…")) return trimmed
    return if (endsWithBareUrl(trimmed)) "$trimmed …" else "$trimmed…"
}

private fun endsWithBareUrl(trimmed: String): Boolean {
    val lastBareUrl = BARE_URL_TOKEN_REGEX.findAll(trimmed).lastOrNull() ?: return false
    if (lastBareUrl.range.last != trimmed.lastIndex) return false
    return INLINE_LINK_TOKEN_REGEX.findAll(trimmed).none { link ->
        lastBareUrl.range.first >= link.range.first && lastBareUrl.range.last <= link.range.last
    }
}

private fun findWordBoundarySnap(text: String, floor: Int): Int {
    val searchStart = (text.length - WORD_SNAP_WINDOW).coerceAtLeast(floor)
    for (idx in text.length - 1 downTo searchStart) {
        if (text[idx].isWhitespace()) {
            return idx
        }
    }
    return text.length
}
// ANZ <--
