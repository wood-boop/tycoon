package com.semiconductortycoon.launcher

import android.webkit.JavascriptInterface

/**
 * JS ↔ Kotlin 桥。对应原版的 Tauri IPC：
 *   window.__TAURI__.core.invoke(cmd, args)  →  invoke(cmd, JSON.stringify(args))
 * 返回值统一为 {"ok":true,"data":…} / {"ok":false,"error":"…"}
 */
class LauncherBridge(private val service: LauncherService) {

    @JavascriptInterface
    fun invoke(command: String, payloadJson: String): String = service.invoke(command, payloadJson)

    @JavascriptInterface
    fun info(): String =
        """{"ok":true,"data":{"platform":"android","launcher_version":"$LAUNCHER_VERSION"}}"""
}
