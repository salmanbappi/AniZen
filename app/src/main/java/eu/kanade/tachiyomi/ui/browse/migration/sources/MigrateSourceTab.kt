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
import eu.kanade.presentation.browse.MigrateSourceScreen
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.tachiyomi.ui.browse.migration.anime.MigrateAnimeScreen
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.map
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Help
import mihon.icons.materialsymbols.rounded.SelectAll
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

    val migrationHelpGuide = stringResource(MR.strings.migration_help_guide)
    val actionSelectAll = stringResource(MR.strings.action_select_all)
    val actionSelectNone = stringResource(SYMR.strings.select_none)

    return remember(
        selectionMode,
        selectedSourcesCount,
        migrationHelpGuide,
        actionSelectAll,
        actionSelectNone,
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
                        // ANZ -->
                        add(
                            AppBar.Action(
                                title = migrationHelpGuide,
                                icon = MaterialSymbols.AutoMirroredRounded.Help,
                                onClick = {
                                    uriHandler.openUri("https://aniyomi.org/help/guides/source-migration/")
                                },
                            ),
                        )
                        // ANZ <--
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
