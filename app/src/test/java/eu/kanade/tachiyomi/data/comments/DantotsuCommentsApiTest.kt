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
