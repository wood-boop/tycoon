package com.semiconductortycoon.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import android.util.Base64
import java.io.File
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 对应原版 `launcher/src-tauri/src/guard.rs`：
 *  - 反调试（原版 IsDebuggerPresent）
 *  - 启动令牌（原版以环境变量 ST_LAUNCH_TOKEN 注入子进程）
 *
 * Android 无法给别的应用设环境变量，令牌改走 Intent extra `st_launch_token`。
 */
object Guard {

    fun isDebuggerAttached(ctx: Context): Boolean {
        if (Debug.isDebuggerConnected() || Debug.waitingForDebugger()) return true
        return (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    /** 令牌 = 载荷 + HMAC-SHA256(签名证书指纹 + 安装目录)。 */
    fun issueToken(ctx: Context, installDir: File): String {
        val payload = buildString {
            append("ST1|").append(ctx.packageName).append('|')
            append(System.currentTimeMillis()).append('|')
            append(installDir.absolutePath)
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(signingKey(ctx), "HmacSHA256"))
        val sig = mac.doFinal(payload.toByteArray(Charsets.UTF_8))
        return payload + "|" + Base64.encodeToString(sig, Base64.NO_WRAP)
    }

    private fun signingKey(ctx: Context): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val pm = ctx.packageManager
        val signatures = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES).signatures
            }
        } catch (e: Exception) {
            null
        }
        signatures?.forEach { digest.update(it.toByteArray()) }
        digest.update(ctx.packageName.toByteArray())
        return digest.digest()
    }
}

/** 对应原版 `launch_game` 里的「找主程序 + 拉起进程」。 */
object GameLauncher {

    const val EXTRA_TOKEN = "st_launch_token"

    fun launch(ctx: Context, cfg: LauncherConfig, manifest: GameManifest, token: String) {
        val target = cfg.gamePackage.ifBlank { manifest.gameExe.orEmpty() }.trim()
        if (target.isEmpty()) throw LauncherException("找不到游戏主程序: 未配置 game_package")

        val pm = ctx.packageManager

        // 1) 常规：包名已安装，直接拉起
        val intent = pm.getLaunchIntentForPackage(target)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.putExtra(EXTRA_TOKEN, token)
            try {
                ctx.startActivity(intent)
                return
            } catch (e: Exception) {
                throw LauncherException("启动游戏进程失败: ${e.message}")
            }
        }

        // 2) 兜底：安装目录里有同名 APK，交给安装器
        val dir = ConfigStore(ctx).installDir(cfg)
        val apk = File(dir, if (target.endsWith(".apk")) target else "$target.apk")
        if (apk.isFile) {
            ApkInstaller.install(ctx, apk)
            return
        }
        throw LauncherException("找不到游戏主程序: $target")
    }
}
