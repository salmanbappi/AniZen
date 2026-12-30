package eu.kanade.tachiyomi.network.interceptor

import android.annotation.SuppressLint
import android.content.Context
// ANZ -->
import android.graphics.Rect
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
// ANZ -->
import eu.kanade.tachiyomi.network.NetworkHelper
// ANZ <--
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
// ANZ <--
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class CloudflareInterceptor(
    private val context: Context,
    private val cookieManager: AndroidCookieJar,
    defaultUserAgentProvider: () -> String,
    // ANZ -->
    private val showChallengesProvider: () -> Boolean = { true },
    // ANZ <--
) : WebViewInterceptor(context, defaultUserAgentProvider) {

    private val executor = ContextCompat.getMainExecutor(context)

    // Requests to a host share its lock while a challenge is solved under it alone, so concurrent requests wait for
    // one WebView instead of each opening their own
    private val hostLocks = ConcurrentHashMap<String, ReentrantReadWriteLock>()

    // ANZ -->
    // How often the user cancelled a host's challenge
    private val hostCancels = ConcurrentHashMap<String, Int>()
    // ANZ <--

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
        // Check if Cloudflare anti-bot is on
        // Checking the cf-mitigated header is the official way to detect a Cloudflare challenge:
        // https://developers.cloudflare.com/cloudflare-challenges/challenge-types/challenge-pages/detect-response/
        // ANZ -->
        val isCloudflare = response.header("Server")?.trim()?.lowercase() in SERVER_CHECK
        val isChallenge = response.header("cf-mitigated")?.trim().equals("challenge", ignoreCase = true)
        return (isChallenge || response.code in ERROR_CODES) && isCloudflare
        // ANZ <--
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val lock = hostLocks.computeIfAbsent(request.url.host) { ReentrantReadWriteLock() }
        // ANZ -->
        val cancels = hostCancels[request.url.host]
        // ANZ <--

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
                // ANZ -->
                // The user was asked while this one waited, don't ask again
                if (hostCancels[request.url.host] != cancels) {
                    response.close()
                    throw bypassFailure(CloudflareBypassException())
                }
                // ANZ <--
                if (!prepareWebView()) return response
                solve(request, response, clearance)
            }
        }

        // ANZ -->
        val retryResponse = chain.proceed(request)
        if (shouldIntercept(retryResponse)) {
            logcat(LogPriority.WARN) {
                "Cloudflare: retry still challenged (host=${request.url.host}, code=${retryResponse.code}, " +
                    "cf-mitigated=${retryResponse.header("cf-mitigated")})"
            }
        }
        return retryResponse
        // ANZ <--
    }

    override fun intercept(chain: Interceptor.Chain, request: Request, response: Response): Response {
        solve(request, response, clearance(request.url))
        // ANZ -->
        val retryResponse = chain.proceed(request)
        if (shouldIntercept(retryResponse)) {
            logcat(LogPriority.WARN) {
                "Cloudflare: retry still challenged (host=${request.url.host}, code=${retryResponse.code}, " +
                    "cf-mitigated=${retryResponse.header("cf-mitigated")})"
            }
        }
        return retryResponse
        // ANZ <--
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
            // ANZ -->
            throw bypassFailure(e)
            // ANZ <--
        } catch (e: Exception) {
            throw IOException(e)
        }
    }

    // ANZ -->
    private fun bypassFailure(cause: CloudflareBypassException): IOException {
        return IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure), cause)
    }
    // ANZ <--

    @SuppressLint("SetJavaScriptEnabled")
    private fun resolveWithWebView(originalRequest: Request, originalClearance: String?) {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)

        var webview: WebView? = null
        // ANZ -->
        var challenge: CloudflareChallenge? = null
        // ANZ <--
        var listenerScriptHandler: ScriptHandler? = null
        val useIsolatedWorld = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)

        var challengeFound = false
        var cloudflareBypassed = false
        var challengeFailed = false
        var isRenderProcessGone = false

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
            webview = createWebView(originalRequest)
            val createdWebView = webview ?: run {
                latch.countDown()
                return@execute
            }

            fun onChallengeEvent(event: String) {
                // ANZ -->
                logcat(LogPriority.DEBUG) { "Cloudflare: event=$event (host=${originalRequest.url.host})" }
                // ANZ <--
                when (event) {
                    // ANZ -->
                    // The challenge cannot be solved non-interactively, leave it to the user or abort.
                    "interactiveBegin" -> {
                        if (challenge != null) return
                        val host = originalRequest.url.host
                        val interactive = CloudflareChallenge(host, createdWebView) {
                            hostCancels.merge(host, 1, Int::plus)
                            latch.countDown()
                        }
                        if (CloudflareChallengeQueue.add(interactive, showChallengesProvider())) {
                            challenge = interactive
                        } else {
                            latch.countDown()
                        }
                    }
                    // ANZ <--
                    "fail" -> {
                        challengeFailed = true
                        latch.countDown()
                    }
                    // ANZ -->
                    else -> {
                        val edges = event.split(',').mapNotNull { it.toIntOrNull() }
                        if (edges.size == 4) {
                            challenge?.widget?.value = Rect(edges[0], edges[1], edges[2], edges[3])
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
                    val isInterstitial = url.contains("__cf_chl_") ||
                        url.contains("__cf_") ||
                        view.title?.trim().equals("Just a moment...", ignoreCase = true)
                    if (!challengeFailed && isCleared(originalRequest.url, originalClearance) && !isInterstitial) {
                        NetworkHelper.rememberSolveUa(originalRequest.url.host, view.settings.userAgentString)
                        logcat(LogPriority.DEBUG) {
                            "Cloudflare: cleared (host=${originalRequest.url.host}, url=$url, title=${view.title})"
                        }
                        cloudflareBypassed = true
                        latch.countDown()
                    }
                    // ANZ <--

                    if (url == challengeUrl) {
                        if (!challengeFound) {
                            // The first request didn't return the challenge, abort.
                            latch.countDown()
                        } else if (!useIsolatedWorld) {
                            view.evaluateJavascript(listenerScript, null)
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
                        val cfMitigated = errorResponse?.responseHeaders?.entries?.firstOrNull { (name, _) ->
                            name.equals("cf-mitigated", ignoreCase = true)
                        }?.value
                        val isChallenge = cfMitigated?.trim().equals("challenge", ignoreCase = true) ||
                            errorResponse?.statusCode in ERROR_CODES
                        logcat(LogPriority.DEBUG) {
                            "Cloudflare: onReceivedHttpError status=${errorResponse?.statusCode} " +
                                "cf-mitigated=$cfMitigated url=${request.url} isChallenge=$isChallenge"
                        }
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

        latch.awaitFor30Seconds()
        // ANZ -->
        if (challenge != null) latch.await(3, TimeUnit.MINUTES)
        // ANZ <--

        executor.execute {
            // ANZ -->
            challenge?.let(CloudflareChallengeQueue::remove)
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
private val ERROR_CODES = listOf(403, 503)

// ANZ <--
private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
private val COOKIE_NAMES = listOf("cf_clearance")

private class CloudflareBypassException : Exception()
