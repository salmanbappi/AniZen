package eu.kanade.presentation.anime.comments

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.comments.CommentProfanityFilter
import eu.kanade.tachiyomi.data.comments.model.CommentEpisodeOption
import eu.kanade.tachiyomi.data.comments.model.CommentFilterState
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.ResolvedCommentMedia
import kotlinx.collections.immutable.ImmutableList
import kotlin.coroutines.cancellation.CancellationException

// ANZ -->
private val DIALOG_MEDIA_LIST_MAX_HEIGHT = 260.dp
private val DIALOG_MEDIA_EMPTY_MIN_HEIGHT = 120.dp
private val DIALOG_CARD_CORNER = 12.dp
private const val DELETE_PREVIEW_MAX_LINES = 2
private val MARKDOWN_IMAGE_PREVIEW_REGEX = Regex("""!\[[^\]]*]\([^)]+\)""")
// ANZ <--

private val DANTOTSU_RULES = listOf(
    "No racism, discrimination, or hate speech.",
    "No spamming, duplicate flooding, or self-promotion.",
    "Absolutely no NSFW, explicit, or gore content.",
    "English only — no exceptions.",
    "No impersonation, harassment, or targeted abuse.",
    "No illegal content or extreme disrespect toward any fandom.",
    "Do not request or share repositories or extensions.",
    "Spoilers are allowed only inside spoiler tags (~!spoiler!~ or ||spoiler||) with a clear warning.",
    "No sexualizing or inappropriate comments about minor characters (immediate permanent ban).",
    "Maintain common decency — if it's wrong, don't post it.",
)

@Composable
fun CommentAnilistAuthCard(
    isChecking: Boolean,
    hasAnilistToken: Boolean,
    errorMessage: String?,
    onLoginOrConnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(36.dp),
        )
        Text(
            text = if (hasAnilistToken) "Connect to Comment Server" else "Sign in with AniList",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Text(
            text = if (hasAnilistToken) {
                "Comments are hosted on Dantotsu Comment DB and use your AniList account for identity and moderation."
            } else {
                "Dantotsu Comment DB requires an AniList account to view, vote, and post comments."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (isChecking) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp))
        } else {
            Button(onClick = onLoginOrConnect) {
                Text(if (hasAnilistToken) "Connect Account" else "Sign in with AniList")
            }
        }
    }
}

@Composable
fun CommentRulesGateCard(
    onAgree: () -> Unit,
    onDecline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Gavel,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "Community Comment Rules",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            )
        }
        Text(
            text = "Violations result in comment removal or a permanent ban across Dantotsu Comment DB.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DANTOTSU_RULES.forEachIndexed { index, rule ->
                Text(
                    text = "${index + 1}. $rule",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDecline) {
                Text("Cancel")
            }
            Spacer(modifier = Modifier.size(8.dp))
            Button(onClick = onAgree) {
                Text("I Agree & Continue")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CommentFilterDialog(
    currentFilter: CommentFilterState,
    episodeOptions: ImmutableList<CommentEpisodeOption>,
    currentEpisode: Int?,
    onApply: (CommentSort, List<Int>, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedSort by remember { mutableStateOf(currentFilter.sort) }
    var blurProfanity by remember { mutableStateOf(currentFilter.blurProfanity) }
    val selectedEpisodes = remember {
        mutableStateListOf<Int>().apply { addAll(currentFilter.selectedEpisodes) }
    }
    var episodeQuery by remember { mutableStateOf("") }

    val filteredEpisodes = remember(episodeOptions, episodeQuery) {
        val q = episodeQuery.trim()
        if (q.isEmpty()) {
            episodeOptions
        } else {
            episodeOptions.filter {
                it.episodeNumber.toString().contains(q) ||
                    it.title.contains(q, ignoreCase = true)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filter & Sort Comments") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Sort by",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SortOptionChip("Newest", selectedSort == CommentSort.NEWEST) { selectedSort = CommentSort.NEWEST }
                    SortOptionChip("Top", selectedSort == CommentSort.TOP) { selectedSort = CommentSort.TOP }
                    SortOptionChip("Oldest", selectedSort == CommentSort.OLDEST) { selectedSort = CommentSort.OLDEST }
                    SortOptionChip("Lowest", selectedSort == CommentSort.LOWEST_RATED) {
                        selectedSort = CommentSort.LOWEST_RATED
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Episodes",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (selectedEpisodes.isNotEmpty()) {
                        TextButton(onClick = { selectedEpisodes.clear() }) {
                            Text("All (${selectedEpisodes.size} selected)")
                        }
                    }
                }

                if (currentEpisode != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedEpisodes.isEmpty(),
                            onClick = { selectedEpisodes.clear() },
                            label = { Text("All episodes") },
                        )
                        FilterChip(
                            selected = selectedEpisodes.size == 1 && selectedEpisodes.first() == currentEpisode,
                            onClick = {
                                selectedEpisodes.clear()
                                selectedEpisodes.add(currentEpisode)
                            },
                            label = { Text("Current (Ep $currentEpisode)") },
                        )
                    }
                }

                if (episodeOptions.isNotEmpty()) {
                    OutlinedTextField(
                        value = episodeQuery,
                        onValueChange = { episodeQuery = it },
                        singleLine = true,
                        placeholder = { Text("Filter episode number or title") },
                        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                        // ANZ -->
                        trailingIcon = {
                            if (episodeQuery.isNotEmpty()) {
                                IconButton(onClick = { episodeQuery = "" }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear episode search")
                                }
                            }
                        },
                        // ANZ <--
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 170.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        filteredEpisodes.forEach { ep ->
                            val checked = ep.episodeNumber in selectedEpisodes
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        if (checked) {
                                            selectedEpisodes.remove(ep.episodeNumber)
                                        } else {
                                            selectedEpisodes.add(ep.episodeNumber)
                                        }
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        if (isChecked) {
                                            if (!checked) selectedEpisodes.add(ep.episodeNumber)
                                        } else {
                                            selectedEpisodes.remove(ep.episodeNumber)
                                        }
                                    },
                                )
                                Text(
                                    text = if (ep.title.isNotBlank()) {
                                        "Ep ${ep.episodeNumber} · ${ep.title}"
                                    } else {
                                        "Episode ${ep.episodeNumber}"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Blur strong profanity",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(
                        checked = blurProfanity,
                        onCheckedChange = { blurProfanity = it },
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onApply(selectedSort, selectedEpisodes.toList(), blurProfanity)
                    onDismiss()
                },
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun SortOptionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

// ANZ -->
@Composable
fun CommentMediaPickerDialog(
    initialQuery: String,
    onSearchMedia: suspend (String) -> List<ResolvedCommentMedia>,
    onSelectMedia: (ResolvedCommentMedia) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf(initialQuery) }
    var submittedQuery by remember { mutableStateOf(initialQuery.trim()) }
    var results by remember { mutableStateOf<List<ResolvedCommentMedia>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var searchNonce by remember { mutableIntStateOf(if (initialQuery.isNotBlank()) 1 else 0) }

    val triggerSearch = {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty() && !isSearching) {
            keyboardController?.hide()
            submittedQuery = trimmed
            searchNonce++
        }
    }

    LaunchedEffect(searchNonce) {
        if (searchNonce == 0 || submittedQuery.isBlank()) return@LaunchedEffect
        isSearching = true
        errorMessage = null
        runCatching { onSearchMedia(submittedQuery) }
            .onSuccess { items ->
                results = items
                hasSearched = true
            }
            .onFailure { err ->
                if (err is CancellationException) throw err
                results = emptyList()
                hasSearched = true
                errorMessage = err.message?.takeIf { it.isNotBlank() } ?: "Couldn't search AniList right now."
            }
        isSearching = false
    }

    AlertDialog(
        modifier = modifier,
        onDismissRequest = onDismiss,
        title = { Text("Match AniList Entry") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Search AniList title") },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { triggerSearch() }),
                    )
                    Button(
                        enabled = !isSearching && query.isNotBlank(),
                        onClick = triggerSearch,
                    ) {
                        Text("Find")
                    }
                }
                when {
                    isSearching -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = DIALOG_MEDIA_EMPTY_MIN_HEIGHT),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(28.dp))
                                Text(
                                    text = "Searching AniList…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    errorMessage != null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = DIALOG_MEDIA_EMPTY_MIN_HEIGHT),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = errorMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center,
                                )
                                Button(onClick = triggerSearch) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.size(6.dp))
                                    Text("Retry")
                                }
                            }
                        }
                    }
                    !hasSearched -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = DIALOG_MEDIA_EMPTY_MIN_HEIGHT),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Enter an anime title to search AniList.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    results.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = DIALOG_MEDIA_EMPTY_MIN_HEIGHT),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "No AniList matches found for \"$submittedQuery\".",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = "Try removing season numbers or using an alternate title.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = DIALOG_MEDIA_LIST_MAX_HEIGHT),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(results, key = { it.mediaId }) { item ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(DIALOG_CARD_CORNER))
                                        .clickable {
                                            onSelectMedia(item)
                                            onDismiss()
                                        },
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val meta = listOfNotNull(
                                            item.format,
                                            item.episodes?.let { "$it eps" },
                                            "ID ${item.mediaId}",
                                        ).joinToString(" · ")
                                        Text(
                                            text = meta,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
fun CommentPreSubmitWarningDialog(
    warning: CommentProfanityFilter.PreSubmitWarning,
    onPostAnyway: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isBlocked = warning.hasRepoOrExtensionViolation
    AlertDialog(
        modifier = modifier,
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (isBlocked) Icons.Outlined.Block else Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = if (isBlocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
            )
        },
        title = {
            Text(if (isBlocked) "Blocked by Rule #7" else "Language warning")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isBlocked) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(DIALOG_CARD_CORNER),
                    ) {
                        Text(
                            text = "Mentioning or requesting extension repositories violates Dantotsu Rule #7 and cannot be posted.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    if (warning.hasSevereProfanity) {
                        Text(
                            text = "Your draft also contains strong profanity flagged by server moderation.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Text(
                        text = "Strong profanity may trigger an automatic ban on Dantotsu Comment DB. " +
                            "Please review your wording before posting.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Edit comment")
            }
        },
        dismissButton = {
            if (!isBlocked) {
                TextButton(onClick = onPostAnyway) {
                    Text("Post anyway")
                }
            }
        },
    )
}

@Composable
fun CommentDeleteDialog(
    comment: DantotsuComment,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewText = remember(comment.content) {
        MARKDOWN_IMAGE_PREVIEW_REGEX.replace(comment.content, "[Image]")
            .replace('\n', ' ')
            .trim()
    }
    AlertDialog(
        modifier = modifier,
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text("Delete comment?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "This permanently removes your comment from Dantotsu Comment DB.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (previewText.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(DIALOG_CARD_CORNER),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = DELETE_PREVIEW_MAX_LINES,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirmDelete()
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
// ANZ <--

@Composable
fun CommentReportDialog(
    comment: DantotsuComment,
    onConfirmReport: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Report comment?") },
        text = {
            Text("Report @${comment.resolvedUsername}'s comment to Dantotsu Comment DB moderators for rule review?")
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirmReport()
                    onDismiss()
                },
            ) {
                Text("Report")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
