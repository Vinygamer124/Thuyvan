package com.creatortools.thuyvan

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.MutableContextWrapper
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream

/** Những việc chỉ Activity làm được (xin quyền, chọn file, chọn album). */
interface UiHooks {
    val host: Activity
    fun showFileChooser(cb: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
    fun requestPhotoPermission()
    fun requestNotifPermission()
    fun pickAlbums()
    fun reattach()
}

/**
 * Giữ MỘT WebView duy nhất cho cả app: trang HTML (và toàn bộ trạng thái huấn luyện, worker) sống trong đó.
 * Activity chỉ gắn/tháo WebView khỏi giao diện; khi Activity đóng mà dịch vụ chạy ngầm còn sống thì trang vẫn chạy tiếp.
 */
object EngineHost {
    const val HOST = "appassets.androidplatform.net"
    private const val TAG = "CTWM"

    lateinit var app: Application
        private set
    val sampler: PhotoSampler by lazy { PhotoSampler(app) }
    @Volatile var ui: UiHooks? = null
    /** Trang báo đang huấn luyện hay không (cập nhật qua NativeBridge). */
    @Volatile var jsTraining = false
    @Volatile private var pageReady = false
    private var web: WebView? = null
    private val main = Handler(Looper.getMainLooper())
    private val pending = ArrayList<String>()

    fun init(a: Application) { app = a }

    fun runOnMain(r: Runnable) { if (Looper.myLooper() == Looper.getMainLooper()) r.run() else main.post(r) }

    /** Chỉ gọi trên luồng chính. */
    fun webView(): WebView = web ?: create().also { web = it }

    /** Chạy JS trong trang (an toàn từ mọi luồng); nếu trang chưa nạp xong thì xếp hàng. */
    fun eval(js: String) = main.post {
        val w = webView()
        if (pageReady) w.evaluateJavascript(js, null) else pending.add(js)
    }

    fun onPageReady() = main.post {
        pageReady = true
        val w = web ?: return@post
        for (js in pending) w.evaluateJavascript(js, null)
        pending.clear()
    }

    fun attach(activity: Activity, container: FrameLayout) {
        val w = webView()
        (w.context as MutableContextWrapper).baseContext = activity
        (w.parent as? ViewGroup)?.removeView(w)
        container.addView(w, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        w.onResume()
    }

    fun detach(container: FrameLayout, keepRunning: Boolean) {
        val w = web ?: return
        if (w.parent === container) container.removeView(w)
        (w.context as MutableContextWrapper).baseContext = app
        if (!keepRunning) w.onPause()
    }

    private fun rebuildAfterCrash() {
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        web = null; pageReady = false
        if (TrainingService.running) pending.add("window.__ctBg&&__ctBg.start()")
        webView()
        ui?.reattach()
    }

    private fun create(): WebView {
        val loader = WebViewAssetLoader.Builder()
            .setDomain(HOST)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(app))
            .addPathHandler("/bank/", BankHandler())
            .build()
        val wv = WebView(MutableContextWrapper(app))
        wv.setBackgroundColor(0xFF0B0A09.toInt())
        wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)   // giữ tiến trình render ưu tiên cao khi chạy ngầm
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        with(wv.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(false)
            textZoom = 100
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.host != HOST          // không cho trang điều hướng ra ngoài

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Log.w(TAG, "renderer gone, crash=${detail.didCrash()}")
                main.post { rebuildAfterCrash() }
                return true
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                val u = ui
                if (u == null) { cb.onReceiveValue(null); return true }
                return u.showFileChooser(cb, p)
            }

            private fun dialog(msg: String, r: JsResult, cancelable: Boolean): Boolean {
                val a = ui?.host
                if (a == null) { r.cancel(); return true }
                val b = AlertDialog.Builder(a).setMessage(msg)
                    .setPositiveButton("OK") { _, _ -> r.confirm() }
                    .setOnCancelListener { r.cancel() }
                if (cancelable) b.setNegativeButton("Hủy") { _, _ -> r.cancel() }
                b.show(); return true
            }

            override fun onJsConfirm(v: WebView, url: String, message: String, r: JsResult) = dialog(message, r, true)
            override fun onJsAlert(v: WebView, url: String, message: String, r: JsResult) = dialog(message, r, false)
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (BuildConfig.DEBUG) Log.d(TAG, "JS ${m.messageLevel()}: ${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                return true
            }
        }
        wv.addJavascriptInterface(NativeBridge(app), "Android")
        wv.loadUrl("https://$HOST/assets/index.html")
        return wv
    }

    /** /bank/<n> → n ô ảnh thật (n×6912 byte). Chạy trên luồng IO của WebView nên được phép chặn. */
    private class BankHandler : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            val n = path.trim('/').toIntOrNull()?.coerceIn(1, 512) ?: return null
            val bytes = try { sampler.nextBatch(n) } catch (t: Throwable) { ByteArray(0) }
            val headers = mapOf("Cache-Control" to "no-store", "X-Patches" to (bytes.size / PhotoSampler.PB).toString())
            return WebResourceResponse("application/octet-stream", null, 200, "OK", headers, ByteArrayInputStream(bytes))
        }
    }
}
