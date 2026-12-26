package eu.kanade.tachiyomi.ui.anime.notes

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.anime.AnimeNotesScreen
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.anime.interactor.SetCustomAnimeInfo
import tachiyomi.domain.anime.model.CustomAnimeInfo
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// ANZ -->
class AnimeNotesScreen(
    private val animeId: Long,
    private val animeTitle: String,
    private val initialNote: String,
) : Screen() {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow

        val screenModel = rememberScreenModel { Model(animeId, animeTitle, initialNote) }
        val state by screenModel.state.collectAsState()

        AnimeNotesScreen(
            state = state,
            navigateUp = navigator::pop,
            onUpdate = screenModel::updateNotes,
        )
    }

    private class Model(
        private val animeId: Long,
        animeTitle: String,
        initialNote: String,
        private val setCustomAnimeInfo: SetCustomAnimeInfo = Injekt.get(),
    ) : StateScreenModel<State>(State(animeTitle, initialNote)) {

        private val _notesFlow = MutableStateFlow(initialNote)

        init {
            screenModelScope.launchIO {
                _notesFlow.collectLatest { content ->
                    tachiyomi.core.common.util.lang.withNonCancellableContext {
                        setCustomAnimeInfo.set(
                            CustomAnimeInfo(
                                id = animeId,
                                title = null,
                                note = content.trim().ifBlank { null },
                            ),
                        )
                    }
                }
            }
        }

        fun updateNotes(content: String) {
            if (content == state.value.notes) return

            mutableState.update {
                it.copy(notes = content)
            }
            _notesFlow.value = content
        }
    }

    @Immutable
    data class State(
        val title: String,
        val notes: String,
    )
}
// ANZ <--
