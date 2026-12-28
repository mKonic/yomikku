package eu.kanade.tachiyomi.network.interceptor

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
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
import eu.kanade.tachiyomi.network.WebViewProxy
import eu.kanade.tachiyomi.util.system.isOutdated
import eu.kanade.tachiyomi.util.system.toWebViewHeaders
import eu.kanade.tachiyomi.util.system.toast
import exh.log.xLogE
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch

class CloudflareInterceptor(
    private val context: Context,
    private val cookieManager: AndroidCookieJar,
    defaultUserAgentProvider: () -> String,
    private val androidUserAgentProvider: () -> String,
) : WebViewInterceptor(context, defaultUserAgentProvider) {

    private val executor = ContextCompat.getMainExecutor(context)

    // Hosts whose challenge refused the source's user agent but passed with an Android one, which their next challenge is
    // solved with right away
    private val androidUserAgentHosts: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val listenerScript = """
        addEventListener("message", ({data}) => {
            if (data?.source === "cloudflare-challenge") {
                $BRIDGE?.postMessage(data.event);
            }
        })
    """.trimIndent()

    override fun shouldIntercept(response: Response): Boolean {
        // Check if Cloudflare anti-bot is on
        // Checking the cf-mitigated header is the official way to detect a Cloudflare challenge:
        // https://developers.cloudflare.com/cloudflare-challenges/challenge-types/challenge-pages/detect-response/
        return response.header("cf-mitigated") == "challenge" && response.header("Server") in SERVER_CHECK
    }

    override fun failedWhileQueued() = IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure))

    override fun getNonce(url: HttpUrl): String? = cookieManager.get(url).firstOrNull {
        it.name == "cf_clearance"
    }?.value

    override fun getSentNonce(response: Response): String? = response.networkResponse?.request?.header("Cookie").orEmpty()
        .split(";")
        .map { it.trim() }
        .firstOrNull { it.startsWith("cf_clearance=") }
        ?.substringAfter("=")

    /** Sends the [request], and again with an Android user agent if the clearance may only work with that one. */
    override fun send(chain: Interceptor.Chain, request: Request): Response = chain.proceed(request) { response ->
        val mayNeedAndroid = shouldIntercept(response) &&
            mayNeedAndroidUserAgent(request.header("User-Agent"), getNonce(response.request.url))
        if (mayNeedAndroid) androidUserAgentProvider() else null
    }

    override fun intercept(
        chain: Interceptor.Chain,
        request: Request,
        response: Response,
        nonce: String?,
    ): Response? {
        val challenged = response.request
        try {
            response.close()
            cookieManager.remove(challenged.url, COOKIE_NAMES, 0)
            // The clearance only works from the address it was earned from, so the WebView has to use OkHttp's.
            // Released after the WebView, which is destroyed on the main thread too.
            WebViewProxy.acquireBlocking().use { solve(request, challenged, nonce) }
            return null
        }
        // Because OkHttp's enqueue only handles IOExceptions, wrap the exception so that
        // we don't crash the entire app
        catch (e: CloudflareBypassException) {
            throw IOException(context.stringResource(MR.strings.information_cloudflare_bypass_failure), e)
        } catch (e: Exception) {
            // Throwing it cleared the flag, which whoever runs this thread may still check
            if (e is InterruptedException) Thread.currentThread().interrupt()
            throw IOException(e)
        }
    }

    private fun solve(request: Request, challenged: Request, nonce: String?) {
        val host = request.url.host
        val userAgents = challengeUserAgents(
            source = request.header("User-Agent"),
            sent = challenged.header("User-Agent"),
            android = androidUserAgentProvider(),
            isSourceRefused = host in androidUserAgentHosts,
        )
        val hasFallback = userAgents.size > 1
        try {
            resolveWithWebView(challenged.withUserAgent(userAgents.first()), nonce, hasFallback)
        } catch (e: CloudflareBypassException) {
            androidUserAgentHosts.remove(host)
            if (!e.isRejected || !hasFallback) throw e
            resolveWithWebView(challenged.withUserAgent(userAgents.last()), nonce, hasFallback = false)
            androidUserAgentHosts.add(host)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun resolveWithWebView(
        originalRequest: Request,
        originalNonce: String?,
        // Whether a refused challenge is solved once more with another user agent
        hasFallback: Boolean,
    ) {
        // We need to lock this thread until the WebView finds the challenge solution url, because
        // OkHttp doesn't support asynchronous interceptors.
        val latch = CountDownLatch(1)

        var webview: WebView? = null

        var challengeFound = false
        var cloudflareBypassed = false
        var failed = false
        var isInteractive = false
        var hasWebViewFailed = false
        var isRenderProcessGone = false

        var listenerScriptHandler: ScriptHandler? = null
        // Read once on the main thread, where the WebView APIs below run.
        var isolatedWorld = false

        val challengeUrl = if (originalRequest.method == "GET") {
            originalRequest.url.toString()
        } else {
            // WebView loads with GET; a POST endpoint may not serve a challenge on GET.
            originalRequest.url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
        }
        val headers = originalRequest.headers.toWebViewHeaders()

        // Anything the WebView throws on the main thread, like while it is being updated, would crash the app
        fun executeCatching(block: () -> Unit) = executor.execute {
            try {
                block()
            } catch (e: Throwable) {
                // Only the host, as this also goes to the log file and Crashlytics
                xLogE("WebView failed during Cloudflare bypass: host=${originalRequest.url.host}", e)
                hasWebViewFailed = true
                latch.countDown()
            }
        }

        executeCatching {
            webview = createWebView(originalRequest)

            with(webview) {
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }

            fun handleEvent(event: String) {
                when (event) {
                    // The challenge cannot be solved non-interactively, abort.
                    "interactiveBegin" -> {
                        isInteractive = true
                        latch.countDown()
                    }
                    "complete" -> failed = false
                    "fail" -> {
                        failed = true
                        latch.countDown()
                    }
                }
            }

            isolatedWorld = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD)
            if (isolatedWorld) {
                // An isolated world keeps the page from seeing the bridge.
                val world = WebViewCompat.getExecutionWorld(webview, BRIDGE)
                val allowedOrigins = setOf(originalRequest.url.origin())

                WebViewCompat.addWebMessageListener(webview, BRIDGE, allowedOrigins, world) {
                        _,
                        message,
                        _,
                        isMainFrame,
                        _,
                    ->
                    if (isMainFrame) message.data?.let(::handleEvent)
                }
                listenerScriptHandler = WebViewCompat.addJavaScriptOnEvent(
                    webview,
                    listenerScript,
                    WebViewCompat.INJECTION_EVENT_DOCUMENT_START,
                    allowedOrigins,
                    world,
                )
            } else {
                webview.addJavascriptInterface(
                    object {
                        // Called on the JavaBridge thread; the state it sets is read on the main thread
                        @Suppress("unused")
                        @JavascriptInterface
                        fun postMessage(event: String) = executor.execute { handleEvent(event) }
                    },
                    BRIDGE,
                )
            }

            webview.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (!failed && isBypassed(originalRequest.url, originalNonce)) {
                        cloudflareBypassed = true
                        latch.countDown()
                    }

                    if (url == challengeUrl) {
                        if (!challengeFound) {
                            // The first request didn't return the challenge, abort.
                            latch.countDown()
                        } else if (!isolatedWorld) {
                            // Listen for challenge events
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
                        if (errorResponse?.responseHeaders["cf-mitigated"] == "challenge") {
                            // Found the Cloudflare challenge page.
                            challengeFound = true
                        } else {
                            // Unlock thread, the challenge wasn't found.
                            latch.countDown()
                        }
                    }
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    // The renderer died; this WebView is unusable. Returning true keeps the app alive.
                    isRenderProcessGone = true
                    latch.countDown()
                    return true
                }
            }

            webview.loadUrl(challengeUrl, headers)
        }

        // The WebView has to be destroyed even if this thread is interrupted
        val interruption = try {
            latch.awaitFor30Seconds()
            null
        } catch (e: InterruptedException) {
            e
        }

        executeCatching {
            val isRetried = hasFallback && (isInteractive || failed)
            // After a failed setup, only destroy the WebView: what threw there may throw here too.
            // Only destroy can be called on a WebView whose renderer is gone. The toast must be shown
            // here, on the main thread: the interceptor's own thread has no looper.
            if (
                !cloudflareBypassed && !isRenderProcessGone && !hasWebViewFailed &&
                interruption == null && !isRetried && webview?.isOutdated() == true
            ) {
                // Prompt user to update WebView if it seems too outdated
                context.toast(MR.strings.information_webview_outdated, Toast.LENGTH_LONG)
            }

            webview?.let { view ->
                if (!isRenderProcessGone && !hasWebViewFailed) {
                    if (isolatedWorld) {
                        WebViewCompat.removeWebMessageListener(view, WebViewCompat.getExecutionWorld(view, BRIDGE), BRIDGE)
                    } else {
                        view.removeJavascriptInterface(BRIDGE)
                    }
                    listenerScriptHandler?.remove()
                    view.stopLoading()
                }
            }
        }
        // Apart from the block above, so it runs even if that one throws
        executeCatching {
            webview?.let { view ->
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }
        }

        if (interruption != null) throw interruption

        // Throw exception if we failed to bypass Cloudflare
        if (!cloudflareBypassed) {
            // The WebView screen may have earned a clearance meanwhile: retry with it rather than remove it.
            if (!failed && isBypassed(originalRequest.url, originalNonce)) return
            // A failed attempt can leave a clearance cookie the site no longer accepts.
            cookieManager.remove(originalRequest.url, COOKIE_NAMES, 0)
            throw CloudflareBypassException(isRejected = isInteractive || failed)
        }
    }
}

private const val BRIDGE = "komikku"
private val SERVER_CHECK = arrayOf("cloudflare-nginx", "cloudflare")
private val COOKIE_NAMES = listOf("cf_clearance")

private class CloudflareBypassException(
    /** Whether Cloudflare refused to let the WebView pass on its own, rather than the solve running out of time. */
    val isRejected: Boolean,
) : Exception()

/** Whether [userAgent] is of the browser that the WebView really is. */
internal fun isAndroidChrome(userAgent: String?): Boolean {
    return userAgent != null && "Android" in userAgent && "Chrome/" in userAgent
}

/**
 * Whether a request that was challenged with the [source]'s user agent may pass with an Android one: there is a
 * [clearance], which only works with the user agent that earned it. Whether there is one says more than what the
 * interceptor remembers, as a clearance covers the site's other subdomains too and outlives the app.
 */
internal fun mayNeedAndroidUserAgent(source: String?, clearance: String?): Boolean {
    return !isAndroidChrome(source) && !clearance.isNullOrBlank()
}

/**
 * Returns the user agents to solve a challenge with, in order.
 *
 * Cloudflare sees that the WebView isn't the browser that a desktop, iPhone or Firefox user agent claims, and asks the
 * user to prove they are human. The challenge is then solved as the Android Chrome the WebView is instead. The
 * source's own still goes first unless it [isSourceRefused], as the site may answer an Android one with another page.
 *
 * @param source the user agent of the source's request.
 * @param sent the one the challenged request was sent with. If it's neither of the others, an interceptor the source
 * added set it after this one ran, and would do so again: a clearance earned with another one wouldn't work.
 */
internal fun challengeUserAgents(
    source: String?,
    sent: String?,
    android: String,
    isSourceRefused: Boolean,
): List<String?> = when {
    isAndroidChrome(source) || (sent != source && sent != android) -> listOf(sent)
    isSourceRefused -> listOf(android)
    else -> listOf(source, android)
}

/**
 * Sends the [request], and again with the user agent that [fallbackUserAgent] returns for its response, if any. The
 * request's own user agent goes first because the site may not challenge every page, and may answer another user agent
 * with a page the source can't read. It is also the one a clearance earned in the WebView screen works with.
 */
internal fun Interceptor.Chain.proceed(
    request: Request,
    fallbackUserAgent: (Response) -> String?,
): Response {
    val response = proceed(request)
    val userAgent = fallbackUserAgent(response) ?: return response
    // An interceptor the source added runs after this one and replaced the user agent. It would do so again.
    if (response.request.header("User-Agent") != request.header("User-Agent")) return response
    response.close()
    return proceed(request.withUserAgent(userAgent))
}

/** Replaces the user agent, along with the client hints a source set to match its own. */
internal fun Request.withUserAgent(userAgent: String?): Request {
    if (userAgent == null || userAgent == header("User-Agent")) return this
    val builder = newBuilder().header("User-Agent", userAgent)
    headers.names()
        .filter { it.startsWith("Sec-CH-UA", ignoreCase = true) }
        .forEach(builder::removeHeader)
    return builder.build()
}
