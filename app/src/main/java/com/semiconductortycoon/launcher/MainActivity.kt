package com.semiconductortycoon.launcher

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * 单 Activity + WebView，等价于原版 Tauri 的主窗口。
 * 前端在 assets/ui，原生能力全部通过 LauncherBridge 暴露。
 */
class MainActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var service: LauncherService

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        service = LauncherService(applicationContext)
        service.emitter = { name, payload -> emit(name, payload) }

        web = WebView(this)
        setContentView(
            web,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        configureWebView()
        web.loadUrl(AssetServer.INDEX)
    }

    private fun configureWebView() {
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        web.setBackgroundColor(Color.parseColor("#101014"))
        web.isVerticalScrollBarEnabled = false
        web.overScrollMode = View.OVER_SCROLL_NEVER

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            useWideViewPort = true
            loadWithOverviewMode = false
        }

        web.addJavascriptInterface(LauncherBridge(service), "LauncherBridge")

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? = AssetServer.intercept(this@MainActivity, request.url)

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean = request.url.host != AssetServer.HOST
        }
        web.webChromeClient = WebChromeClient()
    }

    /** 把原生事件推进页面：window.__LAUNCHER_EMIT__(name, payloadJson) */
    private fun emit(name: String, payload: String) {
        val js = "window.__LAUNCHER_EMIT__(${JSONObject.quote(name)}, ${JSONObject.quote(payload)})"
        runOnUiThread { web.evaluateJavascript(js, null) }
    }

    override fun onResume() {
        super.onResume()
        if (::service.isInitialized) service.refreshAsync()
        if (::web.isInitialized) web.onResume()
    }

    override fun onPause() {
        if (::web.isInitialized) web.onPause()
        super.onPause()
    }

    @Deprecated("Activity 无 androidx 依赖，保留旧回调")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::web.isInitialized) {
            web.removeJavascriptInterface("LauncherBridge")
            web.destroy()
        }
        super.onDestroy()
    }
}
