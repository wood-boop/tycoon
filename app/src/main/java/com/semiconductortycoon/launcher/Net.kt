package com.semiconductortycoon.launcher

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.TimeUnit

/** 与原版 reqwest 客户端对应的最小封装：统一 UA、超时、跟随跳转。 */
object Net {

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun request(url: String): Request =
        Request.Builder().url(url).header("User-Agent", USER_AGENT).get().build()

    fun open(url: String): Response = client.newCall(request(url)).execute()

    /** 取文本，失败时抛出带上下文的错误文案（对应原版的「… HTTP {}」）。 */
    fun getText(url: String, what: String = "检查更新"): String {
        val resp = try {
            open(url)
        } catch (e: Exception) {
            throw LauncherException("无法连接更新服务器 (${e.message ?: e.javaClass.simpleName})")
        }
        resp.use {
            if (!it.isSuccessful) throw LauncherException("$what 返回 HTTP ${it.code}")
            return it.body?.string() ?: throw LauncherException("接收数据流失败 (${it.code})")
        }
    }

    fun joinUrl(base: String, path: String): String {
        val b = base.trim().trimEnd('/')
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        return b + "/" + path.trimStart('/')
    }
}
