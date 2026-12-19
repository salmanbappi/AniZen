// ANZ -->
package anizen.core.downloader

import android.content.Context
import anizen.core.downloader.model.DownloadProgress
import anizen.core.downloader.model.DownloadRequest
import anizen.core.downloader.model.DownloadState
import anizen.core.downloader.orchestrator.DashDownloadPipeline
import anizen.core.downloader.orchestrator.HlsDownloadPipeline
import anizen.core.downloader.orchestrator.HostConcurrencyController
import anizen.core.downloader.orchestrator.HttpProbe
import anizen.core.downloader.policy.ChunkStore
import anizen.core.downloader.policy.DomainPolicyStore
import anizen.core.downloader.policy.DownloadDatabase
import anizen.core.downloader.worker.MultiPartHttpWorker
import anizen.core.downloader.worker.SegmentWorker
import anizen.core.downloader.worker.SingleStreamWorker
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Unified 1DM-inspired download engine shared across episode transfers (Direct, HLS, DASH),
 * extension APK installs, and app self-updates.
 */
class DownloadEngine(
    private val client: OkHttpClient,
    context: Context? = null,
    val concurrencyController: HostConcurrencyController = HostConcurrencyController(),
    val domainPolicyStore: DomainPolicyStore = DomainPolicyStore(),
    private val chunkStore: ChunkStore = ChunkStore(context?.let { DownloadDatabase(it) }),
) {
    private val probe = HttpProbe(client)
    private val multiPartWorker = MultiPartHttpWorker(client, chunkStore, concurrencyController)
    private val singleStreamWorker = SingleStreamWorker(client, concurrencyController)
    private val segmentWorker = SegmentWorker(client, concurrencyController)
    private val hlsPipeline = HlsDownloadPipeline(client, concurrencyController, segmentWorker)
    private val dashPipeline = DashDownloadPipeline(client, concurrencyController, segmentWorker)

    suspend fun download(
        request: DownloadRequest,
        onProgress: (DownloadProgress) -> Unit = {},
    ): File {
        val dest = request.destinationFile
        dest.parentFile?.mkdirs()
        val partFile = File(dest.parentFile, "${dest.name}.part")
        val sandboxDir = File(dest.parentFile, "${dest.name}.segments")

        onProgress(
            DownloadProgress(
                bytesDownloaded = 0L,
                totalBytes = request.expectedSize,
                speedBps = 0L,
                activeThreads = 0,
                state = DownloadState.PROBING,
            ),
        )

        val lowerUrl = request.url.lowercase(Locale.ROOT)
        try {
            when {
                isHlsUrl(lowerUrl) -> {
                    hlsPipeline.download(
                        playlistUrl = request.url,
                        headers = request.headers,
                        outputFile = partFile,
                        sandboxDir = sandboxDir,
                        baseMaxConnections = effectiveMaxConnections(request.url, request.maxConnections),
                        maxRetries = request.maxRetries,
                        onProgress = onProgress,
                    )
                }
                isDashUrl(lowerUrl) -> {
                    dashPipeline.download(
                        mpdUrl = request.url,
                        headers = request.headers,
                        outputFile = partFile,
                        sandboxDir = sandboxDir,
                        baseMaxConnections = effectiveMaxConnections(request.url, request.maxConnections),
                        maxRetries = request.maxRetries,
                        onProgress = onProgress,
                    )
                }
                else -> {
                    val probeResult = probe.probe(request.url, request.headers)
                    val totalBytes = if (probeResult.contentLength > 0L) probeResult.contentLength else request.expectedSize
                    val maxConns = effectiveMaxConnections(probeResult.finalUrl, request.maxConnections)
                    val useMultiPart = request.allowMultiPart &&
                        probeResult.supportsRange &&
                        totalBytes >= MIN_MULTIPART_BYTES &&
                        maxConns > 1

                    if (useMultiPart) {
                        try {
                            multiPartWorker.download(
                                url = probeResult.finalUrl,
                                headers = request.headers,
                                partFile = partFile,
                                totalBytes = totalBytes,
                                eTag = probeResult.eTag,
                                baseMaxConnections = maxConns,
                                maxRetries = request.maxRetries,
                                onProgress = onProgress,
                            )
                        } catch (_: MultiPartHttpWorker.RangeNotSupportedException) {
                            chunkStore.clear(partFile)
                            partFile.delete()
                            singleStreamWorker.download(
                                url = probeResult.finalUrl,
                                headers = request.headers,
                                partFile = partFile,
                                expectedSize = totalBytes,
                                maxRetries = request.maxRetries,
                                onProgress = onProgress,
                            )
                        }
                    } else {
                        chunkStore.clear(partFile)
                        partFile.delete()
                        singleStreamWorker.download(
                            url = probeResult.finalUrl,
                            headers = request.headers,
                            partFile = partFile,
                            expectedSize = totalBytes,
                            maxRetries = request.maxRetries,
                            onProgress = onProgress,
                        )
                    }

                    if (totalBytes > 0L && partFile.length() != totalBytes) {
                        throw IOException("Downloaded size mismatch: ${partFile.length()} / $totalBytes")
                    }
                }
            }

            dest.delete()
            if (!partFile.renameTo(dest)) {
                partFile.copyTo(dest, overwrite = true)
                partFile.delete()
            }
            chunkStore.clear(partFile)
            sandboxDir.deleteRecursively()

            val finalSize = dest.length()
            onProgress(
                DownloadProgress(
                    bytesDownloaded = finalSize,
                    totalBytes = finalSize,
                    speedBps = 0L,
                    activeThreads = 0,
                    state = DownloadState.COMPLETED,
                ),
            )
            return dest
        } catch (e: Exception) {
            onProgress(
                DownloadProgress(
                    bytesDownloaded = if (partFile.exists()) partFile.length() else 0L,
                    totalBytes = request.expectedSize,
                    speedBps = 0L,
                    activeThreads = 0,
                    state = DownloadState.FAILED,
                ),
            )
            throw e
        }
    }

    private fun effectiveMaxConnections(url: String, requested: Int): Int {
        val host = runCatching { okhttp3.Request.Builder().url(url).build().url.host }.getOrNull().orEmpty()
        val override = domainPolicyStore.getMaxConnectionsOverride(host)
        return (override ?: requested).coerceAtLeast(1)
    }

    private fun isHlsUrl(lowerUrl: String): Boolean {
        val path = lowerUrl.substringBefore('?')
        return path.endsWith(".m3u8") || path.endsWith(".m3u")
    }

    private fun isDashUrl(lowerUrl: String): Boolean {
        val path = lowerUrl.substringBefore('?')
        return path.endsWith(".mpd")
    }

    companion object {
        private const val MIN_MULTIPART_BYTES = 1024L * 1024L
    }
}
// ANZ <--
