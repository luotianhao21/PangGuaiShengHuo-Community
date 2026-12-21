package io.github.luotianhao21.pangguai.community.app.captcha

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

/**
 * Full-screen WebView overlay hosting the Ali Cloud slider captcha.
 *
 * Mirrors the official client (`AliyunCaptchaManager.openVerifyView`): same 12 s init timeout, same
 * bridge name and method signatures, same "only `userDismiss` counts as a cancel" rule. The
 * captcha parameter travels from JS to Kotlin through a direct bridge method, is handed to the
 * caller once, and is never logged or persisted (the official client logged it; this app must not).
 *
 * All methods must be called on the main thread.
 */
class AliyunCaptchaOverlay(private val activity: Activity) {

    private val handler = Handler(Looper.getMainLooper())
    private var container: FrameLayout? = null
    private var webView: WebView? = null
    private var listener: ((CaptchaOutcome) -> Unit)? = null
    private var finished = false
    private var ready = false

    private val initTimeout = Runnable {
        if (!ready) finish(CaptchaOutcome.Failed("安全验证加载超时，请重试"))
    }

    val isShowing: Boolean get() = container != null

    fun show(onResult: (CaptchaOutcome) -> Unit): Boolean {
        if (container != null) return false
        val decor = activity.window?.decorView as? ViewGroup ?: return false
        if (activity.isFinishing || activity.isDestroyed) return false

        listener = onResult
        finished = false
        ready = false

        val root = FrameLayout(activity).apply { setBackgroundColor(Color.TRANSPARENT) }
        val view = WebView(activity)
        configure(view)
        root.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        decor.addView(
            root,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        container = root
        webView = view
        view.loadDataWithBaseURL(
            AliyunCaptchaHtml.BASE_URL,
            AliyunCaptchaHtml.HTML,
            "text/html",
            "UTF-8",
            null,
        )
        handler.postDelayed(initTimeout, AliyunCaptchaHtml.INIT_TIMEOUT_MILLIS)
        return true
    }

    /** Closes the overlay as a user cancel; safe to call repeatedly. */
    fun dismiss() = finish(CaptchaOutcome.UserDismissed)

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(view: WebView) {
        // Same settings as the official client; wide viewport keeps the slider crisp.
        with(view.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        view.setBackgroundColor(Color.TRANSPARENT)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.addJavascriptInterface(Bridge(), AliyunCaptchaHtml.BRIDGE_NAME)
        view.webViewClient = object : WebViewClient() {
            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                super.onReceivedError(view, request, error)
                // Main-frame load failure means the SDK can never become ready.
                if (request.isForMainFrame) {
                    finish(CaptchaOutcome.Failed("安全验证暂不可用，请稍后重试"))
                }
            }
        }
    }

    private fun finish(outcome: CaptchaOutcome) {
        if (finished) return
        finished = true
        handler.removeCallbacks(initTimeout)
        val callback = listener
        listener = null
        val view = webView
        webView = null
        val root = container
        container = null
        if (view != null) {
            runCatching { view.stopLoading() }
            runCatching { view.removeJavascriptInterface(AliyunCaptchaHtml.BRIDGE_NAME) }
            runCatching { view.loadUrl("about:blank") }
            runCatching { view.destroy() }
        }
        if (root != null) runCatching { (root.parent as? ViewGroup)?.removeView(root) }
        callback?.invoke(outcome)
    }

    /**
     * Bridge with the official method names. The JS side calls them directly; the captcha parameter
     * is kept in memory only and never written to a log.
     */
    private inner class Bridge {
        @JavascriptInterface
        fun captchaReady() {
            handler.post {
                ready = true
                handler.removeCallbacks(initTimeout)
            }
        }

        @JavascriptInterface
        fun getCaptchaVerifyParam(validate: String?) {
            handler.post {
                if (validate.isNullOrEmpty()) {
                    // The SDK reported success without a parameter: treat as a failed attempt.
                    finish(CaptchaOutcome.Failed("验证未通过，请重试"))
                } else {
                    finish(CaptchaOutcome.Verified(validate))
                }
            }
        }

        @JavascriptInterface
        fun captchaClose(reason: String?) {
            handler.post {
                if (AliyunCaptchaHtml.isUserDismiss(reason)) finish(CaptchaOutcome.UserDismissed)
            }
        }

        @JavascriptInterface
        fun captchaError(message: String?) {
            // No payload logging: only the fact that the SDK failed is recorded by the caller.
            handler.post { finish(CaptchaOutcome.Failed("安全验证暂不可用，请稍后重试")) }
        }
    }
}
