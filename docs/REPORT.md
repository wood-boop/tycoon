# 半导体大亨启动器 逆向报告 → Android 移植方案

样本：`半导体大亨启动器.exe` 7,092,224 B，sha256 `0600ca74…b51350a`
时间戳 `1796136607`（2026-11-30 左右），PE32+ x64 / GUI 子系统。

## 1. 结论：它是一个 Tauri 2 应用

| 证据 | 位置 |
|---|---|
| `tauri-2.13.0` 源码路径字符串 | 0x595f70 |
| `wry-2.13.0` / `tao-0.38.0` / `webview2` | 0x60ca38、0x5754419 |
| 内嵌 `var __TAURI_IIFE__=function(e){"use strict"…`（withGlobalTauri） | 0x58ad0a |
| `window.__TAURI_INTERNALS__` 初始化脚本（core.js / ipc.js / channel.js） | 0x6069e9 起 |
| 依赖表（registry 路径）| anyhow、base64、bytes、cfb、ed25519-dalek、hex、http、hyper、phf、rand_core、regex、reqwest(rustls)、ring、rustls、semver、serde、serde_json、sha2、tokio、url |

所以：**前端 = HTML/CSS/JS，后端 = Rust（tokio + reqwest + ed25519-dalek + sha2）**。
移植时后端全部被改写成 Kotlin，前端原样保留在 WebView 里，IPC 用 JS Interface 顶替。

## 2. 应用基本信息

```
ProductName     半导体大亨启动器
FileDescription 半导体大亨 - 官方启动器
FileVersion     1.0.0
CompanyName     semiconductortycoon
identifier      com.semiconductortycoon.launcher
User-Agent      SemiconductorTycoonLauncher/1.0
默认服务器       http://47.103.53.225:1234
默认游戏目录名   game（相对启动器目录）
配置目录        %LOCALAPPDATA%\.semiconductor-tycoon-launcher\config.json
版本记录        %USERPROFILE%\.installed_version（内容 = 已安装游戏版本）
崩溃日志        st-launcher-crash.log
单实例互斥量    Local\SemiconductorTycoon_Launcher_SingleInstance
WebView2 数据   caches\webview2_user
```

## 3. 内嵌前端资源

资源表（`phf` Map）里只有 4 个文件：

| 路径 | 大小 | 状态 |
|---|---|---|
| `/index.html` | 2,014 B | 加密（非 brotli/zstd/deflate/xz/xor） |
| `/styles.css` | ~2,813 B | 加密 |
| `/app.js` | ~2,909 B | 加密 |
| `/studio-logo.png` | 426,514 B | **明文 PNG**，已提取 → `assets/studio-logo.png` |

`sha256-…` CSP 哈希条目存在（`/lqaUoAnhMv+8qKsyuftGsHG+flNvpfoI5vI2Qc6rnc=`），
说明 index.html 里带内联 `<style>/<script>`。文本资源被作者自己的 `stpack` 打包工具
二次处理（二进制里同时存在它的子命令提示 `请先执行 stpack sync-keys`），
不是 Tauri 的标准 codegen 产物。

**对移植没有影响**：前端总共不到 8 KB，按第 6 节的接口重写即可，行为一致。

## 4. IPC 命令面（Tauri command 注册表）

字符串池 0x5954af 处：

```
get_dashboard
sync_game  forceVerify  launch_game  update_launcher  open_install_dir  save_settings
save_settings 的参数：serverUrl  installDir
```

事件名（`emit`）：

```
download-progress          # 游戏资源下载
launcher-update-progress   # 启动器自更新
```

`download-progress` 的 payload 字段（serde 字段表 0x582cd2）：

```
stage  current_file  file_index  total_files
downloaded_bytes  total_bytes  speed_bytes_per_sec
has_all_required_files  missing_or_corrupt_count
```

## 5. 数据格式（manifest.json / launcher-manifest.json / announcements.json）

游戏清单 `manifest.json`（字段顺序来自 serde 表 0x582d00）：

```json
{
  "version": "1.0.0",
  "published_at": "2026-11-01T12:00:00Z",
  "game_exe": "半导体大亨.exe",
  "release_notes": "…",
  "files": [ { "url": "http://…/files/xxx", "sha256": "<hex>", "path": "…" } ],
  "signature": "<hex 或 base64，Ed25519 分离签名>"
}
```

启动器清单 `launcher-manifest.json`：

```json
{ "version": "1.0.1", "published_at": "…", "url": "…/启动器.exe",
  "sha256": "<hex>", "notes": "…", "signature": "<…>" }
```

公告 `announcements.json`：

```json
[ { "title": "…", "date": "…", "tag": "…", "pinned": true, "content": "…" } ]
```

签名校验失败的原文（错误串 0x595a5f / 0x595b1c）：

```
启动器内置公钥无效，请先执行 stpack sync-keys
manifest.json Ed25519 数字签名校验失败，已拦截不可信更新！
launcher-manifest.json Ed25519 签名校验失败，已拦截不可信更新！
```

→ 流程是「先验签、再解析、再下载」，公钥硬编码在二进制里，`stpack sync-keys`
在打包时把公钥写进二进制与服务器配置。

**公钥提取**：二进制里没有可读的 hex/base64 公钥常量，是 `[u8;32]` 字节数组。
本工程把公钥外置为 `app/src/main/assets/pubkey.txt`（hex），
`tools/sync-keys.py` 负责写入——等价于原工具的 `stpack sync-keys`。
公钥留空时行为和原版一致：报「启动器内置公钥无效」。

## 6. 运行时行为还原

### 6.1 get_dashboard
读取 `config.json` + `.installed_version`，拉 `{server}/manifest.json` 与
`{server}/announcements.json`，比对本地文件 → 返回面板数据（版本、公告、
缺失/损坏文件数、是否可启动、busy 状态）。

### 6.2 save_settings(serverUrl, installDir)
校验非空（原错误串「服务器地址与安装目录不能为空」），写 `config.json`。

### 6.3 sync_game / forceVerify
`busy` 互斥（原错误串「正在更新或校验中，请稍候」），拉取清单 → **Ed25519 验签**
→ 逐文件比对 sha256 → 下载缺失/损坏项到 `<file>.part` → 校验 → 原子 rename →
更新 `.installed_version`。全程发 `download-progress`（带速度）。

细节：
- 清单解析失败：`解析 manifest.json 失败: {}`
- 下载非 2xx：`文件 {} 返回 HTTP {}`
- 校验失败：`文件 {} SHA-256 校验失败（可能下载损坏），已自动清理`
- 创建目录失败 / 写入临时文件失败 / 写盘失败 / 刷盘失败 / 替换文件失败 均有独立文案。

### 6.4 launch_game
1. 校验资源（缺失则报「检测到 {} 个资源文件缺失或损坏，请先点击更新/修复资源」）。
2. 防多开：已有子进程 → 「游戏已经在运行中，请勿重复启动（防多开保护）」。
3. 反调试：`IsDebuggerPresent` → 「检测到调试器附加，已拒绝签发启动令牌」。
4. 生成启动令牌 → 以环境变量注入子进程：`ST_LAUNCH_TOKEN`；自更新用
   `ST_WAIT_PID` / `ST_CLEANUP_OLD`。
5. 找不到主程序 → 「找不到游戏主程序: {}」；启动失败 → 「启动游戏进程失败: {}」。

### 6.5 update_launcher（自更新）
`{server}/launcher-manifest.json` → 验签 → 版本比较（semver）→ 下载到 `.new`
→ sha256 → 把当前 exe 改名 `.old` → 热替换 → 带 `ST_WAIT_PID`/`ST_CLEANUP_OLD`
拉起新版 → 失败回滚（「替换新版启动器失败，已回滚: {}」）。

### 6.6 open_install_dir
打开安装目录（原实现 Windows `explorer`）。

## 7. 移植到 Android 的映射表

| Windows 原实现 | Android 移植 |
|---|---|
| WebView2 + `tauri://localhost` | `WebView` + `file:///android_asset/ui/index.html`（`WebViewAssetLoader`） |
| `invoke()` (Tauri IPC) | `@JavascriptInterface` 桥 + `window.__TAURI__.core.invoke` 兼容 shim |
| `emit(event,payload)` | `evaluateJavascript("window.__LAUNCHER_EMIT__(…, …)")` |
| exe 热替换 | 下载 APK → `PackageInstaller` 会话安装（可回归则保留旧版提示） |
| 启动 exe | `PackageManager.getLaunchIntentForPackage(game_package)`；安装目录里有 APK 时走安装器 |
| 环境变量 `ST_LAUNCH_TOKEN` | Intent extra `st_launch_token`（Android 无法给别的应用设环境变量） |
| `IsDebuggerPresent` 反调试 | `Debug.isDebuggerConnected()` + `ApplicationInfo.FLAG_DEBUGGABLE` |
| 单实例互斥量 | `android:launchMode="singleTask"` + 进程内标志 |
| `%LOCALAPPDATA%` 配置 | `filesDir/.semiconductor-tycoon-launcher/config.json` |
| 安装目录 | 默认 `getExternalFilesDir("game")`，可在设置里改成 SAF 目录 |
| 复用图标 | `/studio-logo.png` 已提取，做 `ic_launcher` |

平台差异（写进 README，不改行为）：
1. 游戏本体是 Windows exe，安卓端启动的是**同款手游 APK**，`game_package` 取自清单
   的 `game_exe` 字段（或配置里显式指定包名）。
2. 环境变量注入不可行 → 用 Intent extra；服务端若要校验令牌，需同时接受 extra。
3. 目录权限：默认落在 App 私有外部目录，免运行时权限。

## 8. 复现脚本

`tools/` 下：

- `extract_assets.py` —— 从 exe 里抠 `/studio-logo.png` 与资源段图标
- `strings_report.py` —— 导出应用字符串池与命令表
- `sync-keys.py` —— 把 Ed25519 公钥写进 `assets/pubkey.txt`（对应 `stpack sync-keys`）
