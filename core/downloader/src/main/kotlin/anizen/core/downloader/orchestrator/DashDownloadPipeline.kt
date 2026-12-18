// ANZ -->
package anizen.core.downloader.orchestrator

import anizen.core.downloader.manifest.DashManifestParser
import anizen.core.downloader.manifest.DashRepresentation
import anizen.core.downloader.model.DownloadProgress
import anizen.core.downloader.model.DownloadState
import anizen.core.downloader.policy.HttpPolicy
import anizen.core.downloader.postprocess.StreamMuxer
import anizen.core.downloader.worker.SegmentWorker
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Unified DASH (`.mpd`) pipeline inside `:core:downloader`:
 * parses MPD manifests, downloads video + audio tracks concurrently via [SegmentWorker]
 * and [HostConcurrencyController], and remuxes tracks with `FFmpegKit` ([StreamMuxer]).
 */
class DashDownloadPipeline(
    private val client: OkHttpClient,
    private val concurrencyController: HostConcurrencyController,
    private val segmentWorker: SegmentWorker,
) {
    suspend fun download(
        mpdUrl: String,
        headers: Headers,
        outputFile: File,
        sandboxDir: File,
        baseMaxConnections: Int,
        maxRetries: Int,
        onProgress: (DownloadProgress) -> Unit,
    ) {
        sandboxDir.mkdirs()
        val cleanHeaders = HttpPolicy.sanitizeHeaders(headers, forceIdentityEncoding = false)
        val xml = fetchText(mpdUrl, cleanHeaders)
        val manifest = DashManifestParser.parse(mpdUrl, xml)

        val videoRep = manifest.selectBestVideo()
            ?: throw IOException("DASH manifest contains no video representation")
        val audioRep = manifest.periods.firstOrNull()?.audioTracks?.maxByOrNull { it.bandwidth }

        val videoTrackFile = File(sandboxDir, "dash_video.mp4")
        downloadRepresentation(
            rep = videoRep,
            prefix = "v",
            headers = cleanHeaders,
            outFile = videoTrackFile,
            sandboxDir = sandboxDir,
            baseMaxConnections = baseMaxConnections,
            maxRetries = maxRetries,
            onProgress = onProgress,
        )

        if (audioRep != null) {
            val audioTrackFile = File(sandboxDir, "dash_audio.mp4")
            downloadRepresentation(
                rep = audioRep,
                prefix = "a",
                headers = cleanHeaders,
                outFile = audioTrackFile,
                sandboxDir = sandboxDir,
                baseMaxConnections = baseMaxConnections,
                maxRetries = maxRetries,
                onProgress = onProgress,
            )
            StreamMuxer.remuxWithFfmpeg(listOf(videoTrackFile, audioTrackFile), outputFile)
        } else {
            outputFile.delete()
            if (!videoTrackFile.renameTo(outputFile)) {
                videoTrackFile.copyTo(outputFile, overwrite = true)
                videoTrackFile.delete()
            }
        }
    }

    private suspend fun downloadRepresentation(
        rep: DashRepresentation,
        prefix: String,
        headers: Headers,
        outFile: File,
        sandboxDir: File,
        baseMaxConnections: Int,
        maxRetries: Int,
        onProgress: (DownloadProgress) -> Unit,
    ) {
        val media = rep.media
        val initFile = media.initSegment?.let { initSeg ->
            File(sandboxDir, "${prefix}_init.part").also { file ->
                if (!file.exists() || file.length() <= 0L) {
                    segmentWorker.downloadSegment(
                        url = initSeg.url,
                        headers = headers,
                        outFile = file,
                        byteRange = initSeg.byteRange?.let { it.start to (it.endInclusive - it.start + 1L) },
                        baseMaxConnections = baseMaxConnections,
                        maxRetries = maxRetries,
                    )
                }
            }
        }

        val totalSegments = media.segments.size
        if (totalSegments == 0) {
            throw IOException("DASH representation ${rep.id} has no segments")
        }

        val host = Request.Builder().url(media.segments.first().url).build().url.host
        val initialConns = concurrencyController.effectiveLimit(host, baseMaxConnections)
            .coerceAtMost(totalSegments)
            .coerceAtLeast(1)
        val maxConnsLimit = AtomicInteger(initialConns)
        val nextIdx = AtomicInteger(0)
        val completed = AtomicInteger(0)
        val bytesTotal = AtomicLong(0L)
        val segFiles = arrayOfNulls<File>(totalSegments)

        coroutineScope {
            repeat(initialConns) { workerIdx ->
                launch {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (workerIdx >= maxConnsLimit.get()) break
                        val idx = nextIdx.getAndIncrement()
                        if (idx >= totalSegments) break

                        val seg = media.segments[idx]
                        val segFile = File(sandboxDir, "${prefix}_seg_$idx.part")
                        segFiles[idx] = segFile
                        if (!segFile.exists() || segFile.length() <= 0L) {
                            segmentWorker.downloadSegment(
                                url = seg.url,
                                headers = headers,
                                outFile = segFile,
                                byteRange = seg.byteRange?.let { it.start to (it.endInclusive - it.start + 1L) },
                                baseMaxConnections = baseMaxConnections,
                                maxRetries = maxRetries,
                                onConcurrencyChanged = { updated -> maxConnsLimit.set(updated) },
                            )
                        }
                        val done = completed.incrementAndGet()
                        val bytes = bytesTotal.addAndGet(segFile.length())
                        onProgress(
                            DownloadProgress(
                                bytesDownloaded = bytes,
                                totalBytes = if (done == totalSegments) bytes else (bytes * totalSegments) / done.coerceAtLeast(1),
                                speedBps = 0L,
                                activeThreads = maxConnsLimit.get(),
                                state = DownloadState.DOWNLOADING,
                            ),
                        )
                    }
                }
            }
        }

        val ordered = buildList {
            initFile?.let { add(it) }
            for (idx in 0 until totalSegments) {
                add(segFiles[idx] ?: throw IOException("Missing DASH segment $idx"))
            }
        }
        StreamMuxer.concatenateBinary(ordered, outFile)
    }

    private fun fetchText(url: String, headers: Headers): String {
        val req = Request.Builder().url(url).headers(headers).get().build()
        return client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("Failed to fetch DASH manifest: HTTP ${res.code}")
            res.body?.string() ?: throw IOException("Empty DASH manifest body")
        }
    }
}
// ANZ <--
