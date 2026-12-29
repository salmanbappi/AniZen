package eu.kanade.tachiyomi.network.interceptor

import android.graphics.Rect
import android.webkit.WebView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

// ANZ -->
/**
 * Cloudflare challenges waiting for the user after automated solving fails.
 * Only the first entry is shown in the dialog at a time.
 */
object CloudflareChallengeQueue {

    private val _challenges = MutableStateFlow<List<CloudflareChallenge>>(emptyList())
    val challenges: StateFlow<List<CloudflareChallenge>> = _challenges.asStateFlow()

    // Tracks how many times the user cancelled a challenge per host so queued requests fail fast.
    private val hostCancels = ConcurrentHashMap<String, Int>()

    fun cancelCount(host: String): Int? = hostCancels[host]

    fun recordCancel(host: String) {
        hostCancels.merge(host, 1, Int::plus)
    }

    /**
     * Enqueues [challenge] if the app is currently in the foreground (has an active collector).
     */
    fun add(challenge: CloudflareChallenge): Boolean {
        if (_challenges.subscriptionCount.value == 0) return false
        _challenges.update { current ->
            if (current.any { it.host == challenge.host }) current else current + challenge
        }
        return _challenges.value.contains(challenge)
    }

    fun remove(challenge: CloudflareChallenge) {
        _challenges.update { it - challenge }
    }
}

class CloudflareChallenge(
    val host: String,
    val webView: WebView,
    private val cancelAction: () -> Unit,
) {
    /** Bounds of the Turnstile widget in [webView] pixels, or null until reported. */
    val widget = MutableStateFlow<Rect?>(null)

    // ANZ -->
    /**
     * Cancels the challenge and removes it from the queue right away. Removal used to depend on
     * the interceptor's cleanup callback, which never runs for a challenge queued after a timeout.
     */
    val cancel: () -> Unit = {
        CloudflareChallengeQueue.remove(this)
        cancelAction()
    }
    // ANZ <--
}
// ANZ <--
