# 前端 ↔ 原生 接口契约（移植后）

原生侧实现见 `LauncherBridge.kt`。前端放在 `app/src/main/assets/ui/`，
由 `WebViewAssetLoader` 以 `https://appassets.androidplatform.net/assets/ui/` 提供。

## 1. 调用方式

```js
// 同步 JS Interface，入参/出参都是 JSON 字符串
const raw = window.LauncherBridge.invoke(cmd, JSON.stringify(args))
// → {"ok":true,"data":<任意 JSON>} | {"ok":false,"error":"中文错误文案"}
```

`app.js` 里包装成 Promise，并挂上 Tauri 兼容 shim：

```js
const invoke = (cmd, args = {}) => new Promise((res, rej) => {
  const r = JSON.parse(window.LauncherBridge.invoke(cmd, JSON.stringify(args)))
  r.ok ? res(r.data) : rej(new Error(r.error))
})
window.__TAURI__ = { core: { invoke }, event: { listen } }
```

事件由原生推：

```js
window.__LAUNCHER_EMIT__ = (name, payloadJson) => { /* dispatch */ }
```

## 2. 命令

| 命令 | 参数 | 返回 |
|---|---|---|
| `get_dashboard` | `{}` | Dashboard |
| `save_settings` | `{serverUrl, installDir}` | Dashboard |
| `sync_game` | `{}` | `{started:true}`，进度走事件 |
| `forceVerify` | `{}` | `{started:true}`，进度走事件 |
| `launch_game` | `{}` | `{launched:true}` |
| `update_launcher` | `{}` | `{started:true}`，进度走事件 |
| `open_install_dir` | `{}` | `{opened:true}` |

## 3. Dashboard

```json
{
  "launcher_version": "1.0.0",
  "config": { "server_url": "http://47.103.53.225:1234",
              "install_dir": "/storage/emulated/0/Android/data/com.semiconductortycoon.launcher/files/game",
              "game_package": "com.semiconductortycoon.game" },
  "installed_version": "1.0.0",
  "remote_version": "1.0.2",
  "game_exe": "半导体大亨",
  "game_running": false,
  "busy": false,
  "stage": null,
  "has_all_required_files": true,
  "missing_or_corrupt_count": 0,
  "announcements": [
    { "title": "…", "date": "2026-11-20", "tag": "更新", "pinned": true, "content": "…" }
  ],
  "last_error": null
}
```

字段缺失/null 一律按「未知」渲染，不要抛异常。

## 4. 事件

`download-progress`：

```json
{ "stage": "check|download|verify|done",
  "current_file": "assets/xxx.bin",
  "file_index": 3, "total_files": 87,
  "downloaded_bytes": 1048576, "total_bytes": 52428800,
  "speed_bytes_per_sec": 2097152,
  "has_all_required_files": false, "missing_or_corrupt_count": 87 }
```

`launcher-update-progress`：

```json
{ "stage": "check|download|verify|install", "downloaded_bytes": 0,
  "total_bytes": 7092224, "speed_bytes_per_sec": 0 }
```

`task-done`：

```json
{ "kind": "sync|verify|launcher", "ok": true, "error": null, "dashboard": { … } }
```

## 5. 界面要求

单页、深色、主色 `#FF8A3D`（取自 logo），宽度自适应，无横向滚动。
必须包含：

1. 顶部：logo（`assets/ui/logo.png`）+ 标题「半导体大亨」+ 副标题「官方启动器」+ 启动器版本号
2. 状态卡：本地版本 / 远端版本 / 资源完整性（缺失文件数）/ 当前阶段
3. 进度条 + 当前文件名 + 速度 + 百分比（空闲时隐藏）
4. 主按钮区：`开始游戏`（主）/ `更新与修复` / `检查启动器更新` / `打开目录`
5. 公告区：置顶优先，显示 tag 与日期，内容可折叠
6. 设置区（可折叠）：服务器地址、安装目录（带说明：Android 默认 App 私有目录）、
   游戏包名、保存按钮
7. 错误条：红色，显示 `last_error` 或 invoke 抛出的错误，可关闭

交互约束：
- 任何命令进行中（`busy`）禁用按钮，按钮显示 loading 文案。
- 所有文案中文；不引入任何外部 CDN 资源（CSP：`default-src 'self'; style-src 'self' 'unsafe-inline'`）。
- 不写 `<script src>` 外链；`index.html` 只引 `styles.css` 与 `app.js`。
