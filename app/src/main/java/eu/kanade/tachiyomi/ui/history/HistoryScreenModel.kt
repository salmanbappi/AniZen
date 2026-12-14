package eu.kanade.tachiyomi.ui.history

import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.core.util.insertSeparators
import eu.kanade.presentation.history.HistoryUiModel
import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
// ANZ -->
import kotlinx.coroutines.flow.combine
// ANZ <--
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
// ANZ -->
import kotlinx.coroutines.flow.launchIn
// ANZ <--
import kotlinx.coroutines.flow.map
// ANZ -->
import kotlinx.coroutines.flow.onEach
// ANZ <--
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
// ANZ -->
import tachiyomi.core.common.preference.TriState
// ANZ <--
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
// ANZ -->
import eu.kanade.domain.anime.interactor.UpdateAnime
import tachiyomi.domain.episode.interactor.GetEpisodesByAnimeId
// ANZ <--
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.history.interactor.GetNextEpisodes
import tachiyomi.domain.history.interactor.RemoveHistory
import tachiyomi.domain.history.model.HistoryWithRelations
// ANZ -->
import tachiyomi.domain.history.service.HistoryPreferences
// ANZ <--
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class HistoryScreenModel(
    private val getHistory: GetHistory = Injekt.get(),
    private val getNextEpisodes: GetNextEpisodes = Injekt.get(),
    private val removeHistory: RemoveHistory = Injekt.get(),
    // ANZ -->
    private val historyPreferences: HistoryPreferences = Injekt.get(),
    private val getEpisodesByAnimeId: GetEpisodesByAnimeId = Injekt.get(),
    private val updateAnime: UpdateAnime = Injekt.get(),
    // ANZ <--
) : StateScreenModel<HistoryScreenModel.State>(State()) {

    private val _events: Channel<Event> = Channel(Channel.UNLIMITED)
    val events: Flow<Event> = _events.receiveAsFlow()

    private val _query: MutableStateFlow<String?> = MutableStateFlow(null)
    val query: StateFlow<String?> = _query.asStateFlow()

    init {
        screenModelScope.launch {
            // ANZ -->
            combine(
                _query,
                getHistoryItemPreferenceFlow().distinctUntilChanged(),
            ) { query, prefs -> query to prefs }
                .collectLatest { (query, prefs) ->
                    getHistory.subscribe(query ?: "")
                        .distinctUntilChanged()
                        .catch { error ->
                            logcat(LogPriority.ERROR, error)
                            _events.send(Event.InternalError)
                        }
                        .map { it.applyFilters(prefs).toAnimeHistoryUiModels() }
                        .flowOn(Dispatchers.IO)
                        .collect { newList -> mutableState.update { it.copy(list = newList) } }
                }
            // ANZ <--
        }

        // ANZ -->
        getHistoryItemPreferenceFlow()
            .map { prefs ->
                listOf(
                    prefs.filterUnfinishedAnime,
                    prefs.filterUnfinishedEpisode,
                    prefs.filterNonLibraryAnime,
                ).any { it != TriState.DISABLED }
            }
            .distinctUntilChanged()
            .onEach { hasActive ->
                mutableState.update { state ->
                    state.copy(hasActiveFilters = hasActive)
                }
            }
            .launchIn(screenModelScope)
        // ANZ <--
    }

    // ANZ -->
    private suspend fun List<HistoryWithRelations>.applyFilters(
        prefs: ItemPreferences,
    ): List<HistoryWithRelations> {
        val unfinishedAnimeById = if (prefs.filterUnfinishedAnime != TriState.DISABLED) {
            this.map { it.animeId }.distinct().associateWith { animeId ->
                getEpisodesByAnimeId.await(animeId).any { !it.seen }
            }
        } else {
            emptyMap()
        }

        return this.filter { item ->
            val unfinishedAnimeOk = when (prefs.filterUnfinishedAnime) {
                TriState.DISABLED -> true
                TriState.ENABLED_IS -> unfinishedAnimeById[item.animeId] == true
                TriState.ENABLED_NOT -> unfinishedAnimeById[item.animeId] == false
            }
            val unfinishedEpisodeOk = when (prefs.filterUnfinishedEpisode) {
                TriState.DISABLED -> true
                TriState.ENABLED_IS -> !item.seen
                TriState.ENABLED_NOT -> item.seen
            }
            val nonLibraryOk = when (prefs.filterNonLibraryAnime) {
                TriState.DISABLED -> true
                TriState.ENABLED_IS -> !item.coverData.isAnimeFavorite
                TriState.ENABLED_NOT -> item.coverData.isAnimeFavorite
            }
            unfinishedAnimeOk && unfinishedEpisodeOk && nonLibraryOk
        }
    }

    private fun getHistoryItemPreferenceFlow(): Flow<ItemPreferences> {
        return combine(
            historyPreferences.filterUnfinishedAnime().changes(),
            historyPreferences.filterUnfinishedEpisode().changes(),
            historyPreferences.filterNonLibraryAnime().changes(),
        ) { unfinishedAnime, unfinishedEpisode, nonLibraryAnime ->
            ItemPreferences(
                filterUnfinishedAnime = unfinishedAnime,
                filterUnfinishedEpisode = unfinishedEpisode,
                filterNonLibraryAnime = nonLibraryAnime,
            )
        }
    }

    private data class ItemPreferences(
        val filterUnfinishedAnime: TriState,
        val filterUnfinishedEpisode: TriState,
        val filterNonLibraryAnime: TriState,
    )
    // ANZ <--

    fun search(query: String?) {
        mutableState.update { it.copy(searchQuery = query) }
        _query.value = query
    }

    private fun List<HistoryWithRelations>.toAnimeHistoryUiModels(): List<HistoryUiModel> {
        return map { HistoryUiModel.Item(it) }
            .insertSeparators { before, after ->
                val beforeDate = before?.let { (it as? HistoryUiModel.Item)?.item?.seenAt?.time?.toLocalDate() }
                val afterDate = after?.let { (it as? HistoryUiModel.Item)?.item?.seenAt?.time?.toLocalDate() }
                when {
                    beforeDate != afterDate && afterDate != null -> HistoryUiModel.Header(afterDate)
                    else -> null
                }
            }
    }

    suspend fun getNextEpisode(): Episode? {
        return withIOContext { getNextEpisodes.await(onlyUnseen = false).firstOrNull() }
    }

    fun getNextEpisodeForAnime(animeId: Long, episodeId: Long) {
        screenModelScope.launchIO {
            sendNextEpisodeEvent(getNextEpisodes.await(animeId, episodeId, onlyUnseen = false))
        }
    }

    private suspend fun sendNextEpisodeEvent(episodes: List<Episode>) {
        val episode = episodes.firstOrNull()
        _events.send(Event.OpenEpisode(episode))
    }

    fun removeFromHistory(history: HistoryWithRelations) {
        screenModelScope.launchIO {
            removeHistory.await(history)
        }
    }

    fun removeAllFromHistory(animeId: Long) {
        screenModelScope.launchIO {
            removeHistory.await(animeId)
        }
    }

    fun removeAllHistory() {
        screenModelScope.launchIO {
            val result = removeHistory.awaitAll()
            if (!result) return@launchIO
            _events.send(Event.HistoryCleared)
        }
    }

    fun setDialog(dialog: Dialog?) {
        mutableState.update { it.copy(dialog = dialog) }
    }

    // ANZ -->
    fun showFilterDialog() {
        setDialog(Dialog.FilterSheet)
    }

    fun addFavorite(animeId: Long) {
        screenModelScope.launchIO {
            updateAnime.awaitUpdateFavorite(animeId, true)
        }
    }
    // ANZ <--

    @Immutable
    data class State(
        val searchQuery: String? = null,
        val list: List<HistoryUiModel>? = null,
        val dialog: Dialog? = null,
        // ANZ -->
        val hasActiveFilters: Boolean = false,
        // ANZ <--
    )

    sealed interface Dialog {
        data object DeleteAll : Dialog
        data class Delete(val history: HistoryWithRelations) : Dialog
        // ANZ -->
        data object FilterSheet : Dialog
        // ANZ <--
    }

    sealed interface Event {
        data class OpenEpisode(val episode: Episode?) : Event
        data object InternalError : Event
        data object HistoryCleared : Event
    }
}
