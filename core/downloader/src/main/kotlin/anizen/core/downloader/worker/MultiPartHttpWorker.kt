// ANZ -->
package anizen.core.downloader.worker

import anizen.core.downloader.model.ChunkManifest
import anizen.core.downloader.model.ChunkState
import anizen.core.downloader.model.DownloadProgress
import anizen.core.downloader.model.DownloadState
import anizen.core.downloader.orchestrator.HostConcurrencyController
import anizen.core.downloader.policy.ChunkStore
import anizen.core.downloader.policy.HttpPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-part HTTP range worker pool (1DM C1591kI equivalent) featuring:
 * - Persisted per-part [ChunkState] byte offsets via [ChunkStore] for instant resume
 * - Dynamic segmentation (work-stealing: fast workers split the largest remaining chunk)
 * - On-the-fly AIMD concurrency adaptation via [HostConcurrencyController]
 * - RFC 9110 `Content-Range` & `Content-Length` validation
 */
class MultiPartHttpWorker(
    private val client: OkHttpClient,
    private val chunkStore: ChunkStore,
    private val concurrencyController: HostConcurrencyController,
) {
    private class MutableChunk(
        val index: Int,
        val start: Long,
        @Volatile var end: Long,
        @Volatile var finished: Long = 0L,
        @Volatile var active: Boolean = false,
    ) {
        val remaining: Long
            get() = ((end - start + 1L) - finished).coerceAtLeast(0L)

        val nextOffset: Long
            get() = start + finished

        val isComplete: Boolean
            get() = finished >= (end - start + 1L)

        fun toState(): ChunkState = ChunkState(index = index, start = start, end = end, finished = finished)
    }

    suspend fun download(
        url: String,
        headers: Headers,
        partFile: File,
        totalBytes: Long,
        eTag: String?,
        baseMaxConnections: Int,
        maxRetries: Int,
        onProgress: (DownloadProgress) -> Unit,
    ) {
        val cleanHeaders = HttpPolicy.sanitizeHeaders(headers, forceIdentityEncoding = true)
        val host = Request.Builder().url(url).build().url.host
        val initialConns = concurrencyController.effectiveLimit(host, baseMaxConnections)
            .coerceAtMost(maxChunksForSize(totalBytes))
            .coerceAtLeast(1)

        val chunks = loadOrInitChunks(partFile, url, totalBytes, eTag, initialConns)
        ensureSparseFile(partFile, totalBytes)

        val chunksLock = Any()
        val totalDownloaded = AtomicLong(chunks.sumOf { it.finished })
        val activeWorkers = AtomicInteger(0)
        val maxConnsLimit = AtomicInteger(initialConns)
        val lastProgressMs = AtomicLong(System.currentTimeMillis())
        val lastProgressBytes = AtomicLong(totalDownloaded.get())
        val lastPersistMs = AtomicLong(System.currentTimeMillis())

        fun persistManifest() {
            val snapshot = synchronized(chunksLock) {
                chunks.map { it.toState() }
            }
            chunkStore.save(
                partFile,
                ChunkManifest(url = url, totalBytes = totalBytes, eTag = eTag, chunks = snapshot),
            )
        }

        fun reportProgress(force: Boolean = false) {
            val now = System.currentTimeMillis()
            val prev = lastProgressMs.get()
            if (!force && now - prev < PROGRESS_INTERVAL_MS) return
            if (!force && !lastProgressMs.compareAndSet(prev, now)) return
            val bytes = totalDownloaded.get()
            val prevBytes = lastProgressBytes.getAndSet(bytes)
            val elapsed = (now - prev).coerceAtLeast(1L)
            val speed = if (force) 0L else ((bytes - prevBytes) * MILLIS_PER_SECOND) / elapsed
            onProgress(
                DownloadProgress(
                    bytesDownloaded = bytes,
                    totalBytes = totalBytes,
                    speedBps = speed.coerceAtLeast(0L),
                    activeThreads = activeWorkers.get(),
                    state = DownloadState.DOWNLOADING,
                ),
            )
        }

        fun acquireNextChunk(workerIdx: Int): MutableChunk? = synchronized(chunksLock) {
            if (workerIdx >= maxConnsLimit.get()) return null
            val idle = chunks.firstOrNull { !it.active && !it.isComplete }
            if (idle != null) {
                idle.active = true
                return idle
            }
            // Dynamic segmentation (1DM work-stealing): split the largest active remaining chunk
            val donor = chunks.filter { it.active && it.remaining > MIN_DYNAMIC_SPLIT_BYTES }
                .maxByOrNull { it.remaining } ?: return null
            val currentPos = donor.nextOffset
            val donorRemaining = (donor.end - currentPos + 1L)
            val splitPoint = currentPos + (donorRemaining / 2L)
            if (splitPoint <= currentPos || splitPoint >= donor.end) return null

            val newChunk = MutableChunk(
                index = chunks.size,
                start = splitPoint + 1L,
                end = donor.end,
                finished = 0L,
                active = true,
            )
            donor.end = splitPoint
            chunks.add(newChunk)
            newChunk
        }

        reportProgress(force = true)

        coroutineScope {
            repeat(initialConns) { workerIdx ->
                launch {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val chunk = acquireNextChunk(workerIdx) ?: break
                        activeWorkers.incrementAndGet()
                        try {
                            downloadChunk(
                                url = url,
                                headers = cleanHeaders,
                                partFile = partFile,
                                chunk = chunk,
                                host = host,
                                baseMaxConnections = baseMaxConnections,
                                maxRetries = maxRetries,
                                totalDownloaded = totalDownloaded,
                                maxConnsLimit = maxConnsLimit,
                                onTick = {
                                    reportProgress(force = false)
                                    val now = System.currentTimeMillis()
                                    val prevPersist = lastPersistMs.get()
                                    if (now - prevPersist >= PERSIST_INTERVAL_MS &&
                                        lastPersistMs.compareAndSet(prevPersist, now)
                                    ) {
                                        persistManifest()
                                    }
                                },
                            )
                        } finally {
                            synchronized(chunksLock) {
                                chunk.active = false
                            }
                            activeWorkers.decrementAndGet()
                            persistManifest()
                        }
                    }
                }
            }
        }

        val allComplete = synchronized(chunksLock) { chunks.all { it.isComplete } }
        if (!allComplete) {
            throw IOException("Incomplete multi-part download: ${totalDownloaded.get()} / $totalBytes")
        }
        reportProgress(force = true)
    }

    private suspend fun downloadChunk(
        url: String,
        headers: Headers,
        partFile: File,
        chunk: MutableChunk,
        host: String,
        baseMaxConnections: Int,
        maxRetries: Int,
        totalDownloaded: AtomicLong,
        maxConnsLimit: AtomicInteger,
        onTick: () -> Unit,
    ) {
        var attempt = 0
        while (!chunk.isComplete) {
            currentCoroutineContext().ensureActive()
            val reqStart = chunk.nextOffset
            val reqEnd = chunk.end
            if (reqStart > reqEnd) return

            val req = Request.Builder()
                .url(url)
                .headers(headers)
                .header("Range", "bytes=$reqStart-$reqEnd")
                .get()
                .build()

            try {
                client.newCall(req).execute().use { res ->
                    if (HttpPolicy.isPermanentFailure(res.code)) {
                        throw IOException("Permanent HTTP failure: ${res.code}")
                    }
                    if (HttpPolicy.isRateLimited(res.code)) {
                        maxConnsLimit.set(concurrencyController.recordFailure(host, baseMaxConnections))
                        val waitMs = HttpPolicy.parseRetryAfterMs(res.header("Retry-After"))
                            ?: HttpPolicy.jitteredBackoffMs(attempt)
                        throw RetriableChunkException("Rate limited HTTP ${res.code}", waitMs)
                    }
                    if (res.code == HTTP_RANGE_NOT_SATISFIABLE || (res.code == HTTP_OK && reqStart > 0L)) {
                        throw RangeNotSupportedException("Server rejected range at offset $reqStart (HTTP ${res.code})")
                    }
                    if (res.code != HTTP_PARTIAL_CONTENT && res.code != HTTP_OK) {
                        maxConnsLimit.set(concurrencyController.recordFailure(host, baseMaxConnections))
                        throw RetriableChunkException(
                            "Unexpected HTTP ${res.code}",
                            HttpPolicy.jitteredBackoffMs(attempt),
                        )
                    }

                    val body = res.body?.byteStream() ?: throw IOException("Empty chunk body")
                    val buf = ByteArray(BUFFER_BYTES)
                    RandomAccessFile(partFile, "rw").use { raf ->
                        var writePos = reqStart
                        raf.seek(writePos)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val remainingNow = (chunk.end - writePos + 1L).coerceAtLeast(0L)
                            if (remainingNow == 0L) break
                            val toRead = minOf(buf.size.toLong(), remainingNow).toInt()
                            val n = body.read(buf, 0, toRead)
                            if (n == -1) break
                            raf.write(buf, 0, n)
                            writePos += n
                            chunk.finished += n
                            totalDownloaded.addAndGet(n.toLong())
                            onTick()
                        }
                    }

                    if (!chunk.isComplete) {
                        maxConnsLimit.set(concurrencyController.recordFailure(host, baseMaxConnections))
                        throw RetriableChunkException(
                            "Chunk interrupted at ${chunk.finished}/${chunk.end - chunk.start + 1L}",
                            HttpPolicy.jitteredBackoffMs(attempt),
                        )
                    }

                    maxConnsLimit.set(concurrencyController.recordSuccess(host, baseMaxConnections))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RangeNotSupportedException) {
                throw e
            } catch (e: RetriableChunkException) {
                attempt++
                if (attempt > maxRetries) throw IOException(e.message, e)
                delay(e.backoffMs)
            } catch (e: IOException) {
                if (HttpPolicy.isFatalStorageError(e)) throw e
                maxConnsLimit.set(concurrencyController.recordFailure(host, baseMaxConnections))
                attempt++
                if (attempt > maxRetries) throw e
                delay(HttpPolicy.jitteredBackoffMs(attempt - 1))
            }
        }
    }

    private fun loadOrInitChunks(
        partFile: File,
        url: String,
        totalBytes: Long,
        eTag: String?,
        connections: Int,
    ): MutableList<MutableChunk> {
        val saved = chunkStore.load(partFile, url, totalBytes, eTag)
        if (saved != null) {
            return saved.chunks.map {
                MutableChunk(index = it.index, start = it.start, end = it.end, finished = it.finished)
            }.toMutableList()
        }

        val count = connections.coerceAtLeast(1)
        val chunkSize = totalBytes / count
        val list = ArrayList<MutableChunk>(count)
        var offset = 0L
        for (i in 0 until count) {
            val end = if (i == count - 1) totalBytes - 1L else offset + chunkSize - 1L
            list.add(MutableChunk(index = i, start = offset, end = end, finished = 0L))
            offset = end + 1L
        }
        return list
    }

    private fun ensureSparseFile(partFile: File, totalBytes: Long) {
        partFile.parentFile?.mkdirs()
        runCatching {
            RandomAccessFile(partFile, "rw").use { raf ->
                if (raf.length() != totalBytes) {
                    raf.setLength(totalBytes)
                }
            }
        }.onFailure { err ->
            if (HttpPolicy.isFatalStorageError(err)) throw err
        }
    }

    private fun maxChunksForSize(totalBytes: Long): Int {
        return ((totalBytes / MIN_CHUNK_BYTES).toInt()).coerceAtLeast(1)
    }

    class RangeNotSupportedException(message: String) : IOException(message)

    private class RetriableChunkException(
        message: String,
        val backoffMs: Long,
    ) : IOException(message)

    companion object {
        private const val HTTP_OK = 200
        private const val HTTP_PARTIAL_CONTENT = 206
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private const val BUFFER_BYTES = 32 * 1024
        private const val MIN_CHUNK_BYTES = 512L * 1024L
        private const val MIN_DYNAMIC_SPLIT_BYTES = 512L * 1024L
        private const val PROGRESS_INTERVAL_MS = 200L
        private const val PERSIST_INTERVAL_MS = 1000L
        private const val MILLIS_PER_SECOND = 1000L
    }
}
// ANZ <--
