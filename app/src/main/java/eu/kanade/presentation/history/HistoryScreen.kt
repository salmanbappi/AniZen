package eu.kanade.presentation.history

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
// ANZ -->
import androidx.compose.material3.LocalContentColor
// ANZ <--
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.domain.ui.model.PanoramaMode
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.AppBarTitle
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.history.components.HistoryItem
import eu.kanade.tachiyomi.ui.history.HistoryScreenModel
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyColumn
import tachiyomi.presentation.core.components.ListGroupHeader
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import tachiyomi.presentation.core.util.collectAsState as collectAsStatePref
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.DeleteSweep
import mihon.icons.materialsymbols.rounded.FilterList

@Composable
fun HistoryScreen(
    state: HistoryScreenModel.State,
    snackbarHostState: SnackbarHostState,
    onSearchQueryChange: (String?) -> Unit,
    onClickCover: (animeId: Long) -> Unit,
    onClickResume: (animeId: Long, episodeId: Long) -> Unit,
    onDialogChange: (HistoryScreenModel.Dialog?) -> Unit,
    // ANZ -->
    onClickFavorite: (animeId: Long) -> Unit = {},
    onFilterClicked: () -> Unit = {},
    hasActiveFilters: Boolean = false,
    usePanoramaCover: Boolean = false,
    // ANZ <--
    navigateUp: (() -> Unit)?,
    searchQuery: String? = null,
) {
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val globalPanorama by uiPreferences.panoramaCover().collectAsStatePref() as State<Boolean>
    val historyMode by uiPreferences.historyPanoramaMode().collectAsStatePref() as State<PanoramaMode>
    // ANZ -->
    val effectivePanorama = remember(globalPanorama, historyMode, usePanoramaCover) {
        usePanoramaCover || historyMode.resolve(globalPanorama)
    }
    // ANZ <--

    Scaffold(
        topBar = { scrollBehavior ->
            SearchToolbar(
                titleContent = { AppBarTitle(stringResource(MR.strings.history)) },
                searchQuery = searchQuery,
                onChangeSearchQuery = onSearchQueryChange,
                actions = {
                    AppBarActions(
                        persistentListOf<AppBar.AppBarAction>().builder()
                            .apply {
                                // ANZ -->
                                add(
                                    AppBar.Action(
                                        title = stringResource(MR.strings.action_filter),
                                        icon = MaterialSymbols.Rounded.FilterList,
                                        iconTint = if (hasActiveFilters) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                                        onClick = onFilterClicked,
                                    ),
                                )
                                // ANZ <--
                                add(
                                    AppBar.Action(
                                        title = stringResource(MR.strings.pref_clear_history),
                                        icon = MaterialSymbols.Rounded.DeleteSweep,
                                        onClick = {
                                            onDialogChange(HistoryScreenModel.Dialog.DeleteAll)
                                        },
                                    ),
                                )
                            }
                            .build(),
                    )
                },
                navigateUp = navigateUp,
                scrollBehavior = scrollBehavior,
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { contentPadding ->
        // ANZ -->
        AnimatedContent(
            targetState = state.list,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            contentKey = { list ->
                when {
                    list == null -> 0
                    list.isEmpty() -> 1
                    else -> 2
                }
            },
            label = "historyContentState",
        ) { list ->
            if (list == null) {
                LoadingScreen(Modifier.padding(contentPadding))
            } else if (list.isEmpty()) {
                val msg = if (!searchQuery.isNullOrEmpty()) {
                    MR.strings.no_results_found
                } else {
                    MR.strings.information_no_recent_anime
                }
                EmptyScreen(
                    stringRes = msg,
                    modifier = Modifier.padding(contentPadding),
                )
            } else {
                HistoryScreenContent(
                    history = list,
                    contentPadding = contentPadding,
                    onClickCover = { history -> onClickCover(history.animeId) },
                    onClickResume = { history -> onClickResume(history.animeId, history.episodeId) },
                    onClickDelete = { item -> onDialogChange(HistoryScreenModel.Dialog.Delete(item)) },
                    onClickFavorite = { history -> onClickFavorite(history.animeId) },
                    usePanorama = effectivePanorama,
                )
            }
        }
        // ANZ <--
    }
}

@Composable
private fun HistoryScreenContent(
    history: List<HistoryUiModel>,
    contentPadding: PaddingValues,
    onClickCover: (HistoryWithRelations) -> Unit,
    onClickResume: (HistoryWithRelations) -> Unit,
    onClickDelete: (HistoryWithRelations) -> Unit,
    // ANZ -->
    onClickFavorite: (HistoryWithRelations) -> Unit,
    // ANZ <--
    usePanorama: Boolean,
) {
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    // ANZ -->
    val tachiStyle by uiPreferences.tachiStyle().collectAsStatePref() as State<Boolean>
    val useContainer = !tachiStyle
    // ANZ <--

    FastScrollLazyColumn(
        contentPadding = contentPadding,
    ) {
        if (useContainer) {
            items(
                items = history,
                // ANZ -->
                key = {
                    // ANZ
                    when (it) {
                        is HistoryUiModel.Header -> "history-header-${it.date}"
                        is HistoryUiModel.Item -> "history-item-${it.item.id}"
                    }
                },
                // ANZ <--
                contentType = {
                    when (it) {
                        is HistoryUiModel.Header -> "history_header"
                        is HistoryUiModel.Item -> "history_item"
                    }
                },
            ) { model ->
                when (model) {
                    is HistoryUiModel.Header -> {
                        ListGroupHeader(
                            // ANZ -->
                            modifier = Modifier.animateItem(),
                            // ANZ <--
                            text = relativeDateText(model.date),
                        )
                    }
                    is HistoryUiModel.Item -> {
                        Surface(
                            modifier = Modifier
                                // ANZ -->
                                .animateItem()
                                // ANZ <--
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            tonalElevation = 2.dp,
                        ) {
                            androidx.compose.foundation.layout.Column {
                                HistoryItem(
                                    modifier = Modifier,
                                    history = model.item,
                                    onClickCover = { onClickCover(model.item) },
                                    onClickResume = { onClickResume(model.item) },
                                    onClickDelete = { onClickDelete(model.item) },
                                    // ANZ -->
                                    onClickFavorite = { onClickFavorite(model.item) },
                                    // ANZ <--
                                    usePanorama = usePanorama,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            items(
                items = history,
                // ANZ -->
                key = {
                    // ANZ
                    when (it) {
                        is HistoryUiModel.Header -> "history-header-${it.date}"
                        is HistoryUiModel.Item -> "history-item-${it.item.id}"
                    }
                },
                contentType = {
                    when (it) {
                        is HistoryUiModel.Header -> "history_header"
                        is HistoryUiModel.Item -> "history_item"
                    }
                },
                // ANZ <--
            ) { model ->
                when (model) {
                    is HistoryUiModel.Header -> {
                        ListGroupHeader(
                            modifier = Modifier,
                            text = relativeDateText(model.date),
                        )
                    }
                    is HistoryUiModel.Item -> {
                        HistoryItem(
                            // ANZ -->
                            modifier = Modifier.animateItem(),
                            // ANZ <--
                            history = model.item,
                            onClickCover = { onClickCover(model.item) },
                            onClickResume = { onClickResume(model.item) },
                            onClickDelete = { onClickDelete(model.item) },
                            // ANZ -->
                            onClickFavorite = { onClickFavorite(model.item) },
                            // ANZ <--
                            usePanorama = usePanorama,
                        )
                    }
                }
            }
        }
    }
}
