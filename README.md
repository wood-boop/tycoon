# 半导体大亨启动器 · Android 移植

把 Windows 版 `半导体大亨启动器.exe`（Tauri 2 / Rust + WebView2）逆向之后重写成的安卓启动器。

- 前端：`app/src/main/assets/ui/`（HTML/CSS/JS，跑在 WebView 里，和原版架构一致）
- 后端：Kotlin 重写（清单校验、Ed25519 验签、SHA-256 完整性、断点下载、进度事件、自更新）
- 逆向过程与协议还原：见 [docs/REPORT.md](docs/REPORT.md)
- 前后端接口契约：见 [docs/UI_CONTRACT.md](docs/UI_CONTRACT.md)

## 为什么不是「把 exe 塞进安卓」

原版是 x64 Windows PE，UI 是 WebView2 + 本地自绘，游戏本体是 Windows exe。
安卓上没有 WebView2、没有 exe、没有环境变量注入，所以移植 = **保留协议与交互，重写运行时**：

| 原版 | 这里 |
|---|---|
| `tauri://localhost` + `invoke()` IPC | WebView + `@JavascriptInterface` 桥 + `window.__TAURI__` 兼容 shim |
| `emit("download-progress")` | `window.__LAUNCHER_EMIT__()` |
| exe 热替换（`.new`/`.old`、`ST_WAIT_PID`） | 下载 APK → `PackageInstaller` 会话安装 |
| `CreateProcess` 拉起游戏 + `ST_LAUNCH_TOKEN` 环境变量 | `getLaunchIntentForPackage` + Intent extra `st_launch_token` |
| `IsDebuggerPresent` | `Debug.isDebuggerConnected()` / `FLAG_DEBUGGABLE` |
| `%LOCALAPPDATA%\.semiconductor-tycoon-launcher\config.json` | `filesDir/.semiconductor-tycoon-launcher/config.json` |
| `<启动器目录>\game` | `getExternalFilesDir("game")`（可在设置里改） |

## 目录

```
app/src/main/java/com/semiconductortycoon/launcher/
├── MainActivity.kt       WebView 宿主
├── AssetServer.kt        https://appassets… 自定义协议，喂 assets/ui
├── LauncherBridge.kt     JS ↔ Kotlin 桥
├── LauncherService.kt    7 个命令的实现与状态机
├── Config.kt             config.json / .installed_version / 原子写
├── Models.kt             清单、公告、Dashboard、进度事件的数据类
├── Updater.kt            清单拉取 + 验签 + 扫描 + 下载 + 校验
├── SelfUpdater.kt        启动器自更新（APK）
├── ApkInstaller.kt       PackageInstaller 会话安装
├── InstallResultReceiver.kt
├── Guard.kt              反调试 + 启动令牌 + 拉起游戏
└── Ed25519.kt            BouncyCastle 验签 + 规范 JSON / 公钥读取
```

## 构建

需要 JDK 17 + Android SDK（compileSdk 34）。

```bash
./gradlew assembleRelease   # 已用 keystore/st-launcher.jks 签名，可直接安装
./gradlew assembleDebug     # 调试包（applicationId 带 .debug 后缀）
```

推到 GitHub 后由 `.github/workflows/build-apk.yml` 出包：只上传 artifacts，**不安装、不上架**。
在 Actions 运行页下载 `launcher-apk` 压缩包，取出 `app-release.apk` 自己装。

### 推到 GitHub

先在网页上建一个空仓库（不要勾 README / .gitignore / license），然后：

```bash
tools/push.sh https://github.com/USER/REPO.git
# 或免交互
GH_TOKEN=ghp_xxx tools/push.sh https://github.com/USER/REPO.git
```

仓库已经初始化好：`main` 分支 + `v1.0.0` tag 都已提交，推上去即触发构建。

## 网页版（web/）

`web/` 是一份纯静态下载页，读同一套接口：清单验签 → 列版本/文件 → 单文件或一键下载，
外加公告与启动器下载。浏览器做不到启动本地游戏、写指定目录、自更新，所以它是**下载页**而不是启动器。

```bash
cd web && python3 -m http.server 8080
# 打开 http://127.0.0.1:8080/?server=http://47.103.53.225:1234
```

上线方式与 CORS / mixed-content 注意事项见 [web/README.md](web/README.md)。
最省事的是把 `web/` 四个文件丢到你面板服务器的 web 目录，同源访问。

## 签名密钥（两套，别混）

| 用途 | 私钥在哪 | 公钥在哪 | 丢了会怎样 |
|---|---|---|---|
| **清单签名**（Ed25519，验 manifest.json） | `~/.st-keys/private.pem`（**不要提交**） | `app/src/main/assets/pubkey.txt` | 已装的 App 拒绝一切更新，只能重装 |
| **APK 签名**（RSA 2048，让系统认得出是同一个 App） | `keystore/st-launcher.jks`（已提交，密码 `semiconductor`） | 系统里 | 老用户必须卸载重装 |

当前清单公钥（= `assets/pubkey.txt`）：

```
e989200bf7b3e179cf830f607a44cf0491d75ef4d601b3e650eca44e94edc7e2
```

### 给清单签名

```bash
# 生成自己的密钥对（只需一次；默认落在 ~/.st-keys/）
tools/gen-keys.sh

# 签名（原地写回 signature 字段）
python3 tools/sign-manifest.py manifest.json
python3 tools/sign-manifest.py launcher-manifest.json

# 校验
python3 tools/sign-manifest.py manifest.json --verify

# 先看一份示例
python3 tools/sign-manifest.py --gen-demo -o /tmp/manifest.demo.json
```

签名口径：去掉 `signature` → 键排序 → 紧凑 JSON（UTF-8 原样）→ Ed25519。
`tools/sign-manifest.py` 和客户端 `Ed25519.kt` 用同一套规范，已做交叉验证（同一份清单两端算出相同字节、验签通过）。

仓库里没有提交 `gradlew`/`gradle-wrapper.jar`，用 Android Studio 打开会自动生成，
或者先 `gradle wrapper --gradle-version 8.7`。

云端构建：`.github/workflows/build-apk.yml`（推 tag 或手动触发，产物在 Actions artifacts）。

### 本机（arm64 手机 proot）为什么出不了 APK

Android build-tools（aapt2 / d8）只有 x86_64 版，arm64 上跑不了。
本机只装了 kotlinc + `android.jar` 用来做**类型检查**：

```bash
tools/setup-typecheck.sh   # 装 JDK、kotlin 编译器、android.jar、依赖 jar
tools/typecheck.sh         # 对 app/src/main/java 下所有 .kt 做编译检查
tools/verify-ui.sh         # 前端自检
```

本仓库已在本机跑过：

```
[ok] 编译通过，产物：build/typecheck（62 个 class）
[ok] app.js 语法通过 / 无外部资源 / 无网络调用 / DOM id 全部命中 / 命令表覆盖
```

## 配置

首次启动默认值与原版一致：服务器 `http://47.103.53.225:1234`，安装目录在 App 私有外部目录。
设置区可改服务器地址、安装目录、游戏包名（`game_package`）。

服务端不需要改动，只要能提供原版的三个文件：

| 文件 | 说明 |
|---|---|
| `GET {server}/manifest.json` | 游戏资源清单，带 Ed25519 `signature` |
| `GET {server}/launcher-manifest.json` | 启动器自更新清单，同样带 `signature` |
| `GET {server}/announcements.json` | 公告数组（无签名） |

清单字段与签名口径见 [docs/REPORT.md](docs/REPORT.md) 第 5 节。

## 验签口径

签名对「去掉 `signature` 字段、键递归排序、紧凑序列化」的 JSON 做 Ed25519（32 字节公钥、64 字节签名），
签名支持 hex 或 base64。公钥全 0 / 缺失时报的错和原版一字不差：
`启动器内置公钥无效，请先执行 stpack sync-keys`。

## 已知差异

1. **游戏本体**：安卓端启动的是同款手游 APK，`game_exe`/`game_package` 填包名；安装目录里有同名
   `.apk` 时会转交系统安装器。
2. **启动令牌**：安卓不能给别的进程设环境变量，令牌改由 Intent extra `st_launch_token` 传递；
   服务端如要校验，需要同时认 extra。
3. **防多开**：安卓无法枚举外部进程，`game_running` 在启动 10 秒后自动复位。
4. **自更新**：走系统安装器，需要用户确认一次（Android 的机制，绕不过）。
5. 原版前端 3 个文本资源在 exe 里是加密存储的，无法解出原文，`assets/ui` 是按契约重写的等价界面。

## 工具

| 脚本 | 作用 |
|---|---|
| `tools/extract_assets.py` | 从原版 exe 抽 `/studio-logo.png` 与资源段图标 |
| `tools/sync-keys.py` | 写/查/清内置 Ed25519 公钥 |
| `tools/gen-keys.sh` | 生成清单签名用的 Ed25519 密钥对 |
| `tools/sign-manifest.py` | 给 manifest.json / launcher-manifest.json 签名或验签 |
| `tools/setup-typecheck.sh` | 搭本机类型检查工具链（JDK + kotlin-compiler-embeddable + android.jar + 依赖） |
| `tools/typecheck.sh` | 编译检查 Kotlin 源码 |
| `tools/verify-ui.sh` | 前端自检：JS 语法、外链、DOM id 对齐、命令覆盖 |
