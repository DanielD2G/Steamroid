package com.droiddeck.launcher.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droiddeck.launcher.steam.SteamWeb
import com.droiddeck.launcher.stores.Store
import com.droiddeck.launcher.stores.StoresState
import org.json.JSONArray

/** Steam's pages inside the launcher: one view, signed in as the account, that a controller can move around. */
internal object SteamBrowser {
    var url by mutableStateOf("")
        private set
    /** Below 1 while a page loads. */
    var progress by mutableFloatStateOf(1f)
        private set
    var canBack by mutableStateOf(false)
        private set
    var canForward by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    /** What the page on screen asks of the launcher. */
    interface Host {
        fun openGame(appId: Int)
        fun leave()
        fun above()
    }

    var host: Host? = null

    private class PadWebView(context: Activity) : WebView(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean = key(event) || super.dispatchKeyEvent(event)
    }

    private var view: PadWebView? = null
    private var owner: Activity? = null
    private var inStore = false
    private var forgetPast = false
    @Volatile private var libraryChanged = false

    /** Opens [target], or the store where it was left when null. */
    fun visit(activity: Activity, target: String?) {
        val known = view != null && owner === activity
        val stay = target == null && inStore && known
        inStore = target == null
        if (stay) return
        forgetPast = known
        val to = target ?: SteamWeb.STORE
        url = to
        failed = false
        progress = 0f
        canBack = false
        canForward = false
        load(activity, if (known) view!! else open(activity))
    }

    /** The view with the page; one that is not there any more is made again where it was. */
    fun attach(activity: Activity): WebView = view?.takeIf { owner === activity } ?: open(activity).also {
        if (url.isEmpty()) { url = SteamWeb.STORE; inStore = true }
        load(activity, it)
    }

    private fun open(activity: Activity): PadWebView {
        close()
        return create(activity).also { view = it; owner = activity }
    }

    private fun load(activity: Activity, web: PadWebView) {
        val to = url
        SteamWeb.signIn(activity) { if (view === web && url == to) web.loadUrl(to) }
    }

    fun close(of: Activity? = null) {
        if (of != null && owner !== of) return
        view?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        view = null
        owner = null
    }

    fun resume() { view?.onResume() }

    /** Ends the chat page, which would go on showing the account as Online. */
    fun hangUp() { if (SteamWeb.isChat(url)) { url = SteamWeb.STORE; view?.loadUrl(url) } }

    fun pause(context: android.content.Context) {
        hangUp()
        view?.onPause()
        if (!libraryChanged) return
        libraryChanged = false
        StoresState.backend(Store.STEAM)?.syncLibrary(context.applicationContext, true)
    }

    fun back() { view?.goBack() }
    fun forward() { view?.goForward() }
    fun reload() { failed = false; view?.let { if (it.url == null) it.loadUrl(url) else it.reload() } }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(activity: Activity) = PadWebView(activity).apply {
        setBackgroundColor(0xFF0E141B.toInt())
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            // Payment pages turn away what says it is embedded.
            userAgentString = userAgentString.replace("; wv", "").replace(Regex("Version/\\S+ "), "")
        }
        webViewClient = Client
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) { SteamBrowser.progress = newProgress / 100f }
        }
    }

    private object Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val to = request.url
            SteamWeb.game(to)?.let { host?.openGame(it); return true }
            if (to.scheme == "https") return false
            if (to.scheme == "http" && request.isForMainFrame) view.loadUrl(to.buildUpon().scheme("https").build().toString())
            return true
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (SteamWeb.changesLibrary(request.url)) libraryChanged = true
            return null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { failed = false; follow(view, url) }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (forgetPast) { forgetPast = false; view.clearHistory() }
            follow(view, url)
        }

        override fun onPageCommitVisible(view: WebView, url: String) = teach(view)
        override fun onPageFinished(view: WebView, url: String) { progress = 1f; teach(view) }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) { failed = true; progress = 1f }
        }

        override fun onRenderProcessGone(gone: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (gone === view) { close(); failed = true; progress = 1f }
            return true
        }
    }

    private fun follow(view: WebView, now: String) {
        if (now.startsWith("http")) url = now
        canBack = view.canGoBack()
        canForward = view.canGoForward()
    }

    private var script: String? = null

    private fun teach(view: WebView) {
        val pad = script ?: view.context.assets.open("browser/pad.js").use { it.readBytes().decodeToString() }.also { script = it }
        view.evaluateJavascript(pad, null)
    }

    /** What a controller button does in the page; false when it is not for the page. */
    fun key(event: KeyEvent): Boolean {
        val way = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> "up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_B -> null
            else -> return false
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when {
            way != null -> move(way)
            event.repeatCount > 0 -> {}
            event.keyCode == KeyEvent.KEYCODE_BUTTON_B -> if (canBack) back() else host?.leave()
            failed -> reload()
            else -> press()
        }
        return true
    }

    fun scroll(by: Float) { view?.evaluateJavascript("window.steamroidPad&&steamroidPad.scroll($by)", null) }

    private fun move(way: String) {
        val web = view
        if (web == null || failed) { if (way == "up") host?.above(); return }
        web.evaluateJavascript("window.steamroidPad?steamroidPad.move('$way'):'edge'") { if (it == "\"edge\"" && way == "up") host?.above() }
    }

    /** A real touch, so that what only answers to one, such as a text field or a payment, does. */
    private fun press() {
        val web = view ?: return
        web.evaluateJavascript("window.steamroidPad?steamroidPad.press():null") { answer ->
            val at = runCatching { JSONArray(answer) }.getOrNull() ?: return@evaluateJavascript
            val x = (at.getDouble(0) * web.width).toFloat()
            val y = (at.getDouble(1) * web.height).toFloat()
            val down = SystemClock.uptimeMillis()
            fun touch(action: Int, now: Long) = MotionEvent.obtain(down, now, action, x, y, 0).let { web.dispatchTouchEvent(it); it.recycle() }
            touch(MotionEvent.ACTION_DOWN, down)
            web.postDelayed({ touch(MotionEvent.ACTION_UP, SystemClock.uptimeMillis()) }, 60)
        }
    }

    fun hostOf(link: String): String = Uri.parse(link).host.orEmpty()
}
