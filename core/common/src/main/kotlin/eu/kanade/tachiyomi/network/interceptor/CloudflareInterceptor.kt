package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
// ANZ -->
import android.graphics.Rect
// ANZ <--
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.ContextCompat
// ANZ -->
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
// ANZ <--
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.util.system.isOutdated
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import logcat.LogPriority
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
// ANZ -->
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
// ANZ <--
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class CloudflareInterceptor(
    private val context: Context,
    private val cookieManager: AndroidCookieJar,
    private val defaultUserAgentProvider: () -> String,
    // ANZ -->
    private val showChallengesProvider: () -> Boolean = { true },
    // ANZ <--
) : WebViewInterceptor(context, defaultUserAgentProvider) {

    private val executor = ContextCompat.getMainExecutor(context)
    // ANZ -->
    // Requests to a host share its lock while a challenge is solved under it alone, so concurrent requests wait for
    // one WebView instead of each opening their own.
    private val hostLocks = ConcurrentHashMap<String, ReentrantReadWriteLock>()

    // How many times a challenge was solved, or failed, for each host. Only changed under the host's write lock.
    private val solveAttempts = ConcurrentHashMap<String, Int>()

    // Which of a host's attempts was the last for each site it redirects to, as one for another site says nothing about
    // this one's challenge. The same host if it didn't redirect.
    private val lastAttempts = ConcurrentHashMap<Pair<String, String>, Int>()

    // Local variables can't be volatile. The WebView runs on the main thread while the OkHttp thread waits, so the
    // flags shared between them need volatile properties.
    private class RunState {
        @Volatile
        var challengeFound = false
        @Volatile
        var cloudflareBypassed = false
        @Volatile
        var isRenderProcessGone = false
        @Volatile
        var hasWebViewFailed = false
        @Volatile
        var interceptionFinished = false
        @Volatile
        var automationStopped = false
        @Volatile
        var solverJob: Job? = null
    }
    // ANZ <--

    override fun shouldIntercept(response: Response): Boolean {
        // ANZ -->
        val host = response.request.url.host
        if (host == "127.0.0.1" || host.equals("localhost", ignoreCase = true) || host == "::1" || host == "[::1]") {
            return false
        }
        val isChallenge = response.header("cf-mitigated")?.trim().equals("challenge", ignoreCase = true)
        val server = response.header("Server")?.trim()?.lowercase()
        val isCloudflare = server != null && server in SERVER_CHECK
        val isErrorCode = response.code in ERROR_CODES
        return (isChallenge && (isCloudflare || server == null)) ||
            (isErrorCode && isCloudflare)
        // ANZ <--
    }

    // ANZ -->
    override fun intercept(chain: Interceptor.Chain): Response = intercept(chain, isRetry = false)

    private fun intercept(chain: Interceptor.Chain, isRetry: Boolean): Response {
        val request = chain.request()
        val host = request.url.host
        val lock = hostLocks.computeIfAbsent(host) { ReentrantReadWriteLock() }

        val (previousClearance, attempt) = lock.read { clearance(request.url) to solveAttempts[host] }
        // The request is sent without the lock so a request made from within another to this host can't wait on itself.
        var response = chain.proceed(request)
        if (!shouldIntercept(response)) return response

        // Recently solved challenges often pass on a plain retry, without opening another WebView.
        val solvedAt = NetworkHelper.lastSolveAtMs
        val justSolved = solvedAt > 0 && (System.currentTimeMillis() - solvedAt) < SOLVE_GRACE_MS
        if (justSolved && clearance(request.url) != null) {
            response.close()
            response = chain.proceed(request)
            if (!shouldIntercept(response)) return response
        }

        val challenged = response.request
        val previousSiteClearance = if (challenged.url.origin() == request.url.origin()) {
            previousClearance
        } else {
            response.sentClearance()
        }
        val site = host to challenged.url.host
        var isClearedMeanwhile = false

        lock.write {
            if (chain.call().isCanceled()) {
                response.close()
                throw IOException("Canceled")
            }
            if (isCleared(challenged.url, previousSiteClearance)) {
                response.close()
                isClearedMeanwhile = true
            } else {
                // Another request tried to solve it while this one waited and failed, so opening another WebView for
                // the same challenge would only fail again after keeping every request to the host waiting.
                if ((lastAttempts[site] ?: 0) > (attempt ?: 0)) {
                    response.close()
                    throw IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure))
                }
                if (!prepareWebView()) return response
                try {
                    solve(challenged, response, previousSiteClearance)
                } finally {
                    lastAttempts[site] = solveAttempts.merge(host, 1, Int::plus)!!
                }
            }
        }

        // Solve the challenge after all if the new clearance doesn't work either.
        if (isClearedMeanwhile && !isRetry) return intercept(chain, isRetry = true)
        return chain.proceed(request)
    }

    private fun clearance(url: HttpUrl): String? {
        return cookieManager.get(url).firstOrNull { it.name == "cf_clearance" }?.value
    }

    private fun isCleared(url: HttpUrl, previousClearance: String?): Boolean {
        val clearance = clearance(url)
        return !clearance.isNullOrBlank() && clearance != previousClearance
    }

    /** The clearance the challenged request was sent with, which only the network request has. */
    private fun Response.sentClearance(): String? {
        return networkResponse?.request?.header("Cookie").orEmpty()
            .split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("cf_clearance=") }
            ?.substringAfter("=")
    }
    // ANZ <--

    override fun intercept(
        chain: Interceptor.Chain,
        request: Request,
        response: Response,
    ): Response {
        // ANZ -->
        solve(response.request, response, clearance(response.request.url))
        return chain.proceed(request)
        // ANZ <--
    }

    private fun solve(request: Request, response: Response, previousClearance: String?) {
        try {
            response.close()
            // ANZ -->
            cookieManager.remove(request.url, COOKIE_NAMES, 0)
            android.webkit.CookieManager.getInstance().flush()

            val originalUserAgent = request.header("User-Agent") ?: run {
                try {
                    android.webkit.WebSettings.getDefaultUserAgent(context)
                } catch (e: Exception) {
                    defaultUserAgentProvider()
                }
            }
            val cleanUserAgent = cleanUserAgent(originalUserAgent)

            val newRequest = request.newBuilder()
                .header("User-Agent", cleanUserAgent)
                .apply {
                    addClientHints(this, cleanUserAgent)
                }
                .build()

            resolveWithWebView(newRequest, previousClearance, cleanUserAgent)
            // ANZ <--
        }
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        catch (e: CloudflareBypassException) {
            throw IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure), e)
        } catch (e: Exception) {
            // ANZ -->
            // Throwing it cleared the flag, which whoever runs this thread may still check.
            if (e is InterruptedException) Thread.currentThread().interrupt()
            // ANZ <--
            throw IOException(e)
        }
    }

    private fun cleanUserAgent(userAgent: String): String {
        // ANZ -->
        return userAgent
            .replace(ANIYOMI_USER_AGENT_REGEX, "")
            .replace(ANIZEN_USER_AGENT_REGEX, "")
            .replace(TACHIYOMI_USER_AGENT_REGEX, "")
            .replace("; wv", "")
            .trim()
        // ANZ <--
    }

    private fun addClientHints(builder: Request.Builder, userAgent: String) {
        val chromeVersionMatch = CHROME_VERSION_REGEX.find(userAgent)
        val chromeVersion = chromeVersionMatch?.groupValues?.get(1) ?: "131"

        val androidVersion = android.os.Build.VERSION.RELEASE.takeWhile { it.isDigit() }.ifEmpty { "13" }

        builder.header("Sec-CH-UA", "\"Chromium\";v=\"$chromeVersion\", \"Google Chrome\";v=\"$chromeVersion\", \"Not=A?Brand\";v=\"99\"")
        builder.header("Sec-CH-UA-Mobile", "?1")
        builder.header("Sec-CH-UA-Platform", "\"Android\"")
        builder.header("Sec-CH-UA-Platform-Version", "\"$androidVersion.0.0\"")
    }

    private fun resolveWithWebView(originalRequest: Request, previousClearance: String?, cleanUserAgent: String) {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)

        var webview: WebView? = null
        var attachedToWindow = false
        var parentView: android.view.ViewGroup? = null
        // ANZ -->
        var widgetScriptHandler: ScriptHandler? = null
        val useIsolatedWorld = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)
        val state = RunState()
        val interactiveChallenge = AtomicReference<CloudflareChallenge?>(null)
        val host = originalRequest.url.host
        val cancelsBefore = CloudflareChallengeQueue.cancelCount(host)
        // ANZ <--

        val origRequestUrl = originalRequest.url.toString()
        // ANZ -->
        // A WebView can only load a page with GET, and loading the URL of another method usually reaches an endpoint
        // that answers GET without a challenge to solve. The clearance covers the whole site, so it's earned on the
        // site's root page instead.
        val challengeUrl = if (originalRequest.method == "GET") {
            origRequestUrl
        } else {
            originalRequest.url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        }
        val headers = parseHeaders(originalRequest.headers)

        fun isCloudFlareBypassed(): Boolean {
            return isCleared(originalRequest.url, previousClearance)
        }

        // Anything that the WebView throws on the main thread, like while it is being updated, would kill the app.
        fun executeCatching(block: () -> Unit) = executor.execute {
            try {
                block()
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "WebView failed during Cloudflare bypass: host=$host" }
                state.hasWebViewFailed = true
                latch.countDown()
            }
        }

        fun onChallengeEvent(event: String) {
            when (event) {
                "interactiveBegin" -> state.challengeFound = true
            }
        }

        fun handOffToUser() {
            executor.execute {
                if (state.interceptionFinished || state.cloudflareBypassed || interactiveChallenge.get() != null) {
                    return@execute
                }
                if (!showChallengesProvider() || CloudflareChallengeQueue.cancelCount(host) != cancelsBefore) {
                    latch.countDown()
                    return@execute
                }
                val target = webview ?: run {
                    latch.countDown()
                    return@execute
                }
                if (attachedToWindow) {
                    try {
                        parentView?.removeView(target)
                    } catch (_: Exception) {
                    }
                    attachedToWindow = false
                }
                val challenge = CloudflareChallenge(host, target) {
                    CloudflareChallengeQueue.recordCancel(host)
                    latch.countDown()
                }
                if (CloudflareChallengeQueue.add(challenge)) {
                    interactiveChallenge.set(challenge)
                } else {
                    latch.countDown()
                }
            }
        }
        // ANZ <--

        executeCatching {
            val activity = ActivityTracker.activeActivity?.get()
            val webViewContext = activity ?: context
            val createdWebView = createWebView(originalRequest, webViewContext).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(1080, 1920)
                measure(
                    android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY),
                )
                layout(0, 0, 1080, 1920)

                // ANZ -->
                // Render visible to pass Cloudflare Turnstile anti-clickjacking opacity checks
                alpha = 1.0f
                // ANZ <--

                requestFocus()
                onResume()
                resumeTimers()
            }
            webview = createdWebView

            // ANZ -->
            if (useIsolatedWorld) {
                val origins = setOf(originalRequest.url.origin())
                // An isolated world keeps the bridge and widget query out of the page's own world
                // so Cloudflare does not fail the challenge.
                val world = WebViewCompat.getExecutionWorld(createdWebView, "anizen_cf")
                WebViewCompat.addWebMessageListener(createdWebView, "anizenCf", origins, world) { _, message, _, isMainFrame, _ ->
                    if (!isMainFrame) return@addWebMessageListener
                    val data = message.data ?: return@addWebMessageListener
                    if (data == "interactiveBegin") {
                        onChallengeEvent(data)
                        return@addWebMessageListener
                    }
                    val edges = data.split(',').mapNotNull { it.toIntOrNull() }
                    if (edges.size == 4) {
                        interactiveChallenge.get()?.widget?.value = Rect(edges[0], edges[1], edges[2], edges[3])
                    }
                }
                widgetScriptHandler = WebViewCompat.addJavaScriptOnEvent(
                    createdWebView,
                    WIDGET_SCRIPT,
                    WebViewCompat.INJECTION_EVENT_DOCUMENT_START,
                    origins,
                    world,
                )
            }

            createdWebView.addJavascriptInterface(
                object {
                    @JavascriptInterface
                    fun interactiveBegin() {
                        // WebView calls this on its JavaBridge thread: handle the event on the main thread.
                        executor.execute { onChallengeEvent("interactiveBegin") }
                    }
                },
                "anizen",
            )
            // ANZ <--

            if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                try {
                    parentView = activity.findViewById(android.R.id.content) as? android.view.ViewGroup
                    parentView?.addView(createdWebView, 0, android.view.ViewGroup.LayoutParams(1080, 1920))
                    attachedToWindow = true
                } catch (e: Exception) {
                    // Fallback to detached view
                }
            }

            createdWebView.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    view.evaluateJavascript(
                        """
                        // Each override is isolated: a page that already made one non-configurable must not skip the rest.
                        try {
                            if ('webdriver' in navigator && navigator.webdriver) {
                                Object.defineProperty(navigator, 'webdriver', { get: () => false });
                            }
                        } catch (e) {}
                        try {
                            Object.defineProperty(navigator, 'languages', { get: () => ['en-US', 'en'] });
                        } catch (e) {}
                        try {
                            Object.defineProperty(navigator, 'plugins', { get: () => [
                                { description: "Portable Document Format", filename: "internal-pdf-viewer", name: "Chromium PDF Viewer" }
                            ] });
                        } catch (e) {}
                        try {
                            window.chrome = { runtime: {}, loadTimes: function() {}, csi: function() {} };
                        } catch (e) {}

                        // Override document focus & visibility
                        try { Object.defineProperty(document, 'hidden', { get: () => false }); } catch (e) {}
                        try { Object.defineProperty(document, 'visibilityState', { get: () => 'visible' }); } catch (e) {}
                        try { Object.defineProperty(document, 'hasFocus', { get: () => () => true }); } catch (e) {}
                        try { window.hasFocus = () => true; } catch (e) {}

                        // Listen for Cloudflare interactive challenges
                        try {
                            window.addEventListener('message', function(e) {
                                if (e.data && (e.data === 'interactiveBegin' || (typeof e.data === 'object' && e.data.event === 'interactiveBegin'))) {
                                    if (window.anizen && window.anizen.interactiveBegin) {
                                        window.anizen.interactiveBegin();
                                    }
                                }
                            });
                        } catch (e) {}
                        """.trimIndent(),
                        null,
                    )
                }

                override fun onPageFinished(view: WebView, url: String) {
                    // ANZ -->
                    if (isCloudFlareBypassed()) {
                        state.cloudflareBypassed = true
                        NetworkHelper.lastSolveAtMs = System.currentTimeMillis()
                        NetworkHelper.rememberSolveUa(originalRequest.url.host, cleanUserAgent)
                        latch.countDown()
                        return
                    }

                    val title = (view.title ?: "").lowercase()
                    if (title.contains("just a moment") ||
                        title.contains("attention required") ||
                        title.contains("un instant") ||
                        title.contains("einen moment") ||
                        title.contains("un momento") ||
                        title.contains("один момент")
                    ) {
                        state.challengeFound = true
                    }

                    if (url == challengeUrl && !state.challengeFound) {
                        // The first request didn't return the challenge, abort.
                        latch.countDown()
                        return
                    }

                    if (
                        state.solverJob?.isActive == true ||
                        interactiveChallenge.get() != null ||
                        state.automationStopped ||
                        state.interceptionFinished
                    ) {
                        return
                    }

                    // Dispatch native touch events through Android pipeline to bypass Turnstile
                    state.solverJob = CoroutineScope(Dispatchers.Default).launch {
                        val solved = CloudflareSolver.solve(view)
                        if (solved) {
                            for (i in 0 until 10) {
                                if (isCloudFlareBypassed()) {
                                    state.cloudflareBypassed = true
                                    NetworkHelper.lastSolveAtMs = System.currentTimeMillis()
                                    NetworkHelper.rememberSolveUa(originalRequest.url.host, cleanUserAgent)
                                    latch.countDown()
                                    return@launch
                                }
                                delay(500)
                            }
                        } else if (!state.cloudflareBypassed && !state.interceptionFinished) {
                            // Automated solving failed: hand the WebView to the user in a dialog.
                            state.automationStopped = true
                            handOffToUser()
                        }
                    }
                    // ANZ <--
                }

                // ANZ -->
                override fun onReceivedHttpError( // ANZ
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    if (request?.isForMainFrame == true) {
                        val statusCode = errorResponse?.statusCode
                        val isChallenge = (statusCode != null && statusCode in ERROR_CODES) ||
                            errorResponse?.responseHeaders?.any { (name, value) ->
                                name.equals("cf-mitigated", ignoreCase = true) &&
                                    value.trim().equals("challenge", ignoreCase = true)
                            } == true
                        if (isChallenge) {
                            // Found the Cloudflare challenge page.
                            state.challengeFound = true
                        } else {
                            // Unlock thread, the challenge wasn't found.
                            latch.countDown()
                        }
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) {
                        // Network error occurred on main frame, unlock thread.
                        latch.countDown()
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    // Not handling it kills the app; failing the bypass is enough.
                    logcat(LogPriority.ERROR) {
                        "WebView renderer gone during Cloudflare bypass: " +
                            "crashed=${detail.didCrash()}, url=$origRequestUrl"
                    }
                    state.isRenderProcessGone = true
                    latch.countDown()
                    return true
                }
                // ANZ <--
            }

            webview?.loadUrl(challengeUrl, headers)
        }

        val pollTimer = java.util.Timer()
        pollTimer.schedule(
            object : java.util.TimerTask() {
                override fun run() {
                    if (isCleared(originalRequest.url, previousClearance)) {
                        state.cloudflareBypassed = true
                        // ANZ -->
                        NetworkHelper.lastSolveAtMs = System.currentTimeMillis()
                        NetworkHelper.rememberSolveUa(originalRequest.url.host, cleanUserAgent)
                        // ANZ <--
                        latch.countDown()
                        pollTimer.cancel()
                        return
                    }

                    executeCatching {
                        webview?.evaluateJavascript(
                            """
                        (function() {
                            try {
                                var href = (document.location && document.location.href) || '';
                                if (href === '' || href === 'about:blank') return 'wait';
                                if (document.readyState !== 'interactive' && document.readyState !== 'complete') return 'wait';
                                var t = (document.title || '').toLowerCase();
                                if (t.indexOf('attention required') !== -1 || t.indexOf('access denied') !== -1) return 'error';
                                if (t.indexOf('just a moment') !== -1 || t.indexOf('un instant') !== -1 ||
                                    t.indexOf('einen moment') !== -1 || t.indexOf('un momento') !== -1 ||
                                    t.indexOf('один момент') !== -1) return 'wait';
                                if (document.querySelector('#challenge-running, #challenge-stage, #cf-challenge-running, .cf-browser-verification, #turnstile-wrapper, #cf-please-wait, script[src*="challenge-platform"]')) return 'wait';
                                if (!document.body || document.body.children.length === 0) return 'wait';
                                return 'ok';
                            } catch (e) { return 'wait'; }
                        })()
                            """.trimIndent(),
                        ) { result ->
                            if (result == "\"ok\"") {
                                if (isCloudFlareBypassed()) {
                                    state.cloudflareBypassed = true
                                    // ANZ -->
                                    NetworkHelper.lastSolveAtMs = System.currentTimeMillis()
                                    NetworkHelper.rememberSolveUa(originalRequest.url.host, cleanUserAgent)
                                    // ANZ <--
                                    latch.countDown()
                                    pollTimer.cancel()
                                }
                            }
                        }
                    }
                }
            },
            0L,
            1000L,
        )

        // ANZ -->
        var interrupted: InterruptedException? = null
        // ANZ <--
        try {
            // ANZ -->
            val resolved = try {
                latch.await(AUTO_SOLVE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (e: InterruptedException) {
                interrupted = e
                false
            }
            if (interrupted == null && !resolved) {
                // Automated solving gets no more time. Stop it and hand the challenge to the user when possible.
                state.automationStopped = true
                state.solverJob?.cancel()
                if (interactiveChallenge.get() != null || showChallengesProvider()) {
                    handOffToUser()
                    try {
                        latch.await(INTERACTIVE_TIMEOUT_MINUTES, TimeUnit.MINUTES)
                    } catch (e: InterruptedException) {
                        interrupted = e
                    }
                }
            }
            // ANZ <--
        } finally {
            pollTimer.cancel()
        }

        // ANZ -->
        state.interceptionFinished = true
        state.automationStopped = true
        state.solverJob?.cancel()
        // ANZ <--

        executeCatching {
            // ANZ -->
            interactiveChallenge.getAndSet(null)?.let(CloudflareChallengeQueue::remove)
            // ANZ <--
            if (
                !state.cloudflareBypassed &&
                !state.isRenderProcessGone &&
                !state.hasWebViewFailed &&
                webview?.isOutdated() == true
            ) {
                context.toast(MR.strings.information_webview_outdated, Toast.LENGTH_LONG)
            }
            webview?.run {
                if (attachedToWindow) {
                    try {
                        parentView?.removeView(this)
                    } catch (e: Exception) {}
                }
                // ANZ -->
                if (!state.isRenderProcessGone && !state.hasWebViewFailed) {
                    if (useIsolatedWorld) {
                        try {
                            WebViewCompat.removeWebMessageListener(
                                this,
                                WebViewCompat.getExecutionWorld(this, "anizen_cf"),
                                "anizenCf",
                            )
                        } catch (_: Exception) {
                        }
                    }
                    removeJavascriptInterface("anizen")
                    try {
                        widgetScriptHandler?.remove()
                    } catch (_: Exception) {
                    }
                    stopLoading()
                }
                // ANZ <--
            }
            android.webkit.CookieManager.getInstance().flush()
        }
        // ANZ -->
        executeCatching {
            webview?.destroy()
        }
        // ANZ <--

        // ANZ -->
        if (interrupted != null) throw interrupted
        // ANZ <--

        // Throw exception if we failed to bypass Cloudflare
        if (!state.cloudflareBypassed) {
            // ANZ -->
            // Another request, or the WebView screen, may have earned a clearance meanwhile; use it instead of
            // removing it.
            if (isCloudFlareBypassed()) return
            // A clearance from a failed challenge would only be rejected again.
            cookieManager.remove(originalRequest.url, COOKIE_NAMES, 0)
            android.webkit.CookieManager.getInstance().flush()
            // ANZ <--
            throw CloudflareBypassException()
        }
    }
}

private val ERROR_CODES = listOf(403, 503)
private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
private val COOKIE_NAMES = listOf("cf_clearance")

// ANZ -->
private const val SOLVE_GRACE_MS = 90_000L // ANZ
private const val AUTO_SOLVE_TIMEOUT_SECONDS = 30L // ANZ
private const val INTERACTIVE_TIMEOUT_MINUTES = 3L // ANZ

// An origin rule without a port only matches the scheme's default one.
private fun HttpUrl.origin(): String {
    return if (port == HttpUrl.defaultPort(scheme)) "$scheme://$host" else "$scheme://$host:$port"
}

// Runs in an isolated world so querying the Turnstile widget does not fail Cloudflare's check.
private val WIDGET_SCRIPT = """
    addEventListener("message", ({data}) => {
        if (data?.source !== "cloudflare-challenge" || data.event !== "interactiveBegin") return;
        anizenCf.postMessage("interactiveBegin");
        setInterval(() => {
            const widget = document.querySelector("input[name=cf-turnstile-response]")?.parentElement;
            if (!widget) return;
            widget.scrollIntoView({block: "center"});
            const {left, top, width, height} = widget.getBoundingClientRect();
            const rect = [left, top, left + Math.min(width, 300), top + height];
            anizenCf.postMessage(rect.map(edge => Math.round(edge * devicePixelRatio)).join());
        }, 200);
    })
""".trimIndent()
// ANZ <--

// Hoisted out of the interceptor body: these previously recompiled on every request.
private val ANIYOMI_USER_AGENT_REGEX = Regex("\\s+Aniyomi/\\S+", RegexOption.IGNORE_CASE)
private val ANIZEN_USER_AGENT_REGEX = Regex("\\s+AniZen/\\S+", RegexOption.IGNORE_CASE)
private val TACHIYOMI_USER_AGENT_REGEX = Regex("\\s+Tachiyomi/\\S+", RegexOption.IGNORE_CASE)
private val CHROME_VERSION_REGEX = Regex("Chrome/(\\d+)")

private class CloudflareBypassException : Exception()

object ActivityTracker : android.app.Application.ActivityLifecycleCallbacks {
    var activeActivity: java.lang.ref.WeakReference<android.app.Activity>? = null

    override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
    override fun onActivityStarted(activity: android.app.Activity) {}
    override fun onActivityResumed(activity: android.app.Activity) {
        activeActivity = java.lang.ref.WeakReference(activity)
    }
    override fun onActivityPaused(activity: android.app.Activity) {
        if (activeActivity?.get() == activity) {
            activeActivity = null
        }
    }
    override fun onActivityStopped(activity: android.app.Activity) {}
    override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
    override fun onActivityDestroyed(activity: android.app.Activity) {}
}
