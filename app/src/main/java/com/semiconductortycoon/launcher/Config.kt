package com.semiconductortycoon.launcher

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/** 与原版 exe 里写死的常量一致。 */
const val DEFAULT_SERVER = "http://47.103.53.225:1234"
const val LAUNCHER_VERSION = "1.0.2"
const val USER_AGENT = "SemiconductorTycoonLauncher/1.0"

val appJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    encodeDefaults = true
}

@Serializable
data class LauncherConfig(
    @SerialName("server_url") val serverUrl: String = DEFAULT_SERVER,
    @SerialName("install_dir") val installDir: String = "",
    @SerialName("game_package") val gamePackage: String = "",
    /** 自用/调试：跳过清单 Ed25519 验签（仍校验文件 SHA-256）。 */
    @SerialName("skip_signature") val skipSignature: Boolean = false,
)

/**
 * 文件布局映射（Windows → Android）：
 *
 * | 原版                                   | 移植后                                        |
 * |----------------------------------------|-----------------------------------------------|
 * | %LOCALAPPDATA%\.semiconductor-tycoon-launcher\config.json | filesDir/.semiconductor-tycoon-launcher/config.json |
 * | %USERPROFILE%\.installed_version       | filesDir/.installed_version                    |
 * | <exe 目录>\game                        | getExternalFilesDir("game")                    |
 * | st-launcher-crash.log                  | filesDir/.semiconductor-tycoon-launcher/st-launcher-crash.log |
 */
class ConfigStore(private val ctx: Context) {

    val rootDir: File
        get() = File(ctx.filesDir, ".semiconductor-tycoon-launcher").also { it.mkdirs() }

    val configFile: File get() = File(rootDir, "config.json")
    val installedVersionFile: File get() = File(ctx.filesDir, ".installed_version")
    val crashLog: File get() = File(rootDir, "st-launcher-crash.log")
    val cacheDir: File get() = File(ctx.cacheDir, "launcher").also { it.mkdirs() }

    @Synchronized
    fun load(): LauncherConfig {
        val defaults = LauncherConfig(installDir = defaultInstallDir().absolutePath)
        val f = configFile
        if (!f.exists()) return defaults
        return runCatching {
            appJson.decodeFromString<LauncherConfig>(f.readText())
        }.getOrNull()?.let { cfg ->
            var out = cfg
            if (out.serverUrl.isBlank()) out = out.copy(serverUrl = DEFAULT_SERVER)
            if (out.installDir.isBlank()) out = out.copy(installDir = defaultInstallDir().absolutePath)
            out
        } ?: defaults
    }

    @Synchronized
    fun save(cfg: LauncherConfig) {
        rootDir.mkdirs()
        writeAtomic(configFile, appJson.encodeToString(cfg).toByteArray())
    }

    fun defaultInstallDir(): File =
        (ctx.getExternalFilesDir(null) ?: ctx.filesDir).let { File(it, "game") }

    fun installDir(cfg: LauncherConfig): File =
        cfg.installDir.takeIf { it.isNotBlank() }?.let { File(it) } ?: defaultInstallDir()

    fun installedVersion(): String? =
        installedVersionFile.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    fun setInstalledVersion(version: String) {
        runCatching { writeAtomic(installedVersionFile, version.trim().toByteArray()) }
    }

    fun appendCrash(line: String) {
        runCatching {
            rootDir.mkdirs()
            crashLog.appendText(line + "\n")
        }
    }

    /** 原版「写入临时文件 → 刷盘 → 替换文件」的等价实现。 */
    fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        try {
            FileOutputStream(part).use { out ->
                out.write(bytes)
                out.flush()
                out.fd.sync()
            }
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        } finally {
            part.delete()
        }
    }
}
