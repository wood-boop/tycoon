package com.semiconductortycoon.launcher

import android.content.Context
import java.io.File

/**
 * 启动器自更新：对应原版 `update_launcher` 命令。
 *
 * 原版：launcher-manifest.json → 验签 → semver 比较 → 下载到 `.new` → sha256
 *       → 把当前 exe 改名 `.old` → 热替换 → 拉起新版（失败回滚）。
 * Android：下载 APK → sha256 → PackageInstaller 会话安装（系统自带失败回滚）。
 */
class SelfUpdater(
    private val ctx: Context,
    private val store: ConfigStore,
    private val updater: Updater,
) {

    data class Result(val version: String, val apk: File)

    fun update(cfg: LauncherConfig, emit: (LauncherProgress) -> Unit): Result {
        emit(LauncherProgress(stage = "check"))
        val manifest = updater.launcherManifest(cfg)
        val current = LAUNCHER_VERSION
        if (manifest.version.isBlank() || compareVersions(manifest.version, current) <= 0) {
            throw LauncherException("当前已是最新启动器 v$current")
        }
        if (manifest.url.isBlank()) {
            throw LauncherException("下载新版启动器失败: 清单缺少 url")
        }
        val apk = File(store.cacheDir, "launcher-${manifest.version}.apk")
        val meter = SpeedMeter()
        var lastEmit = 0L
        emit(LauncherProgress(stage = "download"))
        updater.download(
            url = Net.joinUrl(cfg.serverUrl, manifest.url),
            target = apk,
            expectedSha = manifest.sha256,
            expectedSize = null,
        ) { written ->
            val now = System.currentTimeMillis()
            if (now - lastEmit > 150) {
                lastEmit = now
                emit(
                    LauncherProgress(
                        stage = "download",
                        downloadedBytes = written,
                        totalBytes = 0,
                        speedBytesPerSec = meter.speed(written),
                    )
                )
            }
        }
        emit(LauncherProgress(stage = "verify", downloadedBytes = apk.length(), totalBytes = apk.length()))
        ApkInstaller.install(ctx, apk)
        emit(LauncherProgress(stage = "install", downloadedBytes = apk.length(), totalBytes = apk.length()))
        return Result(manifest.version, apk)
    }
}

/** 宽松 semver 比较（1.2.3 / v1.2.3 / 1.2.3-beta 都能吃）。 */
fun compareVersions(a: String, b: String): Int {
    val pa = parseVersion(a)
    val pb = parseVersion(b)
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val x = pa.getOrElse(i) { 0 }
        val y = pb.getOrElse(i) { 0 }
        if (x != y) return if (x > y) 1 else -1
    }
    return 0
}

private fun parseVersion(v: String): List<Int> =
    v.trim().removePrefix("v").substringBefore('-').substringBefore('+')
        .split('.', '_')
        .mapNotNull { it.toIntOrNull() }
