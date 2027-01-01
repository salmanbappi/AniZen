package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.network.NetworkHelper
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// ANZ -->
class DantotsuCommentsApiTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        isLenient = true
    }

    @Test
    fun `parseErrorMessage extracts message and error from JSON and rejects HTML or raw JSON`() {
        assertEquals(
            "No comments found",
            DantotsuCommentsApi.parseErrorMessage(404, """{"message":"No comments found"}""", json),
        )
        assertEquals(
            "Invalid comment",
            DantotsuCommentsApi.parseErrorMessage(400, """{"error":"Invalid comment"}""", json),
        )
        assertEquals(
            "Preferred message",
            DantotsuCommentsApi.parseErrorMessage(
                400,
                """{"message":"Preferred message","error":"Fallback"}""",
                json,
            ),
        )
        assertEquals(
            "Nested detail",
            DantotsuCommentsApi.parseErrorMessage(500, """{"error":{"message":"Nested detail"}}""", json),
        )
        assertEquals(
            "HTTP 500",
            DantotsuCommentsApi.parseErrorMessage(500, """{"message":"   "}""", json),
        )
        assertEquals(
            "HTTP 502",
            DantotsuCommentsApi.parseErrorMessage(502, "<!DOCTYPE html><html><body>Bad Gateway</body></html>", json),
        )
        assertEquals(
            "Upstream busy",
            DantotsuCommentsApi.parseErrorMessage(503, "  Upstream   busy \n", json),
        )
    }

    @Test
    fun `executeWithGuards throws DantotsuApiException with isNotFound and clean message on 404`() = runTest {
        val api = createApiWithResponse(
            code = 404,
            body = """{"message":"No comments found"}""",
        )

        val err = runCatching {
            api.getComments(authToken = "tok", mediaId = 20L, page = 1)
        }.exceptionOrNull()

        assertTrue(err is DantotsuApiException)
        val apiErr = err as DantotsuApiException
        assertEquals(404, apiErr.statusCode)
        assertTrue(apiErr.isNotFound)
        assertFalse(apiErr.isForbidden)
        assertEquals("No comments found", apiErr.message)
    }

    @Test
    fun `executeWithGuards throws DantotsuApiException with isForbidden on 403 plain text`() = runTest {
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .body("Forbidden".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        val networkHelper = mockk<NetworkHelper> {
            every { client } returns fakeClient
        }
        val api = DantotsuCommentsApi(networkHelper, json)

        val err = runCatching {
            api.getComments(authToken = "expired", mediaId = 20L, page = 1)
        }.exceptionOrNull()

        assertTrue(err is DantotsuApiException)
        val apiErr = err as DantotsuApiException
        assertEquals(403, apiErr.statusCode)
        assertTrue(apiErr.isForbidden)
        assertFalse(apiErr.isNotFound)
        assertEquals("Forbidden", apiErr.message)
    }

    @Test
    fun `executeWithGuards parses JSON error on 500 and 401 without leaking raw JSON`() = runTest {
        val serverErrApi = createApiWithResponse(
            code = 500,
            body = """{"error":"Database offline"}""",
        )
        val err500 = runCatching {
            serverErrApi.getReplies(authToken = "tok", parentCommentId = 99L, page = 1)
        }.exceptionOrNull()
        assertTrue(err500 is DantotsuApiException)
        val apiErr500 = err500 as DantotsuApiException
        assertEquals(500, apiErr500.statusCode)
        assertFalse(apiErr500.isNotFound)
        assertEquals("Database offline", apiErr500.message)

        val authErrApi = createApiWithResponse(
            code = 401,
            body = """{"message":"Session expired"}""",
        )
        val err401 = runCatching {
            authErrApi.getCurrentUser(authToken = "bad")
        }.exceptionOrNull()
        assertTrue(err401 is DantotsuUnauthorizedException)
        assertEquals("Session expired", err401?.message)
    }

    @Test
    fun `executeWithGuards throws DantotsuRateLimitException on 429 and short-circuits subsequent call`() = runTest {
        var networkCalls = 0
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkCalls++
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .header("Retry-After", "12")
                    .body("""{"message":"Slow down"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val networkHelper = mockk<NetworkHelper> {
            every { client } returns fakeClient
        }
        val api = DantotsuCommentsApi(networkHelper, json)

        val first = runCatching { api.getComments("tok", 1L, 1) }.exceptionOrNull()
        assertTrue(first is DantotsuRateLimitException)
        assertEquals(12, (first as DantotsuRateLimitException).retryAfterSeconds)

        val second = runCatching { api.getComments("tok", 1L, 1) }.exceptionOrNull()
        assertTrue(second is DantotsuRateLimitException)
        assertEquals(1, networkCalls)
    }

    @Test
    fun `banUser sends POST to ban endpoint with trimmed userId and auth header`() = runTest {
        var capturedMethod: String? = null
        var capturedUrl: String? = null
        var capturedAuth: String? = null
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedMethod = req.method
                capturedUrl = req.url.toString()
                capturedAuth = req.header("Authorization")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"message":"User banned"}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val networkHelper = mockk<NetworkHelper> {
            every { client } returns fakeClient
        }
        val api = DantotsuCommentsApi(networkHelper, json)

        api.banUser(authToken = "mod-token", userId = " 123456 ")

        assertEquals("POST", capturedMethod)
        assertEquals("https://api.dantotsu.app/ban/123456", capturedUrl)
        assertEquals("mod-token", capturedAuth)
    }

    @Test
    fun `getCommentById preserves full comment fields and returns null on 404`() = runTest {
        val raw = """
            {
              "comment_id": 48210,
              "user_id": "123",
              "media_id": 16498,
              "content": "Peak episode",
              "username": "Eren",
              "upvotes": 12,
              "reply_count": 3
            }
        """.trimIndent()
        val api = createApiWithResponse(code = 200, body = raw)
        val comment = api.getCommentById(authToken = "tok", commentId = 48210L)
        assertEquals(48210L, comment?.commentId)
        assertEquals("Eren", comment?.username)
        assertEquals(12, comment?.upvotes)
        assertEquals(3, comment?.replyCount)

        val missingApi = createApiWithResponse(code = 404, body = """{"message":"Not found"}""")
        assertNull(missingApi.getCommentById(authToken = "tok", commentId = 999L))
    }

    @Test
    fun `getReplyNotifications parses array and wrapped object and returns empty on 404`() = runTest {
        val wrapped = """
            {
              "notifications": [
                {
                  "comment_id": 500,
                  "parent_comment_id": 400,
                  "media_id": 20,
                  "media_name": "Naruto",
                  "username": "Sasuke",
                  "content": "Nice take",
                  "timestamp": "2026-12-01T10:00:00.000Z",
                  "tag": 3
                }
              ]
            }
        """.trimIndent()
        val wrappedApi = createApiWithResponse(code = 200, body = wrapped)
        val parsedWrapped = wrappedApi.getReplyNotifications(authToken = "tok")
        assertEquals(1, parsedWrapped.size)
        assertEquals(500L, parsedWrapped.single().commentId)
        assertEquals(400L, parsedWrapped.single().parentCommentId)
        assertEquals("Naruto", parsedWrapped.single().mediaTitle)
        assertEquals("Sasuke", parsedWrapped.single().username)
        assertEquals(3, parsedWrapped.single().tag)

        val arrayBody = """[{"id": 601, "parentId": 501, "user": {"username": "Mikasa"}, "body": "Agreed"}]"""
        val arrayApi = createApiWithResponse(code = 200, body = arrayBody)
        val parsedArray = arrayApi.getReplyNotifications(authToken = "tok")
        assertEquals(1, parsedArray.size)
        assertEquals(601L, parsedArray.single().commentId)
        assertEquals(501L, parsedArray.single().parentCommentId)
        assertEquals("Mikasa", parsedArray.single().username)
        assertEquals("Agreed", parsedArray.single().content)

        val missingApi = createApiWithResponse(code = 404, body = """{"message":"None"}""")
        assertTrue(missingApi.getReplyNotifications(authToken = "tok").isEmpty())
    }

    private fun createApiWithResponse(code: Int, body: String): DantotsuCommentsApi {
        val fakeClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("HTTP $code")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val networkHelper = mockk<NetworkHelper> {
            every { client } returns fakeClient
        }
        return DantotsuCommentsApi(networkHelper, json)
    }
}
// ANZ <--
