package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.CommentFilterState
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.CommentThreadUi
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.DantotsuCommentsPage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CommentModelsTest {
    private val commentJson = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        isLenient = true
    }

    @Test
    fun `decodes live Dantotsu comments payload with null and boolean flags`() {
        val payload = """
            {
              "comments": [
                {
                  "comment_id": 48210,
                  "user_id": "123456",
                  "media_id": 16498,
                  "parent_comment_id": null,
                  "content": "Peak episode",
                  "timestamp": "2026-07-04T16:21:42.000Z",
                  "deleted": null,
                  "tag": null,
                  "upvotes": 3,
                  "downvotes": null,
                  "user_vote_type": null,
                  "username": "Eren",
                  "profile_picture_url": null,
                  "is_mod": null,
                  "is_admin": true,
                  "reply_count": null,
                  "total_votes": null
                }
              ],
              "totalPages": null
            }
        """.trimIndent()

        val page = commentJson.decodeFromString<DantotsuCommentsPage>(payload)
        assertEquals(1, page.comments.size)
        val comment = page.comments.first()
        assertEquals(0, comment.deleted)
        assertFalse(comment.isDeleted)
        assertEquals(3, comment.upvotes)
        assertEquals(0, comment.downvotes)
        assertEquals(0, comment.isMod)
        assertTrue(comment.admin)
        assertEquals(1, page.totalPages)
    }

    @Test
    fun `parsePostedComment decodes Dantotsu ReturnedComment shape using id field`() {
        val raw = """
            {
              "id": 99421,
              "comment_id": null,
              "user_id": "123456",
              "media_id": 20,
              "parent_comment_id": null,
              "content": "Instant comment!",
              "timestamp": "2026-12-06T05:30:00.000Z",
              "deleted": 0,
              "tag": 12
            }
        """.trimIndent()

        val parsed = DantotsuCommentsApi.parsePostedComment(raw, commentJson)
        assertNotNull(parsed)
        assertEquals(99421L, parsed?.commentId)
        assertEquals("Instant comment!", parsed?.content)
        assertEquals(12, parsed?.tag)
    }

    @Test
    fun `default filter sort is NEWEST and optimistic mutations replace and remove cleanly`() {
        val defaultFilter = CommentFilterState()
        assertEquals(CommentSort.NEWEST, defaultFilter.sort)
        assertTrue(defaultFilter.isDefault)

        val temp = DantotsuComment(commentId = -1L, content = "Sending")
        val confirmed = DantotsuComment(commentId = 555L, content = "Sending")
        val initial = persistentListOf(CommentThreadUi(comment = temp))

        val replaced = CommentThreadMutations.replaceOptimisticComment(initial, -1L, confirmed)
        assertEquals(555L, replaced.single().comment.commentId)

        val removed = CommentThreadMutations.removeOptimisticComment(initial, -1L)
        assertTrue(removed.isEmpty())
    }

    // ANZ -->
    @Test
    fun `CommentThreadUi hasMoreReplies respects repliesExhausted even when replyCount is stale`() {
        val thread = CommentThreadUi(
            comment = DantotsuComment(commentId = 1L, replyCount = 4),
            replies = persistentListOf(DantotsuComment(commentId = 2L, parentCommentId = 1L)),
            repliesExpanded = true,
            repliesPage = 1,
            repliesTotalPages = 1,
            repliesExhausted = false,
        )
        assertTrue(thread.hasMoreReplies)

        val exhausted = thread.copy(repliesExhausted = true)
        assertFalse(exhausted.hasMoreReplies)
    }
    // ANZ <--
}
