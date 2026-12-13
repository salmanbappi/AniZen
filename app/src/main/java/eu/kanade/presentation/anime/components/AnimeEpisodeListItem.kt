package eu.kanade.presentation.anime.components

import androidx.compose.foundation.background
// ANZ -->
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.StartOffsetType
import androidx.compose.animation.core.repeatable
import androidx.compose.animation.core.tween
// ANZ <--
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.download.model.Download
import me.saket.swipe.SwipeableActionsBox
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.SECONDARY_ALPHA
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.selectedBackground
import tachiyomi.presentation.core.util.tvListItemFocusHighlight
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.BookmarkAdd
import mihon.icons.materialsymbols.rounded.BookmarkRemove
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.FileDownloadOff
import mihon.icons.materialsymbols.rounded.RemoveDone
import mihon.icons.materialsymbols.roundedfilled.Bookmark

@Composable
fun AnimeEpisodeListItem(
    title: String,
    date: String?,
    watchProgress: String?,
    scanlator: String?,
    seen: Boolean,
    bookmark: Boolean,
    fillermark: Boolean,
    isAutoFiller: Boolean = false,
    summary: String?,
    previewUrl: String?,
    selected: Boolean,
    isAnyEpisodeSelected: Boolean,
    downloadIndicatorEnabled: Boolean,
    downloadStateProvider: () -> Download.State,
    downloadProgressProvider: () -> Int,
    episodeSwipeStartAction: LibraryPreferences.EpisodeSwipeAction,
    episodeSwipeEndAction: LibraryPreferences.EpisodeSwipeAction,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
    onDownloadClick: ((EpisodeDownloadAction) -> Unit)?,
    onEpisodeSwipe: (LibraryPreferences.EpisodeSwipeAction) -> Unit,
    // AM (FILE_SIZE) -->
    fileSize: Long?,
    // <-- AM (FILE_SIZE)
    // ANZ -->
    thumbnailSize: Float = 1f, // ANZ
    highlighted: Boolean = false,
    // ANZ <--
    modifier: Modifier = Modifier,
) {
    val downloadState = downloadStateProvider()
    // ANZ -->
    val fillermarkIcon = if (episodeSwipeStartAction == LibraryPreferences.EpisodeSwipeAction.ToggleFillermark ||
        episodeSwipeEndAction == LibraryPreferences.EpisodeSwipeAction.ToggleFillermark
    ) {
        ImageVector.vectorResource(id = R.drawable.ic_fillermark_24dp) // ANZ
    } else {
        null
    }
    val fillermarkBorderIcon = if (episodeSwipeStartAction == LibraryPreferences.EpisodeSwipeAction.ToggleFillermark ||
        episodeSwipeEndAction == LibraryPreferences.EpisodeSwipeAction.ToggleFillermark
    ) {
        ImageVector.vectorResource(id = R.drawable.ic_fillermark_border_24dp) // ANZ
    } else {
        null
    }
    // ANZ <--
    // Hoist @Composable color read out of remember lambdas
    val swipeBackground = MaterialTheme.colorScheme.primaryContainer

    val start = remember(episodeSwipeStartAction, seen, bookmark, fillermark, downloadState, onEpisodeSwipe, fillermarkIcon, fillermarkBorderIcon) {
        getSwipeAction(
            action = episodeSwipeStartAction,
            seen = seen,
            bookmark = bookmark,
            fillermark = fillermark,
            downloadState = downloadState,
            background = swipeBackground,
            onSwipe = { onEpisodeSwipe(episodeSwipeStartAction) },
            fillermarkIcon = fillermarkIcon,
            fillermarkBorderIcon = fillermarkBorderIcon,
        )
    }
    val end = remember(episodeSwipeEndAction, seen, bookmark, fillermark, downloadState, onEpisodeSwipe, fillermarkIcon, fillermarkBorderIcon) {
        getSwipeAction(
            action = episodeSwipeEndAction,
            seen = seen,
            bookmark = bookmark,
            fillermark = fillermark,
            downloadState = downloadState,
            background = swipeBackground,
            onSwipe = { onEpisodeSwipe(episodeSwipeEndAction) },
            fillermarkIcon = fillermarkIcon,
            fillermarkBorderIcon = fillermarkBorderIcon,
        )
    }

    val hasActions = start != null || end != null

    if (hasActions) {
        SwipeableActionsBox(
            modifier = modifier.clipToBounds(),
            startActions = listOfNotNull(start),
            endActions = listOfNotNull(end),
            swipeThreshold = swipeActionThreshold,
            backgroundUntilSwipeThreshold = MaterialTheme.colorScheme.surfaceContainerLowest,
        ) {
            EpisodeItemRow(
                title = title,
                date = date,
                watchProgress = watchProgress,
                scanlator = scanlator,
                seen = seen,
                bookmark = bookmark,
                fillermark = fillermark,
                isAutoFiller = isAutoFiller,
                summary = summary,
                previewUrl = previewUrl,
                selected = selected,
                isAnyEpisodeSelected = isAnyEpisodeSelected,
                downloadIndicatorEnabled = downloadIndicatorEnabled,
                downloadStateProvider = downloadStateProvider,
                downloadProgressProvider = downloadProgressProvider,
                onLongClick = onLongClick,
                onClick = onClick,
                onDownloadClick = onDownloadClick,
                fileSize = fileSize,
                // ANZ -->
                thumbnailSize = thumbnailSize, // ANZ
                highlighted = highlighted,
                // ANZ <--
            )
        }
    } else {
        EpisodeItemRow(
            title = title,
            date = date,
            watchProgress = watchProgress,
            scanlator = scanlator,
            seen = seen,
            bookmark = bookmark,
            fillermark = fillermark,
            isAutoFiller = isAutoFiller,
            summary = summary,
            previewUrl = previewUrl,
            selected = selected,
            isAnyEpisodeSelected = isAnyEpisodeSelected,
            downloadIndicatorEnabled = downloadIndicatorEnabled,
            downloadStateProvider = downloadStateProvider,
            downloadProgressProvider = downloadProgressProvider,
            onLongClick = onLongClick,
            onClick = onClick,
            onDownloadClick = onDownloadClick,
            fileSize = fileSize,
            // ANZ -->
            thumbnailSize = thumbnailSize,
            highlighted = highlighted,
            // ANZ <--
            modifier = modifier,
        )
    }
}

@Composable
private fun EpisodeItemRow(
    title: String,
    date: String?,
    watchProgress: String?,
    scanlator: String?,
    seen: Boolean,
    bookmark: Boolean,
    fillermark: Boolean,
    isAutoFiller: Boolean,
    summary: String?,
    previewUrl: String?,
    selected: Boolean,
    isAnyEpisodeSelected: Boolean,
    downloadIndicatorEnabled: Boolean,
    downloadStateProvider: () -> Download.State,
    downloadProgressProvider: () -> Int,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
    onDownloadClick: ((EpisodeDownloadAction) -> Unit)?,
    fileSize: Long?,
    // ANZ -->
    thumbnailSize: Float = 1f,
    highlighted: Boolean = false,
    // ANZ <--
    modifier: Modifier = Modifier,
) {
    // ANZ -->
    val highlightColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.surfaceTint.copy(alpha = 0.16f)
        } else {
            Color.Transparent
        },
        animationSpec = if (highlighted) {
            repeatable(
                iterations = 5,
                animation = tween(durationMillis = 200),
                repeatMode = RepeatMode.Reverse,
                initialStartOffset = StartOffset(offsetMillis = 350, offsetType = StartOffsetType.Delay),
            )
        } else {
            tween(durationMillis = 200)
        },
        label = "episode_highlight",
    )
    // ANZ <--
    Row(
        modifier = modifier
            .tvListItemFocusHighlight()
            .selectedBackground(selected)
            // ANZ -->
            .background(highlightColor)
            // ANZ <--
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (previewUrl.isNullOrBlank() && summary.isNullOrBlank()) {
            SimpleEpisodeListItemImpl(
                title = title,
                date = date,
                watchProgress = watchProgress,
                fillermark = fillermark,
                isAutoFiller = isAutoFiller,
                scanlator = scanlator,
                seen = seen,
                bookmark = bookmark,
                downloadIndicatorEnabled = downloadIndicatorEnabled,
                downloadStateProvider = downloadStateProvider,
                downloadProgressProvider = downloadProgressProvider,
                onDownloadClick = onDownloadClick,
                fileSize = fileSize,
            )
            return@Row
        }

        Column {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // ANZ -->
                EpisodeThumbnail(previewUrl = previewUrl, thumbnailSize = thumbnailSize)
                // ANZ <--

                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val titleLines = if (previewUrl == null) 1 else 2
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 14.sp),
                            modifier = Modifier.weight(1f),
                            maxLines = titleLines,
                            minLines = titleLines,
                            overflow = TextOverflow.Ellipsis,
                            color = LocalContentColor.current.copy(alpha = if (seen) DISABLED_ALPHA else 1f),
                        )

                        if (previewUrl == null) {
                            Column(horizontalAlignment = Alignment.End) {
                                BookmarkDownloadIcons(
                                    bookmark = bookmark,
                                    downloadIndicatorEnabled = downloadIndicatorEnabled,
                                    downloadStateProvider = downloadStateProvider,
                                    downloadProgressProvider = downloadProgressProvider,
                                    onDownloadClick = onDownloadClick,
                                    fileSize = fileSize,
                                )
                            }
                        }
                    }

                    EpisodeSummary(
                        seen = seen,
                        isAnyEpisodeSelected = isAnyEpisodeSelected,
                        summary = summary,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                EpisodeInformation(
                    seen = seen,
                    date = date,
                    watchProgress = watchProgress,
                    fillermark = fillermark,
                    isAutoFiller = isAutoFiller,
                    scanlator = scanlator,
                )

                if (previewUrl != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        BookmarkDownloadIcons(
                            bookmark = bookmark,
                            downloadIndicatorEnabled = downloadIndicatorEnabled,
                            downloadStateProvider = downloadStateProvider,
                            downloadProgressProvider = downloadProgressProvider,
                            onDownloadClick = onDownloadClick,
                            fileSize = fileSize,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.SimpleEpisodeListItemImpl(
    title: String,
    date: String?,
    watchProgress: String?,
    fillermark: Boolean,
    isAutoFiller: Boolean,
    scanlator: String?,
    seen: Boolean,
    bookmark: Boolean,
    downloadIndicatorEnabled: Boolean,
    downloadStateProvider: () -> Download.State,
    downloadProgressProvider: () -> Int,
    onDownloadClick: ((EpisodeDownloadAction) -> Unit)?,
    fileSize: Long?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(if (fillermark) 0.dp else 6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = LocalContentColor.current.copy(alpha = if (seen) DISABLED_ALPHA else 1f),
        )

        EpisodeInformation(
            seen = seen,
            date = date,
            watchProgress = watchProgress,
            fillermark = fillermark,
            isAutoFiller = isAutoFiller,
            scanlator = scanlator,
        )
    }

    Column(horizontalAlignment = Alignment.End) {
        BookmarkDownloadIcons(
            bookmark = bookmark,
            downloadIndicatorEnabled = downloadIndicatorEnabled,
            downloadStateProvider = downloadStateProvider,
            downloadProgressProvider = downloadProgressProvider,
            onDownloadClick = onDownloadClick,
            fileSize = fileSize,
        )
    }
}

@Composable
private fun EpisodeThumbnail(
    previewUrl: String?,
    // ANZ -->
    thumbnailSize: Float = 1f, // ANZ
    highlighted: Boolean = false,
    // ANZ <--
) {
    val targetWidth = ((LocalConfiguration.current.screenWidthDp * 0.4f).coerceAtMost(250f))
    if (!previewUrl.isNullOrBlank()) {
        AnimeCover.Square(
            data = previewUrl,
            modifier = Modifier
                // ANZ -->
                .width(targetWidth.dp * thumbnailSize)
                // ANZ <--
                .padding(end = 8.dp),
            ratio = 16f / 9f,
            shape = MaterialTheme.shapes.small,
        )
    }
}

@Composable
private fun EpisodeSummary(
    seen: Boolean,
    isAnyEpisodeSelected: Boolean,
    summary: String?,
) {
    var expanded by remember { mutableStateOf(false) }
    if (!summary.isNullOrBlank()) {
        Text(
            text = summary,
            style = MaterialTheme.typography.labelMedium,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            fontWeight = FontWeight.Normal,
            fontSize = 10.sp,
            lineHeight = 11.sp,
            overflow = TextOverflow.Ellipsis,
            color = LocalContentColor.current.copy(
                alpha = if (seen) DISABLED_ALPHA else SECONDARY_ALPHA,
            ),
            modifier = Modifier
                .padding(bottom = 4.dp, start = 4.dp, end = 4.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = !isAnyEpisodeSelected,
                    onClick = { expanded = !expanded },
                ),
        )
    }
}

@Composable
private fun EpisodeInformation(
    seen: Boolean,
    date: String?,
    watchProgress: String?,
    fillermark: Boolean,
    isAutoFiller: Boolean,
    scanlator: String?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val subtitleStyle = MaterialTheme.typography.bodySmall
            .merge(color = LocalContentColor.current.copy(alpha = if (seen) DISABLED_ALPHA else SECONDARY_ALPHA))

        // ANZ -->
        if (fillermark || isAutoFiller) {
            var textHeight by remember { mutableIntStateOf(0) }
            val fillerColor = MaterialTheme.colorScheme.tertiary.copy(
                alpha = if (seen) DISABLED_ALPHA else 1f,
            )
            Icon(
                painter = rememberVectorPainter(ImageVector.vectorResource(id = R.drawable.ic_fillermark_24dp)),
                contentDescription = stringResource(AMR.strings.filler),
                tint = fillerColor,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .sizeIn(maxHeight = with(LocalDensity.current) { textHeight.toDp() - 2.dp }),
            )
            Text(
                text = stringResource(AMR.strings.filler),
                maxLines = 1,
                style = subtitleStyle,
                color = fillerColor,
                modifier = Modifier.padding(end = 6.dp),
                onTextLayout = { textHeight = it.size.height },
            )
        }
        if (date != null) {
            Text(
                text = date,
                style = subtitleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (watchProgress != null || scanlator != null) {
                Text(text = " • ", style = subtitleStyle)
            }
        }
        // ANZ <--
        if (watchProgress != null) {
            Text(
                text = watchProgress,
                style = subtitleStyle.copy(color = LocalContentColor.current.copy(alpha = DISABLED_ALPHA)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (scanlator != null) {
                Text(text = " • ", style = subtitleStyle)
            }
        }
        if (scanlator != null) {
            Text(
                text = scanlator,
                style = subtitleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
private fun BookmarkDownloadIcons(
    bookmark: Boolean,
    downloadIndicatorEnabled: Boolean,
    downloadStateProvider: () -> Download.State,
    downloadProgressProvider: () -> Int,
    onDownloadClick: ((EpisodeDownloadAction) -> Unit)?,
    fileSize: Long?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (bookmark) {
            Icon(
                imageVector = MaterialSymbols.RoundedFilled.Bookmark,
                contentDescription = stringResource(MR.strings.action_filter_bookmarked),
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }

        EpisodeDownloadIndicator(
            enabled = downloadIndicatorEnabled,
            modifier = Modifier
                .padding(start = 4.dp)
                .sizeIn(minWidth = 40.dp, minHeight = 40.dp),
            downloadStateProvider = downloadStateProvider,
            downloadProgressProvider = downloadProgressProvider,
            onClick = { onDownloadClick?.invoke(it) },
            fileSize = fileSize,
        )
    }
}

// AM (FILLERMARK) -->
// <-- AM (FILLERMARK)
private fun getSwipeAction(
    action: LibraryPreferences.EpisodeSwipeAction,
    seen: Boolean,
    bookmark: Boolean,
    // AM (FILLERMARK) -->
    fillermark: Boolean,
    // <-- AM (FILLERMARK)
    downloadState: Download.State,
    background: Color,
    onSwipe: () -> Unit,
    // ANZ -->
    fillermarkIcon: ImageVector? = null,
    fillermarkBorderIcon: ImageVector? = null,
    // ANZ <--
): me.saket.swipe.SwipeAction? {
    return when (action) {
        LibraryPreferences.EpisodeSwipeAction.ToggleSeen -> swipeAction(
            icon = if (!seen) MaterialSymbols.Rounded.Check else MaterialSymbols.Rounded.RemoveDone,
            background = background,
            isUndo = seen,
            onSwipe = onSwipe,
        )
        LibraryPreferences.EpisodeSwipeAction.ToggleBookmark -> swipeAction(
            icon = if (!bookmark) MaterialSymbols.Rounded.BookmarkAdd else MaterialSymbols.Rounded.BookmarkRemove,
            background = background,
            isUndo = bookmark,
            onSwipe = onSwipe,
        )
        // AM (FILLERMARK) -->
        LibraryPreferences.EpisodeSwipeAction.ToggleFillermark -> {
            // ANZ -->
            val icon = (if (!fillermark) fillermarkIcon else fillermarkBorderIcon) ?: MaterialSymbols.RoundedFilled.Bookmark // ANZ
            swipeAction(
                icon = icon,
                background = background,
                isUndo = fillermark,
                onSwipe = onSwipe,
            )
            // ANZ <--
        }
        // <-- AM (FILLERMARK)
        LibraryPreferences.EpisodeSwipeAction.Download -> swipeAction(
            icon = when (downloadState) {
                Download.State.NOT_DOWNLOADED, Download.State.ERROR, Download.State.PAUSED -> MaterialSymbols.Rounded.Download
                Download.State.QUEUE, Download.State.DOWNLOADING, Download.State.MERGING, Download.State.DECRYPTING, Download.State.FINALIZING -> MaterialSymbols.Rounded.FileDownloadOff
                Download.State.DOWNLOADED -> MaterialSymbols.Rounded.Delete
            },
            background = background,
            onSwipe = onSwipe,
        )
        LibraryPreferences.EpisodeSwipeAction.Disabled -> null
    }
}

@Composable
fun NextEpisodeAiringListItem(
    title: String,
    date: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.alpha(SECONDARY_ALPHA),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(modifier = Modifier.alpha(SECONDARY_ALPHA)) {
                ProvideTextStyle(
                    value = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                ) {
                    Text(
                        text = date,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

private fun swipeAction(
    onSwipe: () -> Unit,
    icon: ImageVector,
    background: Color,
    isUndo: Boolean = false,
): me.saket.swipe.SwipeAction {
    return me.saket.swipe.SwipeAction(
        icon = {
            Icon(
                modifier = Modifier.padding(16.dp),
                imageVector = icon,
                tint = contentColorFor(background),
                contentDescription = null,
            )
        },
        background = background,
        onSwipe = onSwipe,
        isUndo = isUndo,
    )
}

private val swipeActionThreshold = 56.dp
