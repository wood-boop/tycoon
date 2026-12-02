package com.semiconductortycoon.launcher

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 服务端 manifest.json 的单文件条目。字段名来自原二进制 serde 字段表。 */
@Serializable
data class ManifestFile(
    val url: String = "",
    val sha256: String = "",
    val path: String? = null,
    val name: String? = null,
    val size: Long? = null,
) {
    /** 服务端可能用 path 也可能用 name。 */
    val relPath: String
        get() = (path ?: name ?: "").trim().trimStart('/', '\\')

    val fileName: String
        get() = relPath.substringAfterLast('/')
}

/** 游戏资源清单。 */
@Serializable
data class GameManifest(
    val version: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("game_exe") val gameExe: String? = null,
    @SerialName("release_notes") val releaseNotes: String? = null,
    val files: List<ManifestFile> = emptyList(),
    val signature: String? = null,
)

/** 启动器自更新清单 launcher-manifest.json。 */
@Serializable
data class LauncherManifest(
    val version: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
    val url: String = "",
    val sha256: String = "",
    val notes: String? = null,
    val signature: String? = null,
)

/** 公告 announcements.json 的条目。 */
@Serializable
data class Announcement(
    val title: String = "",
    val date: String? = null,
    val tag: String? = null,
    val pinned: Boolean = false,
    val content: String = "",
)

@Serializable
data class ConfigView(
    @SerialName("server_url") val serverUrl: String,
    @SerialName("install_dir") val installDir: String,
    @SerialName("game_package") val gamePackage: String,
    @SerialName("skip_signature") val skipSignature: Boolean = false,
)

/** get_dashboard 的返回体，字段名与原版前端保持一致。 */
@Serializable
data class Dashboard(
    @SerialName("launcher_version") val launcherVersion: String = LAUNCHER_VERSION,
    val config: ConfigView,
    @SerialName("installed_version") val installedVersion: String? = null,
    @SerialName("remote_version") val remoteVersion: String? = null,
    @SerialName("game_exe") val gameExe: String? = null,
    @SerialName("game_running") val gameRunning: Boolean = false,
    val busy: Boolean = false,
    val stage: String? = null,
    @SerialName("has_all_required_files") val hasAllRequiredFiles: Boolean = false,
    @SerialName("missing_or_corrupt_count") val missingOrCorruptCount: Int = 0,
    val announcements: List<Announcement> = emptyList(),
    @SerialName("last_error") val lastError: String? = null,
)

/** download-progress 事件体。 */
@Serializable
data class Progress(
    val stage: String = "check",
    @SerialName("current_file") val currentFile: String? = null,
    @SerialName("file_index") val fileIndex: Int = 0,
    @SerialName("total_files") val totalFiles: Int = 0,
    @SerialName("downloaded_bytes") val downloadedBytes: Long = 0,
    @SerialName("total_bytes") val totalBytes: Long = 0,
    @SerialName("speed_bytes_per_sec") val speedBytesPerSec: Long = 0,
    @SerialName("has_all_required_files") val hasAllRequiredFiles: Boolean = false,
    @SerialName("missing_or_corrupt_count") val missingOrCorruptCount: Int = 0,
)

/** launcher-update-progress 事件体。 */
@Serializable
data class LauncherProgress(
    val stage: String = "check",
    @SerialName("downloaded_bytes") val downloadedBytes: Long = 0,
    @SerialName("total_bytes") val totalBytes: Long = 0,
    @SerialName("speed_bytes_per_sec") val speedBytesPerSec: Long = 0,
)

@Serializable
data class TaskDone(
    val kind: String,
    val ok: Boolean,
    val error: String? = null,
    val dashboard: Dashboard? = null,
)

@Serializable
data class SimpleResult(
    val started: Boolean? = null,
    val launched: Boolean? = null,
    val opened: Boolean? = null,
)

class LauncherException(message: String) : Exception(message)
