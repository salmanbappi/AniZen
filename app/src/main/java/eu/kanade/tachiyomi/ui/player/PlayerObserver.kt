package eu.kanade.tachiyomi.ui.player

import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import logcat.LogPriority
import logcat.logcat
import java.lang.ref.WeakReference

// ANZ -->
class PlayerObserver(activity: PlayerActivity) :
    MPV.EventObserver,
    MPV.LogObserver {

    private val activityRef = WeakReference(activity)

    @Volatile
    private var isDetached = false

    fun detach() {
        isDetached = true
        activityRef.clear()
    }

    private inline fun withActivity(block: (PlayerActivity) -> Unit) {
        if (isDetached) return
        val active = activityRef.get() ?: return
        if (!active.isDestroyed) {
            block(active)
        }
    }

    override fun eventProperty(property: String) {
        withActivity { act -> act.runOnUiThread { if (!isDetached) act.onObserverEvent(property) } }
    }

    override fun eventProperty(property: String, value: Long) {
        withActivity { act -> act.runOnUiThread { if (!isDetached) act.onObserverEvent(property, value) } }
    }

    override fun eventProperty(property: String, value: Boolean) {
        withActivity { act -> act.runOnUiThread { if (!isDetached) act.onObserverEvent(property, value) } }
    }

    override fun eventProperty(property: String, value: String) {
        withActivity { act -> act.runOnUiThread { if (!isDetached) act.onObserverEvent(property, value) } }
    }

    override fun eventProperty(property: String, value: Double) {
        withActivity { act -> act.runOnUiThread { if (!isDetached) act.onObserverEvent(property, value) } }
    }

    override fun eventProperty(property: String, value: MPVNode) {
        withActivity { act -> act.runOnUiThread { if (!isDetached) act.onObserverEvent(property, value) } }
    }

    override fun event(eventId: Int, data: MPVNode) {
        withActivity { it.event(eventId, data) }
    }

    override fun logMessage(prefix: String, level: Int, text: String) {
        if (isDetached) return
        if (level == MPV.mpvLogLevel.MPV_LOG_LEVEL_ERROR) {
            if (text.startsWith(TRACK_LOAD_FAILURE)) {
                val url = text.removePrefix(TRACK_LOAD_FAILURE).substringBeforeLast(".")
                withActivity { it.onTrackLoadedFailure(url) }
            }
        }

        // ANZ -->
        if (prefix == "ffmpeg" && text.startsWith("Failed to open an HTTP connection:")) {
            httpError = text.removePrefix("Failed to open an HTTP connection: ")
        } else if (text.contains("HTTP error", ignoreCase = true)) {
            httpError = text.removePrefix("http: ").trim()
        }
        // ANZ <--

        val logPriority = when (level) {
            MPV.mpvLogLevel.MPV_LOG_LEVEL_FATAL, MPV.mpvLogLevel.MPV_LOG_LEVEL_ERROR -> LogPriority.ERROR
            MPV.mpvLogLevel.MPV_LOG_LEVEL_WARN -> LogPriority.WARN
            MPV.mpvLogLevel.MPV_LOG_LEVEL_INFO -> LogPriority.INFO
            else -> LogPriority.VERBOSE
        }
        logcat("mpv/$prefix", logPriority) { text }
    }

    var httpError: String? = null

    companion object {
        const val TRACK_LOAD_FAILURE = "Can not open external file "
    }
}
// ANZ <--
