package eu.kanade.tachiyomi.data.comments

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CommentProfanityFilterTest {

    @Test
    fun `inspectBeforeSubmit flags repo sharing and profanity`() {
        val repoWarning = CommentProfanityFilter.inspectBeforeSubmit("Where can I get repo.json for extensions?")
        assertTrue(repoWarning.hasRepoOrExtensionViolation)
        assertFalse(repoWarning.hasSevereProfanity)

        val clean = CommentProfanityFilter.inspectBeforeSubmit("Episode 34 animation was incredible!")
        assertFalse(clean.hasAnyIssue)

        // ANZ -->
        val urlOnly = CommentProfanityFilter.inspectBeforeSubmit(
            "Great scene ![image](https://example.com/fuck/clip.gif)",
        )
        assertFalse(urlOnly.hasSevereProfanity)
        assertFalse(urlOnly.hasAnyIssue)

        val repoLink = CommentProfanityFilter.inspectBeforeSubmit(
            "Here [link](https://example.com/repo.json)",
        )
        assertTrue(repoLink.hasRepoOrExtensionViolation)
        // ANZ <--
    }

    @Test
    fun `maskForDisplay preserves markdown image URLs`() {
        val input = "What the fuck ![image](https://example.com/fuck/clip.gif)"
        val masked = CommentProfanityFilter.maskForDisplay(input)
        assertEquals("What the f*** ![image](https://example.com/fuck/clip.gif)", masked)
    }
}
