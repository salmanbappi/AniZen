package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.CommentEpisodeOption
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CommentMentionMatcherTest {

    private val episodes = listOf(
        CommentEpisodeOption(1, "The Beginning", seen = true, episodeId = 1L),
        CommentEpisodeOption(5, "Current Battle", seen = false, episodeId = 5L),
        CommentEpisodeOption(34, "Climax", seen = false, episodeId = 34L),
        CommentEpisodeOption(134, "Later Arc", seen = false, episodeId = 134L),
    )

    private val threads = listOf(
        CommentThreadUi(
            comment = DantotsuComment(
                commentId = 10L,
                username = "thermalx",
                content = "Great scene",
            ),
        ),
    )

    @Test
    fun `findActiveToken extracts partial mention before cursor`() {
        val token = CommentMentionMatcher.findActiveToken("Check out @34", 13)
        assertNotNull(token)
        assertEquals("34", token!!.query)
        assertEquals(10, token.startIndex)
    }

    @Test
    fun `findActiveToken ignores email addresses`() {
        assertNull(CommentMentionMatcher.findActiveToken("user@example.com", 16))
    }

    @Test
    fun `filterSuggestions pins current watching episode on bare at`() {
        val results = CommentMentionMatcher.filterSuggestions(
            query = "",
            episodes = episodes,
            currentEpisodeNumber = 5,
            replyTargetUsername = "thermalx",
            threads = threads,
        )
        assertEquals("@Ep 5", results.first().primaryLabel)
        assertEquals(true, results.first().isCurrentEpisode)
    }

    @Test
    fun `filterSuggestions ranks exact episode 34 before 134 on live query`() {
        val results = CommentMentionMatcher.filterSuggestions(
            query = "34",
            episodes = episodes,
            currentEpisodeNumber = 5,
            replyTargetUsername = null,
            threads = threads,
        )
        assertEquals("@Ep 34", results.first().primaryLabel)
        assertEquals("@Ep 134", results[1].primaryLabel)
    }

    @Test
    fun `replaceToken swaps active mention cleanly`() {
        val text = "Look at @34 please"
        val token = CommentMentionMatcher.findActiveToken(text, 11)!!
        val (updated, cursor) = CommentMentionMatcher.replaceToken(text, token, "@Ep 34")
        assertEquals("Look at @Ep 34  please", updated)
        assertEquals(15, cursor)
    }

    // ANZ -->
    @Test
    fun `filterSuggestions returns all 11 episodes instead of truncating at 8`() {
        val elevenEpisodes = (1..11).map { ep ->
            CommentEpisodeOption(ep, "Episode $ep", seen = false, episodeId = ep.toLong())
        }

        val bareAt = CommentMentionMatcher.filterSuggestions(
            query = "",
            episodes = elevenEpisodes,
            currentEpisodeNumber = 1,
            replyTargetUsername = null,
            threads = emptyList(),
        )
        assertEquals(11, bareAt.size)
        assertEquals("@Ep 1", bareAt.first().primaryLabel)
        assertEquals("@Ep 11", bareAt.last().primaryLabel)

        val epQuery = CommentMentionMatcher.filterSuggestions(
            query = "ep",
            episodes = elevenEpisodes,
            currentEpisodeNumber = 1,
            replyTargetUsername = null,
            threads = emptyList(),
        )
        assertEquals(11, epQuery.size)
        assertEquals("@Ep 11", epQuery.last().primaryLabel)
    }
    // ANZ <--
}
