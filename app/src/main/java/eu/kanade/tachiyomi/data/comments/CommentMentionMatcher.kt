package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.CommentEpisodeOption
import eu.kanade.tachiyomi.data.comments.model.CommentMentionSuggestion
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

/**
 * Pure helper for Antigravity-style live-filtering `@` mention tokens in the composer.
 */
object CommentMentionMatcher {

    data class ActiveMentionToken(
        val startIndex: Int,
        val endIndex: Int,
        val query: String,
    )

    private val EP_PREFIX_REGEX = Regex("""(?i)^ep(?:isode)?\s*(\d*)$""")
    private const val MAX_SUGGESTIONS = 8

    fun findActiveToken(text: String, cursor: Int): ActiveMentionToken? {
        if (cursor <= 0 || cursor > text.length) return null
        val beforeCursor = text.substring(0, cursor)
        val atIndex = beforeCursor.lastIndexOf('@')
        if (atIndex < 0) return null
        if (atIndex > 0 && !beforeCursor[atIndex - 1].isWhitespace()) return null
        val tokenBody = beforeCursor.substring(atIndex + 1)
        if (tokenBody.contains('\n') || tokenBody.count { it == ' ' } > 1) return null
        return ActiveMentionToken(
            startIndex = atIndex,
            endIndex = cursor,
            query = tokenBody,
        )
    }

    fun replaceToken(text: String, token: ActiveMentionToken, insertText: String): Pair<String, Int> {
        val safeStart = token.startIndex.coerceIn(0, text.length)
        val safeEnd = token.endIndex.coerceIn(safeStart, text.length)
        val newText = buildString {
            append(text, 0, safeStart)
            append(insertText)
            if (!insertText.endsWith(' ')) append(' ')
            append(text, safeEnd, text.length)
        }
        val extraSpace = if (insertText.endsWith(' ')) 0 else 1
        val newCursor = (safeStart + insertText.length + extraSpace).coerceAtMost(newText.length)
        return newText to newCursor
    }

    fun filterSuggestions(
        query: String,
        episodes: List<CommentEpisodeOption>,
        currentEpisodeNumber: Int?,
        replyTargetUsername: String?,
        threads: List<CommentThreadUi>,
    ): ImmutableList<CommentMentionSuggestion> {
        val trimmed = query.trim()
        val participants = collectParticipants(replyTargetUsername, threads)
        val results = mutableListOf<CommentMentionSuggestion>()

        if (trimmed.isEmpty()) {
            currentEpisodeNumber?.let { cur ->
                val curOpt = episodes.firstOrNull { it.episodeNumber == cur }
                results += CommentMentionSuggestion(
                    id = "ep-$cur",
                    insertText = "@Ep $cur",
                    primaryLabel = "@Ep $cur",
                    secondaryLabel = curOpt?.title?.takeIf { it.isNotBlank() } ?: "Current episode",
                    isCurrentEpisode = true,
                    isEpisode = true,
                )
            }
            replyTargetUsername?.takeIf { it.isNotBlank() }?.let { user ->
                results += CommentMentionSuggestion(
                    id = "user-$user",
                    insertText = "@$user",
                    primaryLabel = "@$user",
                    secondaryLabel = "Replying to",
                )
            }
            episodes.filter { it.episodeNumber != currentEpisodeNumber }
                .take(MAX_SUGGESTIONS - results.size)
                .forEach { ep ->
                    results += episodeSuggestion(ep, isCurrent = false)
                }
            return results.take(MAX_SUGGESTIONS).toImmutableList()
        }

        val epQueryMatch = EP_PREFIX_REGEX.matchEntire(trimmed)
        val numericQuery = when {
            trimmed.all { it.isDigit() } -> trimmed
            epQueryMatch != null -> epQueryMatch.groupValues[1]
            else -> null
        }

        if (numericQuery != null) {
            val rankedEpisodes = if (numericQuery.isEmpty()) {
                episodes.sortedByDescending { it.episodeNumber == currentEpisodeNumber }
            } else {
                episodes.mapNotNull { ep ->
                    val epStr = ep.episodeNumber.toString()
                    val rank = when {
                        epStr == numericQuery -> 0
                        epStr.startsWith(numericQuery) -> 1
                        epStr.contains(numericQuery) -> 2
                        else -> null
                    } ?: return@mapNotNull null
                    Triple(rank, ep.episodeNumber != currentEpisodeNumber, ep)
                }.sortedWith(compareBy({ it.first }, { it.second }, { it.third.episodeNumber }))
                    .map { it.third }
            }
            rankedEpisodes.take(MAX_SUGGESTIONS).forEach { ep ->
                results += episodeSuggestion(ep, isCurrent = ep.episodeNumber == currentEpisodeNumber)
            }
        } else {
            episodes.filter {
                it.title.contains(trimmed, ignoreCase = true) ||
                    "ep ${it.episodeNumber}".contains(trimmed, ignoreCase = true)
            }.take(MAX_SUGGESTIONS / 2).forEach { ep ->
                results += episodeSuggestion(ep, isCurrent = ep.episodeNumber == currentEpisodeNumber)
            }
        }

        val existingIds = results.map { it.id }.toHashSet()
        participants.filter { it.contains(trimmed, ignoreCase = true) }
            .take(MAX_SUGGESTIONS - results.size)
            .forEach { username ->
                val id = "user-$username"
                if (existingIds.add(id)) {
                    results += CommentMentionSuggestion(
                        id = id,
                        insertText = "@$username",
                        primaryLabel = "@$username",
                        secondaryLabel = "User",
                    )
                }
            }

        return results.take(MAX_SUGGESTIONS).toImmutableList()
    }

    private fun episodeSuggestion(
        ep: CommentEpisodeOption,
        isCurrent: Boolean,
    ): CommentMentionSuggestion = CommentMentionSuggestion(
        id = "ep-${ep.episodeNumber}",
        insertText = "@Ep ${ep.episodeNumber}",
        primaryLabel = "@Ep ${ep.episodeNumber}",
        secondaryLabel = if (isCurrent) {
            listOfNotNull("Current", ep.title.takeIf { it.isNotBlank() }).joinToString(" · ")
        } else {
            ep.title.takeIf { it.isNotBlank() }
        },
        isCurrentEpisode = isCurrent,
        isEpisode = true,
    )

    private fun collectParticipants(
        replyTargetUsername: String?,
        threads: List<CommentThreadUi>,
    ): List<String> {
        val names = LinkedHashSet<String>()
        replyTargetUsername?.takeIf { it.isNotBlank() }?.let(names::add)
        for (thread in threads) {
            if (!thread.comment.isDeleted) {
                names.add(thread.comment.resolvedUsername)
            }
            for (reply in thread.replies) {
                if (!reply.isDeleted) {
                    names.add(reply.resolvedUsername)
                }
            }
        }
        return names.toList()
    }
}
