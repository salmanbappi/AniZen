package eu.kanade.tachiyomi.data.comments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CommentMediaResolverTest {

    @Test
    fun `buildSearchQueries preserves primary and adds S02 fallback without stripping scoring title`() {
        val queries = CommentMediaResolver.buildSearchQueries("[SubsPlease] Jujutsu Kaisen S02 (1080p)")
        assertTrue(queries.contains("Jujutsu Kaisen S02"))
        assertTrue(queries.contains("Jujutsu Kaisen Season 2"))
    }

    @Test
    fun `pickBestMatch distinguishes season 2 from season 1`() {
        val s1 = CommentMediaResolver.AnilistCandidate(
            id = 113415L,
            preferredTitle = "Jujutsu Kaisen",
            format = "TV",
            episodes = 24,
            titles = listOf("Jujutsu Kaisen", "Sorcery Fight"),
        )
        val s2 = CommentMediaResolver.AnilistCandidate(
            id = 145064L,
            preferredTitle = "Jujutsu Kaisen 2nd Season",
            format = "TV",
            episodes = 23,
            titles = listOf("Jujutsu Kaisen 2nd Season", "Jujutsu Kaisen Season 2"),
        )

        val matched = CommentMediaResolver.pickBestMatch(
            queryTitle = "Jujutsu Kaisen S02 [Dual Audio]",
            candidates = listOf(s1, s2),
        )
        assertNotNull(matched)
        assertEquals(145064L, matched!!.mediaId)
    }

    @Test
    fun `pickBestMatch prefers TV series over movie when query does not mention movie`() {
        val tv = CommentMediaResolver.AnilistCandidate(
            id = 21L,
            preferredTitle = "ONE PIECE",
            format = "TV",
            episodes = null,
            titles = listOf("ONE PIECE", "One Piece"),
        )
        val movie = CommentMediaResolver.AnilistCandidate(
            id = 141902L,
            preferredTitle = "ONE PIECE FILM RED",
            format = "MOVIE",
            episodes = 1,
            titles = listOf("ONE PIECE FILM RED", "One Piece Film: Red"),
        )

        val matched = CommentMediaResolver.pickBestMatch(
            queryTitle = "One Piece",
            candidates = listOf(movie, tv),
        )
        assertNotNull(matched)
        assertEquals(21L, matched!!.mediaId)
    }
}
