package eu.kanade.tachiyomi.network.interceptor

import android.annotation.SuppressLint
import android.content.Context
// ANZ -->
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
// ANZ <--
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import eu.kanade.tachiyomi.network.AndroidCookieJar
import eu.kanade.tachiyomi.util.system.isOutdated
import eu.kanade.tachiyomi.util.system.toast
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
    defaultUserAgentProvider: () -> String,
    // ANZ -->
    @Suppress("unused")
    private val showChallengesProvider: () -> Boolean = { true },
    // ANZ <--
) : WebViewInterceptor(context, defaultUserAgentProvider) {

    private val executor = ContextCompat.getMainExecutor(context)

    // Requests to a host share its lock while a challenge is solved under it alone, so concurrent requests wait for
    // one WebView instead of each opening their own
    private val hostLocks = ConcurrentHashMap<String, ReentrantReadWriteLock>()

    private val listenerScript = """
        addEventListener("message", ({data}) => {
            if (data?.source === "cloudflare-challenge") {
                anizen?.postMessage(data.event);
            }
        })
    """.trimIndent()

    // ANZ -->
    // Only for an isolated world: Cloudflare fails a challenge whose page is queried for the widget from its own world
    private val widgetScript = """
        addEventListener("message", ({data}) => {
            if (data?.source !== "cloudflare-challenge" || data.event !== "interactiveBegin") return;
            setInterval(() => {
                const widget = document.querySelector("input[name=cf-turnstile-response]")?.parentElement;
                if (!widget) return;
                widget.scrollIntoView({block: "center"});
                const {left, top, width, height} = widget.getBoundingClientRect();
                const rect = [left, top, left + Math.min(width, 300), top + height];
                anizen.postMessage(rect.map(edge => Math.round(edge * devicePixelRatio)).join());
            }, 200);
        })
    """.trimIndent()
    // ANZ <--

    override fun shouldIntercept(response: Response): Boolean {
        // ANZ -->
        val host = response.request.url.host
        if (host == "127.0.0.1" || host.equals("localhost", ignoreCase = true) || host == "::1" || host == "[::1]") {
            return false
        }
        // ANZ <--
        // Check if Cloudflare anti-bot is on
        // Checking the cf-mitigated header is the official way to detect a Cloudflare challenge:
        // https://developers.cloudflare.com/cloudflare-challenges/challenge-types/challenge-pages/detect-response/
        // ANZ -->
        val isChallenge = response.header("cf-mitigated")?.trim().equals("challenge", ignoreCase = true)
        val server = response.header("Server")?.trim()?.lowercase()
        val isCloudflare = server != null && server in SERVER_CHECK
        val isErrorCode = response.code in ERROR_CODES
        return (isChallenge && (isCloudflare || server == null)) || (isErrorCode && isCloudflare)
        // ANZ <--
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val lock = hostLocks.computeIfAbsent(request.url.host) { ReentrantReadWriteLock() }

        val (response, clearance) = lock.read {
            val response = chain.proceed(request)
            if (!shouldIntercept(response)) return response
            response to clearance(request.url)
        }

        // write releases the read hold of a request made from within another to the same host, like an extension
        // refreshing a token, which would otherwise wait on itself
        lock.write {
            // Another request may have solved the challenge while this one waited
            if (isCleared(request.url, clearance)) {
                response.close()
            } else {
                if (!prepareWebView()) return response
                solve(request, response, clearance)
            }
        }

        return chain.proceed(request)
    }

    override fun intercept(chain: Interceptor.Chain, request: Request, response: Response): Response {
        solve(request, response, clearance(request.url))
        return chain.proceed(request)
    }

    private fun clearance(url: HttpUrl): String? {
        return cookieManager.get(url).firstOrNull { it.name == "cf_clearance" }?.value
    }

    private fun isCleared(url: HttpUrl, previousClearance: String?): Boolean {
        val clearance = clearance(url)
        return !clearance.isNullOrBlank() && clearance != previousClearance
    }

    private fun solve(request: Request, response: Response, clearance: String?) {
        try {
            response.close()
            cookieManager.remove(request.url, COOKIE_NAMES, 0)
            resolveWithWebView(request, clearance)
        }
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        catch (e: CloudflareBypassException) {
            throw IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure), e)
        } catch (e: Exception) {
            throw IOException(e)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun resolveWithWebView(originalRequest: Request, originalClearance: String?) {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)

        var webview: WebView? = null
        var listenerScriptHandler: ScriptHandler? = null
        val useIsolatedWorld = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)

        var challengeFound = false
        var cloudflareBypassed = false
        var challengeFailed = false
        var isRenderProcessGone = false
        // ANZ -->
        val interactiveChallenge = AtomicReference<CloudflareChallenge?>(null)
        val host = originalRequest.url.host
        val cancelsBefore = CloudflareChallengeQueue.cancelCount(host)
        val mainHandler = Handler(Looper.getMainLooper())
        var fallbackRunnable: Runnable? = null
        // ANZ <--

        val origRequestUrl = originalRequest.url.toString()
        // A WebView can only load a page with GET, and loading the url of another method usually reaches an
        // endpoint that answers GET without a challenge to solve. The clearance covers the whole site, so it's
        // earned on the site's root page instead.
        val challengeUrl = if (originalRequest.method == "GET") {
            origRequestUrl
        } else {
            originalRequest.url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        }
        val headers = parseHeaders(originalRequest.headers)

        executor.execute {
            // ANZ -->
            val displayMetrics = context.resources.displayMetrics
            val webViewContext = ActivityTracker.activeActivity?.get() ?: context
            webview = createWebView(originalRequest, webViewContext).apply {
                val width = displayMetrics.widthPixels.coerceAtLeast(1)
                val height = displayMetrics.heightPixels.coerceAtLeast(1)
                layoutParams = ViewGroup.LayoutParams(width, height)
                measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                layout(0, 0, width, height)
                onResume()
                resumeTimers()
            }
            // ANZ <--
            val createdWebView = webview ?: run {
                latch.countDown()
                return@execute
            }

            // ANZ -->
            fun showInteractiveChallenge(reason: String) {
                if (interactiveChallenge.get() != null || cloudflareBypassed || challengeFailed || isRenderProcessGone) {
                    return
                }
                if (!showChallengesProvider() || CloudflareChallengeQueue.cancelCount(host) != cancelsBefore) {
                    logcat(LogPriority.WARN) { "Cloudflare: not showing overlay (reason=$reason, host=$host)" }
                    latch.countDown()
                    return
                }
                val challenge = CloudflareChallenge(host, createdWebView) {
                    CloudflareChallengeQueue.recordCancel(host)
                    latch.countDown()
                }
                if (CloudflareChallengeQueue.add(challenge)) {
                    logcat(LogPriority.INFO) { "Cloudflare: opened interactive overlay (reason=$reason, host=$host)" }
                    interactiveChallenge.set(challenge)
                } else {
                    logcat(LogPriority.WARN) { "Cloudflare: failed to enqueue overlay (no foreground collector, host=$host)" }
                    latch.countDown()
                }
            }
            // ANZ <--

            fun onChallengeEvent(event: String) {
                when (event) {
                    // ANZ -->
                    "interactiveBegin" -> {
                        fallbackRunnable?.let(mainHandler::removeCallbacks)
                        showInteractiveChallenge("interactiveBegin")
                    }
                    // ANZ <--
                    "fail" -> {
                        // ANZ -->
                        logcat(LogPriority.WARN) { "Cloudflare: challenge reported fail (host=$host)" }
                        // ANZ <--
                        challengeFailed = true
                        latch.countDown()
                    }
                    // ANZ -->
                    else -> {
                        val edges = event.split(',').mapNotNull { it.toIntOrNull() }
                        if (edges.size == 4) {
                            interactiveChallenge.get()?.widget?.value = Rect(edges[0], edges[1], edges[2], edges[3])
                        }
                    }
                    // ANZ <--
                }
            }

            if (useIsolatedWorld) {
                // An isolated world keeps the bridge out of the page's reach
                val world = WebViewCompat.getExecutionWorld(createdWebView, "anizen")
                val origins = setOf(originalRequest.url.origin())
                WebViewCompat.addWebMessageListener(createdWebView, "anizen", origins, world) { _, message, _, isMainFrame, _ ->
                    if (isMainFrame) message.data?.let(::onChallengeEvent)
                }
                listenerScriptHandler = WebViewCompat.addJavaScriptOnEvent(
                    createdWebView,
                    // ANZ -->
                    listenerScript + "\n" + widgetScript,
                    // ANZ <--
                    WebViewCompat.INJECTION_EVENT_DOCUMENT_START,
                    origins,
                    world,
                )
            } else {
                createdWebView.addJavascriptInterface(
                    object {
                        @Suppress("unused")
                        @JavascriptInterface
                        fun postMessage(event: String) = executor.execute { onChallengeEvent(event) }
                    },
                    "anizen",
                )
            }

            createdWebView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    // ANZ -->
                    logcat(LogPriority.DEBUG) {
                        "Cloudflare: onPageFinished url=$url title=${view.title} challengeFound=$challengeFound"
                    }
                    // ANZ <--
                    if (!challengeFailed && isCleared(originalRequest.url, originalClearance)) {
                        cloudflareBypassed = true
                        latch.countDown()
                    }

                    if (url == challengeUrl) {
                        if (!challengeFound) {
                            // The first request didn't return the challenge, abort.
                            latch.countDown()
                        } else {
                            if (!useIsolatedWorld) {
                                view.evaluateJavascript(listenerScript, null)
                            }
                            // ANZ -->
                            if (interactiveChallenge.get() == null && fallbackRunnable == null) {
                                fallbackRunnable = Runnable {
                                    showInteractiveChallenge("fallback-timeout")
                                }.also { mainHandler.postDelayed(it, FALLBACK_OVERLAY_DELAY_MS) }
                            }
                            // ANZ <--
                        }
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?,
                ) {
                    if (request?.isForMainFrame == true) {
                        // ANZ -->
                        val statusCode = errorResponse?.statusCode
                        val cfMitigated = errorResponse?.responseHeaders?.entries?.firstOrNull { (name, _) ->
                            name.equals("cf-mitigated", ignoreCase = true)
                        }?.value
                        logcat(LogPriority.DEBUG) {
                            "Cloudflare: onReceivedHttpError status=$statusCode cf-mitigated=$cfMitigated url=${request.url}"
                        }
                        val isChallenge = (statusCode != null && statusCode in ERROR_CODES) ||
                            cfMitigated?.trim().equals("challenge", ignoreCase = true)
                        if (isChallenge) {
                            // Found the Cloudflare challenge page.
                            challengeFound = true
                        } else {
                            // Unlock thread, the challenge wasn't found.
                            latch.countDown()
                        }
                        // ANZ <--
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    // Not handling it kills the app, failing the bypass is enough
                    logcat(LogPriority.ERROR) {
                        "WebView renderer gone during Cloudflare bypass: crashed=${detail.didCrash()}, " +
                            "priority=${detail.rendererPriorityAtExit()}, url=$origRequestUrl"
                    }
                    isRenderProcessGone = true
                    latch.countDown()
                    return true
                }
            }

            createdWebView.loadUrl(challengeUrl, headers)
        }

        // ANZ -->
        val resolved = latch.await(30, TimeUnit.SECONDS)
        if (!resolved && interactiveChallenge.get() != null) {
            latch.await(3, TimeUnit.MINUTES)
        }
        // ANZ <--

        executor.execute {
            // ANZ -->
            fallbackRunnable?.let(mainHandler::removeCallbacks)
            interactiveChallenge.getAndSet(null)?.let(CloudflareChallengeQueue::remove)
            // ANZ <--
            // Only destroy can be called on a WebView whose renderer is gone
            if (!cloudflareBypassed && !isRenderProcessGone && webview?.isOutdated() == true) {
                // Prompt user to update WebView if it seems too outdated
                context.toast(MR.strings.information_webview_outdated, Toast.LENGTH_LONG)
            }

            webview?.run {
                if (!isRenderProcessGone) {
                    if (useIsolatedWorld) {
                        WebViewCompat.removeWebMessageListener(
                            this,
                            WebViewCompat.getExecutionWorld(this, "anizen"),
                            "anizen",
                        )
                    } else {
                        removeJavascriptInterface("anizen")
                    }
                    listenerScriptHandler?.remove()
                    stopLoading()
                }
                // ANZ -->
                (parent as? ViewGroup)?.removeView(this)
                // ANZ <--
                destroy()
            }
        }

        // Throw exception if we failed to bypass Cloudflare
        if (!cloudflareBypassed) {
            // A clearance from a failed challenge would only be rejected again
            cookieManager.remove(originalRequest.url, COOKIE_NAMES, 0)
            throw CloudflareBypassException()
        }
    }
}

// An origin rule without a port only matches the scheme's default one
private fun HttpUrl.origin(): String {
    return if (port == HttpUrl.defaultPort(scheme)) "$scheme://$host" else "$scheme://$host:$port"
}

// ANZ -->
private const val FALLBACK_OVERLAY_DELAY_MS = 6_000L
private val ERROR_CODES = listOf(403, 503)

// ANZ <--
private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
private val COOKIE_NAMES = listOf("cf_clearance")

private class CloudflareBypassException : Exception()

// ANZ -->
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
// ANZ <--
