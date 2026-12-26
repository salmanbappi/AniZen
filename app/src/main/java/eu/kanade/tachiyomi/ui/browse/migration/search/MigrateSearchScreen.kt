package eu.kanade.tachiyomi.ui.browse.migration.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.browse.MigrateSearchScreen
import eu.kanade.presentation.browse.components.BulkFavoriteDialogs
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.browse.BulkFavoriteScreenModel

class MigrateSearchScreen(private val animeId: Long) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow

        val screenModel = rememberScreenModel { MigrateSearchScreenModel(animeId = animeId) }
        val state by screenModel.state.collectAsState()

        val bulkFavoriteScreenModel = rememberScreenModel { BulkFavoriteScreenModel() }
        val bulkFavoriteState by bulkFavoriteScreenModel.state.collectAsState()

        val dialogScreenModel = rememberScreenModel {
            MigrateSearchScreenDialogScreenModel(
                animeId = animeId,
            )
        }
        val dialogState by dialogScreenModel.state.collectAsState()

        MigrateSearchScreen(
            state = state,
            fromSourceId = dialogState.anime?.source,
            navigateUp = navigator::pop,
            onChangeSearchQuery = screenModel::updateSearchQuery,
            onSearch = { screenModel.search() },
            getAnime = { screenModel.getAnime(it) },
            onChangeSearchFilter = screenModel::setSourceFilter,
            onToggleResults = screenModel::toggleFilterResults,
            onClickSource = {
                navigator.push(
                    // ANZ -->
                    SourceSearchScreen(animeId, it.id, state.searchQuery),
                    // ANZ <--
                )
            },
            onClickItem = { anime ->
                val migrationListScreen = navigator.items.filterIsInstance<mihon.feature.migration.list.MigrationListScreen>().lastOrNull()
                if (migrationListScreen != null) {
                    migrationListScreen.addMatchOverride(animeId, anime.id)
                    navigator.pop()
                } else if (bulkFavoriteState.selectionMode) {
                    bulkFavoriteScreenModel.toggleSelection(anime)
                } else {
                    dialogScreenModel.setDialog(
                        (MigrateSearchScreenDialogScreenModel.Dialog.Migrate(anime)),
                    )
                }
            },
            onLongClickItem = { anime ->
                if (bulkFavoriteState.selectionMode) {
                    bulkFavoriteScreenModel.toggleSelection(anime)
                } else {
                    bulkFavoriteScreenModel.toggleSelectionMode(true)
                    bulkFavoriteScreenModel.toggleSelection(anime)
                }
            },
            selection = bulkFavoriteState.selection,
            onClearSelection = { bulkFavoriteScreenModel.toggleSelectionMode(false) },
            onChangeCategory = bulkFavoriteScreenModel::addFavorite,
        )

        BulkFavoriteDialogs(
            bulkFavoriteScreenModel = bulkFavoriteScreenModel,
            dialog = bulkFavoriteState.dialog,
        )

        when (val dialog = dialogState.dialog) {
            is MigrateSearchScreenDialogScreenModel.Dialog.Migrate -> {
                val anime = dialogState.anime!!
                MigrateDialog(
                    oldAnime = anime,
                    newAnime = dialog.anime,
                    screenModel = rememberScreenModel { MigrateDialogScreenModel(anime.id) },
                    onDismissRequest = { dialogScreenModel.setDialog(null) },
                    onClickTitle = {
                        navigator.push(AnimeScreen(dialog.anime.id, true))
                    },
                    onPopScreen = {
                        if (navigator.lastItem is AnimeScreen) {
                            val lastItem = navigator.lastItem
                            navigator.popUntil { navigator.items.contains(lastItem) }
                            navigator.push(AnimeScreen(dialog.anime.id))
                        } else {
                            navigator.replace(AnimeScreen(dialog.anime.id))
                        }
                    },
                )
            }
            else -> {}
        }
    }
}
