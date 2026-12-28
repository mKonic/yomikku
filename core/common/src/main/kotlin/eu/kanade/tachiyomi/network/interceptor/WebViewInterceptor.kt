package eu.kanade.tachiyomi.network.interceptor

import android.content.Context
import android.os.Build
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.WebViewUtil
import eu.kanade.tachiyomi.util.system.setDefaultSettings
import eu.kanade.tachiyomi.util.system.setUserAgent
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.DelicateCoroutinesApi
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import tachiyomi.core.common.util.lang.launchUI
import tachiyomi.i18n.MR
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

abstract class WebViewInterceptor(
    private val context: Context,
    private val defaultUserAgentProvider: () -> String,
) : Interceptor {

    /**
     * When this is called, it initializes the WebView if it wasn't already. We use this to avoid
     * blocking the main thread too much. If used too often we could consider moving it to the
     * Application class.
     */
    private val initWebView by lazy {
        // Crashes on some devices. We skip this in some cases since the only impact is slower
        // WebView init in those rare cases.
        // See https://bugs.chromium.org/p/chromium/issues/detail?id=1279562
        if (DeviceUtil.isMiui || (Build.VERSION.SDK_INT == Build.VERSION_CODES.S && DeviceUtil.isSamsung)) {
            return@lazy
        }

        try {
            WebSettings.getDefaultUserAgent(context)
        } catch (_: Exception) {
            // Avoid some crashes like when Chrome/WebView is being updated.
        }
    }

    // KMK --> one challenge per host at a time (mihonapp/mihon#3858)
    private val hostLocks = HostLocks()

    // Challenges tried per host, solved or not. Only changed under the host's write lock.
    private val attempts = ConcurrentHashMap<String, Int>()
    // KMK <--

    // Which of a host's attempts was the last for each site it redirects to: an attempt for another site says nothing
    // about this one's challenge. The same host when nothing was redirected.
    private val lastAttempts = ConcurrentHashMap<Pair<String, String>, Int>()

    /** Thrown to requests that queued behind an attempt at the challenge which failed. */
    protected open fun failedWhileQueued(): IOException = IOException("Challenge failed for a request ahead")

    abstract fun shouldIntercept(response: Response): Boolean

    /** The value that changes once the challenge for [url] has been passed, like a clearance cookie. */
    abstract fun getNonce(url: HttpUrl): String?

    /** The nonce the request behind [response] was sent with. */
    abstract fun getSentNonce(response: Response): String?

    open fun isBypassed(url: HttpUrl, oldNonce: String?): Boolean = getNonce(url).let {
        !it.isNullOrBlank() && it != oldNonce
    }

    /** Sends [request], before the challenge and again once it is passed. */
    protected open fun send(chain: Interceptor.Chain, request: Request): Response = chain.proceed(request)

    /**
     * Resolves the challenge in [response], on the site it was redirected to if any. Returns the response to hand back,
     * or null to send [request] again once the challenge is passed.
     */
    abstract fun intercept(chain: Interceptor.Chain, request: Request, response: Response, nonce: String?): Response?

    override fun intercept(chain: Interceptor.Chain): Response = intercept(chain, isRetry = false)

    private fun intercept(chain: Interceptor.Chain, isRetry: Boolean): Response {
        val request = chain.request()
        val host = request.url.host
        var passedMeanwhile = false

        hostLocks.withLock(host) { lock ->
            // Only wait here for a challenge being solved, and send the request without the lock: a source's interceptor
            // can wait for its own request to the same host on another thread, and that one would never get the write
            // lock while this one held the read lock. The nonce is read first, to notice one earned in the meantime by
            // the WebView screen or a request to another subdomain.
            val (nonceBefore, attempt) = lock.read { getNonce(request.url) to (attempts[host] ?: 0) }
            val response = send(chain, request)
            if (!shouldIntercept(response)) return response

            // After a redirect the challenge has to be solved, and its nonce is stored, where the redirect led.
            val challengedUrl = response.request.url
            val nonce = if (challengedUrl.origin() == request.url.origin()) nonceBefore else getSentNonce(response)
            val site = host to challengedUrl.host

            lock.write {
                if (chain.call().isCanceled()) {
                    // The wait for another request's attempt can outlast the need for this one.
                    response.close()
                    throw IOException("Canceled")
                }
                if (isBypassed(challengedUrl, nonce)) {
                    // Another request passed the challenge while this one waited for the lock.
                    response.close()
                    passedMeanwhile = true
                    return@write
                }
                if ((lastAttempts[site] ?: 0) > attempt) {
                    // Another request tried while this one waited and failed: another WebView would only fail
                    // again, keeping every request to the host waiting up to 30 seconds each.
                    response.close()
                    throw failedWhileQueued()
                }
                try {
                    resolve(chain, request, response, nonce)?.let { return it }
                } finally {
                    lastAttempts[site] = attempts.merge(host, 1, Int::plus)!!
                }
            }
        }

        // The other request's nonce may not work here either: go round once more and solve the challenge then.
        if (passedMeanwhile && !isRetry) return intercept(chain, isRetry = true)
        return send(chain, request)
    }

    @OptIn(DelicateCoroutinesApi::class)
    private fun resolve(chain: Interceptor.Chain, request: Request, response: Response, nonce: String?): Response? {
        if (!WebViewUtil.supportsWebView(context)) {
            launchUI {
                context.toast(MR.strings.information_webview_required, Toast.LENGTH_LONG)
            }
            return response
        }
        initWebView

        return intercept(chain, request, response, nonce)
    }

    fun CountDownLatch.awaitFor30Seconds() {
        await(30, TimeUnit.SECONDS)
    }

    fun createWebView(request: Request): WebView {
        return WebView(context).apply {
            setDefaultSettings()
            // Avoid sending empty User-Agent, Chromium WebView will reset to default if empty
            setUserAgent(request.header("User-Agent") ?: defaultUserAgentProvider())
        }
    }
}

/** The url's origin. An origin rule without a port only matches the scheme's default one, so others are spelled out. */
internal fun HttpUrl.origin(): String {
    return if (port == HttpUrl.defaultPort(scheme)) "$scheme://$host" else "$scheme://$host:$port"
}

/**
 * A read-write lock per host. Entries past [MAX_HOSTS] are dropped oldest first, but never while a request holds
 * them: each entry carries a second lock that pins it for as long as it is in use.
 */
private class HostLocks {
    private val entries = object : LinkedHashMap<String, Pair<ReentrantReadWriteLock, ReentrantReadWriteLock>>() {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Pair<ReentrantReadWriteLock, ReentrantReadWriteLock>>,
        ): Boolean {
            if (size > MAX_HOSTS) {
                val pin = eldest.value.second.writeLock()
                if (pin.tryLock()) {
                    try {
                        remove(eldest.key)
                    } finally {
                        pin.unlock()
                    }
                }
            }
            return false
        }
    }

    inline fun <T> withLock(host: String, block: (ReentrantReadWriteLock) -> T): T {
        val (lock, pin) = synchronized(entries) {
            val entry = entries.getOrPut(host) { ReentrantReadWriteLock() to ReentrantReadWriteLock() }
            entry.first to entry.second.readLock().apply { lock() }
        }
        try {
            return block(lock)
        } finally {
            pin.unlock()
        }
    }

    private companion object {
        const val MAX_HOSTS = 256
    }
}
