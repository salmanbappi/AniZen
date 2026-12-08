package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.CommentFilterState
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.DantotsuCommentsPage
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.Anilist

// ANZ -->
internal data class CommentPageFetchResult(
    val comments: List<DantotsuComment>,
    val totalPages: Int,
    val hasMore: Boolean,
    val perTagExhausted: Set<Int> = emptySet(),
)
// ANZ <--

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

    // ANZ -->
    suspend fun fetchPageWithFilter(
        token: String,
        mediaId: Long,
        page: Int,
        filter: CommentFilterState,
        exhaustedTags: Set<Int> = emptySet(),
    ): CommentPageFetchResult {
        val episodes = filter.selectedEpisodes
        return when {
            episodes.isEmpty() -> fetchUnfilteredPage(token, mediaId, page, filter.sort)
            episodes.size == 1 -> fetchSingleEpisodePage(token, mediaId, page, episodes.first(), filter.sort)
            episodes.size <= MAX_DIRECT_MULTI_TAG_REQUESTS ->
                fetchMultiEpisodePage(token, mediaId, page, episodes, filter.sort, exhaustedTags)
            else -> fetchClientFilteredPage(token, mediaId, page, episodes, filter.sort)
        }
    }

    private suspend fun fetchUnfilteredPage(
        token: String,
        mediaId: Long,
        page: Int,
        sort: CommentSort,
    ): CommentPageFetchResult {
        val res = fetchCommentsOrNullOnNotFound(token, mediaId, page, tag = null, sort = sort)
            ?: return CommentPageFetchResult(
                comments = emptyList(),
                totalPages = page,
                hasMore = false,
            )
        if (res.comments.isEmpty()) {
            return CommentPageFetchResult(
                comments = emptyList(),
                totalPages = page,
                hasMore = false,
            )
        }
        val resolvedTotalPages = res.totalPages.coerceAtLeast(page)
        return CommentPageFetchResult(
            comments = res.comments,
            totalPages = resolvedTotalPages,
            hasMore = page < resolvedTotalPages,
        )
    }

    private suspend fun fetchSingleEpisodePage(
        token: String,
        mediaId: Long,
        page: Int,
        episode: Int,
        sort: CommentSort,
    ): CommentPageFetchResult {
        val res = fetchCommentsOrNullOnNotFound(token, mediaId, page, tag = episode, sort = sort)
            ?: return CommentPageFetchResult(
                comments = emptyList(),
                totalPages = page,
                hasMore = false,
                perTagExhausted = setOf(episode),
            )
        if (res.comments.isEmpty()) {
            return CommentPageFetchResult(
                comments = emptyList(),
                totalPages = page,
                hasMore = false,
                perTagExhausted = setOf(episode),
            )
        }
        val resolvedTotalPages = res.totalPages.coerceAtLeast(page)
        val hasMore = page < resolvedTotalPages
        return CommentPageFetchResult(
            comments = res.comments,
            totalPages = resolvedTotalPages,
            hasMore = hasMore,
            perTagExhausted = if (hasMore) emptySet() else setOf(episode),
        )
    }

    private suspend fun fetchMultiEpisodePage(
        token: String,
        mediaId: Long,
        page: Int,
        episodes: List<Int>,
        sort: CommentSort,
        exhaustedTags: Set<Int>,
    ): CommentPageFetchResult {
        val activeTags = episodes.filterNot { it in exhaustedTags }
        if (activeTags.isEmpty()) {
            return CommentPageFetchResult(
                comments = emptyList(),
                totalPages = page,
                hasMore = false,
                perTagExhausted = exhaustedTags,
            )
        }

        val merged = mutableListOf<DantotsuComment>()
        val nextExhausted = exhaustedTags.toMutableSet()
        var maxPages = page

        for (ep in activeTags) {
            val res = fetchCommentsOrNullOnNotFound(token, mediaId, page, tag = ep, sort = sort)
            if (res == null || res.comments.isEmpty()) {
                nextExhausted.add(ep)
                continue
            }
            merged += res.comments
            val tagTotalPages = res.totalPages.coerceAtLeast(page)
            if (tagTotalPages > maxPages) {
                maxPages = tagTotalPages
            }
            if (page >= tagTotalPages) {
                nextExhausted.add(ep)
            }
        }

        val hasMore = episodes.any { it !in nextExhausted }
        val sorted = CommentThreadMutations.sortClientSide(merged.distinctBy { it.commentId }, sort)
        return CommentPageFetchResult(
            comments = sorted,
            totalPages = if (hasMore) maxPages.coerceAtLeast(page + 1) else page,
            hasMore = hasMore,
            perTagExhausted = nextExhausted,
        )
    }

    private suspend fun fetchClientFilteredPage(
        token: String,
        mediaId: Long,
        page: Int,
        episodes: List<Int>,
        sort: CommentSort,
    ): CommentPageFetchResult {
        val res = fetchCommentsOrNullOnNotFound(token, mediaId, page, tag = null, sort = sort)
            ?: return CommentPageFetchResult(
                comments = emptyList(),
                totalPages = page,
                hasMore = false,
            )
        if (res.comments.isEmpty()) {
            return CommentPageFetchResult(
                comments = emptyList(),
                totalPages = page,
                hasMore = false,
            )
        }
        val allowed = episodes.toHashSet()
        val filtered = res.comments.filter { it.tag != null && it.tag in allowed }
        val resolvedTotalPages = res.totalPages.coerceAtLeast(page)
        return CommentPageFetchResult(
            comments = filtered,
            totalPages = resolvedTotalPages,
            hasMore = page < resolvedTotalPages,
        )
    }

    private suspend fun fetchCommentsOrNullOnNotFound(
        token: String,
        mediaId: Long,
        page: Int,
        tag: Int?,
        sort: CommentSort,
    ): DantotsuCommentsPage? {
        return runCatching {
            api.getComments(token, mediaId, page, tag = tag, sort = sort)
        }.getOrElse { err ->
            if (err is DantotsuApiException && err.isNotFound) null else throw err
        }
    }

    companion object {
        internal const val MAX_DIRECT_MULTI_TAG_REQUESTS = 5
    }
    // ANZ <--
}
