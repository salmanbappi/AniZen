package eu.kanade.tachiyomi.ui.browse.migration.sources

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.source.interactor.SetMigrateSorting
import eu.kanade.presentation.browse.MigrateSourceScreen
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.tachiyomi.ui.browse.migration.anime.MigrateAnimeScreen
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.map
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Help
import mihon.icons.materialsymbols.rounded.ArrowDownward
import mihon.icons.materialsymbols.rounded.ArrowUpward
import mihon.icons.materialsymbols.rounded.Numbers
import mihon.icons.materialsymbols.rounded.SelectAll
import mihon.icons.materialsymbols.rounded.SortByAlpha
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun Screen.migrateSourceTab(): TabContent {
    val uriHandler = LocalUriHandler.current
    val navigator = LocalNavigator.currentOrThrow
    val screenModel = rememberScreenModel { MigrateSourceScreenModel() }
    val selectionMode by screenModel.state.map { it.selectionMode }.collectAsStateWithLifecycle(false)
    val selectedSourcesCount by screenModel.state.map { it.selectedSources.size }.collectAsStateWithLifecycle(0)
    val sortingMode by screenModel.state.map { it.sortingMode }.collectAsStateWithLifecycle(SetMigrateSorting.Mode.ALPHABETICAL)
    val sortingDirection by screenModel.state.map { it.sortingDirection }.collectAsStateWithLifecycle(SetMigrateSorting.Direction.ASCENDING)

    val migrationHelpGuide = stringResource(MR.strings.migration_help_guide)
    val actionSelectAll = stringResource(MR.strings.action_select_all)
    val actionSelectNone = stringResource(SYMR.strings.select_none)

    val actionSortAlpha = stringResource(MR.strings.action_sort_alpha)
    val actionSortCount = stringResource(MR.strings.action_sort_count)
    val sortModeTitle = if (sortingMode == SetMigrateSorting.Mode.ALPHABETICAL) {
        actionSortAlpha
    } else {
        actionSortCount
    }

    val actionAsc = stringResource(MR.strings.action_asc)
    val actionDesc = stringResource(MR.strings.action_desc)
    val sortDirTitle = if (sortingDirection == SetMigrateSorting.Direction.ASCENDING) {
        actionAsc
    } else {
        actionDesc
    }

    return remember(
        selectionMode,
        selectedSourcesCount,
        sortingMode,
        sortingDirection,
        migrationHelpGuide,
        actionSelectAll,
        actionSelectNone,
        sortModeTitle,
        sortDirTitle,
    ) {
        TabContent(
            titleRes = if (selectionMode) MR.strings.label_migration else MR.strings.migrate,
            numberTitle = if (selectionMode) selectedSourcesCount else 0,
            searchEnabled = false,
            actions = persistentListOf<AppBar.AppBarAction>().builder()
                .apply {
                    if (selectionMode) {
                        add(
                            AppBar.Action(
                                title = actionSelectAll,
                                icon = MaterialSymbols.Rounded.SelectAll,
                                onClick = screenModel::selectAll,
                            ),
                        )
                        add(
                            AppBar.Action(
                                title = actionSelectNone,
                                icon = Icons.Outlined.Checklist,
                                onClick = screenModel::selectNone,
                            ),
                        )
                    } else {
                        add(
                            AppBar.Action(
                                title = sortModeTitle,
                                icon = if (sortingMode == SetMigrateSorting.Mode.ALPHABETICAL) {
                                    MaterialSymbols.Rounded.SortByAlpha
                                } else {
                                    MaterialSymbols.Rounded.Numbers
                                },
                                onClick = screenModel::toggleSortingMode,
                            ),
                        )
                        add(
                            AppBar.Action(
                                title = sortDirTitle,
                                icon = if (sortingDirection == SetMigrateSorting.Direction.ASCENDING) {
                                    MaterialSymbols.Rounded.ArrowUpward
                                } else {
                                    MaterialSymbols.Rounded.ArrowDownward
                                },
                                onClick = screenModel::toggleSortingDirection,
                            ),
                        )
                        add(
                            AppBar.Action(
                                title = migrationHelpGuide,
                                icon = MaterialSymbols.AutoMirroredRounded.Help,
                                onClick = {
                                    uriHandler.openUri("https://aniyomi.org/help/guides/source-migration/")
                                },
                            ),
                        )
                    }
                }
                .build(),
            cancelAction = screenModel::selectNone,
            content = { contentPadding, _ ->
                val state by screenModel.state.collectAsStateWithLifecycle()
                MigrateSourceScreen(
                    state = state,
                    contentPadding = contentPadding,
                    onClickItem = { source ->
                        navigator.push(MigrateAnimeScreen(source.id))
                    },
                    onToggleSortingDirection = screenModel::toggleSortingDirection,
                    onToggleSortingMode = screenModel::toggleSortingMode,
                    onChangeSearchQuery = screenModel::search,
                    onToggleSelection = screenModel::toggleSelection,
                    onSelectAll = screenModel::selectAll,
                    onSelectNone = screenModel::selectNone,
                    onMatchEnabled = screenModel::matchEnabled,
                    onMatchPinned = screenModel::matchPinned,
                    onMigrate = {
                        val ids = state.selectedSources.toList()
                        if (ids.isNotEmpty()) {
                            navigator.push(MigrateAnimeScreen(ids))
                        }
                    },
                )
            },
        )
    }
}
