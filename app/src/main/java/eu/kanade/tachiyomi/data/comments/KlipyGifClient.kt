package eu.kanade.tachiyomi.data.comments

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.core.common.util.lang.withIOContext
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

@Immutable
data class KlipyGifItem(
    val id: String,
    val url: String,
    val previewUrl: String = url,
    val width: Int = 220,
    val height: Int = 220,
)

/**
 * Lightweight Klipy GIF catalog client matching Dantotsu's GIF picker endpoint.
 * Uses an isolated OkHttpClient so AniList tokens or cookies are never transmitted.
 */
class KlipyGifClient(
    private val json: Json,
) {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SEC, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    suspend fun loadGifs(query: String): Result<List<KlipyGifItem>> = withIOContext {
        runCatching {
            val trimmed = query.trim()
            val url = if (trimmed.isEmpty()) {
                "$BASE_URL/v2/featured?key=$API_KEY&media_filter=tinygif&limit=$DEFAULT_LIMIT&contentfilter=high"
            } else {
                val encoded = URLEncoder.encode(trimmed, "UTF-8")
                "$BASE_URL/v2/search?key=$API_KEY&q=$encoded&media_filter=tinygif&limit=$DEFAULT_LIMIT&contentfilter=high"
            }
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                val body = response.body.string()
                if (!response.isSuccessful) {
                    throw IOException("GIF lookup failed (HTTP ${response.code}).")
                }
                parseResponse(body, json)
            }
        }
    }

    companion object {
        private const val BASE_URL = "https://api.klipy.com"
        private const val API_KEY = "29Hflu9yLfJoQy9uVbrSg5pPkaGgIr7CDDpx0bCtVxQFBTnNWXb4moqYsR70Yzzv"
        private const val DEFAULT_LIMIT = 24
        private const val TIMEOUT_SEC = 15L
        private const val DEFAULT_DIM = 220

        internal fun parseResponse(body: String, json: Json): List<KlipyGifItem> = runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val results = root["results"]?.jsonArray ?: return@runCatching emptyList()
            results.mapIndexedNotNull { index, element ->
                val obj = element.jsonObject
                val tinygif = obj["media_formats"]?.jsonObject?.get("tinygif")?.jsonObject
                val gifUrl = tinygif?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: obj["url"]?.jsonPrimitive?.contentOrNull
                val validUrl = gifUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                    ?: return@mapIndexedNotNull null
                val preview = tinygif?.get("preview")?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                    ?: validUrl
                val dims = tinygif?.get("dims")?.jsonArray
                val width = dims?.getOrNull(0)?.jsonPrimitive?.intOrNull?.takeIf { it > 0 } ?: DEFAULT_DIM
                val height = dims?.getOrNull(1)?.jsonPrimitive?.intOrNull?.takeIf { it > 0 } ?: DEFAULT_DIM
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: "${index}_$validUrl"
                KlipyGifItem(
                    id = id,
                    url = validUrl,
                    previewUrl = preview,
                    width = width,
                    height = height,
                )
            }
        }.getOrDefault(emptyList())
    }
}
