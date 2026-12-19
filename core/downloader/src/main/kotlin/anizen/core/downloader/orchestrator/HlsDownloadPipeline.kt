// ANZ -->
package anizen.core.downloader.orchestrator

import anizen.core.downloader.manifest.HlsKeyMethod
import anizen.core.downloader.manifest.HlsMasterPlaylist
import anizen.core.downloader.manifest.HlsMediaPlaylist
import anizen.core.downloader.manifest.HlsPlaylistParser
import anizen.core.downloader.model.DownloadProgress
import anizen.core.downloader.model.DownloadState
import anizen.core.downloader.policy.HttpPolicy
import anizen.core.downloader.postprocess.StreamMuxer
import anizen.core.downloader.worker.SegmentWorker
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.spec.SecretKeySpec

/**
 * Unified HLS (`.m3u8`) pipeline inside `:core:downloader`:
 * parses master/media playlists, downloads `#EXT-X-MAP` init + media segments concurrently
 * with on-the-fly AIMD throttling and AES-128 decryption, then concatenates or muxes.
 */
class HlsDownloadPipeline(
    private val client: OkHttpClient,
    private val concurrencyController: HostConcurrencyController,
    private val segmentWorker: SegmentWorker,
) {
    suspend fun download(
        playlistUrl: String,
        headers: Headers,
        outputFile: File,
        sandboxDir: File,
        baseMaxConnections: Int,
        maxRetries: Int,
        onProgress: (DownloadProgress) -> Unit,
    ) {
        sandboxDir.mkdirs()
        val cleanHeaders = HttpPolicy.sanitizeHeaders(headers, forceIdentityEncoding = false)
        val mediaPlaylist = resolveMediaPlaylist(playlistUrl, cleanHeaders)
        if (mediaPlaylist.segments.isEmpty()) {
            throw IOException("HLS playlist contains no segments")
        }

        val initFiles = HashMap<Int, File>()
        for ((idx, initSeg) in mediaPlaylist.initSegments.withIndex()) {
            val initFile = File(sandboxDir, "hls_init_$idx.part")
            if (!initFile.exists() || initFile.length() <= 0L) {
                segmentWorker.downloadSegment(
                    url = initSeg.uri,
                    headers = cleanHeaders,
                    outFile = initFile,
                    byteRange = initSeg.byteRange?.let { it.offset to it.length },
                    baseMaxConnections = baseMaxConnections,
                    maxRetries = maxRetries,
                )
            }
            initFiles[idx] = initFile
        }

        val keyCache = ConcurrentHashMap<String, SecretKeySpec>()
        val keyMutex = Mutex()
        val totalSegments = mediaPlaylist.segments.size
        val host = Request.Builder().url(mediaPlaylist.playlistUrl).build().url.host
        val initialConns = concurrencyController.effectiveLimit(host, baseMaxConnections)
            .coerceAtMost(totalSegments.coerceAtLeast(1))
            .coerceAtLeast(1)
        val maxConnsLimit = AtomicInteger(initialConns)
        val nextSegIdx = AtomicInteger(0)
        val completedCount = AtomicInteger(0)
        val downloadedBytes = AtomicLong(0L)
        val segmentFiles = arrayOfNulls<File>(totalSegments)

        coroutineScope {
            repeat(initialConns) { workerIdx ->
                launch {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (workerIdx >= maxConnsLimit.get()) break
                        val idx = nextSegIdx.getAndIncrement()
                        if (idx >= totalSegments) break

                        val seg = mediaPlaylist.segments[idx]
                        val segFile = File(sandboxDir, "hls_seg_$idx.part")
                        segmentFiles[idx] = segFile

                        if (!segFile.exists() || segFile.length() <= 0L) {
                            val key = seg.key
                            val secretKey = if (key != null && key.method == HlsKeyMethod.AES_128 && !key.uri.isNullOrBlank()) {
                                resolveAesKey(key.uri, cleanHeaders, keyCache, keyMutex)
                            } else {
                                null
                            }
                            val ivBytes = if (secretKey != null && key != null) {
                                key.resolveIv(mediaPlaylist.mediaSequence, idx)
                            } else {
                                null
                            }

                            segmentWorker.downloadSegment(
                                url = seg.uri,
                                headers = cleanHeaders,
                                outFile = segFile,
                                byteRange = seg.byteRange?.let { it.offset to it.length },
                                secretKey = secretKey,
                                ivBytes = ivBytes,
                                baseMaxConnections = baseMaxConnections,
                                maxRetries = maxRetries,
                                onConcurrencyChanged = { updated -> maxConnsLimit.set(updated) },
                            )
                        }

                        val done = completedCount.incrementAndGet()
                        val bytes = downloadedBytes.addAndGet(segFile.length())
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

        val orderedParts = buildList {
            for (idx in 0 until totalSegments) {
                val seg = mediaPlaylist.segments[idx]
                seg.initSegment?.let { initSeg ->
                    val initIdx = mediaPlaylist.initSegments.indexOf(initSeg)
                    initFiles[initIdx]?.let { add(it) }
                }
                val f = segmentFiles[idx] ?: throw IOException("Missing HLS segment $idx")
                add(f)
            }
        }
        StreamMuxer.concatenateBinary(orderedParts, outputFile)
    }

    private fun resolveMediaPlaylist(url: String, headers: Headers): HlsMediaPlaylist {
        val text = fetchText(url, headers)
        return when (val parsed = HlsPlaylistParser.parse(url, text)) {
            is HlsMediaPlaylist -> parsed
            is HlsMasterPlaylist -> {
                val best = parsed.variants.maxByOrNull { it.bandwidth }
                    ?: throw IOException("Master HLS playlist has no variants")
                val mediaText = fetchText(best.uri, headers)
                HlsPlaylistParser.parse(best.uri, mediaText) as? HlsMediaPlaylist
                    ?: throw IOException("Selected HLS variant is not a media playlist")
            }
        }
    }

    private fun fetchText(url: String, headers: Headers): String {
        val req = Request.Builder().url(url).headers(headers).get().build()
        return client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IOException("Failed to fetch HLS playlist: HTTP ${res.code}")
            res.body?.string() ?: throw IOException("Empty HLS playlist body")
        }
    }

    private suspend fun resolveAesKey(
        keyUri: String,
        headers: Headers,
        cache: ConcurrentHashMap<String, SecretKeySpec>,
        mutex: Mutex,
    ): SecretKeySpec {
        cache[keyUri]?.let { return it }
        return mutex.withLock {
            cache[keyUri]?.let { return@withLock it }
            val req = Request.Builder().url(keyUri).headers(headers).get().build()
            val bytes = client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw IOException("Failed to fetch AES key: HTTP ${res.code}")
                res.body?.bytes() ?: throw IOException("Empty AES key body")
            }
            if (bytes.size != AES_KEY_BYTES) {
                throw IOException("Invalid AES-128 key length: ${bytes.size}")
            }
            SecretKeySpec(bytes, "AES").also { cache[keyUri] = it }
        }
    }

    companion object {
        private const val AES_KEY_BYTES = 16
    }
}
// ANZ <--
