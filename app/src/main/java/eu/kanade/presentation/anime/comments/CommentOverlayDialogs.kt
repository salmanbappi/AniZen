package eu.kanade.presentation.anime.comments

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.comments.CommentProfanityFilter
import eu.kanade.tachiyomi.data.comments.model.CommentEpisodeOption
import eu.kanade.tachiyomi.data.comments.model.CommentFilterState
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.ResolvedCommentMedia
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch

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
                    SortOptionChip("Top", selectedSort == CommentSort.TOP) { selectedSort = CommentSort.TOP }
                    SortOptionChip("Newest", selectedSort == CommentSort.NEWEST) { selectedSort = CommentSort.NEWEST }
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

@Composable
fun CommentSearchDialog(
    initialQuery: String,
    onSearch: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf(initialQuery) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Search comments") },
        text = {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Words to search for") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onSearch(query)
                    onDismiss()
                },
            ) {
                Text("Search")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(
                    onClick = {
                        query = ""
                        onSearch("")
                        onDismiss()
                    },
                ) {
                    Text("Clear")
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        },
    )
}

@Composable
fun CommentMediaPickerDialog(
    initialQuery: String,
    onSearchMedia: suspend (String) -> List<ResolvedCommentMedia>,
    onSelectMedia: (ResolvedCommentMedia) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<ResolvedCommentMedia>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Match AniList Entry") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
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
                    )
                    Button(
                        enabled = !isSearching && query.isNotBlank(),
                        onClick = {
                            scope.launch {
                                isSearching = true
                                results = onSearchMedia(query)
                                isSearching = false
                            }
                        },
                    ) {
                        Text("Find")
                    }
                }
                if (isSearching) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        items(results, key = { it.mediaId }) { item ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onSelectMedia(item)
                                        onDismiss()
                                    },
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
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
                            Spacer(modifier = Modifier.height(6.dp))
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
) {
    val reason = buildString {
        if (warning.hasRepoOrExtensionViolation) {
            append("Mentioning or requesting extension repos violates Dantotsu Rule #7. ")
        }
        if (warning.hasSevereProfanity) {
            append("Strong profanity may trigger an automatic ban on the Dantotsu comment server.")
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Check before posting") },
        text = { Text(reason.trim()) },
        confirmButton = {
            if (!warning.hasRepoOrExtensionViolation) {
                TextButton(onClick = onPostAnyway) {
                    Text("Post anyway")
                }
            }
        },
        dismissButton = {
            Button(onClick = onDismiss) {
                Text("Edit comment")
            }
        },
    )
}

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
