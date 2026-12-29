package eu.kanade.tachiyomi.network.interceptor

import android.graphics.Rect
import android.webkit.WebView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// ANZ -->
/**
 * Cloudflare challenges waiting for the user, who is shown the first one.
 */
object CloudflareChallengeQueue {

    private val _challenges = MutableStateFlow(emptyList<CloudflareChallenge>())
    val challenges: StateFlow<List<CloudflareChallenge>> = _challenges.asStateFlow()

    /**
     * Returns false if the user turned it off or the app isn't in the foreground to show it.
     */
    fun add(challenge: CloudflareChallenge, showChallenges: Boolean = true): Boolean {
        if (!showChallenges || _challenges.subscriptionCount.value == 0) return false
        _challenges.update { it + challenge }
        return true
    }

    fun remove(challenge: CloudflareChallenge) = _challenges.update { it - challenge }
}

class CloudflareChallenge(
    val host: String,
    val webView: WebView,
    val cancel: () -> Unit,
) {
    /** Where the captcha is in [webView], null until known. */
    val widget = MutableStateFlow<Rect?>(null)
}
// ANZ <--
