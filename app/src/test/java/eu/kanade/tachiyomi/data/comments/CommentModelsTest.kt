package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.DantotsuCommentsPage
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
}
