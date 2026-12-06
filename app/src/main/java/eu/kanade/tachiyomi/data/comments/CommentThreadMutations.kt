package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.CommentAttachment
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

internal object CommentThreadMutations {

    private val EP_TAG_REGEX = Regex("""(?i)@(?:ep|episode)\s*(\d+)\b""")

    fun findComment(threads: List<CommentThreadUi>, id: Long): DantotsuComment? {
        for (thread in threads) {
            if (thread.comment.commentId == id) return thread.comment
            thread.replies.firstOrNull { it.commentId == id }?.let { return it }
        }
        return null
    }

    fun applyVote(
        threads: ImmutableList<CommentThreadUi>,
        targetId: Long,
        prevVote: Int,
        newVote: Int,
    ): ImmutableList<CommentThreadUi> = threads.map { thread ->
        val updatedParent = if (thread.comment.commentId == targetId) {
            adjustVoteCounts(thread.comment, prevVote, newVote)
        } else {
            thread.comment
        }
        val updatedReplies = thread.replies.map { reply ->
            if (reply.commentId == targetId) adjustVoteCounts(reply, prevVote, newVote) else reply
        }.toImmutableList()
        thread.copy(comment = updatedParent, replies = updatedReplies)
    }.toImmutableList()

    private fun adjustVoteCounts(comment: DantotsuComment, prevVote: Int, newVote: Int): DantotsuComment {
        val upDelta = (if (newVote == DantotsuComment.VOTE_UP) 1 else 0) -
            (if (prevVote == DantotsuComment.VOTE_UP) 1 else 0)
        val downDelta = (if (newVote == DantotsuComment.VOTE_DOWN) 1 else 0) -
            (if (prevVote == DantotsuComment.VOTE_DOWN) 1 else 0)
        return comment.copy(
            upvotes = (comment.upvotes + upDelta).coerceAtLeast(0),
            downvotes = (comment.downvotes + downDelta).coerceAtLeast(0),
            userVoteType = newVote,
        )
    }

    fun updateContent(
        threads: ImmutableList<CommentThreadUi>,
        targetId: Long,
        newContent: String,
    ): ImmutableList<CommentThreadUi> = threads.map { thread ->
        thread.copy(
            comment = if (thread.comment.commentId == targetId) {
                thread.comment.copy(content = newContent)
            } else {
                thread.comment
            },
            replies = thread.replies.map { reply ->
                if (reply.commentId == targetId) reply.copy(content = newContent) else reply
            }.toImmutableList(),
        )
    }.toImmutableList()

    fun markDeleted(
        threads: ImmutableList<CommentThreadUi>,
        targetId: Long,
    ): ImmutableList<CommentThreadUi> = threads.map { thread ->
        thread.copy(
            comment = if (thread.comment.commentId == targetId) {
                thread.comment.copy(deleted = 1, content = DantotsuComment.DELETED_PLACEHOLDER)
            } else {
                thread.comment
            },
            replies = thread.replies.map { reply ->
                if (reply.commentId == targetId) {
                    reply.copy(deleted = 1, content = DantotsuComment.DELETED_PLACEHOLDER)
                } else {
                    reply
                }
            }.toImmutableList(),
        )
    }.toImmutableList()

    fun sortClientSide(list: List<DantotsuComment>, sort: CommentSort): List<DantotsuComment> = when (sort) {
        CommentSort.TOP -> list.sortedByDescending { it.upvotes - it.downvotes }
        CommentSort.LOWEST_RATED -> list.sortedBy { it.upvotes - it.downvotes }
        CommentSort.NEWEST -> list.sortedByDescending { it.timestamp }
        CommentSort.OLDEST -> list.sortedBy { it.timestamp }
    }

    fun buildFinalContent(rawText: String, attachments: List<CommentAttachment>): String {
        val text = rawText.trim()
        val imageLines = attachments.mapNotNull { att ->
            att.uploadedUrl?.let { url -> "![${att.markdownAlt}]($url)" }
        }
        return when {
            text.isNotEmpty() && imageLines.isNotEmpty() -> "$text\n\n${imageLines.joinToString("\n")}"
            imageLines.isNotEmpty() -> imageLines.joinToString("\n")
            else -> text
        }
    }

    fun extractEpisodeTag(content: String): Int? {
        return EP_TAG_REGEX.find(content)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun appendReply(
        threads: ImmutableList<CommentThreadUi>,
        parentId: Long,
        reply: DantotsuComment,
    ): ImmutableList<CommentThreadUi> = threads.map { thread ->
        if (thread.comment.commentId == parentId) {
            val updatedReplies = (thread.replies + reply).distinctBy { it.commentId }.toImmutableList()
            thread.copy(
                comment = thread.comment.copy(replyCount = thread.comment.replyCount + 1),
                replies = updatedReplies,
                repliesExpanded = true,
            )
        } else {
            thread
        }
    }.toImmutableList()

    // ANZ -->
    fun replaceOptimisticComment(
        threads: ImmutableList<CommentThreadUi>,
        tempId: Long,
        confirmed: DantotsuComment,
    ): ImmutableList<CommentThreadUi> = threads.map { thread ->
        when {
            thread.comment.commentId == tempId -> thread.copy(comment = confirmed)
            thread.replies.any { it.commentId == tempId } -> thread.copy(
                replies = thread.replies
                    .map { reply -> if (reply.commentId == tempId) confirmed else reply }
                    .distinctBy { it.commentId }
                    .toImmutableList(),
            )
            else -> thread
        }
    }.toImmutableList()

    fun removeOptimisticComment(
        threads: ImmutableList<CommentThreadUi>,
        tempId: Long,
    ): ImmutableList<CommentThreadUi> = threads.mapNotNull { thread ->
        when {
            thread.comment.commentId == tempId -> null
            thread.replies.any { it.commentId == tempId } -> {
                val updatedReplies = thread.replies.filterNot { it.commentId == tempId }.toImmutableList()
                val updatedReplyCount = (thread.comment.replyCount - 1).coerceAtLeast(0)
                thread.copy(
                    comment = thread.comment.copy(replyCount = updatedReplyCount),
                    replies = updatedReplies,
                    repliesExpanded = if (updatedReplies.isEmpty()) false else thread.repliesExpanded,
                )
            }
            else -> thread
        }
    }.toImmutableList()
    // ANZ <--
}
