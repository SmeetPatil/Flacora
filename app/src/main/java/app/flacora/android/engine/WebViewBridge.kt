package app.flacora.android.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android's built-in Chromium WebView bridge (the Android counterpart to desktop CloakBrowser)
 * for protected sites that require real browser JS execution, cookies, or page inspection.
 */
class WebViewBridge(private val context: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isAvailable(): Boolean {
        return runCatching { WebView.getCurrentWebViewPackage() != null }.getOrDefault(true)
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun evaluatePage(
        url: String,
        script: String,
        timeoutMs: Long = 25_000L,
    ): Result<String> {
        val result = CompletableDeferred<Result<String>>()
        mainHandler.post {
            try {
                val webView = WebView(context.applicationContext)
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
                webView.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    userAgentString = webView.settings.userAgentString.replace("; wv", "")
                }

                var finished = false
                fun finish(res: Result<String>) {
                    if (finished) return
                    finished = true
                    webView.stopLoading()
                    webView.destroy()
                    result.complete(res)
                }

                webView.addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun postResult(payload: String) {
                            mainHandler.post { finish(Result.success(payload)) }
                        }

                        @JavascriptInterface
                        fun postError(error: String) {
                            mainHandler.post { finish(Result.failure(IllegalStateException(error))) }
                        }
                    },
                    "FlacoraBridge",
                )

                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, loadedUrl: String) {
                        view.evaluateJavascript(script, null)
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: WebResourceError,
                    ) {
                        if (request.isForMainFrame) {
                            finish(Result.failure(IllegalStateException("WebView error: ${error.description}")))
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView,
                        request: WebResourceRequest,
                        errorResponse: WebResourceResponse,
                    ) {
                        if (request.isForMainFrame && errorResponse.statusCode >= 500) {
                            finish(
                                Result.failure(
                                    IllegalStateException("HTTP ${errorResponse.statusCode} loading page"),
                                ),
                            )
                        }
                    }
                }
                webView.loadUrl(url)
            } catch (e: Exception) {
                result.complete(Result.failure(e))
            }
        }
        return withTimeoutOrNull(timeoutMs) {
            result.await()
        } ?: Result.failure(IllegalStateException("Browser task timed out."))
    }
}
