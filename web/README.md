# 网页版下载页

纯静态，三个文件 + 一张图，没有任何构建步骤：

```
web/
├── index.html
├── styles.css
├── app.js
└── logo.png
```

## 它做什么

和安卓启动器读同一套接口，但只做浏览器能做的事：

| 功能 | 网页版 |
|---|---|
| 读 `/manifest.json` 并 **Ed25519 验签** | ✅ WebCrypto（Chrome 113+ / Safari 17+） |
| 列出版本、发布时间、文件、体积 | ✅ |
| 单文件下载 / 一键下载全部 | ✅（多文件下载浏览器会弹授权） |
| 读 `/announcements.json` 公告 | ✅ |
| 读 `/launcher-manifest.json` 下载启动器 | ✅ |
| 启动本地游戏、写指定目录、自更新 | ❌ 浏览器做不到 |

浏览器不支持 Ed25519 时（老内核）会退化成「未验签」提示，文件本身不校验 SHA-256
（网页拿不到下载后的文件流做校验，除非再加 JS 下载器）。

## 怎么上线

### 方式 A：丢到自己的面板服务器（推荐）

把 4 个文件传到服务器的 web 根目录（比如 `https://你的域名/download/`），
用 `http://` 访问即可，同源，无 CORS、无混合内容问题。

### 方式 B：GitHub Pages / 任意静态托管

能打开界面，但**拉不到 `http://` 的接口**：HTTPS 页面请求 HTTP 资源会被浏览器按
mixed content 拦掉。要么给接口加 HTTPS，要么让页面和接口同源。

### 方式 C：跨域部署

页面在一个域名、接口在另一个域名时，服务器要回：

```
Access-Control-Allow-Origin: *
```

然后页面上用 `?server=http://47.103.53.225:1234` 或设置区填地址。

## 本地预览

```bash
cd web && python3 -m http.server 8080
# 浏览器打开 http://127.0.0.1:8080/?server=http://47.103.53.225:1234
```

## 验签口径

和客户端完全一致，已用 node 做过交叉验证（同一份清单算出相同字节、验签通过）：

1. 去掉顶层 `signature`
2. 递归键排序
3. `JSON.stringify` 紧凑输出（UTF-8 原样，不转义中文）
4. `crypto.subtle.verify('Ed25519', …)`

公钥写在 `app.js` 顶部的 `PUBKEY_HEX`，替换成你自己的即可。
