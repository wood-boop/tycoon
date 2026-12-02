package com.semiconductortycoon.launcher

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * 用自定义 https// 域名把 assets/ui 下的前端喂给 WebView。
 *
 * 等价于原版的 `tauri://localhost` 自定义协议：页面有正常的 origin，
 * 既不用 file://（同源策略难看），也不用开 allowFileAccess。
 */
object AssetServer {

    const val HOST = "appassets.androidplatform.net"
    const val BASE_URL = "https://appassets.androidplatform.net"
    const val INDEX = "$BASE_URL/assets/ui/index.html"

    fun intercept(ctx: Context, url: Uri): WebResourceResponse? {
        if (url.host != HOST) return null
        var path = url.path ?: "/"
        if (path.isEmpty() || path.endsWith("/")) path += "index.html"
        val assetPath = normalize(path)

        return try {
            val stream = ctx.assets.open(assetPath)
            WebResourceResponse(
                mimeOf(assetPath),
                encodingOf(assetPath),
                200,
                "OK",
                headersFor(assetPath),
                stream,
            )
        } catch (e: IOException) {
            Log.w("StLauncher", "asset 未找到: $assetPath")
            WebResourceResponse(
                "text/plain",
                "utf-8",
                404,
                "Not Found",
                emptyMap<String, String>(),
                ByteArrayInputStream("404 Not Found: $assetPath".toByteArray()),
            )
        }
    }

    /**
     * 页面 URL 是 /assets/ui/index.html，而 Android 的 assets 根目录**已经**是
     * app/src/main/assets，所以要剥掉那层 "assets/"，否则会去找
     * assets/assets/ui/index.html → IOException → 页面 404。
     */
    internal fun normalize(path: String): String {
        var p = path.trimStart('/')
        if (p.startsWith("assets/")) p = p.removePrefix("assets/")
        if (p.isEmpty()) p = "ui/index.html"
        return p
    }

    private fun mimeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js", "mjs" -> "application/javascript"
        "json" -> "application/json"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "svg" -> "image/svg+xml"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        else -> "application/octet-stream"
    }

    private fun encodingOf(path: String): String? =
        if (path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") ||
            path.endsWith(".woff") || path.endsWith(".woff2") || path.endsWith(".ttf")
        ) null else "utf-8"

    private fun headersFor(path: String): Map<String, String> =
        mapOf(
            "Cache-Control" to "no-store",
            "X-Content-Type-Options" to "nosniff",
        )
}
