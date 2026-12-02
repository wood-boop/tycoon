package com.semiconductortycoon.launcher

import android.content.Context
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * 资源更新引擎：对应原版 `launcher/src-tauri/src/updater.rs`。
 *
 * 流程（与原版一致）：
 *   拉清单 → 校验 Ed25519 签名 → 逐文件比对 sha256 → 下载到 *.part
 *   → 校验 → 原子替换 → 写 .installed_version
 */
class Updater(private val ctx: Context, private val store: ConfigStore) {

    data class ScanResult(val missing: Int, val total: Int, val totalBytes: Long)

    // ---------------------------------------------------------------- 清单

    fun gameManifest(cfg: LauncherConfig): GameManifest {
        val url = Net.joinUrl(cfg.serverUrl, "manifest.json")
        val body = try {
            Net.getText(url, "获取 manifest.json")
        } catch (e: LauncherException) {
            // 服务器上还没发布过版本时，面板不会生成 manifest.json
            if (e.message?.contains("404") == true) {
                throw LauncherException("服务器上没有 manifest.json（HTTP 404）：先去管理面板发布一个游戏版本")
            }
            throw e
        } catch (e: Exception) {
            throw LauncherException("解析 manifest.json 失败: ${e.message}")
        }
        val canonical = Ed25519.canonicalWithoutSignature(body)
            ?: throw LauncherException("解析 manifest.json 失败: 非法 JSON")
        val signature = runCatching {
            appJson.parseToJsonElement(body).let { el ->
                (el as? kotlinx.serialization.json.JsonObject)
                    ?.get("signature")
                    ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
            }
        }.getOrNull()
        if (!cfg.skipSignature) {
            val pub = requirePublicKey()
            if (!Ed25519.verify(pub, canonical, signature)) {
                throw LauncherException("manifest.json Ed25519 数字签名校验失败，已拦截不可信更新！")
            }
        }
        return runCatching { appJson.decodeFromString<GameManifest>(body) }
            .getOrElse { throw LauncherException("解析 manifest.json 失败: ${it.message}") }
    }

    fun launcherManifest(cfg: LauncherConfig): LauncherManifest {
        val url = Net.joinUrl(cfg.serverUrl, "launcher-manifest.json")
        val body = Net.getText(url, "检查启动器更新")
        val canonical = Ed25519.canonicalWithoutSignature(body)
            ?: throw LauncherException("解析 launcher-manifest.json 失败: 非法 JSON")
        val signature = runCatching {
            (appJson.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject)
                ?.get("signature")
                ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        }.getOrNull()
        if (!cfg.skipSignature) {
            val pub = requirePublicKey()
            if (!Ed25519.verify(pub, canonical, signature)) {
                throw LauncherException("launcher-manifest.json Ed25519 签名校验失败，已拦截不可信更新！")
            }
        }
        return runCatching { appJson.decodeFromString<LauncherManifest>(body) }
            .getOrElse { throw LauncherException("解析 launcher-manifest.json 失败: ${it.message}") }
    }

    fun announcements(cfg: LauncherConfig): List<Announcement> {
        val url = Net.joinUrl(cfg.serverUrl, "announcements.json")
        return try {
            val body = Net.getText(url, "获取公告")
            appJson.decodeFromString(ListSerializer(Announcement.serializer()), body)
        } catch (e: LauncherException) {
            throw e
        } catch (e: Exception) {
            throw LauncherException("解析 announcements.json 失败: ${e.message}")
        }
    }

    private fun requirePublicKey(): String {
        val pub = Keyring.publicKey(ctx)
        if (pub.length != 64) throw LauncherException(Keyring.EMPTY_MESSAGE)
        return pub
    }

    // ---------------------------------------------------------------- 校验

    /**
     * @param deep true 时对每个文件做完整 sha256（forceVerify / 修复流程）
     */
    fun scan(cfg: LauncherConfig, manifest: GameManifest, deep: Boolean): ScanResult {
        val dir = store.installDir(cfg)
        var missing = 0
        var bytes = 0L
        for (f in manifest.files) {
            val target = File(dir, f.relPath)
            bytes += f.size ?: 0L
            val bad = when {
                f.relPath.isEmpty() -> true
                !target.isFile -> true
                (f.size ?: 0L) > 0 && target.length() != f.size -> true
                deep && !f.sha256.isBlank() -> !sha256(target).equals(f.sha256, ignoreCase = true)
                else -> false
            }
            if (bad) missing++
        }
        return ScanResult(missing, manifest.files.size, bytes)
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return Ed25519.toHex(digest.digest())
    }

    // ---------------------------------------------------------------- 同步

    /**
     * @param deep true = forceVerify：整包 sha256 复核，坏一个补一个
     *             （对应原版「更新与校验（修复/下载 N 个文件）」）
     */
    fun sync(cfg: LauncherConfig, deep: Boolean, emit: (Progress) -> Unit) {
        val manifest = gameManifest(cfg)
        val dir = store.installDir(cfg)
        if (!dir.exists() && !dir.mkdirs()) throw LauncherException("创建安装目录失败: ${dir.absolutePath}")

        emit(
            Progress(
                stage = "check", totalFiles = manifest.files.size,
                hasAllRequiredFiles = false, missingOrCorruptCount = manifest.files.size
            )
        )

        val pending = ArrayList<ManifestFile>()
        for (f in manifest.files) {
            if (!needsDownload(File(dir, f.relPath), f, deep)) continue
            pending.add(f)
        }
        val totalBytes = pending.sumOf { it.size ?: 0L }
        var doneBytes = 0L
        val meter = SpeedMeter()

        pending.forEachIndexed { index, f ->
            emit(
                Progress(
                    stage = "download",
                    currentFile = f.relPath,
                    fileIndex = index + 1,
                    totalFiles = pending.size,
                    downloadedBytes = doneBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = meter.speed(doneBytes),
                    hasAllRequiredFiles = false,
                    missingOrCorruptCount = pending.size - index
                )
            )
            val target = File(dir, f.relPath)
            val url = Net.joinUrl(cfg.serverUrl, f.url.ifBlank { f.relPath })
            download(url, target, f.sha256, f.size) { written ->
                val overall = doneBytes + written
                emit(
                    Progress(
                        stage = "download",
                        currentFile = f.relPath,
                        fileIndex = index + 1,
                        totalFiles = pending.size,
                        downloadedBytes = overall,
                        totalBytes = totalBytes,
                        speedBytesPerSec = meter.speed(overall),
                        hasAllRequiredFiles = false,
                        missingOrCorruptCount = pending.size - index
                    )
                )
            }
            doneBytes += f.size ?: target.length()
        }

        emit(
            Progress(
                stage = "verify", fileIndex = pending.size, totalFiles = pending.size,
                downloadedBytes = doneBytes, totalBytes = totalBytes,
                hasAllRequiredFiles = false, missingOrCorruptCount = 0
            )
        )
        val after = scan(cfg, manifest, deep = false)
        if (after.missing > 0) {
            throw LauncherException("检测到 ${after.missing} 个资源文件缺失或损坏，请先点击更新/修复资源")
        }
        store.setInstalledVersion(manifest.version)
        emit(
            Progress(
                stage = "done", fileIndex = manifest.files.size, totalFiles = manifest.files.size,
                downloadedBytes = totalBytes, totalBytes = totalBytes,
                hasAllRequiredFiles = true, missingOrCorruptCount = 0
            )
        )
    }

    private fun needsDownload(target: File, f: ManifestFile, deep: Boolean): Boolean {
        if (!target.isFile) return true
        val size = f.size ?: 0L
        if (size > 0 && target.length() != size) return true
        if (deep && f.sha256.isNotBlank()) {
            return !sha256(target).equals(f.sha256, ignoreCase = true)
        }
        if (size <= 0 && f.sha256.isNotBlank()) {
            return !sha256(target).equals(f.sha256, ignoreCase = true)
        }
        return false
    }

    // ---------------------------------------------------------------- 下载

    fun download(
        url: String,
        target: File,
        expectedSha: String,
        expectedSize: Long?,
        onProgress: (Long) -> Unit,
    ) {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        val resp = try {
            Net.open(url)
        } catch (e: Exception) {
            throw LauncherException("下载 ${target.name} 失败: ${e.message ?: e.javaClass.simpleName}")
        }
        resp.use { r ->
            if (!r.isSuccessful) throw LauncherException("文件 ${target.name} 返回 HTTP ${r.code}")
            val body = r.body ?: throw LauncherException("接收数据流失败 (${r.code})")
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            try {
                FileOutputStream(part).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var lastEmit = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            written += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmit > 150) {
                                lastEmit = now
                                onProgress(written)
                            }
                        }
                    }
                    out.flush()
                    out.fd.sync()
                }
            } catch (e: Exception) {
                part.delete()
                throw LauncherException("写入临时文件失败: ${e.message}")
            }
            val actual = Ed25519.toHex(digest.digest())
            if (expectedSha.isNotBlank() && !expectedSha.equals(actual, ignoreCase = true)) {
                part.delete()
                throw LauncherException("文件 ${target.name} SHA-256 校验失败（可能下载损坏），已自动清理")
            }
            if ((expectedSize ?: 0L) > 0 && written != expectedSize) {
                part.delete()
                throw LauncherException("文件 ${target.name} SHA-256 校验失败（可能下载损坏），已自动清理")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        }
    }
}

/** 下载速度计量（滑动窗口，避免抖动）。 */
class SpeedMeter {
    private var lastTime = System.currentTimeMillis()
    private var lastBytes = 0L
    private var speed = 0L

    @Synchronized
    fun speed(currentBytes: Long): Long {
        val now = System.currentTimeMillis()
        val dt = now - lastTime
        if (dt >= 200) {
            val delta = currentBytes - lastBytes
            speed = if (delta >= 0) (delta * 1000L / dt) else 0L
            lastTime = now
            lastBytes = currentBytes
        }
        return speed
    }
}
