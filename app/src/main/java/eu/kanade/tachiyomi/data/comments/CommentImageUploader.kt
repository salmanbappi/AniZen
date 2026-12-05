package eu.kanade.tachiyomi.data.comments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.util.lang.withIOContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

class ImageHostNotConfiguredException :
    IOException("Image upload endpoint is not configured yet.")

class UnsupportedCommentImageException(message: String) : IOException(message)

/**
 * Lightweight clipboard / IME / gallery image uploader.
 * Strictly supports standard web formats (JPEG, PNG, WEBP, GIF) without heavy decoder bloat.
 */
class CommentImageUploader(
    private val context: Context,
    networkHelper: NetworkHelper,
    private val json: Json,
    private val commentsPreferences: CommentsPreferences,
) {

    private val client = networkHelper.client

    suspend fun uploadFromUri(uri: Uri): Result<String> = withIOContext {
        runCatching {
            val endpoint = commentsPreferences.imageUploadEndpoint().get().trim()
            if (endpoint.isBlank()) {
                throw ImageHostNotConfiguredException()
            }

            val mimeType = resolveMimeType(uri)
            if (mimeType !in SUPPORTED_MIME_TYPES) {
                throw UnsupportedCommentImageException("Only JPEG, PNG, WEBP, and GIF images are supported.")
            }

            val rawBytes = readBoundedBytes(uri)
            val (payloadBytes, finalMime, fileName) = prepareLightweightPayload(
                rawBytes = rawBytes,
                mimeType = mimeType,
                originalName = resolveFileName(uri, mimeType),
            )

            val mediaType = finalMime.toMediaTypeOrNull()
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", fileName, payloadBytes.toRequestBody(mediaType))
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

            client.newCall(request).execute().use { response ->
                val responseBody = response.body.string().trim()
                if (!response.isSuccessful) {
                    throw IOException("Image upload failed (${response.code})")
                }
                extractUploadedUrl(responseBody)
                    ?: throw IOException("Upload succeeded without a valid HTTPS URL.")
            }
        }
    }

    private fun resolveMimeType(uri: Uri): String {
        val resolved = context.contentResolver.getType(uri)?.lowercase().orEmpty()
        if (resolved.isNotBlank()) return resolved
        val lowerPath = uri.toString().lowercase()
        return when {
            lowerPath.endsWith(".gif") -> MIME_GIF
            lowerPath.endsWith(".png") -> MIME_PNG
            lowerPath.endsWith(".webp") -> MIME_WEBP
            else -> MIME_JPEG
        }
    }

    private fun resolveFileName(uri: Uri, mimeType: String): String {
        val fallbackExt = when (mimeType) {
            MIME_GIF -> "gif"
            MIME_PNG -> "png"
            MIME_WEBP -> "webp"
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

        return cursorName?.takeIf { it.isNotBlank() }
            ?: "comment_${System.currentTimeMillis()}.$fallbackExt"
    }

    private fun readBoundedBytes(uri: Uri): ByteArray {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Unable to read image from clipboard or picker.")
        return stream.use { input ->
            val buffer = ByteArray(STREAM_BUFFER_SIZE)
            val output = ByteArrayOutputStream()
            var total = 0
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

    private fun prepareLightweightPayload(
        rawBytes: ByteArray,
        mimeType: String,
        originalName: String,
    ): Triple<ByteArray, String, String> {
        // Keep animated GIF/WEBP untouched so animation frames are preserved
        if (mimeType == MIME_GIF || mimeType == MIME_WEBP) {
            return Triple(rawBytes, mimeType, originalName)
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val longestSide = max(bounds.outWidth, bounds.outHeight)
        if (longestSide <= MAX_STATIC_DIMENSION_PX || bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return Triple(rawBytes, mimeType, originalName)
        }

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(longestSide, MAX_STATIC_DIMENSION_PX)
        }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions)
            ?: return Triple(rawBytes, mimeType, originalName)

        val scale = MAX_STATIC_DIMENSION_PX.toFloat() / max(decoded.width, decoded.height)
        val scaled = if (scale < 1f) {
            val targetW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val out = ByteArrayOutputStream()
        val (format, outMime) = if (mimeType == MIME_PNG) {
            Bitmap.CompressFormat.PNG to MIME_PNG
        } else {
            Bitmap.CompressFormat.JPEG to MIME_JPEG
        }
        scaled.compress(format, JPEG_QUALITY, out)
        scaled.recycle()
        return Triple(out.toByteArray(), outMime, originalName)
    }

    private fun extractUploadedUrl(body: String): String? {
        if (body.startsWith("https://") || body.startsWith("http://")) {
            return body.lineSequence().firstOrNull()?.trim()
        }
        return runCatching {
            val root = json.parseToJsonElement(body).jsonObject
            root["url"]?.jsonPrimitive?.contentOrNull
                ?: root["link"]?.jsonPrimitive?.contentOrNull
                ?: root["data"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }

    companion object {
        private const val MIME_JPEG = "image/jpeg"
        private const val MIME_PNG = "image/png"
        private const val MIME_WEBP = "image/webp"
        private const val MIME_GIF = "image/gif"
        private val SUPPORTED_MIME_TYPES = setOf(MIME_JPEG, MIME_PNG, MIME_WEBP, MIME_GIF)

        private const val MAX_IMAGE_MB = 8
        private const val MAX_IMAGE_BYTES = MAX_IMAGE_MB * 1024 * 1024
        private const val MAX_STATIC_DIMENSION_PX = 1600
        private const val JPEG_QUALITY = 88
        private const val STREAM_BUFFER_SIZE = 8192

        private fun computeSampleSize(longestSide: Int, targetMax: Int): Int {
            var sample = 1
            while (longestSide / (sample * 2) >= targetMax) {
                sample *= 2
            }
            return sample
        }
    }
}
