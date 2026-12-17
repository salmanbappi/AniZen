package eu.kanade.tachiyomi.ui.player

import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.data.database.models.Episode
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState

// ANZ -->
internal data class PreloadedEpisodeData(
    val episodeId: Long,
    val hosterList: List<Hoster>,
    val hosterStates: List<HosterState>? = null,
    val video: Video? = null,
    val hosterIndex: Int = -1,
    val videoIndex: Int = -1,
)

internal sealed interface EpisodeHandoff {
    data object Idle : EpisodeHandoff

    data class Preparing(
        val episodeId: Long,
    ) : EpisodeHandoff

    data class Ready(
        val episodeId: Long,
        val playlistEntryId: Long,
        val preload: PreloadedEpisodeData,
    ) : EpisodeHandoff

    data class Switching(
        val episodeId: Long,
        val playlistEntryId: Long,
        val preload: PreloadedEpisodeData,
        val targetEpisode: Episode,
        val source: AnimeSource?,
        val startedAtMs: Long,
    ) : EpisodeHandoff

    data class Recovering(
        val episodeId: Long,
        val reason: String? = null,
    ) : EpisodeHandoff
}

enum class PlayerPresentation {
    InitialLoading,
    Active,
    PreparedHandoff,
    Rebuffering,
    Error,
}
// ANZ <--
