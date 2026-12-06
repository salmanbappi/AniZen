package eu.kanade.tachiyomi.data.comments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.util.lang.withIOContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

class UnsupportedCommentImageException(message: String) : IOException(message)

/**
 * Clipboard / IME / gallery image & GIF uploader.
 * Uses a configured upload endpoint if set, otherwise falls back through isolated
 * anonymous hosts (Catbox -> ImgBB -> Pomf) so AniList credentials never leave the app.
 */
class CommentImageUploader(
    private val context: Context,
    networkHelper: NetworkHelper,
    private val json: Json,
    private val commentsPreferences: CommentsPreferences,
) {

    private data class PreparedPayload(
        val bytes: ByteArray,
        val mimeType: String,
        val fileName: String,
    )

    private val customClient = networkHelper.client

    private val anonymousClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SEC, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val imgbbClient: OkHttpClient by lazy {
        anonymousClient.newBuilder()
            .cookieJar(SessionCookies())
            .build()
    }

    private val fallbackHosts: List<suspend (PreparedPayload) -> Result<String>> = listOf(
        ::uploadToCatbox,
        ::uploadToImgbb,
        ::uploadToPomf,
    )
    private val hostBenchedUntil = LongArray(fallbackHosts.size)

    suspend fun uploadFromUri(uri: Uri): Result<String> = withIOContext {
        runCatching {
            val rawBytes = readBoundedBytes(uri)
            val mimeType = resolveMimeType(uri, rawBytes)
            if (mimeType !in SUPPORTED_MIME_TYPES) {
                throw UnsupportedCommentImageException(
                    "Only JPEG, PNG, WEBP, GIF, and HEIC images are supported.",
                )
            }

            val payload = preparePayload(
                rawBytes = rawBytes,
                mimeType = mimeType,
                originalName = resolveFileName(uri, mimeType),
            )

            val customEndpoint = commentsPreferences.imageUploadEndpoint().get().trim()
            if (customEndpoint.isNotBlank()) {
                return@runCatching uploadToCustomEndpoint(customEndpoint, payload)
            }

            uploadViaFallbackHosts(payload)
        }
    }

    private fun uploadToCustomEndpoint(endpoint: String, payload: PreparedPayload): String {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", payload.fileName, payload.bytes.toRequestBody(payload.mimeType.toMediaTypeOrNull()))
            .build()

        val authHeader = commentsPreferences.imageUploadAuthHeader().get().trim()
        val request = Request.Builder()
            .url(endpoint)
            .apply {
                if (authHeader.isNotBlank()) {
                    header("Authorization", authHeader)
                }
            }
            .post(body)
            .build()

        customClient.newCall(request).execute().use { response ->
            val responseBody = response.body.string().trim()
            if (!response.isSuccessful) {
                throw IOException("Image upload failed (${response.code})")
            }
            return extractCustomEndpointUrl(responseBody, json)
                ?: throw IOException("Upload succeeded without a valid HTTPS URL.")
        }
    }

    private fun uploadViaFallbackHosts(payload: PreparedPayload): String {
        val now = System.currentTimeMillis()
        val order = fallbackHosts.indices
            .filter { synchronized(hostBenchedUntil) { hostBenchedUntil[it] <= now } }
            .ifEmpty { fallbackHosts.indices.toList() }

        var lastError: Throwable? = null
        for (index in order) {
            val result = fallbackHosts[index].invoke(payload)
            synchronized(hostBenchedUntil) {
                hostBenchedUntil[index] = if (result.isSuccess) 0L else System.currentTimeMillis() + COOLDOWN_MS
            }
            result.onSuccess { return it }
            lastError = result.exceptionOrNull()
        }
        throw lastError ?: IOException("All image upload hosts failed.")
    }

    private fun uploadToCatbox(payload: PreparedPayload): Result<String> = runCatching {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("reqtype", "fileupload")
            .addFormDataPart("fileToUpload", payload.fileName, payload.bytes.toRequestBody(payload.mimeType.toMediaType()))
            .build()
        val request = Request.Builder()
            .url(CATBOX_UPLOAD_URL)
            .header("User-Agent", ANONYMOUS_USER_AGENT)
            .post(body)
            .build()

        anonymousClient.newCall(request).execute().use { res ->
            val text = res.body.string().trim()
            if (!res.isSuccessful) {
                throw IOException(
                    when (res.code) {
                        HTTP_TOO_MANY_REQUESTS -> "catbox.moe is rate limiting uploads."
                        in HTTP_SERVER_ERROR_MIN..HTTP_SERVER_ERROR_MAX -> "catbox.moe is unavailable (HTTP ${res.code})."
                        else -> readableProse(text) ?: "catbox.moe refused the upload (HTTP ${res.code})."
                    },
                )
            }
            extractCatboxUrl(text)
                ?: throw IOException(readableProse(text) ?: "catbox.moe returned no valid image URL.")
        }
    }

    private fun uploadToImgbb(payload: PreparedPayload): Result<String> = runCatching {
        val token = fetchImgbbAuthToken()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("source", payload.fileName, payload.bytes.toRequestBody(payload.mimeType.toMediaType()))
            .addFormDataPart("type", "file")
            .addFormDataPart("action", "upload")
            .addFormDataPart("name", payload.fileName)
            .addFormDataPart("timestamp", System.currentTimeMillis().toString())
            .apply { if (!token.isNullOrEmpty()) addFormDataPart("auth_token", token) }
            .build()
        val request = Request.Builder()
            .url(IMGBB_UPLOAD_URL)
            .header("User-Agent", ANONYMOUS_USER_AGENT)
            .header("Accept", "application/json")
            .header("Origin", IMGBB_ORIGIN)
            .header("Referer", "$IMGBB_ORIGIN/")
            .header("X-Requested-With", "XMLHttpRequest")
            .post(body)
            .build()

        imgbbClient.newCall(request).execute().use { res ->
            val text = res.body.string()
            if (!res.isSuccessful) {
                throw IOException(readableProse(text) ?: "imgbb.com refused the upload (HTTP ${res.code}).")
            }
            extractImgbbUrl(text, json)
                ?: throw IOException(extractImgbbError(text, json) ?: "imgbb.com did not return a valid URL.")
        }
    }

    private fun fetchImgbbAuthToken(): String? = runCatching {
        val pageReq = Request.Builder()
            .url("$IMGBB_ORIGIN/")
            .header("User-Agent", ANONYMOUS_USER_AGENT)
            .get()
            .build()
        imgbbClient.newCall(pageReq).execute().use { res ->
            if (!res.isSuccessful) return@use null
            extractImgbbToken(res.body.string())
        }
    }.getOrNull()

    private fun uploadToPomf(payload: PreparedPayload): Result<String> = runCatching {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("files[]", payload.fileName, payload.bytes.toRequestBody(payload.mimeType.toMediaType()))
            .build()
        val request = Request.Builder()
            .url(POMF_UPLOAD_URL)
            .header("User-Agent", ANONYMOUS_USER_AGENT)
            .post(body)
            .build()

        anonymousClient.newCall(request).execute().use { res ->
            val text = res.body.string()
            if (!res.isSuccessful) {
                throw IOException(readableProse(text) ?: "pomf.lain.la refused the upload (HTTP ${res.code}).")
            }
            extractPomfUrl(text, json)
                ?: throw IOException(readableProse(text) ?: "pomf.lain.la did not return a valid URL.")
        }
    }

    private fun resolveMimeType(uri: Uri, bytes: ByteArray): String {
        sniffMimeType(bytes)?.let { return it }
        val resolved = context.contentResolver.getType(uri)?.lowercase().orEmpty()
        if (resolved.isNotBlank() && resolved != "application/octet-stream") return resolved
        val lowerPath = uri.toString().lowercase()
        return when {
            lowerPath.endsWith(".gif") -> MIME_GIF
            lowerPath.endsWith(".png") -> MIME_PNG
            lowerPath.endsWith(".webp") -> MIME_WEBP
            lowerPath.endsWith(".heic") -> MIME_HEIC
            lowerPath.endsWith(".heif") -> MIME_HEIF
            else -> MIME_JPEG
        }
    }

    private fun resolveFileName(uri: Uri, mimeType: String): String {
        val ext = when (mimeType) {
            MIME_GIF -> "gif"
            MIME_PNG -> "png"
            MIME_WEBP -> "webp"
            MIME_HEIC, MIME_HEIF -> "jpg"
            else -> "jpg"
        }
        val cursorName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()

        val base = cursorName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
            ?: "comment_${System.currentTimeMillis()}"
        return "$base.$ext"
    }

    private fun readBoundedBytes(uri: Uri): ByteArray {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to read image from clipboard or picker.")
        return stream.use { input ->
            val buffer = ByteArray(STREAM_BUFFER_SIZE)
            val output = ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                total += read
                if (total > MAX_IMAGE_BYTES) {
                    throw UnsupportedCommentImageException("Image exceeds ${MAX_IMAGE_MB}MB limit.")
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }

    private fun preparePayload(
        rawBytes: ByteArray,
        mimeType: String,
        originalName: String,
    ): PreparedPayload {
        // Preserve animated GIF and WEBP frames untouched
        if (mimeType == MIME_GIF || mimeType == MIME_WEBP) {
            return PreparedPayload(rawBytes, mimeType, originalName)
        }

        if (mimeType == MIME_HEIC || mimeType == MIME_HEIF) {
            return convertToJpeg(rawBytes, originalName)
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val longestSide = max(bounds.outWidth, bounds.outHeight)
        if (longestSide <= MAX_STATIC_DIMENSION_PX || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return PreparedPayload(rawBytes, mimeType, originalName)
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(longestSide, MAX_STATIC_DIMENSION_PX)
        }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions)
            ?: return PreparedPayload(rawBytes, mimeType, originalName)

        val scaled = scaleBitmapDown(decoded, MAX_STATIC_DIMENSION_PX)
        val out = ByteArrayOutputStream()
        val (format, outMime) = if (mimeType == MIME_PNG) {
            Bitmap.CompressFormat.PNG to MIME_PNG
        } else {
            Bitmap.CompressFormat.JPEG to MIME_JPEG
        }
        scaled.compress(format, JPEG_QUALITY, out)
        scaled.recycle()
        return PreparedPayload(out.toByteArray(), outMime, originalName)
    }

    private fun convertToJpeg(rawBytes: ByteArray, fileName: String): PreparedPayload {
        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(rawBytes))
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
        } ?: throw UnsupportedCommentImageException("Could not decode HEIC/HEIF image.")

        val scaled = scaleBitmapDown(decoded, MAX_STATIC_DIMENSION_PX)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        scaled.recycle()
        return PreparedPayload(out.toByteArray(), MIME_JPEG, fileName)
    }

    private class SessionCookies : CookieJar {
        private val byHost = mutableMapOf<String, List<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            synchronized(byHost) {
                val now = System.currentTimeMillis()
                byHost[url.host] = (cookies + byHost[url.host].orEmpty())
                    .distinctBy { it.name }
                    .filter { it.expiresAt > now }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            synchronized(byHost) { byHost[url.host].orEmpty().filter { it.matches(url) } }
    }

    companion object {
        private const val MIME_JPEG = "image/jpeg"
        private const val MIME_PNG = "image/png"
        private const val MIME_WEBP = "image/webp"
        private const val MIME_GIF = "image/gif"
        private const val MIME_HEIC = "image/heic"
        private const val MIME_HEIF = "image/heif"
        private val SUPPORTED_MIME_TYPES = setOf(
            MIME_JPEG,
            MIME_PNG,
            MIME_WEBP,
            MIME_GIF,
            MIME_HEIC,
            MIME_HEIF,
        )

        private const val MAX_IMAGE_MB = 15L
        private const val MAX_IMAGE_BYTES = MAX_IMAGE_MB * 1024L * 1024L
        private const val MAX_STATIC_DIMENSION_PX = 1600
        private const val JPEG_QUALITY = 88
        private const val STREAM_BUFFER_SIZE = 8192
        private const val MAX_REASON_CHARS = 160
        private const val COOLDOWN_MS = 10L * 60L * 1000L

        private const val CONNECT_TIMEOUT_SEC = 15L
        private const val WRITE_TIMEOUT_SEC = 90L
        private const val READ_TIMEOUT_SEC = 30L
        private const val CALL_TIMEOUT_SEC = 120L

        private const val HTTP_OK = 200
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val HTTP_SERVER_ERROR_MIN = 500
        private const val HTTP_SERVER_ERROR_MAX = 599

        private const val ANONYMOUS_USER_AGENT = "AniZen (Android; comment media upload)"
        private const val CATBOX_UPLOAD_URL = "https://catbox.moe/user/api.php"
        private const val IMGBB_ORIGIN = "https://imgbb.com"
        private const val IMGBB_UPLOAD_URL = "$IMGBB_ORIGIN/json"
        private const val POMF_UPLOAD_URL = "https://pomf.lain.la/upload.php"

        private val IMGBB_TOKEN_REGEX = Regex("""auth_token\s*=\s*"([0-9a-fA-F]+)"""")
        private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        private val HEIC_BRANDS = setOf("heic", "heix", "hevc", "hevx")
        private val HEIF_BRANDS = setOf("mif1", "msf1", "heif")
        private const val GIF_HEADER_LEN = 6
        private const val ISOBMFF_MIN_LEN = 12
        private const val FTYP_OFFSET = 4
        private const val BRAND_OFFSET = 8
        private const val TAG_LEN = 4

        private fun computeSampleSize(longestSide: Int, targetMax: Int): Int {
            var sample = 1
            while (longestSide / (sample * 2) >= targetMax) {
                sample *= 2
            }
            return sample
        }

        private fun scaleBitmapDown(bitmap: Bitmap, targetMax: Int): Bitmap {
            val longest = max(bitmap.width, bitmap.height)
            if (longest <= targetMax) return bitmap
            val scale = targetMax.toFloat() / longest
            val targetW = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        }

        private fun readableProse(text: String): String? {
            val trimmed = text.trim()
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) return null
            val line = trimmed.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
            if (line.isEmpty() || line.startsWith("<")) return null
            return if (line.length <= MAX_REASON_CHARS) line else line.take(MAX_REASON_CHARS) + "…"
        }

        private fun hasPrefix(bytes: ByteArray, prefix: ByteArray): Boolean {
            if (bytes.size < prefix.size) return false
            for (i in prefix.indices) {
                if (bytes[i] != prefix[i]) return false
            }
            return true
        }

        internal fun sniffMimeType(bytes: ByteArray): String? {
            if (hasPrefix(bytes, JPEG_MAGIC)) return MIME_JPEG
            if (hasPrefix(bytes, PNG_MAGIC)) return MIME_PNG
            if (bytes.size >= GIF_HEADER_LEN) {
                val header6 = String(bytes, 0, GIF_HEADER_LEN, Charsets.US_ASCII)
                if (header6 == "GIF87a" || header6 == "GIF89a") return MIME_GIF
            }
            if (bytes.size >= ISOBMFF_MIN_LEN) {
                val riff = String(bytes, 0, TAG_LEN, Charsets.US_ASCII)
                val webp = String(bytes, BRAND_OFFSET, TAG_LEN, Charsets.US_ASCII)
                if (riff == "RIFF" && webp == "WEBP") return MIME_WEBP

                val ftyp = String(bytes, FTYP_OFFSET, TAG_LEN, Charsets.US_ASCII)
                if (ftyp == "ftyp") {
                    val brand = String(bytes, BRAND_OFFSET, TAG_LEN, Charsets.US_ASCII)
                    if (brand in HEIC_BRANDS) return MIME_HEIC
                    if (brand in HEIF_BRANDS) return MIME_HEIF
                }
            }
            return null
        }

        internal fun isHttpsUrl(text: String, exactHost: String? = null): Boolean {
            if (text.any { it.isWhitespace() }) return false
            val url = text.toHttpUrlOrNull() ?: return false
            if (url.scheme != "https") return false
            if (exactHost != null && !url.host.equals(exactHost, ignoreCase = true)) return false
            return url.pathSegments.any { it.isNotBlank() }
        }

        internal fun extractCustomEndpointUrl(body: String, json: Json): String? {
            val firstLine = body.lineSequence().firstOrNull()?.trim().orEmpty()
            if (firstLine.startsWith("https://") || firstLine.startsWith("http://")) {
                return firstLine
            }
            return runCatching {
                val root = json.parseToJsonElement(body).jsonObject
                root["url"]?.jsonPrimitive?.contentOrNull
                    ?: root["link"]?.jsonPrimitive?.contentOrNull
                    ?: root["data"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
            }.getOrNull()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        }

        internal fun extractCatboxUrl(body: String): String? {
            val trimmed = body.trim()
            return trimmed.takeIf { isHttpsUrl(it, exactHost = "files.catbox.moe") }
        }

        internal fun extractImgbbToken(html: String): String? =
            IMGBB_TOKEN_REGEX.find(html)?.groupValues?.get(1)

        internal fun extractImgbbUrl(body: String, json: Json): String? = runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            if (root["status_code"]?.jsonPrimitive?.intOrNull != HTTP_OK) return@runCatching null
            val url = root["image"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
            url.takeIf { isHttpsUrl(it, exactHost = "i.ibb.co") }
        }.getOrNull()

        internal fun extractImgbbError(body: String, json: Json): String? = runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: root["status_txt"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: readableProse(body)

        internal fun extractPomfUrl(body: String, json: Json): String? = runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            val url = root["files"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull.orEmpty()
            url.takeIf { isHttpsUrl(it) }
        }.getOrNull()
    }
}
