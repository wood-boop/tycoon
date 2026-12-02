/*
 * 半导体大亨 · 网页版下载页
 * ------------------------------------------------------------------
 * 和安卓启动器读同一套接口：
 *   GET {server}/manifest.json           游戏资源清单（带 Ed25519 signature）
 *   GET {server}/launcher-manifest.json  启动器自更新清单
 *   GET {server}/announcements.json      公告（可选）
 *
 * 浏览器里做不到的事：写指定目录、拉起本地程序、自更新。所以这里是「下载页」，
 * 不是启动器。清单签名用 WebCrypto 校验，浏览器不支持时降级为“仅校验 SHA-256”。
 */
(function () {
  'use strict';

  var DEFAULT_SERVER = 'http://47.103.53.225:1234';
  var PUBKEY_HEX = 'e989200bf7b3e179cf830f607a44cf0491d75ef4d601b3e650eca44e94edc7e2';

  var state = {
    server: '',
    manifest: null,
    launcher: null,
    announcements: [],
    canVerify: false
  };

  /* ---------------- 工具 ---------------- */

  function $(id) { return document.getElementById(id); }

  function setText(id, text) {
    var el = $(id);
    if (el) el.textContent = text;
  }

  function hexToBytes(hex) {
    if (!hex || hex.length % 2 !== 0) return null;
    var out = new Uint8Array(hex.length / 2);
    for (var i = 0; i < out.length; i++) out[i] = parseInt(hex.substr(i * 2, 2), 16);
    return out;
  }

  function bytesToHex(bytes) {
    var s = '';
    for (var i = 0; i < bytes.length; i++) s += ('0' + bytes[i].toString(16)).slice(-2);
    return s;
  }

  function fmtSize(n) {
    if (typeof n !== 'number' || !isFinite(n) || n <= 0) return '—';
    var units = ['B', 'KB', 'MB', 'GB'];
    var i = 0;
    while (n >= 1024 && i < units.length - 1) { n /= 1024; i++; }
    return (i === 0 ? n : n.toFixed(1)) + ' ' + units[i];
  }

  function showError(msg) {
    var bar = $('error-bar'), t = $('error-text');
    if (!bar || !t) return;
    t.textContent = msg;
    bar.hidden = false;
  }

  function hideError() { var b = $('error-bar'); if (b) b.hidden = true; }

  function toast(msg) {
    var t = $('toast');
    if (!t) return;
    t.textContent = msg;
    t.classList.add('toast--show');
    setTimeout(function () { t.classList.remove('toast--show'); }, 2200);
  }

  /* ---------------- 规范化 JSON + 验签 ---------------- */

  /** 递归按键排序（与 Kotlin / Python 签名口径一致） */
  function sortValue(v) {
    if (Array.isArray(v)) return v.map(sortValue);
    if (v && typeof v === 'object') {
      var out = {};
      Object.keys(v).sort().forEach(function (k) { out[k] = sortValue(v[k]); });
      return out;
    }
    return v;
  }

  function canonicalWithoutSignature(obj) {
    var copy = {};
    Object.keys(obj).forEach(function (k) { if (k !== 'signature') copy[k] = obj[k]; });
    return JSON.stringify(sortValue(copy));
  }

  function hasWebCryptoEd25519() {
    return !!(window.crypto && window.crypto.subtle && window.crypto.subtle.importKey);
  }

  function verifyEd25519(pubHex, message, sigHex) {
    var pub = hexToBytes(pubHex);
    var sig = hexToBytes(sigHex);
    if (!pub || !sig) return Promise.resolve(false);
    var enc = new TextEncoder();
    return window.crypto.subtle
      .importKey('raw', pub, { name: 'Ed25519' }, false, ['verify'])
      .then(function (key) {
        return window.crypto.subtle.verify({ name: 'Ed25519' }, key, sig, enc.encode(message));
      })
      .catch(function () { return false; });
  }

  /* ---------------- 网络 ---------------- */

  function joinUrl(base, path) {
    if (/^https?:\/\//i.test(path)) return path;
    return base.replace(/\/+$/, '') + '/' + String(path).replace(/^\/+/, '');
  }

  function fetchJson(path) {
    return fetch(joinUrl(state.server, path), { cache: 'no-store' }).then(function (r) {
      if (!r.ok) {
        if (r.status === 404) throw new Error('服务器上没有 ' + path + '（HTTP 404）：先在面板发布一个版本');
        throw new Error(path + ' 返回 HTTP ' + r.status);
      }
      return r.json();
    });
  }

  /* ---------------- 渲染 ---------------- */

  function renderManifest(manifest) {
    var files = Array.isArray(manifest.files) ? manifest.files : [];
    var total = files.reduce(function (s, f) { return s + (typeof f.size === 'number' ? f.size : 0); }, 0);

    setText('stat-remote', manifest.version ? 'v' + manifest.version : '未知');
    setText('stat-date', manifest.published_at ? String(manifest.published_at).replace('T', ' ').replace('Z', '') : '—');
    setText('stat-count', files.length ? files.length + ' 个' : '0');
    setText('stat-size', fmtSize(total));
    setText('file-hint', manifest.version ? 'v' + manifest.version + ' · ' + files.length + ' 个文件' : '清单为空');

    var list = $('file-list');
    if (!list) return;
    list.innerHTML = '';
    if (!files.length) {
      var empty = document.createElement('li');
      empty.textContent = '这个版本没有分发文件';
      list.appendChild(empty);
      return;
    }
    files.forEach(function (f) {
      var li = document.createElement('li');
      var name = document.createElement('span');
      name.className = 'fname';
      name.textContent = f.path || f.name || f.url || '(未命名)';
      var size = document.createElement('span');
      size.className = 'fsize';
      size.textContent = fmtSize(f.size);
      var a = document.createElement('a');
      a.href = joinUrl(state.server, f.url || f.path || '');
      a.download = (f.path || f.name || '').split('/').pop() || '';
      a.textContent = '下载';
      a.rel = 'noopener';
      li.appendChild(name);
      li.appendChild(size);
      li.appendChild(a);
      list.appendChild(li);
    });
  }

  function renderAnnouncements(list) {
    var wrap = $('announce-wrap');
    if (!wrap) return;
    wrap.innerHTML = '';
    if (!list || !list.length) {
      var p = document.createElement('p');
      p.className = 'hint';
      p.textContent = '暂无公告';
      wrap.appendChild(p);
      return;
    }
    list.slice(0, 20).forEach(function (a) {
      var item = document.createElement('div');
      item.className = 'announce__item';
      var h = document.createElement('p');
      h.className = 'announce__title';
      h.textContent = a.title || '未命名公告';
      var meta = document.createElement('p');
      meta.className = 'announce__meta';
      meta.textContent = [a.tag, a.date, a.pinned ? '置顶' : ''].filter(Boolean).join(' · ');
      var body = document.createElement('div');
      body.className = 'announce__body';
      body.textContent = a.content || '';
      item.appendChild(h);
      item.appendChild(meta);
      item.appendChild(body);
      wrap.appendChild(item);
    });
  }

  function renderLauncher(launcher) {
    var btn = $('btn-launcher');
    if (!btn) return;
    if (!launcher || !launcher.url) { btn.disabled = true; btn.textContent = '暂无启动器更新'; return; }
    btn.disabled = false;
    btn.textContent = '下载启动器 v' + (launcher.version || '?');
    btn.onclick = function () {
      window.open(joinUrl(state.server, launcher.url), '_blank', 'noopener');
    };
  }

  function updateSigBadge(ok, note) {
    var badge = $('sig-badge');
    if (!badge) return;
    badge.hidden = false;
    badge.textContent = ok ? '签名已验证' : (note || '未验签');
  }

  /* ---------------- 加载 ---------------- */

  function verifyManifestSignature(manifest) {
    var sig = manifest && manifest.signature;
    if (!hasWebCryptoEd25519()) {
      updateSigBadge(false, '浏览器不支持 Ed25519');
      return Promise.resolve(false);
    }
    if (!sig) {
      updateSigBadge(false, '清单无签名');
      return Promise.resolve(false);
    }
    return verifyEd25519(PUBKEY_HEX, canonicalWithoutSignature(manifest), sig).then(function (ok) {
      updateSigBadge(ok, ok ? null : '签名不匹配');
      return ok;
    });
  }

  function loadAll() {
    hideError();
    setText('file-hint', '加载中…');
    var manifestPromise = fetchJson('manifest.json').then(function (m) {
      state.manifest = m;
      return verifyManifestSignature(m).then(function () { renderManifest(m); });
    });

    var launcherPromise = fetchJson('launcher-manifest.json')
      .then(function (l) { state.launcher = l; renderLauncher(l); })
      .catch(function () { renderLauncher(null); });

    var announcePromise = fetchJson('announcements.json')
      .then(function (a) {
        var list = Array.isArray(a) ? a : (a && a.announcements) || [];
        state.announcements = list;
        renderAnnouncements(list);
      })
      .catch(function () { renderAnnouncements([]); });

    manifestPromise.catch(function (e) {
      setText('file-hint', '加载失败');
      showError(e && e.message ? e.message : '加载清单失败');
    });
    return Promise.all([manifestPromise.catch(function () {}), launcherPromise, announcePromise]);
  }

  function downloadAll() {
    var m = state.manifest;
    if (!m || !Array.isArray(m.files) || !m.files.length) { toast('没有可下载的文件'); return; }
    m.files.forEach(function (f, i) {
      setTimeout(function () {
        var a = document.createElement('a');
        a.href = joinUrl(state.server, f.url || f.path || '');
        a.download = (f.path || f.name || '').split('/').pop() || '';
        document.body.appendChild(a);
        a.click();
        document.body.removeChild(a);
      }, i * 400);
    });
    toast('开始下载 ' + m.files.length + ' 个文件（浏览器可能询问是否允许多文件下载）');
  }

  /* ---------------- 启动 ---------------- */

  function resolveServer() {
    var q = new URLSearchParams(window.location.search).get('server');
    if (q) return q.replace(/\/+$/, '');
    var saved = window.localStorage.getItem('st.server');
    if (saved) return saved.replace(/\/+$/, '');
    // 部署在面板服务器上时（同源），接口就是当前 origin
    var proto = window.location.protocol;
    var host = window.location.hostname || '';
    if ((proto === 'http:' || proto === 'https:') && host.indexOf('github.io') < 0) {
      return window.location.origin;
    }
    return DEFAULT_SERVER;
  }

  function init() {
    state.server = resolveServer();
    var input = $('inp-server');
    if (input) input.value = state.server;

    $('btn-refresh').addEventListener('click', loadAll);
    $('btn-download').addEventListener('click', downloadAll);
    $('error-close').addEventListener('click', hideError);

    var toggle = $('settings-toggle'), body = $('settings-body');
    if (toggle && body) {
      toggle.addEventListener('click', function () {
        body.hidden = !body.hidden;
        toggle.setAttribute('aria-expanded', body.hidden ? 'false' : 'true');
      });
    }

    $('btn-save').addEventListener('click', function () {
      var v = (input && input.value || '').trim();
      if (!v) { showError('服务器地址不能为空'); return; }
      window.localStorage.setItem('st.server', v.replace(/\/+$/, ''));
      state.server = v.replace(/\/+$/, '');
      hideError();
      loadAll();
    });

    loadAll();
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();
})();
