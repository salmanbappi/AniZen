package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.CommentFilterState
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.DantotsuCommentsPage
import eu.kanade.tachiyomi.data.track.TrackerManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// ANZ -->
class CommentFeedLoaderTest {

    private val api = mockk<DantotsuCommentsApi>()
    private val prefs = mockk<CommentsPreferences>(relaxed = true)
    private val trackerManager = mockk<TrackerManager>(relaxed = true)
    private val loader = CommentFeedLoader(api, prefs, trackerManager)

    @Test
    fun `unfiltered 404 on page 1 returns empty comments with hasMore false and no error`() = runTest {
        coEvery {
            api.getComments("tok", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(404, "No comments found")

        val result = loader.fetchPageWithFilter("tok", 20L, page = 1, filter = CommentFilterState())

        assertTrue(result.comments.isEmpty())
        assertEquals(1, result.totalPages)
        assertFalse(result.hasMore)
    }

    @Test
    fun `unfiltered 404 on page N returns empty comments and stops pagination`() = runTest {
        coEvery {
            api.getComments("tok", 20L, 3, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(404, "No comments found")

        val result = loader.fetchPageWithFilter("tok", 20L, page = 3, filter = CommentFilterState())

        assertTrue(result.comments.isEmpty())
        assertEquals(3, result.totalPages)
        assertFalse(result.hasMore)
    }

    @Test
    fun `non-404 API error is propagated rather than swallowed`() = runTest {
        coEvery {
            api.getComments("tok", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(500, "Server offline")

        val err = runCatching {
            loader.fetchPageWithFilter("tok", 20L, page = 1, filter = CommentFilterState())
        }.exceptionOrNull()

        assertTrue(err is DantotsuApiException)
        assertEquals(500, (err as DantotsuApiException).statusCode)
    }

    @Test
    fun `single episode 404 returns empty result with tag marked exhausted`() = runTest {
        coEvery {
            api.getComments("tok", 20L, 1, tag = 7, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(404, "No comments found")

        val result = loader.fetchPageWithFilter(
            token = "tok",
            mediaId = 20L,
            page = 1,
            filter = CommentFilterState(selectedEpisodes = persistentListOf(7)),
        )

        assertTrue(result.comments.isEmpty())
        assertEquals(1, result.totalPages)
        assertFalse(result.hasMore)
        assertEquals(setOf(7), result.perTagExhausted)
    }

    @Test
    fun `multi-episode filter handles partial 404s and skips exhausted tags on page 2`() = runTest {
        val c1 = DantotsuComment(commentId = 1L, tag = 1, timestamp = "2026-12-01T10:00:00Z")
        val c2 = DantotsuComment(commentId = 2L, tag = 2, timestamp = "2026-12-02T10:00:00Z")
        val c3 = DantotsuComment(commentId = 3L, tag = 1, timestamp = "2026-12-03T10:00:00Z")

        coEvery { api.getComments("tok", 20L, 1, tag = 1, sort = CommentSort.NEWEST) } returns
            DantotsuCommentsPage(comments = listOf(c1), totalPages = 2)
        coEvery { api.getComments("tok", 20L, 1, tag = 2, sort = CommentSort.NEWEST) } returns
            DantotsuCommentsPage(comments = listOf(c2), totalPages = 1)
        coEvery { api.getComments("tok", 20L, 1, tag = 3, sort = CommentSort.NEWEST) } throws
            DantotsuApiException(404, "No comments found")

        val filter = CommentFilterState(selectedEpisodes = persistentListOf(1, 2, 3))
        val page1 = loader.fetchPageWithFilter("tok", 20L, page = 1, filter = filter)

        assertEquals(listOf(2L, 1L), page1.comments.map { it.commentId })
        assertTrue(page1.hasMore)
        assertEquals(2, page1.totalPages)
        assertEquals(setOf(2, 3), page1.perTagExhausted)

        coEvery { api.getComments("tok", 20L, 2, tag = 1, sort = CommentSort.NEWEST) } returns
            DantotsuCommentsPage(comments = listOf(c3), totalPages = 2)

        val page2 = loader.fetchPageWithFilter(
            token = "tok",
            mediaId = 20L,
            page = 2,
            filter = filter,
            exhaustedTags = page1.perTagExhausted,
        )

        assertEquals(listOf(3L), page2.comments.map { it.commentId })
        assertFalse(page2.hasMore)
        assertEquals(setOf(1, 2, 3), page2.perTagExhausted)
        coVerify(exactly = 0) { api.getComments("tok", 20L, 2, tag = 2, sort = any()) }
        coVerify(exactly = 0) { api.getComments("tok", 20L, 2, tag = 3, sort = any()) }
    }

    @Test
    fun `multi-episode filter propagates 500 error even when other tags return 404`() = runTest {
        coEvery { api.getComments("tok", 20L, 1, tag = 1, sort = CommentSort.NEWEST) } throws
            DantotsuApiException(404, "No comments found")
        coEvery { api.getComments("tok", 20L, 1, tag = 2, sort = CommentSort.NEWEST) } throws
            DantotsuApiException(500, "Internal error")

        val filter = CommentFilterState(selectedEpisodes = persistentListOf(1, 2))
        val err = runCatching {
            loader.fetchPageWithFilter("tok", 20L, page = 1, filter = filter)
        }.exceptionOrNull()

        assertTrue(err is DantotsuApiException)
        assertEquals(500, (err as DantotsuApiException).statusCode)
    }

    @Test
    fun `greater than 5 episodes uses unfiltered query and filters tags client-side`() = runTest {
        val cMatch = DantotsuComment(commentId = 10L, tag = 3)
        val cSkip = DantotsuComment(commentId = 11L, tag = 99)
        coEvery { api.getComments("tok", 20L, 1, tag = null, sort = CommentSort.NEWEST) } returns
            DantotsuCommentsPage(comments = listOf(cMatch, cSkip), totalPages = 2)

        val filter = CommentFilterState(selectedEpisodes = (1..6).toImmutableList())
        val result = loader.fetchPageWithFilter("tok", 20L, page = 1, filter = filter)

        assertEquals(listOf(10L), result.comments.map { it.commentId })
        assertTrue(result.hasMore)
        assertEquals(2, result.totalPages)
    }
}
// ANZ <--
