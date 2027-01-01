package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.DantotsuAuthResponse
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.DantotsuCommentsPage
import eu.kanade.tachiyomi.data.comments.model.DantotsuPostCommentResponse
import eu.kanade.tachiyomi.data.comments.model.DantotsuUser
import eu.kanade.tachiyomi.data.comments.model.DantotsuUserResponse
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import tachiyomi.core.common.util.lang.withIOContext
import java.io.IOException
import java.util.concurrent.TimeUnit

class DantotsuUnauthorizedException(message: String) : IOException(message)

class DantotsuRateLimitException(val retryAfterSeconds: Int) :
    IOException("Rate limited by comment server. Retry in ${retryAfterSeconds}s.")

// ANZ -->
class DantotsuApiException(val statusCode: Int, message: String) : IOException(message) {
    val isNotFound: Boolean get() = statusCode == HTTP_NOT_FOUND
    val isForbidden: Boolean get() = statusCode == HTTP_FORBIDDEN

    companion object {
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
    }
}
// ANZ <--

class DantotsuCommentsApi(
    networkHelper: NetworkHelper,
    json: Json,
) {
    private val commentJson = Json(json) {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        isLenient = true
    }

    // ANZ -->
    private val client = networkHelper.client.newBuilder()
        .apply {
            interceptors().removeAll { it is CloudflareInterceptor }
        }
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    // ANZ <--

    private val throttleMutex = Mutex()

    @Volatile
    private var lastRequestAtMs: Long = 0L

    @Volatile
    private var rateLimitedUntilMs: Long = 0L

    suspend fun authenticate(anilistToken: String): DantotsuAuthResponse = withIOContext {
        val body = FormBody.Builder()
            .add("token", anilistToken)
            .build()
        val request = baseRequestBuilder("$BASE_URL/authenticate", authToken = null)
            .post(body)
            .build()
        val raw = executeWithGuards(request)
        commentJson.decodeFromString<DantotsuAuthResponse>(raw)
    }

    suspend fun getCurrentUser(authToken: String): DantotsuUser = withIOContext {
        val request = baseRequestBuilder("$BASE_URL/user", authToken = authToken)
            .get()
            .build()
        val raw = executeWithGuards(request)
        commentJson.decodeFromString<DantotsuUserResponse>(raw).user
    }

    suspend fun getComments(
        authToken: String,
        mediaId: Long,
        page: Int,
        tag: Int? = null,
        sort: CommentSort = CommentSort.NEWEST,
    ): DantotsuCommentsPage = withIOContext {
        val url = "$BASE_URL/comments/$mediaId/$page".toHttpUrl().newBuilder()
            .apply {
                if (tag != null) addQueryParameter("tag", tag.toString())
                addQueryParameter("sort", sort.apiValue)
            }
            .build()
        val request = baseRequestBuilder(url.toString(), authToken = authToken)
            .get()
            .build()
        val raw = executeWithGuards(request)
        commentJson.decodeFromString<DantotsuCommentsPage>(raw)
    }

    suspend fun getReplies(
        authToken: String,
        parentCommentId: Long,
        page: Int,
    ): DantotsuCommentsPage = withIOContext {
        val request = baseRequestBuilder("$BASE_URL/comments/parent/$parentCommentId/$page", authToken = authToken)
            .get()
            .build()
        val raw = executeWithGuards(request)
        commentJson.decodeFromString<DantotsuCommentsPage>(raw)
    }

    suspend fun postComment(
        authToken: String,
        userId: String,
        mediaId: Long,
        content: String,
        tag: Int? = null,
        parentCommentId: Long? = null,
    ): DantotsuComment? = withIOContext {
        val body = FormBody.Builder()
            .add("user_id", userId)
            .add("media_id", mediaId.toString())
            .add("content", content)
            .apply {
                if (tag != null) add("tag", tag.toString())
                if (parentCommentId != null) add("parent_comment_id", parentCommentId.toString())
            }
            .build()
        val request = baseRequestBuilder("$BASE_URL/comments", authToken = authToken)
            .post(body)
            .build()
        val raw = executeWithGuards(request)
        parsePostedComment(raw, commentJson)
    }

    suspend fun vote(
        authToken: String,
        commentId: Long,
        voteType: Int,
    ) = withIOContext {
        val request = baseRequestBuilder("$BASE_URL/comments/vote/$commentId/$voteType", authToken = authToken)
            .post(FormBody.Builder().build())
            .build()
        executeWithGuards(request)
    }

    suspend fun editComment(
        authToken: String,
        commentId: Long,
        content: String,
    ) = withIOContext {
        val body = FormBody.Builder()
            .add("content", content)
            .build()
        val request = baseRequestBuilder("$BASE_URL/comments/$commentId", authToken = authToken)
            .put(body)
            .build()
        executeWithGuards(request)
    }

    suspend fun deleteComment(
        authToken: String,
        commentId: Long,
    ) = withIOContext {
        val request = baseRequestBuilder("$BASE_URL/comments/$commentId", authToken = authToken)
            .delete()
            .build()
        executeWithGuards(request)
    }

    // ANZ -->
    suspend fun banUser(
        authToken: String,
        userId: String,
    ) = withIOContext {
        val url = BASE_URL.toHttpUrl().newBuilder()
            .addPathSegment("ban")
            .addPathSegment(userId.trim())
            .build()
        val request = baseRequestBuilder(url.toString(), authToken = authToken)
            .post(FormBody.Builder().build())
            .build()
        executeWithGuards(request)
    }
    // ANZ <--

    suspend fun reportComment(
        authToken: String,
        commentId: Long,
        username: String,
        mediaName: String,
        reporter: String,
        reportedId: String,
    ) = withIOContext {
        val body = FormBody.Builder()
            .add("username", username)
            .add("mediaName", mediaName)
            .add("reporter", reporter)
            .add("reportedId", reportedId)
            .build()
        val request = baseRequestBuilder("$BASE_URL/report/$commentId", authToken = authToken)
            .post(body)
            .build()
        executeWithGuards(request)
    }

    private fun baseRequestBuilder(url: String, authToken: String?): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("appauth", APP_AUTH_KEY)
            .apply {
                if (!authToken.isNullOrBlank()) {
                    // Dantotsu API expects raw token in Authorization header (no Bearer prefix)
                    header("Authorization", authToken)
                }
            }
    }

    private suspend fun executeWithGuards(request: Request): String {
        val now = System.currentTimeMillis()
        val blockedUntil = rateLimitedUntilMs
        if (now < blockedUntil) {
            val remainingSec = ((blockedUntil - now) / MILLIS_PER_SECOND).toInt().coerceAtLeast(1)
            throw DantotsuRateLimitException(remainingSec)
        }

        throttleMutex.withLock {
            val elapsed = System.currentTimeMillis() - lastRequestAtMs
            if (elapsed in 0 until MIN_REQUEST_GAP_MS) {
                delay(MIN_REQUEST_GAP_MS - elapsed)
            }
            lastRequestAtMs = System.currentTimeMillis()
        }

        val response: Response = client.newCall(request).execute()
        return response.use { res ->
            val responseBody = res.body.string()
            // ANZ -->
            when (res.code) {
                HTTP_UNAUTHORIZED -> throw DantotsuUnauthorizedException(
                    parseErrorMessage(res.code, responseBody, commentJson, fallback = "Unauthorized"),
                )
                HTTP_TOO_MANY_REQUESTS -> {
                    val retrySec = (res.header("Retry-After")?.toIntOrNull() ?: DEFAULT_RATE_LIMIT_SECONDS)
                        .coerceAtLeast(1)
                    rateLimitedUntilMs = System.currentTimeMillis() + retrySec * MILLIS_PER_SECOND
                    throw DantotsuRateLimitException(retrySec)
                }
                in HTTP_OK_START..HTTP_OK_END -> responseBody
                else -> throw DantotsuApiException(
                    statusCode = res.code,
                    message = parseErrorMessage(res.code, responseBody, commentJson),
                )
            }
            // ANZ <--
        }
    }

    companion object {
        private const val BASE_URL = "https://api.dantotsu.app"
        private const val APP_AUTH_KEY = "6*45Qp%W2RS@t38jkXoSKY588Ynj%n"
        private const val TIMEOUT_SECONDS = 25L
        private const val MIN_REQUEST_GAP_MS = 175L
        private const val DEFAULT_RATE_LIMIT_SECONDS = 30
        private const val MILLIS_PER_SECOND = 1000L
        private const val HTTP_OK_START = 200
        private const val HTTP_OK_END = 299
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_TOO_MANY_REQUESTS = 429

        // ANZ -->
        private const val MAX_PLAIN_ERROR_LENGTH = 240
        private val ERROR_MESSAGE_KEYS = listOf("message", "error", "msg", "detail")

        internal fun parseErrorMessage(
            statusCode: Int,
            responseBody: String,
            json: Json,
            fallback: String = "HTTP $statusCode",
        ): String {
            val trimmed = responseBody.trim()
            if (trimmed.isEmpty()) return fallback

            val jsonObject = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
            if (jsonObject != null) {
                for (key in ERROR_MESSAGE_KEYS) {
                    val element = jsonObject[key] ?: continue
                    val direct = (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
                    if (!direct.isNullOrBlank()) return direct
                    val nested = (element as? JsonObject)
                        ?.get("message")
                        ?.let { it as? JsonPrimitive }
                        ?.takeIf { it.isString }
                        ?.contentOrNull
                        ?.trim()
                    if (!nested.isNullOrBlank()) return nested
                }
                return fallback
            }

            if (trimmed.startsWith("{") || trimmed.startsWith("[") || trimmed.startsWith("<")) {
                return fallback
            }

            return trimmed.replace(Regex("\\s+"), " ").take(MAX_PLAIN_ERROR_LENGTH)
        }
        // ANZ <--

        // ANZ -->
        internal fun parsePostedComment(raw: String, json: Json): DantotsuComment? {
            runCatching {
                val parsed = json.decodeFromString<DantotsuPostCommentResponse>(raw)
                parsed.comment?.let { return it }
                val resolvedId = (parsed.commentId ?: parsed.id)?.takeIf { it > 0L }
                if (resolvedId != null && parsed.content != null) {
                    return DantotsuComment(
                        commentId = resolvedId,
                        userId = parsed.userId.orEmpty(),
                        mediaId = parsed.mediaId ?: 0L,
                        parentCommentId = parsed.parentCommentId,
                        content = parsed.content,
                        timestamp = parsed.timestamp.orEmpty(),
                        deleted = parsed.deleted,
                        tag = parsed.tag,
                    )
                }
            }
            return runCatching { json.decodeFromString<DantotsuComment>(raw) }.getOrNull()
        }
        // ANZ <--
    }
}
