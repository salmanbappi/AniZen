package eu.kanade.tachiyomi.ui.player

import android.view.SurfaceHolder
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock

// ANZ -->
/**
 * Single owner of AniZen's retained [MPV] engine lifecycle, lock serialization, and surface state.
 *
 * Uses a [ReentrantReadWriteLock] ([nativeLock]) so concurrent thread-safe libmpv operations never
 * race native teardown (`mpv.close()`), while main-thread surface/observer callbacks never stall
 * behind async commands or off-thread `nativeDestroy`. Java-side surface and observer state use
 * tiny dedicated monitors that are never held during blocking native calls.
 *
 * Audio (`aid`) and subtitle (`sid`) track selection deliberately remains in [PlayerViewModel].
 */
class MpvSessionController(
    val mpv: MPV,
) {
    private val nativeLock = ReentrantReadWriteLock()
    private val surfaceStateLock = Any()
    private val observerLock = Any()
    private val isClosed = AtomicBoolean(false)
    private val commandDispatcher = Dispatchers.IO.limitedParallelism(1)

    @Volatile
    var isExiting: Boolean = false

    private var isSurfaceAttached: Boolean = false
    private var savedVid: String? = null

    val isActive: Boolean
        get() = !isClosed.get() && mpv.isInitialized

    fun <T> withSession(default: T, block: (MPV) -> T): T {
        if (isClosed.get()) return default
        val readLock = nativeLock.readLock()
        if (!readLock.tryLock()) return default
        return try {
            if (!isClosed.get() && mpv.isInitialized) {
                block(mpv)
            } else {
                default
            }
        } finally {
            readLock.unlock()
        }
    }

    fun runAsync(scope: CoroutineScope, block: (MPV) -> Unit) {
        if (!isActive) return
        scope.launch(commandDispatcher) {
            withSession(Unit) { inst ->
                runCatching { block(inst) }
            }
        }
    }

    fun command(vararg args: String) {
        withSession(Unit) { inst ->
            runCatching { inst.command(*args) }
        }
    }

    fun commandNode(vararg args: String): MPVNode? {
        return withSession(null) { inst ->
            runCatching { inst.commandNode(*args) }.getOrNull()
        }
    }

    fun attachObserver(observer: PlayerObserver) {
        if (isClosed.get()) return
        val readLock = nativeLock.readLock()
        if (!readLock.tryLock()) return
        try {
            if (!isClosed.get()) {
                synchronized(observerLock) {
                    mpv.addLogObserver(observer)
                    mpv.addObserver(observer)
                }
            }
        } finally {
            readLock.unlock()
        }
    }

    fun detachObserver(observer: PlayerObserver) {
        // Detach Java-side callbacks immediately so Activity destruction never blocks on
        // off-thread native teardown (`pthread_join`) or delivers late events.
        observer.detach()
        if (isClosed.get()) return
        val readLock = nativeLock.readLock()
        if (!readLock.tryLock()) return
        try {
            if (!isClosed.get()) {
                synchronized(observerLock) {
                    runCatching { mpv.removeLogObserver(observer) }
                    runCatching { mpv.removeObserver(observer) }
                }
            }
        } finally {
            readLock.unlock()
        }
    }

    fun attachSurface(holder: SurfaceHolder, onAttach: (SurfaceHolder) -> Unit) {
        if (isClosed.get()) return
        val readLock = nativeLock.readLock()
        if (!readLock.tryLock()) return
        try {
            if (isClosed.get()) return
            onAttach(holder)
            val active = mpv.isInitialized
            val vidToRestore = synchronized(surfaceStateLock) {
                isSurfaceAttached = active
                val vid = savedVid
                savedVid = null
                vid
            }
            if (active) {
                vidToRestore?.takeIf { it.isNotBlank() && it != "no" }?.let { vid ->
                    runCatching { mpv.setPropertyString("vid", vid) }
                }
            }
        } finally {
            readLock.unlock()
        }
    }

    fun resizeSurface(width: Int, height: Int) {
        withSession(Unit) { inst ->
            runCatching { inst.setPropertyString("android-surface-size", "${width}x$height") }
        }
    }

    fun detachSurface() {
        val shouldDetach = synchronized(surfaceStateLock) {
            if (!isSurfaceAttached) {
                false
            } else {
                isSurfaceAttached = false
                true
            }
        }
        if (!shouldDetach || isClosed.get()) return
        val readLock = nativeLock.readLock()
        if (!readLock.tryLock()) return
        try {
            if (isClosed.get() || !mpv.isInitialized) return
            // Stop active video decoding before tearing down VO so `vo=null` does not race an
            // in-flight decoder/render frame. Audio (`aid`) and subtitle (`sid`) stay untouched.
            if (isExiting) {
                runCatching { mpv.setPropertyBoolean("pause", true) }
            }
            // Always save `vid` even when `isExiting` is true: PlayerActivity.onPause() sets
            // `isExiting = true` on every background transition, not only when finishing.
            val currentVid = runCatching { mpv.getPropertyString("vid") }.getOrNull()
            if (!currentVid.isNullOrBlank() && currentVid != "no") {
                synchronized(surfaceStateLock) {
                    savedVid = currentVid
                }
            }
            runCatching { mpv.setPropertyString("vid", "no") }
            runCatching { mpv.setPropertyString("vo", "null") }
            runCatching { mpv.setPropertyString("force-window", "no") }
            runCatching { mpv.detachSurface() }
        } finally {
            readLock.unlock()
        }
    }

    fun loadFile(url: String, options: String) {
        withSession(Unit) { inst ->
            inst.command("loadfile", url, "replace", "0", options)
        }
    }

    fun destroy() {
        if (!isClosed.compareAndSet(false, true)) return
        val mpvToClose = mpv
        // Destroy native MPV off the main thread; writeLock waits for any in-flight native call
        // to finish while new callers skip immediately via isClosed/tryLock.
        Thread(
            {
                val writeLock = nativeLock.writeLock()
                writeLock.lock()
                try {
                    mpvToClose.close()
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Failed to close MPV instance" }
                } finally {
                    writeLock.unlock()
                }
            },
            "mpv-destroy",
        ).apply {
            isDaemon = true
            start()
        }
    }
}
// ANZ <--
