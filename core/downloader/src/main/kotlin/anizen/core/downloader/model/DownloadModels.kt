// ANZ -->
package anizen.core.downloader.model

import kotlinx.serialization.Serializable
import okhttp3.Headers
import java.io.File

/**
 * Generic download request accepted by [anizen.core.downloader.DownloadEngine] for
 * episode streams, extension APKs, and app self-updates.
 */
data class DownloadRequest(
    val id: String,
    val url: String,
    val destinationFile: File,
    val headers: Headers = Headers.headersOf(),
    val maxConnections: Int = DEFAULT_MAX_CONNECTIONS,
    val maxRetries: Int = DEFAULT_MAX_RETRIES,
    val allowMultiPart: Boolean = true,
    val expectedSize: Long = -1L,
) {
    companion object {
        const val DEFAULT_MAX_CONNECTIONS = 4
        const val DEFAULT_MAX_RETRIES = 6
    }
}

enum class DownloadState {
    PROBING,
    DOWNLOADING,
    COMPLETED,
    FAILED,
}

data class DownloadProgress(
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val speedBps: Long,
    val activeThreads: Int,
    val state: DownloadState,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

@Serializable
data class ChunkState(
    val index: Int,
    val start: Long,
    val end: Long,
    val finished: Long = 0L,
) {
    val totalLength: Long
        get() = (end - start + 1L).coerceAtLeast(0L)

    val remaining: Long
        get() = (totalLength - finished).coerceAtLeast(0L)

    val nextOffset: Long
        get() = start + finished

    val isComplete: Boolean
        get() = finished >= totalLength
}

@Serializable
data class ChunkManifest(
    val url: String,
    val totalBytes: Long,
    val eTag: String? = null,
    val chunks: List<ChunkState>,
)

data class ProbeResult(
    val supportsRange: Boolean,
    val contentLength: Long,
    val eTag: String?,
    val lastModified: String?,
    val contentType: String?,
    val finalUrl: String,
)
// ANZ <--
