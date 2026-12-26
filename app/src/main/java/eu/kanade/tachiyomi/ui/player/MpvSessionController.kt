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

// ANZ -->
/**
 * Single owner of AniZen's retained [MPV] engine lifecycle, lock serialization, and surface state.
 *
 * All surface callbacks, observer registration, async property/command writes, `loadfile`, and
 * native teardown serialize through [lifecycleLock] so [AniyomiMPVView], [PlayerActivity], and
 * [PlayerViewModel] cannot race each other on the native handle.
 *
 * Audio (`aid`) and subtitle (`sid`) track selection deliberately remains in [PlayerViewModel].
 */
class MpvSessionController(
    val mpv: MPV,
) {
    private val lifecycleLock = Any()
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
        return synchronized(lifecycleLock) {
            if (!isClosed.get() && mpv.isInitialized) {
                block(mpv)
            } else {
                default
            }
        }
    }

    fun runAsync(scope: CoroutineScope, block: (MPV) -> Unit) {
        if (!isActive) return
        scope.launch(commandDispatcher) {
            synchronized(lifecycleLock) {
                if (!isClosed.get() && mpv.isInitialized) {
                    runCatching { block(mpv) }
                }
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
        synchronized(lifecycleLock) {
            if (!isClosed.get()) {
                mpv.addLogObserver(observer)
                mpv.addObserver(observer)
            }
        }
    }

    fun detachObserver(observer: PlayerObserver) {
        synchronized(lifecycleLock) {
            if (!isClosed.get()) {
                runCatching { mpv.removeLogObserver(observer) }
                runCatching { mpv.removeObserver(observer) }
            }
        }
    }

    fun attachSurface(holder: SurfaceHolder, onAttach: (SurfaceHolder) -> Unit) {
        synchronized(lifecycleLock) {
            if (isClosed.get()) return
            onAttach(holder)
            val active = mpv.isInitialized
            isSurfaceAttached = active
            if (active) {
                savedVid?.takeIf { it.isNotBlank() && it != "no" }?.let { vid ->
                    runCatching { mpv.setPropertyString("vid", vid) }
                }
            }
            savedVid = null
        }
    }

    fun resizeSurface(width: Int, height: Int) {
        withSession(Unit) { inst ->
            runCatching { inst.setPropertyString("android-surface-size", "${width}x$height") }
        }
    }

    fun detachSurface() {
        synchronized(lifecycleLock) {
            if (!isSurfaceAttached) return
            isSurfaceAttached = false
            if (isClosed.get() || !mpv.isInitialized) return
            // Stop active video decoding before tearing down VO so `vo=null` does not race an
            // in-flight decoder/render frame. Audio (`aid`) and subtitle (`sid`) stay untouched.
            if (isExiting) {
                runCatching { mpv.setPropertyBoolean("pause", true) }
            } else {
                savedVid = runCatching { mpv.getPropertyString("vid") }.getOrNull()
            }
            runCatching { mpv.setPropertyString("vid", "no") }
            runCatching { mpv.setPropertyString("vo", "null") }
            runCatching { mpv.setPropertyString("force-window", "no") }
            runCatching { mpv.detachSurface() }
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
        // Destroy native MPV off the main thread so pthread_join during demux/network teardown
        // cannot trigger an ANR in Activity.performDestroy().
        Thread(
            {
                synchronized(lifecycleLock) {
                    try {
                        mpvToClose.close()
                    } catch (e: Exception) {
                        logcat(LogPriority.ERROR, e) { "Failed to close MPV instance" }
                    }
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
