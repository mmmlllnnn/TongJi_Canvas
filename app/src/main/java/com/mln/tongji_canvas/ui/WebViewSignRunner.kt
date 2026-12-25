package com.mln.tongji_canvas.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.mln.tongji_canvas.data.SignInClient
import com.mln.tongji_canvas.data.SignResult
import com.mln.tongji_canvas.data.SignStatus
import com.mln.tongji_canvas.data.UserSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * Clean Chromium WebView runner that serially isolates cookies per account,
 * strips X-Requested-With when supported, and fast-aborts SSO redirects.
 */
object WebViewSignRunner {
    private const val CANVAS_HOST = "canvas.tongji.edu.cn"
    private const val MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 13; SM-G998B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/139.0.0.0 Mobile Safari/537.36"
    private val cookieMutex = Mutex()
    private const val SNAPSHOT_JS = """
        (function() {
            try {
                var text = (document.body && (document.body.innerText || document.body.textContent)) || '';
                var html = (document.documentElement && document.documentElement.outerHTML) || '';
                return JSON.stringify({
                    href: location.href,
                    readyState: document.readyState || '',
                    text: text.slice(0, 4000),
                    html: html.slice(0, 260000)
                });
            } catch (e) {
                return JSON.stringify({ href: location.href, text: '', html: '' });
            }
        })();
    """

    private suspend fun removeAllCookiesAwait(cm: CookieManager) = suspendCancellableCoroutine { cont ->
        cm.removeAllCookies { _ ->
            if (cont.isActive) cont.resume(Unit)
        }
    }

    private suspend fun setCookieAwait(cm: CookieManager, url: String, value: String) =
        suspendCancellableCoroutine { cont ->
            cm.setCookie(url, value) { _ ->
                if (cont.isActive) cont.resume(Unit)
            }
        }

    private suspend fun evaluateSnapshot(webView: WebView): JSONObject? =
        withContext(Dispatchers.Main) {
            val raw = withTimeoutOrNull(2_000L) {
                suspendCancellableCoroutine<String?> { cont ->
                    webView.evaluateJavascript(SNAPSHOT_JS) { value ->
                        if (cont.isActive) cont.resume(value)
                    }
                }
            } ?: return@withContext null
            try {
                val decoded = JSONTokener(raw).nextValue() as? String ?: return@withContext null
                JSONObject(decoded)
            } catch (_: Exception) {
                null
            }
        }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sign(hostContainer: FrameLayout, session: UserSession, url: String): SignResult {
        val started = System.nanoTime()
        fun elapsedMs() = (System.nanoTime() - started) / 1_000_000L

        if (!SignInClient.validTarget(url)) {
            return SignResult(SignStatus.FAILED, "签到二维码无效", elapsedMs = elapsedMs())
        }
        val sessionCookie = SignInClient.extractSessionCookie(session.accessToken)
            ?: return SignResult(SignStatus.CREDENTIAL_EXPIRED, "账号缺少 Canvas 登录凭据", elapsedMs = elapsedMs())

        return cookieMutex.withLock {
            var webView: WebView? = null
            var redirectedToSso = false
            var lastMainHttpCode: Int? = null
            val firstPageFinished = CompletableDeferred<Unit>()

            try {
                withContext(Dispatchers.Main) {
                    val wv = WebView(hostContainer.context)
                    webView = wv
                    hostContainer.removeAllViews()
                    hostContainer.addView(wv, FrameLayout.LayoutParams(1, 1))

                    wv.settings.javaScriptEnabled = true
                    wv.settings.domStorageEnabled = true
                    wv.settings.cacheMode = WebSettings.LOAD_DEFAULT
                    wv.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    wv.settings.userAgentString = MOBILE_CHROME_UA
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                        WebSettingsCompat.setRequestedWithHeaderOriginAllowList(wv.settings, emptySet())
                    }

                    wv.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val reqUrl = request?.url?.toString().orEmpty()
                            if (reqUrl.contains("iam.tongji.edu.cn", ignoreCase = true)) {
                                redirectedToSso = true
                                lastMainHttpCode = 302
                                if (!firstPageFinished.isCompleted) {
                                    firstPageFinished.complete(Unit)
                                }
                                return true
                            }
                            return !(reqUrl.startsWith("http://") || reqUrl.startsWith("https://"))
                        }

                        override fun onPageFinished(view: WebView?, pageUrl: String?) {
                            super.onPageFinished(view, pageUrl)
                            if (pageUrl?.contains("iam.tongji.edu.cn", ignoreCase = true) == true) {
                                redirectedToSso = true
                            }
                            if (!firstPageFinished.isCompleted) {
                                firstPageFinished.complete(Unit)
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            super.onReceivedHttpError(view, request, errorResponse)
                            if (request?.isForMainFrame == true) {
                                lastMainHttpCode = errorResponse?.statusCode
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            super.onReceivedError(view, request, error)
                            if (request?.isForMainFrame == true && !firstPageFinished.isCompleted) {
                                firstPageFinished.complete(Unit)
                            }
                        }
                    }

                    val cm = CookieManager.getInstance()
                    removeAllCookiesAwait(cm)
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(wv, true)
                    setCookieAwait(
                        cm,
                        "https://$CANVAS_HOST",
                        "_canvas_middle_session=$sessionCookie; Path=/; Secure"
                    )
                    cm.flush()
                    wv.loadUrl(url)
                }

                val loaded = withTimeoutOrNull(12_000L) {
                    firstPageFinished.await()
                    true
                } ?: false

                if (redirectedToSso) {
                    return@withLock SignResult(
                        status = SignStatus.CREDENTIAL_EXPIRED,
                        message = "登录已失效，请重新导入账号",
                        httpCode = 302,
                        elapsedMs = elapsedMs()
                    )
                }
                if (!loaded) {
                    return@withLock SignResult(
                        status = SignStatus.NETWORK_ERROR,
                        message = "网络请求超时，请重新扫码重试",
                        elapsedMs = elapsedMs()
                    )
                }

                var result = SignResult(SignStatus.FAILED, "未识别的签到结果", lastMainHttpCode ?: 200)
                val pollDeadline = System.nanoTime() + 2_500_000_000L
                val activeWv = webView
                while (activeWv != null) {
                    val snap = evaluateSnapshot(activeWv)
                    if (snap != null) {
                        val href = snap.optString("href")
                        if (href.contains("iam.tongji.edu.cn", ignoreCase = true)) {
                            return@withLock SignResult(
                                status = SignStatus.CREDENTIAL_EXPIRED,
                                message = "登录已失效，请重新导入账号",
                                httpCode = 302,
                                elapsedMs = elapsedMs()
                            )
                        }
                        val classified = SignInClient.classifyVisibleText(
                            snap.optString("text"),
                            lastMainHttpCode ?: 200
                        )
                        result = classified.copy(html = snap.optString("html").takeIf { it.isNotBlank() })
                        if (classified.status == SignStatus.SUCCESS ||
                            classified.status == SignStatus.ALREADY_SIGNED ||
                            classified.status == SignStatus.QR_EXPIRED ||
                            classified.status == SignStatus.NOT_ENROLLED ||
                            classified.status == SignStatus.CREDENTIAL_EXPIRED
                        ) {
                            break
                        }
                        if (snap.optString("readyState") == "complete" && classified.status == SignStatus.FAILED) {
                            break
                        }
                    }
                    if (System.nanoTime() >= pollDeadline) break
                    delay(200L)
                }
                result.copy(elapsedMs = elapsedMs())
            } catch (_: Exception) {
                SignResult(
                    status = SignStatus.NETWORK_ERROR,
                    message = "签到请求失败，请重新扫码重试",
                    elapsedMs = elapsedMs()
                )
            } finally {
                withContext(Dispatchers.Main) {
                    try {
                        val cm = CookieManager.getInstance()
                        removeAllCookiesAwait(cm)
                        cm.flush()
                    } catch (_: Exception) {
                    }
                    try {
                        webView?.stopLoading()
                        hostContainer.removeAllViews()
                        webView?.destroy()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
}
