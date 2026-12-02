package com.semiconductortycoon.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 所有 IPC 命令的实现，对应原版 Tauri 命令注册表：
 *   get_dashboard / save_settings / sync_game / forceVerify /
 *   launch_game / update_launcher / open_install_dir
 *
 * 命令都是「立即返回 + 事件推进」的形态，避免阻塞 WebView 的 JS 线程。
 */
class LauncherService(private val ctx: Context) {

    private val store = ConfigStore(ctx)
    private val updater = Updater(ctx, store)
    private val selfUpdater = SelfUpdater(ctx, store, updater)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)
    private val refreshing = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())

    /** 由 Activity 注入：把事件转发进 WebView。 */
    @Volatile
    var emitter: ((String, String) -> Unit)? = null

    @Volatile private var remoteVersion: String? = null
    @Volatile private var remoteGameExe: String? = null
    @Volatile private var announcements: List<Announcement> = emptyList()
    @Volatile private var missingCount = 0
    @Volatile private var lastError: String? = null
    @Volatile private var stage: String? = null
    @Volatile private var gameRunning = false

    // ------------------------------------------------------------ 入口

    fun invoke(command: String, payloadJson: String): String {
        return try {
            when (command) {
                "get_dashboard" -> {
                    refreshAsync()
                    ok(encode(Dashboard.serializer(), dashboard()))
                }
                "save_settings" -> {
                    val dash = saveSettings(payloadJson)
                    refreshAsync()
                    ok(encode(Dashboard.serializer(), dash))
                }
                "sync_game" -> {
                    startSync(deep = false, kind = "sync")
                    ok("""{"started":true}""")
                }
                "forceVerify" -> {
                    startSync(deep = true, kind = "verify")
                    ok("""{"started":true}""")
                }
                "launch_game" -> {
                    launchGame()
                    ok("""{"launched":true}""")
                }
                "update_launcher" -> {
                    startLauncherUpdate()
                    ok("""{"started":true}""")
                }
                "open_install_dir" -> {
                    openInstallDir()
                    ok("""{"opened":true}""")
                }
                else -> throw LauncherException("未知命令: $command")
            }
        } catch (e: Exception) {
            val msg = e.message ?: e.toString()
            lastError = msg
            err(msg)
        }
    }

    // ------------------------------------------------------------ 命令实现

    private fun saveSettings(payload: String): Dashboard {
        val obj = runCatching {
            appJson.parseToJsonElement(payload.ifBlank { "{}" }).jsonObject
        }.getOrNull() ?: throw LauncherException("参数解析失败")
        fun str(key: String): String = (obj[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

        val serverUrl = str("serverUrl")
        val installDir = str("installDir")
        val gamePackage = str("gamePackage")
        val skipSignature = (obj["skipSignature"] as? JsonPrimitive)?.contentOrNull?.toBoolean() ?: false
        if (serverUrl.isBlank() || installDir.isBlank()) {
            throw LauncherException("服务器地址与安装目录不能为空")
        }
        store.save(
            LauncherConfig(
                serverUrl = serverUrl.trimEnd('/'),
                installDir = installDir,
                gamePackage = gamePackage,
                skipSignature = skipSignature,
            )
        )
        lastError = null
        return dashboard()
    }

    private fun startSync(deep: Boolean, kind: String) {
        if (!busy.compareAndSet(false, true)) throw LauncherException("正在更新或校验中，请稍候")
        val cfg = loadConfig()
        stage = "check"
        lastError = null
        emitProgress(Progress(stage = "check"))
        scope.launch {
            var error: String? = null
            try {
                updater.sync(cfg, deep) { p ->
                    stage = p.stage
                    emitProgress(p)
                }
                missingCount = 0
            } catch (e: Exception) {
                error = e.message ?: e.toString()
                lastError = error
            } finally {
                busy.set(false)
                stage = null
                emitTaskDone(kind, error)
            }
        }
    }

    private fun launchGame() {
        val cfg = loadConfig()
        val manifest = updater.gameManifest(cfg)
        val scan = updater.scan(cfg, manifest, deep = false)
        missingCount = scan.missing
        if (scan.missing > 0) {
            throw LauncherException("检测到 ${scan.missing} 个资源文件缺失或损坏，请先点击更新/修复资源")
        }
        if (gameRunning) throw LauncherException("游戏已经在运行中，请勿重复启动（防多开保护）")
        if (Guard.isDebuggerAttached(ctx)) throw LauncherException("检测到调试器附加，已拒绝签发启动令牌")

        val dir = store.installDir(cfg)
        val token = Guard.issueToken(ctx, dir)
        GameLauncher.launch(ctx, cfg, manifest, token)
        gameRunning = true
        lastError = null
        // Android 无法枚举外部进程存活状态，启动成功后 10s 复位防多开标记。
        scope.launch {
            delay(10_000)
            gameRunning = false
            refreshAsync()
        }
    }

    private fun startLauncherUpdate() {
        if (!busy.compareAndSet(false, true)) throw LauncherException("正在更新或校验中，请稍候")
        val cfg = loadConfig()
        lastError = null
        scope.launch {
            var error: String? = null
            try {
                selfUpdater.update(cfg) { p -> emitLauncherProgress(p) }
            } catch (e: Exception) {
                error = e.message ?: e.toString()
                lastError = error
            } finally {
                busy.set(false)
                emitTaskDone("launcher", error)
            }
        }
    }

    private fun openInstallDir() {
        val dir = store.installDir(loadConfig())
        if (!dir.exists() && !dir.mkdirs()) {
            throw LauncherException("创建目录失败: ${dir.absolutePath}")
        }
        val folder = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse("file://${dir.absolutePath}"), "resource/folder")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { ctx.startActivity(folder) }.isSuccess) return

        val fallback = Intent(Intent.ACTION_VIEW)
            .setData(Uri.parse("content://com.android.externalstorage.documents/root/primary"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { ctx.startActivity(fallback) }.isSuccess) return

        toast("安装目录：${dir.absolutePath}")
    }

    // ------------------------------------------------------------ 面板

    fun dashboard(): Dashboard {
        val cfg = loadConfig()
        val dir = store.installDir(cfg)
        return Dashboard(
            config = ConfigView(
                serverUrl = cfg.serverUrl,
                installDir = dir.absolutePath,
                gamePackage = cfg.gamePackage,
                skipSignature = cfg.skipSignature,
            ),
            installedVersion = store.installedVersion(),
            remoteVersion = remoteVersion,
            gameExe = remoteGameExe ?: cfg.gamePackage.takeIf { it.isNotBlank() },
            gameRunning = gameRunning,
            busy = busy.get(),
            stage = stage,
            hasAllRequiredFiles = remoteVersion != null && missingCount == 0,
            missingOrCorruptCount = missingCount,
            announcements = announcements.sortedWith(
                compareByDescending<Announcement> { if (it.pinned) 1 else 0 }
                    .thenByDescending { it.date.orEmpty() }
            ),
            lastError = lastError,
        )
    }

    fun refreshAsync() {
        if (!refreshing.compareAndSet(false, true)) return
        val cfg = loadConfig()
        scope.launch {
            try {
                runCatching {
                    val manifest = updater.gameManifest(cfg)
                    remoteVersion = manifest.version
                    remoteGameExe = manifest.gameExe
                    missingCount = updater.scan(cfg, manifest, deep = false).missing
                }.onFailure { lastError = it.message }
                runCatching { announcements = updater.announcements(cfg) }
            } finally {
                refreshing.set(false)
                emitEvent("dashboard", encode(Dashboard.serializer(), dashboard()))
            }
        }
    }

    // ------------------------------------------------------------ 工具

    private fun loadConfig(): LauncherConfig = store.load()

    private fun <T> encode(serializer: SerializationStrategy<T>, value: T): String =
        appJson.encodeToString(serializer, value)

    private fun ok(dataJson: String): String = """{"ok":true,"data":$dataJson}"""

    private fun err(message: String): String =
        """{"ok":false,"error":${JSONObject.quote(message)}}"""

    private fun emitProgress(p: Progress) = emitEvent("download-progress", encode(Progress.serializer(), p))

    private fun emitLauncherProgress(p: LauncherProgress) =
        emitEvent("launcher-update-progress", encode(LauncherProgress.serializer(), p))

    private fun emitTaskDone(kind: String, error: String?) {
        val body = TaskDone(kind = kind, ok = error == null, error = error, dashboard = dashboard())
        emitEvent("task-done", encode(TaskDone.serializer(), body))
    }

    private fun emitEvent(name: String, payload: String) {
        emitter?.invoke(name, payload)
    }

    private fun toast(message: String) {
        main.post { Toast.makeText(ctx, message, Toast.LENGTH_LONG).show() }
    }
}
