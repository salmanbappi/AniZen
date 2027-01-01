package eu.kanade.tachiyomi.data.comments

/**
 * Client-side moderation helper aligned with Dantotsu Comment DB rules:
 * - Pre-submit checks protect users from triggering immediate server-side bans.
 * - Optional display masking blurs strong profanity without mutating raw markdown URLs.
 */
object CommentProfanityFilter {

    data class PreSubmitWarning(
        val hasRepoOrExtensionViolation: Boolean,
        val hasSevereProfanity: Boolean,
    ) {
        val hasAnyIssue: Boolean get() = hasRepoOrExtensionViolation || hasSevereProfanity
    }

    private val REPO_OR_EXT_REGEX = Regex(
        pattern = "(?i)\\b(?:repo\\.json|index\\.pb|index\\.min\\.json|" +
            "keiyoushi|yuzono|kohi-?den|extension\\s*repo|apk\\s*repo|share\\s*repo)\\b",
    )

    private val PROFANE_TERM_REGEX = Regex(
        pattern = "(?i)\\b(?:fuck(?:ing|er|ed|s)?|shit(?:ty|ting|s)?|bitch(?:es|ing)?|" +
            "asshole(?:s)?|bastard(?:s)?|cunt(?:s)?|dick(?:head|s)?|" +
            "motherfucker(?:s)?|retard(?:ed|s)?|faggot(?:s)?|nigger(?:s)?|whore(?:s)?|slut(?:s)?)\\b",
    )

    private val MARKDOWN_LINK_OR_IMAGE = Regex("""!?\[[^\]]*\]\([^)]+\)""")

    // ANZ -->
    fun inspectBeforeSubmit(content: String): PreSubmitWarning {
        val strippedLinks = MARKDOWN_LINK_OR_IMAGE.replace(content) { match ->
            // Strip URLs from markdown images/links so URL slugs don't trigger profanity warnings
            match.value.substringBefore("](") + "]"
        }
        return PreSubmitWarning(
            hasRepoOrExtensionViolation = REPO_OR_EXT_REGEX.containsMatchIn(content),
            hasSevereProfanity = PROFANE_TERM_REGEX.containsMatchIn(strippedLinks),
        )
    }
    // ANZ <--

    fun maskForDisplay(content: String): String {
        // Preserve markdown image/link URLs intact while masking prose outside URLs
        val protectedRanges = MARKDOWN_LINK_OR_IMAGE.findAll(content).map { it.range }.toList()
        return PROFANE_TERM_REGEX.replace(content) { match ->
            val insideUrl = protectedRanges.any { range ->
                match.range.first >= range.first && match.range.last <= range.last
            }
            if (insideUrl) {
                match.value
            } else {
                val word = match.value
                if (word.length <= 2) {
                    "*".repeat(word.length)
                } else {
                    word.first() + "*".repeat(word.length - 1)
                }
            }
        }
    }
}
