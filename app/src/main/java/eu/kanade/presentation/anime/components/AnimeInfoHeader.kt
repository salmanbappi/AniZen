package eu.kanade.presentation.anime.components

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HourglassDisabled
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transformations
import coil3.size.Size
import coil3.transform.Transformation
import com.mikepenz.markdown.model.MarkdownState
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotatorConfig
import com.mikepenz.markdown.utils.getUnescapedTextInNode
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.anime.components.AnimeCover
import eu.kanade.presentation.anime.components.DISALLOWED_MARKDOWN_TYPES
import eu.kanade.presentation.anime.components.MarkdownRender
import eu.kanade.presentation.anime.components.RatioSwitchToPanorama
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.track.AnimeTracker
import eu.kanade.tachiyomi.source.getNameForAnimeInfo
import eu.kanade.tachiyomi.source.model.SAnime
import eu.kanade.tachiyomi.ui.anime.track.TrackItem
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.AttachMoney
import mihon.icons.materialsymbols.rounded.Block
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.DoneAll
import mihon.icons.materialsymbols.rounded.Favorite
import mihon.icons.materialsymbols.rounded.HourglassEmpty
import mihon.icons.materialsymbols.rounded.Person
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.rounded.Schedule
import mihon.icons.materialsymbols.rounded.Star
import mihon.icons.materialsymbols.rounded.Sync
import mihon.icons.materialsymbols.roundedfilled.Brush
import mihon.icons.materialsymbols.roundedfilled.Favorite
import mihon.icons.materialsymbols.roundedfilled.Pause
import mihon.icons.materialsymbols.roundedfilled.Warning
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.findChildOfType
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.anime.model.asAnimeBackground
import tachiyomi.domain.anime.model.asAnimeCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.clickableNoIndication
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.util.secondaryItemAlpha
import tachiyomi.presentation.core.util.tvFocusHighlight
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.Instant
import java.time.temporal.ChronoUnit

// ANZ -->
private const val BACKDROP_IMAGE_SIZE = 256
private const val BACKDROP_BLUR_RADIUS = 3
private const val BACKDROP_ALPHA = 0.25f
private const val SHIFT_ALPHA = 24
private const val SHIFT_RED = 16
private const val SHIFT_GREEN = 8
private const val MASK_BYTE = 0xFF

/**
 * Pre-blurs the downsampled backdrop bitmap once during Coil decode so [AnimeInfoBox]
 * never allocates multi-pass RenderEffect / Scratch RenderTarget GPU buffers per scroll frame.
 */
private object BackdropBlurTransformation : Transformation() {
    override val cacheKey: String = "anizen_backdrop_blur_${BACKDROP_IMAGE_SIZE}_$BACKDROP_BLUR_RADIUS"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val software = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && input.config == Bitmap.Config.HARDWARE) {
            input.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            input
        }
        val w = software.width
        val h = software.height
        if (w <= 2 || h <= 2) return software

        val total = w * h
        val src = IntArray(total)
        val tmp = IntArray(total)
        software.getPixels(src, 0, w, 0, 0, w, h)
        if (software !== input) software.recycle()

        boxBlurPass(src, tmp, w, h, BACKDROP_BLUR_RADIUS)

        return Bitmap.createBitmap(tmp, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun boxBlurPass(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val horiz = IntArray(src.size)
        val diameter = radius * 2 + 1
        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                for (dx in -radius..radius) {
                    val sx = (x + dx).coerceIn(0, w - 1)
                    val px = src[rowOffset + sx]
                    a += (px ushr SHIFT_ALPHA) and MASK_BYTE
                    r += (px ushr SHIFT_RED) and MASK_BYTE
                    g += (px ushr SHIFT_GREEN) and MASK_BYTE
                    b += px and MASK_BYTE
                }
                horiz[rowOffset + x] =
                    ((a / diameter) shl SHIFT_ALPHA) or
                    ((r / diameter) shl SHIFT_RED) or
                    ((g / diameter) shl SHIFT_GREEN) or
                    (b / diameter)
            }
        }
        for (x in 0 until w) {
            for (y in 0 until h) {
                var a = 0
                var r = 0
                var g = 0
                var b = 0
                for (dy in -radius..radius) {
                    val sy = (y + dy).coerceIn(0, h - 1)
                    val px = horiz[sy * w + x]
                    a += (px ushr SHIFT_ALPHA) and MASK_BYTE
                    r += (px ushr SHIFT_RED) and MASK_BYTE
                    g += (px ushr SHIFT_GREEN) and MASK_BYTE
                    b += px and MASK_BYTE
                }
                dst[y * w + x] =
                    ((a / diameter) shl SHIFT_ALPHA) or
                    ((r / diameter) shl SHIFT_RED) or
                    ((g / diameter) shl SHIFT_GREEN) or
                    (b / diameter)
            }
        }
    }
}
// ANZ <--

@Composable
fun AnimeInfoBox(
    isTabletUi: Boolean,
    appBarPadding: Dp,
    anime: Anime,
    totalScore: Double?,
    sourceName: String,
    isStubSource: Boolean,
    onCoverClick: () -> Unit,
    doSearch: (query: String, global: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    mergedSources: ImmutableList<eu.kanade.tachiyomi.source.Source> = persistentListOf(),
    isRefreshing: Boolean = false,
) {
    Box(
        // ANZ -->
        modifier = modifier.fillMaxWidth(),
        // ANZ <--
    ) {
        // Backdrop
        val backgroundColor = MaterialTheme.colorScheme.background
        val backdropGradientColors = remember(backgroundColor) {
            listOf(
                Color.Transparent,
                backgroundColor,
            )
        }
        val backdropBrush = remember(backdropGradientColors) {
            Brush.verticalGradient(colors = backdropGradientColors)
        }
        val context = LocalContext.current
        val uiPreferences = remember { Injekt.get<eu.kanade.domain.ui.UiPreferences>() }
        val animatedTransitions by uiPreferences.animatedTransitions().collectAsState()
        val backdropImageRequest = remember(
            anime.id,
            anime.thumbnailUrl,
            anime.coverLastModified,
            anime.backgroundUrl,
            anime.backgroundLastModified,
            animatedTransitions,
        ) {
            // ANZ -->
            ImageRequest.Builder(context)
                // Prefer the source-provided background image; fall back to the cover.
                .data(
                    if (!anime.backgroundUrl.isNullOrEmpty()) {
                        anime.asAnimeBackground()
                    } else {
                        anime.asAnimeCover()
                    },
                )
                .size(BACKDROP_IMAGE_SIZE)
                .transformations(listOf(BackdropBlurTransformation))
                .crossfade(animatedTransitions)
                .build()
            // ANZ <--
        }
        // ANZ -->
        AsyncImage(
            model = backdropImageRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alpha = BACKDROP_ALPHA,
            modifier = Modifier
                .matchParentSize()
                .clipToBounds()
                .drawWithContent {
                    drawContent()
                    drawRect(brush = backdropBrush)
                },
        )
        // ANZ <--

        // Anime & source info
        // ANZ -->
        val usePanoramaCoverAnimeInfo by uiPreferences.usePanoramaCoverAnimeInfo().collectAsState()
        val topAlignCover by uiPreferences.topAlignCover().collectAsState()
        // ANZ <--
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
            if (!isTabletUi) {
                AnimeAndSourceTitlesSmall(
                    appBarPadding = appBarPadding,
                    anime = anime,
                    totalScore = totalScore,
                    sourceName = sourceName,
                    isStubSource = isStubSource,
                    onCoverClick = onCoverClick,
                    doSearch = doSearch,
                    mergedSources = mergedSources,
                    isRefreshing = isRefreshing,
                    // ANZ -->
                    usePanoramaCover = usePanoramaCoverAnimeInfo,
                    topAlignCover = topAlignCover,
                    // ANZ <--
                )
            } else {
                AnimeAndSourceTitlesLarge(
                    appBarPadding = appBarPadding,
                    anime = anime,
                    totalScore = totalScore,
                    sourceName = sourceName,
                    isStubSource = isStubSource,
                    onCoverClick = onCoverClick,
                    doSearch = doSearch,
                    mergedSources = mergedSources,
                    isRefreshing = isRefreshing,
                    // ANZ -->
                    usePanoramaCover = usePanoramaCoverAnimeInfo,
                    topAlignCover = topAlignCover,
                    // ANZ <--
                )
            }
        }
    }
}

@Composable
fun AnimeActionRow(
    favorite: Boolean,
    trackingCount: Int,
    nextUpdate: Instant?,
    isUserIntervalMode: Boolean,
    fetchInterval: Int,
    status: Long,
    onAddToLibraryClicked: () -> Unit,
    onWebViewClicked: (() -> Unit)?,
    onWebViewLongClicked: (() -> Unit)?,
    onTrackingClicked: () -> Unit,
    onEditIntervalClicked: (() -> Unit)?,
    onEditNotesClicked: () -> Unit,
    onEditCategory: (() -> Unit)?,
    onContinueWatching: () -> Unit,
    isWatching: Boolean,
    // ANZ -->
    onLocalScoreClicked: (() -> Unit)? = null,
    // ANZ <--
    mainTrackItem: eu.kanade.tachiyomi.ui.anime.track.TrackItem? = null,
    modifier: Modifier = Modifier,
) {
    val defaultActionButtonColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)

    val nextUpdateCountdown = remember(nextUpdate) {
        if (nextUpdate == null) return@remember null
        val now = Instant.now()
        val diffSeconds = now.until(nextUpdate, ChronoUnit.SECONDS)
        if (diffSeconds <= 0) {
            null
        } else {
            val hours = diffSeconds / 3600
            val minutes = (diffSeconds % 3600) / 60
            when {
                hours >= 48 -> null
                hours >= 24 -> {
                    val days = (hours / 24).toInt()
                    val remHours = (hours % 24).toInt()
                    if (remHours > 0) "${days}d ${remHours}h" else "${days}d"
                }
                hours > 0 -> "${hours}h ${minutes}m"
                else -> "${minutes}m"
            }
        }
    }

    val nextUpdateDays = remember(nextUpdate) {
        return@remember if (nextUpdate != null) {
            val now = Instant.now()
            now.until(nextUpdate, ChronoUnit.DAYS).toInt().coerceAtLeast(0)
        } else {
            null
        }
    }

    // ANZ -->
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // ANZ <--
        AnimeActionButton(
            title = if (favorite) stringResource(MR.strings.in_library) else stringResource(MR.strings.add_to_library),
            icon = if (favorite) MaterialSymbols.RoundedFilled.Favorite else MaterialSymbols.Rounded.Favorite,
            color = if (favorite) MaterialTheme.colorScheme.primary else defaultActionButtonColor,
            onClick = onAddToLibraryClicked,
            onLongClick = onEditCategory,
        )
        AnimeActionButton(
            title = if (status == SAnime.COMPLETED.toLong()) {
                stringResource(MR.strings.not_applicable)
            } else if (fetchInterval == tachiyomi.domain.anime.interactor.FetchInterval.MANUAL_DISABLE) {
                stringResource(MR.strings.disabled)
            } else {
                nextUpdateCountdown ?: when (nextUpdateDays) {
                    null -> stringResource(MR.strings.not_applicable)
                    0 -> stringResource(MR.strings.manga_interval_expected_update_soon)
                    else -> pluralStringResource(
                        MR.plurals.day,
                        count = nextUpdateDays,
                        nextUpdateDays,
                    )
                }
            },
            icon = if (fetchInterval == tachiyomi.domain.anime.interactor.FetchInterval.MANUAL_DISABLE) {
                Icons.Outlined.HourglassDisabled
            } else {
                MaterialSymbols.Rounded.HourglassEmpty
            },
            color = if (isUserIntervalMode) MaterialTheme.colorScheme.primary else defaultActionButtonColor,
            onClick = { if (favorite) onEditIntervalClicked?.invoke() },
        )
        AnimeActionButton(
            title = run {
                if (mainTrackItem?.track != null) {
                    val status = (mainTrackItem.tracker as? eu.kanade.tachiyomi.data.track.AnimeTracker)?.getStatusForAnime(mainTrackItem.track.status)
                    val statusText = status?.let { stringResource(it) } ?: ""
                    statusText
                } else if (trackingCount == 0) {
                    stringResource(MR.strings.manga_tracking_tab)
                } else {
                    pluralStringResource(MR.plurals.num_trackers, count = trackingCount, trackingCount)
                }
            },
            icon = if (mainTrackItem?.track != null || trackingCount > 0) {
                MaterialSymbols.Rounded.Check
            } else {
                MaterialSymbols.Rounded.Sync
            },
            color = if (trackingCount == 0) defaultActionButtonColor else MaterialTheme.colorScheme.primary,
            onClick = onTrackingClicked,
            // ANZ -->
            onLongClick = onLocalScoreClicked,
            // ANZ <--
        )
        if (onWebViewClicked != null) {
            AnimeActionButton(
                title = stringResource(MR.strings.action_web_view),
                icon = MaterialSymbols.Rounded.Public,
                color = defaultActionButtonColor,
                onClick = onWebViewClicked,
                onLongClick = onWebViewLongClicked,
            )
        }
        // ANZ -->
    }
    // ANZ <--
}

@Composable
fun ExpandableAnimeDescription(
    defaultExpandState: Boolean,
    description: String?,
    note: String?,
    tagsProvider: () -> List<String>?,
    onTagSearch: (String) -> Unit,
    onCopyTagToClipboard: (tag: String) -> Unit,
    modifier: Modifier = Modifier,
    // ANZ -->
    descriptionMarkdownState: MarkdownState? = null,
    noteMarkdownState: MarkdownState? = null,
    // ANZ <--
) {
    val (expanded, onExpanded) = rememberSaveable {
        mutableStateOf(defaultExpandState)
    }
    // ANZ -->
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val loadImages by uiPreferences.imagesInDescription().collectAsState()
    val linkStyle = MaterialTheme.typography.bodyMedium.copy(
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Bold,
    ).toSpanStyle()
    val annotator = remember(loadImages, linkStyle) {
        descriptionAnnotator(loadImages = loadImages, linkStyle = linkStyle)
    }
    // ANZ <--
    Column(modifier = modifier) {
        val desc =
            description.takeIf { !it.isNullOrBlank() } ?: stringResource(MR.strings.description_placeholder)

        if (!note.isNullOrBlank()) {
            MarkdownRender(
                content = note,
                modifier = Modifier
                    .secondaryItemAlpha()
                    .padding(top = 8.dp)
                    .padding(horizontal = 16.dp),
                // ANZ -->
                annotator = annotator,
                markdownState = noteMarkdownState,
                loadImages = loadImages,
                // ANZ <--
            )
            HorizontalDivider(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .alpha(0.3f),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        AnimeSummary(
            description = desc,
            expanded = expanded,
            onExpand = { onExpanded(!expanded) },
            // ANZ -->
            markdownState = descriptionMarkdownState,
            loadImages = loadImages,
            annotator = annotator,
            // ANZ <--
            modifier = Modifier
                .padding(horizontal = 16.dp),
        )
        val tags = tagsProvider()
        if (!tags.isNullOrEmpty()) {
            Box(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .padding(vertical = 12.dp)
                    .animateContentSize(animationSpec = spring())
                    .fillMaxWidth(),
            ) {
                var showMenu by remember { mutableStateOf(false) }
                var tagSelected by remember { mutableStateOf("") }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(text = stringResource(MR.strings.action_search)) },
                        onClick = {
                            onTagSearch(tagSelected)
                            showMenu = false
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(text = stringResource(MR.strings.action_copy_to_clipboard)) },
                        onClick = {
                            onCopyTagToClipboard(tagSelected)
                            showMenu = false
                        },
                    )
                }
                if (expanded) {
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                    ) {
                        tags.forEach {
                            TagsChip(
                                modifier = DefaultTagChipModifier,
                                text = it,
                                onClick = {
                                    tagSelected = it
                                    showMenu = true
                                },
                            )
                        }
                    }
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = MaterialTheme.padding.medium),
                        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                    ) {
                        items(
                            items = tags,
                            key = { tag -> "tag-$tag" },
                        ) { tag ->
                            TagsChip(
                                modifier = DefaultTagChipModifier,
                                text = tag,
                                onClick = {
                                    tagSelected = tag
                                    showMenu = true
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimeAndSourceTitlesLarge(
    appBarPadding: Dp,
    anime: Anime,
    totalScore: Double?,
    sourceName: String,
    isStubSource: Boolean,
    onCoverClick: () -> Unit,
    doSearch: (query: String, global: Boolean) -> Unit,
    mergedSources: ImmutableList<eu.kanade.tachiyomi.source.Source>,
    isRefreshing: Boolean,
    // ANZ -->
    usePanoramaCover: Boolean,
    topAlignCover: Boolean,
    // ANZ <--
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = appBarPadding + 16.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        // ANZ -->
        verticalAlignment = if (topAlignCover) Alignment.Top else Alignment.CenterVertically,
        // ANZ <--
    ) {
        // ANZ -->
        val (entry, ratio) = AnimeCover.getEntry(anime.id, usePanoramaOverride = usePanoramaCover)
        // ANZ <--
        entry(
            modifier = Modifier
                .width(if (entry == AnimeCover.Panorama) 200.dp else 160.dp)
                .tvFocusHighlight(
                    shape = MaterialTheme.shapes.medium,
                    borderWidth = 2.5.dp,
                    focusedScale = 1.03f,
                ),
            data = anime.asAnimeCover(),
            contentDescription = stringResource(MR.strings.manga_cover),
            onClick = onCoverClick,
            ratio = ratio,
            shouldExtractColor = true,
            // ANZ -->
            measureRatio = usePanoramaCover,
            // ANZ <--
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AnimeContentInfo(
                title = anime.title,
                author = anime.author,
                artist = anime.artist,
                status = anime.status,
                score = totalScore,
                sourceName = sourceName,
                isStubSource = isStubSource,
                doSearch = doSearch,
                textAlign = TextAlign.Start,
                mergedSources = mergedSources,
                isRefreshing = isRefreshing,
            )
        }
    }
}

@Composable
private fun AnimeAndSourceTitlesSmall(
    appBarPadding: Dp,
    anime: Anime,
    totalScore: Double?,
    sourceName: String,
    isStubSource: Boolean,
    onCoverClick: () -> Unit,
    doSearch: (query: String, global: Boolean) -> Unit,
    mergedSources: ImmutableList<eu.kanade.tachiyomi.source.Source>,
    isRefreshing: Boolean,
    // ANZ -->
    usePanoramaCover: Boolean,
    topAlignCover: Boolean,
    // ANZ <--
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = appBarPadding + 16.dp, end = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        // ANZ -->
        verticalAlignment = if (topAlignCover) Alignment.Top else Alignment.CenterVertically,
        // ANZ <--
    ) {
        // ANZ -->
        val (entry, ratio) = AnimeCover.getEntry(anime.id, usePanoramaOverride = usePanoramaCover)
        // ANZ <--
        entry(
            modifier = Modifier
                .width(if (entry == AnimeCover.Panorama) 140.dp else 100.dp)
                .tvFocusHighlight(
                    shape = MaterialTheme.shapes.medium,
                    borderWidth = 2.5.dp,
                    focusedScale = 1.03f,
                ),
            data = anime.asAnimeCover(),
            contentDescription = stringResource(MR.strings.manga_cover),
            onClick = onCoverClick,
            ratio = ratio,
            shouldExtractColor = true,
            // ANZ -->
            measureRatio = usePanoramaCover,
            // ANZ <--
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AnimeContentInfo(
                title = anime.title,
                author = anime.author,
                artist = anime.artist,
                status = anime.status,
                score = totalScore,
                sourceName = sourceName,
                isStubSource = isStubSource,
                doSearch = doSearch,
                textAlign = TextAlign.Start,
                mergedSources = mergedSources,
                isRefreshing = isRefreshing,
            )
        }
    }
}

@Composable
private fun AnimeContentInfo(
    title: String,
    author: String?,
    artist: String?,
    status: Long,
    score: Double?,
    sourceName: String,
    isStubSource: Boolean,
    doSearch: (query: String, global: Boolean) -> Unit,
    textAlign: TextAlign? = LocalTextStyle.current.textAlign,
    mergedSources: ImmutableList<eu.kanade.tachiyomi.source.Source>,
    isRefreshing: Boolean,
) {
    val context = LocalContext.current
    Text(
        text = title.ifBlank { stringResource(MR.strings.unknown_title) },
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier
            .tvFocusHighlight(
                shape = RoundedCornerShape(8.dp),
                focusedScale = 1.02f,
            )
            .clickableNoIndication(
                onLongClick = {
                    if (title.isNotBlank()) {
                        context.copyToClipboard(
                            title,
                            title,
                        )
                    }
                },
                onClick = { if (title.isNotBlank()) doSearch(title, true) },
            ),
        textAlign = textAlign,
    )

    Row(
        modifier = Modifier
            .secondaryItemAlpha()
            .tvFocusHighlight(
                shape = RoundedCornerShape(8.dp),
                focusedScale = 1.02f,
            ),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Person,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = author?.takeIf { it.isNotBlank() }
                ?: if (isRefreshing) "" else stringResource(MR.strings.unknown_author),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clickableNoIndication(
                    onLongClick = {
                        if (!author.isNullOrBlank()) {
                            context.copyToClipboard(
                                author,
                                author,
                            )
                        }
                    },
                    onClick = { if (!author.isNullOrBlank()) doSearch(author, true) },
                ),
            textAlign = textAlign,
        )
    }

    if (!artist.isNullOrBlank() && author != artist) {
        Row(
            modifier = Modifier
                .secondaryItemAlpha()
                .tvFocusHighlight(
                    shape = RoundedCornerShape(8.dp),
                    focusedScale = 1.02f,
                ),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MaterialSymbols.RoundedFilled.Brush,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = artist,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clickableNoIndication(
                        onLongClick = { context.copyToClipboard(artist, artist) },
                        onClick = { doSearch(artist, true) },
                    ),
                textAlign = textAlign,
            )
        }
    }

    Spacer(modifier = Modifier.height(4.dp))

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (textAlign == TextAlign.Center) Arrangement.Center else Arrangement.Start,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        InfoChip(
            icon = when (status) {
                SAnime.ONGOING.toLong() -> MaterialSymbols.Rounded.Schedule
                SAnime.COMPLETED.toLong() -> MaterialSymbols.Rounded.DoneAll
                SAnime.LICENSED.toLong() -> MaterialSymbols.Rounded.AttachMoney
                SAnime.PUBLISHING_FINISHED.toLong() -> MaterialSymbols.Rounded.Check
                SAnime.CANCELLED.toLong() -> MaterialSymbols.Rounded.Close
                SAnime.ON_HIATUS.toLong() -> MaterialSymbols.RoundedFilled.Pause
                SAnime.UPCOMING.toLong() -> MaterialSymbols.Rounded.HourglassEmpty
                else -> MaterialSymbols.Rounded.Block
            },
            text = when (status) {
                SAnime.ONGOING.toLong() -> stringResource(MR.strings.ongoing)
                SAnime.COMPLETED.toLong() -> stringResource(MR.strings.completed)
                SAnime.LICENSED.toLong() -> stringResource(MR.strings.licensed)
                SAnime.PUBLISHING_FINISHED.toLong() -> stringResource(MR.strings.publishing_finished)
                SAnime.CANCELLED.toLong() -> stringResource(MR.strings.cancelled)
                SAnime.ON_HIATUS.toLong() -> stringResource(MR.strings.on_hiatus)
                SAnime.UPCOMING.toLong() -> stringResource(MR.strings.upcoming)
                else -> stringResource(MR.strings.unknown)
            },
        )

        val scoreText = remember(score) {
            if (score != null && score > 0) {
                String.format("%.1f", score)
            } else {
                null
            }
        }
        if (scoreText != null) {
            Spacer(modifier = Modifier.width(4.dp))
            InfoChip(
                icon = MaterialSymbols.Rounded.Star,
                text = scoreText,
                iconTint = Color(0xFFFFD700), // Gold
            )
        }

        Spacer(modifier = Modifier.width(4.dp))
        // ANZ -->
        var isRevealed by remember { mutableStateOf(true) }
        // ANZ <--
        val displayText = if (isRevealed) {
            sourceName
        } else if (isStubSource) {
            sourceName
        } else if (sourceName.contains("Local")) {
            stringResource(MR.strings.local_source)
        } else {
            "Global"
        }

        InfoChip(
            icon = if (isStubSource) {
                MaterialSymbols.RoundedFilled.Warning
            } else if (sourceName.contains("Local")) {
                MaterialSymbols.Rounded.DoneAll
            } else {
                MaterialSymbols.Rounded.Public
            },
            text = displayText,
            iconTint = if (isStubSource) {
                MaterialTheme.colorScheme.error
            } else if (isRevealed) {
                MaterialTheme.colorScheme.primary
            } else {
                null
            },
            onClick = { isRevealed = !isRevealed },
        )

        MergedSourcesInfo(mergedSources)
    }
}

@Composable
private fun MergedSourcesInfo(
    mergedSources: ImmutableList<eu.kanade.tachiyomi.source.Source>,
) {
    mergedSources.forEach { source ->
        Spacer(modifier = Modifier.width(4.dp))
        InfoChip(
            icon = MaterialSymbols.Rounded.Public,
            text = source.getNameForAnimeInfo(),
        )
    }
}

@Composable
private fun InfoChip(
    icon: ImageVector,
    text: String,
    iconTint: Color? = null,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .clickableNoIndication(onClick = onClick ?: {})
            .animateContentSize(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = iconTint ?: MaterialTheme.colorScheme.primary,
            )
            AnimatedContent(
                targetState = text,
                transitionSpec = {
                    (fadeIn() + scaleIn(initialScale = 0.9f))
                        .togetherWith(fadeOut())
                },
                label = "chipText",
            ) { targetText ->
                Text(
                    text = targetText,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ANZ -->
private fun descriptionAnnotator(
    loadImages: Boolean,
    linkStyle: SpanStyle,
) = markdownAnnotator(
    annotate = { content, child ->
        if (!loadImages && child.type == MarkdownElementTypes.IMAGE) {
            val inlineLink = child.findChildOfType(MarkdownElementTypes.INLINE_LINK)

            val url = inlineLink?.findChildOfType(MarkdownElementTypes.LINK_DESTINATION)
                ?.getUnescapedTextInNode(content)
                ?: inlineLink?.findChildOfType(MarkdownElementTypes.AUTOLINK)
                    ?.findChildOfType(MarkdownTokenTypes.AUTOLINK)
                    ?.getUnescapedTextInNode(content)
                ?: return@markdownAnnotator false

            val textNode = inlineLink?.findChildOfType(MarkdownElementTypes.LINK_TITLE)
                ?: inlineLink?.findChildOfType(MarkdownElementTypes.LINK_TEXT)
            val altText = textNode?.findChildOfType(MarkdownTokenTypes.TEXT)
                ?.getUnescapedTextInNode(content).orEmpty()

            withLink(LinkAnnotation.Url(url = url)) {
                pushStyle(linkStyle)
                append(altText.ifBlank { url })
                pop()
            }

            return@markdownAnnotator true
        }

        if (child.type in DISALLOWED_MARKDOWN_TYPES) {
            append(content.substring(child.startOffset, child.endOffset))
            return@markdownAnnotator true
        }

        false
    },
    config = markdownAnnotatorConfig(
        eolAsNewLine = true,
    ),
)
// ANZ <--

@Composable
private fun AnimeSummary(
    description: String,
    expanded: Boolean,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    // ANZ -->
    markdownState: MarkdownState? = null,
    loadImages: Boolean = true,
    annotator: com.mikepenz.markdown.model.MarkdownAnnotator = remember {
        descriptionAnnotator(loadImages = loadImages, linkStyle = SpanStyle())
    },
    // ANZ <--
) {
    val backgroundColor = MaterialTheme.colorScheme.background
    Box(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .tvFocusHighlight(
                shape = RoundedCornerShape(12.dp),
                focusedScale = 1.01f,
            )
            .clipToBounds()
            .clickableNoIndication(onClick = onExpand),
    ) {
        SelectionContainer {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (!expanded) Modifier.height(80.dp) else Modifier),
            ) {
                MarkdownRender(
                    content = description,
                    modifier = Modifier
                        .secondaryItemAlpha()
                        .padding(bottom = if (expanded) 24.dp else 0.dp)
                        .drawWithContent {
                            drawContent()
                            if (!expanded) {
                                val gradientHeight = 24.dp.toPx()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            backgroundColor,
                                        ),
                                        startY = size.height - gradientHeight,
                                        endY = size.height,
                                    ),
                                )
                            }
                        },
                    // ANZ -->
                    annotator = annotator,
                    markdownState = markdownState,
                    loadImages = loadImages,
                    // ANZ <--
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(
                    if (!expanded) {
                        Modifier.background(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    backgroundColor.copy(alpha = 0.8f),
                                ),
                            ),
                        )
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_caret_down)
            Icon(
                painter = rememberAnimatedVectorPainter(image, !expanded),
                contentDescription = stringResource(
                    if (expanded) MR.strings.manga_info_collapse else MR.strings.manga_info_expand,
                ),
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

private val DefaultTagChipModifier = Modifier.padding(vertical = 4.dp)

@Composable
private fun TagsChip(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        androidx.compose.material3.SuggestionChip(
            modifier = modifier.tvFocusHighlight(
                shape = androidx.compose.material3.SuggestionChipDefaults.shape,
                focusedScale = 1.05f,
            ),
            onClick = onClick,
            label = { Text(text = text, style = MaterialTheme.typography.bodySmall) },
            colors = androidx.compose.material3.SuggestionChipDefaults.suggestionChipColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                labelColor = MaterialTheme.colorScheme.onSurface,
            ),
            border = null,
        )
    }
}

@Composable
private fun RowScope.AnimeActionButton(
    title: String,
    icon: ImageVector? = null,
    color: Color,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    iconContent: (@Composable () -> Unit)? = null,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .weight(1f)
            .tvFocusHighlight(
                shape = RoundedCornerShape(12.dp),
                focusedScale = 1.05f,
            ),
        onLongClick = onLongClick,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (iconContent != null) {
                iconContent()
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = title,
                color = color,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}
