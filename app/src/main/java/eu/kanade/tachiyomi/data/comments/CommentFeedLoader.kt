package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.CommentFilterState
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.Anilist

internal class CommentFeedLoader(
    private val api: DantotsuCommentsApi,
    private val prefs: CommentsPreferences,
    private val trackerManager: TrackerManager,
) {

    fun loadAnilistAccessToken(): String? {
        val anilist = trackerManager.aniList as? Anilist ?: return null
        if (!anilist.isLoggedIn) return null
        val oauth = anilist.loadOAuth() ?: return null
        if (oauth.isExpired()) return null
        return oauth.accessToken.takeIf { it.isNotBlank() }
    }

    suspend fun fetchPageWithFilter(
        token: String,
        mediaId: Long,
        page: Int,
        filter: CommentFilterState,
    ): Pair<List<DantotsuComment>, Int> {
        val episodes = filter.selectedEpisodes
        return when {
            episodes.isEmpty() -> {
                val res = api.getComments(token, mediaId, page, tag = null, sort = filter.sort)
                res.comments to res.totalPages
            }
            episodes.size == 1 -> {
                val res = api.getComments(token, mediaId, page, tag = episodes.first(), sort = filter.sort)
                res.comments to res.totalPages
            }
            episodes.size <= MAX_DIRECT_MULTI_TAG_REQUESTS -> {
                val merged = mutableListOf<DantotsuComment>()
                var maxPages = 1
                for (ep in episodes) {
                    val res = api.getComments(token, mediaId, page, tag = ep, sort = filter.sort)
                    merged += res.comments
                    if (res.totalPages > maxPages) maxPages = res.totalPages
                }
                CommentThreadMutations.sortClientSide(merged.distinctBy { it.commentId }, filter.sort) to maxPages
            }
            else -> {
                val res = api.getComments(token, mediaId, page, tag = null, sort = filter.sort)
                val allowed = episodes.toHashSet()
                res.comments.filter { it.tag != null && it.tag in allowed } to res.totalPages
            }
        }
    }

    companion object {
        private const val MAX_DIRECT_MULTI_TAG_REQUESTS = 5
    }
}
