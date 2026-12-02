/*
 * 半导体大亨 · 官方启动器 —— 前端逻辑
 * -----------------------------------------------------------------
 * · 纯静态：无框架、无构建、无外链；全部使用 ES5 语法，兼容 Android 自带 WebView。
 * · 与原生通信：window.LauncherBridge.invoke(cmd, jsonString)（同步，返回 JSON 字符串）。
 * · 事件：原生通过 window.__LAUNCHER_EMIT__(name, payloadJson) 推入。
 * · 没有桥接时（桌面浏览器直接打开本页）自动降级到 mock 数据，方便预览。
 */
(function () {
  'use strict';

  /* ============================================================
   * 一、桥接层：同步接口 → Promise，并挂 Tauri 兼容 shim
   * ============================================================ */

  var hasBridge = !!(window.LauncherBridge && typeof window.LauncherBridge.invoke === 'function');

  /** 事件订阅表：name -> [handler, ...]，不用 Map 以兼容老 WebView */
  var subscribers = Object.create(null);

  /** 事件分发：原生推送与 mock 推送共用一条路径 */
  function dispatch(name, payload) {
    var list = subscribers[name];
    if (!list || !list.length) return;
    for (var i = 0; i < list.length; i++) {
      try {
        // Tauri 风格回调参数：{ event, payload }
        list[i]({ event: name, payload: payload });
      } catch (err) {
        if (window.console) window.console.error('[launcher] 事件处理异常：' + name, err);
      }
    }
  }

  /** 订阅事件：listen(name, handler) → Promise<unlisten>（与 Tauri 签名一致） */
  function listen(name, handler) {
    if (typeof handler !== 'function') return Promise.resolve(function () {});
    if (!subscribers[name]) subscribers[name] = [];
    subscribers[name].push(handler);
    return Promise.resolve(function unlisten() {
      var list = subscribers[name] || [];
      var idx = list.indexOf(handler);
      if (idx >= 0) list.splice(idx, 1);
    });
  }

  /** 解析桥接返回的 JSON 字符串，异常时返回统一的失败对象 */
  function decode(raw) {
    if (raw && typeof raw === 'object') return raw;
    if (typeof raw !== 'string' || !raw) return { ok: false, error: '原生接口返回空数据' };
    try {
      return JSON.parse(raw);
    } catch (err) {
      return { ok: false, error: '原生接口返回的数据无法解析' };
    }
  }

  /**
   * 统一调用入口。
   * @param {string} cmd 命令名
   * @param {object} [args] 参数对象
   * @returns {Promise<any>} 成功 resolve(data)，失败 reject(Error(中文文案))
   */
  function invoke(cmd, args) {
    var payload = args || {};
    return new Promise(function (resolve, reject) {
      if (!hasBridge) {
        // 无桥接：降级到 mock
        mockInvoke(cmd, payload).then(resolve, reject);
        return;
      }
      var res;
      try {
        res = decode(window.LauncherBridge.invoke(cmd, JSON.stringify(payload)));
      } catch (err) {
        reject(new Error(err && err.message ? err.message : '调用原生接口失败'));
        return;
      }
      if (res && res.ok) resolve(res.data);
      else reject(new Error((res && res.error) || '原生接口返回失败'));
    });
  }

  /** 原生 → H5 的事件入口，由 evaluateJavascript 调用 */
  window.__LAUNCHER_EMIT__ = function (name, payloadJson) {
    var payload = {};
    if (payloadJson && typeof payloadJson === 'string') {
      try {
        payload = JSON.parse(payloadJson) || {};
      } catch (err) {
        payload = {};
      }
    } else if (payloadJson && typeof payloadJson === 'object') {
      payload = payloadJson;
    }
    dispatch(String(name || ''), payload);
  };

  /** Tauri 兼容层：沿用老前端里的 window.__TAURI__.core.invoke / event.listen */
  window.__TAURI__ = {
    core: { invoke: invoke },
    event: { listen: listen }
  };

  /* ============================================================
   * 二、Mock 降级数据（仅在没有桥接时使用）
   * ============================================================ */

  var mockState = {
    launcher_version: '1.0.0',
    config: {
      server_url: 'http://127.0.0.1:1234', // 预览用占位，真实地址来自原生 get_dashboard
      install_dir: '/storage/emulated/0/Android/data/com.semiconductortycoon.launcher/files/game',
      game_package: 'com.semiconductortycoon.game'
    },
    installed_version: '1.0.0',
    remote_version: '1.0.2',
    game_exe: '半导体大亨',
    game_running: false,
    busy: false,
    stage: null,
    has_all_required_files: false,
    missing_or_corrupt_count: 12,
    announcements: [
      {
        title: '1.0.2 版本更新公告',
        date: '2026-11-28',
        tag: '更新',
        pinned: true,
        content: '新增 12 条产线与 3 张新地图。\n修复晶圆良率计算偏差、修复长按加速在多指触摸下失灵的问题。\n更新后首次启动会自动重新校验资源。'
      },
      {
        title: '服务器维护通知',
        date: '2026-11-20',
        tag: '维护',
        pinned: false,
        content: '11 月 21 日 02:00–04:00 进行机房维护，期间无法校验资源与启动器更新。'
      }
    ],
    last_error: null
  };

  /** 深拷贝 mock 数据，避免被子组件直接改到内部状态 */
  function clone(value) {
    return JSON.parse(JSON.stringify(value));
  }

  /** 模拟原生异步：返回 Promise，失败时抛出中文错误 */
  function mockInvoke(cmd, args) {
    return new Promise(function (resolve, reject) {
      setTimeout(function () {
        switch (cmd) {
          case 'get_dashboard':
            resolve(clone(mockState));
            return;
          case 'save_settings':
            if (!args.serverUrl || !args.installDir) {
              reject(new Error('服务器地址与安装目录不能为空'));
              return;
            }
            mockState.config.server_url = String(args.serverUrl);
            mockState.config.install_dir = String(args.installDir);
            resolve(clone(mockState));
            return;
          case 'sync_game':
            mockSyncTask('sync');
            resolve({ started: true });
            return;
          case 'forceVerify':
            mockSyncTask('verify');
            resolve({ started: true });
            return;
          case 'update_launcher':
            mockLauncherTask();
            resolve({ started: true });
            return;
          case 'launch_game':
            if (mockState.missing_or_corrupt_count > 0) {
              reject(new Error('检测到 ' + mockState.missing_or_corrupt_count +
                ' 个资源文件缺失或损坏，请先点击更新/修复资源'));
              return;
            }
            mockState.game_running = true;
            resolve({ launched: true });
            return;
          case 'open_install_dir':
            resolve({ opened: true });
            return;
          default:
            reject(new Error('未知命令：' + cmd));
        }
      }, 120);
    });
  }

  /** mock：游戏资源同步，逐条推 download-progress，最后推 task-done */
  function mockSyncTask(kind) {
    var totalFiles = 18;
    var totalBytes = 36 * 1024 * 1024;
    var index = 0;
    mockState.busy = true;
    var timer = setInterval(function () {
      index += 1;
      var last = index >= totalFiles;
      dispatch('download-progress', {
        stage: last ? 'done' : 'download',
        current_file: 'files/pack_' + (index < 10 ? '0' + index : index) + '.bin',
        file_index: index,
        total_files: totalFiles,
        downloaded_bytes: Math.round(totalBytes * (index / totalFiles)),
        total_bytes: totalBytes,
        speed_bytes_per_sec: Math.round((1.4 + Math.random()) * 1048576),
        has_all_required_files: last,
        missing_or_corrupt_count: totalFiles - index
      });
      if (last) {
        clearInterval(timer);
        mockState.busy = false;
        mockState.missing_or_corrupt_count = 0;
        mockState.has_all_required_files = true;
        mockState.installed_version = mockState.remote_version;
        dispatch('task-done', { kind: kind, ok: true, error: null, dashboard: clone(mockState) });
      }
    }, 260);
  }

  /** mock：启动器自更新，推 launcher-update-progress，最后推 task-done */
  function mockLauncherTask() {
    var totalBytes = 7092224; // 与原版启动器体积一致
    var steps = 4;
    var stages = ['check', 'download', 'verify', 'install'];
    var step = 0;
    mockState.busy = true;
    var timer = setInterval(function () {
      var stage = stages[step] || 'install';
      step += 1;
      dispatch('launcher-update-progress', {
        stage: stage,
        downloaded_bytes: Math.round(totalBytes * (step / steps)),
        total_bytes: totalBytes,
        speed_bytes_per_sec: step >= steps ? 0 : Math.round((2.2 + Math.random()) * 1048576)
      });
      if (step >= steps) {
        clearInterval(timer);
        mockState.busy = false;
        mockState.launcher_version = '1.0.1';
        dispatch('task-done', { kind: 'launcher', ok: true, error: null, dashboard: clone(mockState) });
      }
    }, 420);
  }

  /* ============================================================
   * 三、视图层
   * ============================================================ */

  /** 状态卡用的阶段文案 */
  var STAGE_LABEL = {
    check: '检查更新',
    download: '下载中',
    verify: '校验中',
    install: '安装中',
    launch: '启动中',
    done: '已完成'
  };

  /** 游戏资源同步的阶段文案 */
  var GAME_STAGE = {
    check: '检查资源',
    download: '下载资源',
    verify: '校验文件',
    done: '同步完成'
  };

  /** 启动器更新的阶段文案 */
  var LAUNCHER_STAGE = {
    check: '检查新版本',
    download: '下载启动器',
    verify: '校验安装包',
    install: '安装启动器'
  };

  /** 按钮与命令的映射；idle/busy 是按钮的前后文案 */
  var ACTIONS = [
    { id: 'btn-play', cmd: 'launch_game', idle: '开始游戏', busy: '启动中…' },
    { id: 'btn-sync', cmd: 'sync_game', idle: '更新与修复', busy: '同步中…' },
    { id: 'btn-launcher', cmd: 'update_launcher', idle: '检查启动器更新', busy: '检查中…' },
    { id: 'btn-dir', cmd: 'open_install_dir', idle: '打开目录', busy: '打开中…' },
    { id: 'btn-save', cmd: 'save_settings', idle: '保存设置', busy: '保存中…' }
  ];

  var state = {
    dashboard: null,
    busy: false,
    activeCmd: null,
    gameRunning: false
  };

  var settingsDirty = false; // 用户改过设置但还没保存
  var errorSource = null;    // 'dashboard' | 'app'
  var progressHideTimer = 0;
  var toastTimer = 0;
  var noteTimer = 0;

  function $(id) {
    return document.getElementById(id);
  }

  function setText(id, text) {
    var node = $(id);
    if (node) node.textContent = text == null ? '' : String(text);
  }

  function setTone(id, tone) {
    var node = $(id);
    if (!node) return;
    node.className = 'stat__value' + (tone ? ' is-' + tone : '');
  }

  function isNum(value) {
    return typeof value === 'number' && isFinite(value);
  }

  function trim(value) {
    return typeof value === 'string' ? value.replace(/^[\s\u3000]+|[\s\u3000]+$/g, '') : '';
  }

  function findAction(id) {
    for (var i = 0; i < ACTIONS.length; i++) {
      if (ACTIONS[i].id === id) return ACTIONS[i];
    }
    return null;
  }

  /** 字节 → MB / KB，用于「已下载 / 总量」 */
  function formatBytes(bytes) {
    if (!isNum(bytes) || bytes < 0) return '—';
    var mb = bytes / 1048576;
    if (mb >= 1) return (mb >= 100 ? mb.toFixed(0) : mb.toFixed(1)) + ' MB';
    var kb = bytes / 1024;
    if (kb >= 1) return kb.toFixed(0) + ' KB';
    return bytes + ' B';
  }

  /** 速度统一用 MB/s */
  function formatSpeed(bytesPerSec) {
    if (!isNum(bytesPerSec) || bytesPerSec <= 0) return '';
    return (bytesPerSec / 1048576).toFixed(2) + ' MB/s';
  }

  /** 百分比：总字节未知时返回 null（进度条走不确定态） */
  function ratioPercent(done, total) {
    if (!isNum(done) || !isNum(total) || total <= 0) return null;
    var pct = (done / total) * 100;
    if (pct < 0) pct = 0;
    if (pct > 100) pct = 100;
    return Math.round(pct * 10) / 10;
  }

  /* ---------- 按钮 busy 状态 ---------- */

  function setBusy(busy, activeId) {
    state.busy = busy === true;
    state.activeCmd = state.busy ? (activeId || null) : null;
    updateButtons();
  }

  function updateButtons() {
    for (var i = 0; i < ACTIONS.length; i++) {
      var action = ACTIONS[i];
      var btn = $(action.id);
      if (!btn) continue;
      var loading = state.busy && state.activeCmd === action.id;
      var label = loading ? action.busy : action.idle;
      if (!loading && action.cmd === 'launch_game' && state.gameRunning) {
        label = '游戏运行中 · 重新启动';
      }
      btn.disabled = state.busy;
      if (btn.textContent !== label) btn.textContent = label;
      if (loading) btn.classList.add('is-loading');
      else btn.classList.remove('is-loading');
      btn.setAttribute('aria-busy', loading ? 'true' : 'false');
    }
  }

  /* ---------- 错误条 ---------- */

  function showError(message, source) {
    errorSource = source || 'app';
    var bar = $('error-bar');
    setText('error-text', message || '发生未知错误');
    if (!bar) return;
    bar.hidden = false;
    // 重新播放一次出现动画
    bar.classList.remove('is-appear');
    void bar.offsetWidth;
    bar.classList.add('is-appear');
  }

  function hideError() {
    errorSource = null;
    var bar = $('error-bar');
    if (bar) bar.hidden = true;
  }

  /* ---------- 轻提示 ---------- */

  function showToast(message) {
    var node = $('toast');
    if (!node) return;
    node.textContent = message;
    node.classList.add('is-show');
    if (toastTimer) clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      toastTimer = 0;
      node.classList.remove('is-show');
    }, 2200);
  }

  /* ---------- 进度条 ---------- */

  /**
   * @param {{title:string, percent:(number|null), file:string, meta:string}} view
   */
  function showProgress(view) {
    if (progressHideTimer) {
      clearTimeout(progressHideTimer);
      progressHideTimer = 0;
    }
    var card = $('progress');
    var track = $('progress-track');
    var fill = $('progress-fill');
    if (card) card.hidden = false;

    var indeterminate = view.percent == null;
    if (indeterminate) {
      if (fill) fill.style.width = '';
      if (track) track.className = 'progress__track is-indeterminate';
      setText('progress-percent', '···');
    } else {
      if (fill) fill.style.width = view.percent + '%';
      if (track) track.className = 'progress__track';
      setText('progress-percent', (Math.round(view.percent * 10) / 10) + '%');
    }

    setText('progress-title', view.title || '处理中');
    setText('progress-file', view.file || '');
    setText('progress-meta', view.meta || '');
    if ($('progress-file')) $('progress-file').hidden = !view.file;
    if ($('progress-meta')) $('progress-meta').hidden = !view.meta;
  }

  function hideProgress(delay) {
    if (progressHideTimer) {
      clearTimeout(progressHideTimer);
      progressHideTimer = 0;
    }
    var finish = function () {
      progressHideTimer = 0;
      var card = $('progress');
      var fill = $('progress-fill');
      var track = $('progress-track');
      if (card) card.hidden = true;
      if (fill) fill.style.width = '0%';
      if (track) track.className = 'progress__track';
      setText('progress-percent', '0%');
    };
    if (delay > 0) progressHideTimer = setTimeout(finish, delay);
    else finish();
  }

  /** 命令刚发出时的占位进度，避免等第一个事件时界面毫无反应 */
  function showPending(cmd) {
    var title = '处理中';
    if (cmd === 'sync_game') title = '游戏资源 · 准备同步';
    else if (cmd === 'forceVerify') title = '游戏资源 · 准备校验';
    else if (cmd === 'update_launcher') title = '启动器更新 · 检查中';
    showProgress({ title: title, percent: null, file: '', meta: '' });
    setText('stat-stage', STAGE_LABEL.check);
  }

  /* ---------- 事件处理 ---------- */

  function onGameProgress(payload) {
    var p = payload || {};
    var stage = p.stage ? (GAME_STAGE[p.stage] || String(p.stage)) : '同步中';
    var meta = [];
    if (isNum(p.file_index) && isNum(p.total_files)) {
      meta.push('第 ' + p.file_index + ' / ' + p.total_files + ' 个文件');
    }
    if (isNum(p.downloaded_bytes) && isNum(p.total_bytes)) {
      meta.push(formatBytes(p.downloaded_bytes) + ' / ' + formatBytes(p.total_bytes));
    }
    var speed = formatSpeed(p.speed_bytes_per_sec);
    if (speed) meta.push(speed);

    showProgress({
      title: '游戏资源 · ' + stage,
      percent: ratioPercent(p.downloaded_bytes, p.total_bytes),
      file: p.current_file ? String(p.current_file) : '',
      meta: meta.join(' · ')
    });
    setText('stat-stage', stage);

    // 完整性随进度实时刷新
    if (isNum(p.missing_or_corrupt_count)) {
      var missing = p.missing_or_corrupt_count;
      setText('stat-integrity', missing > 0 ? '缺 ' + missing + ' 个文件' : '完整');
      setTone('stat-integrity', missing > 0 ? 'bad' : 'ok');
    }
  }

  function onLauncherProgress(payload) {
    var p = payload || {};
    var stage = p.stage ? (LAUNCHER_STAGE[p.stage] || String(p.stage)) : '更新中';
    var meta = [];
    if (isNum(p.downloaded_bytes) && isNum(p.total_bytes)) {
      meta.push(formatBytes(p.downloaded_bytes) + ' / ' + formatBytes(p.total_bytes));
    }
    var speed = formatSpeed(p.speed_bytes_per_sec);
    if (speed) meta.push(speed);

    showProgress({
      title: '启动器更新 · ' + stage,
      percent: ratioPercent(p.downloaded_bytes, p.total_bytes),
      file: '',
      meta: meta.join(' · ')
    });
    setText('stat-stage', stage);
  }

  function onTaskDone(payload) {
    var p = payload || {};
    setBusy(false);
    if (p.ok === false) {
      showError(p.error ? String(p.error) : '操作失败');
      hideProgress(0);
    } else {
      hideProgress(700); // 让 100% 停一下再收起
    }
    // 事件里带了新面板就先渲染，随后再拉一次保证与原生状态一致
    if (p.dashboard && typeof p.dashboard === 'object') render(p.dashboard);
    refreshDashboard(true);
  }

  /* ---------- 数据渲染 ---------- */

  function render(data) {
    var d = data && typeof data === 'object' ? data : {};
    state.dashboard = d;
    state.gameRunning = d.game_running === true;

    // 顶部：启动器版本号
    setText('launcher-version', d.launcher_version ? '启动器 v' + d.launcher_version : '启动器版本未知');

    // 状态卡：本地 / 远端版本
    setText('stat-local', d.installed_version ? String(d.installed_version) : '未知');
    setTone('stat-local', d.installed_version ? null : 'warn');
    setText('stat-remote', d.remote_version ? String(d.remote_version) : '未知');
    setTone('stat-remote', d.remote_version ? null : 'warn');

    // 状态卡：资源完整性
    var missing = d.missing_or_corrupt_count;
    var integrityText = '未知';
    var integrityTone = 'warn';
    // 拿不到远端清单时无法判断完整性，不能显示“完整”
    if (!d.remote_version) {
      integrityText = '未知';
      integrityTone = 'warn';
    } else if (isNum(missing) && missing >= 0) {
      integrityText = missing > 0 ? '缺 ' + missing + ' 个文件' : '完整';
      integrityTone = missing > 0 ? 'bad' : 'ok';
    } else if (d.has_all_required_files === true) {
      integrityText = '完整';
      integrityTone = 'ok';
    } else if (d.has_all_required_files === false) {
      integrityText = '不完整';
      integrityTone = 'bad';
    }
    setText('stat-integrity', integrityText);
    setTone('stat-integrity', integrityTone);

    // 状态卡：当前阶段
    var stageText = '空闲';
    if (d.stage) stageText = STAGE_LABEL[d.stage] || String(d.stage);
    else if (d.busy === true) stageText = '处理中';
    setText('stat-stage', stageText);

    // 设置区：用户没改动过才回填，避免覆盖正在输入的内容
    var config = d.config && typeof d.config === 'object' ? d.config : {};
    var serverInput = $('inp-server');
    var installInput = $('inp-install');
    if (!settingsDirty) {
      if (serverInput) serverInput.value = config.server_url == null ? '' : String(config.server_url);
      if (installInput) installInput.value = config.install_dir == null ? '' : String(config.install_dir);
    }
    var pkgInput = $('inp-package');
    if (pkgInput) pkgInput.value = config.game_package == null ? '' : String(config.game_package);
    var skipInput = $('inp-skip');
    if (skipInput && !settingsDirty) skipInput.checked = config.skip_signature === true;

    renderAnnouncements(d.announcements);

    // 原生侧 busy 时同样禁用按钮
    if (d.busy === true) {
      if (!state.busy) setBusy(true, null);
    } else if (state.busy) {
      setBusy(false);
    }
    updateButtons();

    // 错误条：last_error 优先
    if (d.last_error) showError(String(d.last_error), 'dashboard');
    else if (errorSource === 'dashboard') hideError();
  }

  function renderAnnouncements(list) {
    var wrap = $('announce-list');
    var empty = $('announce-empty');
    if (!wrap) return;
    while (wrap.firstChild) wrap.removeChild(wrap.firstChild);

    var items = Object.prototype.toString.call(list) === '[object Array]' ? list : [];
    var pinned = [];
    var normal = [];
    for (var i = 0; i < items.length; i++) {
      var item = items[i];
      if (!item || typeof item !== 'object') continue;
      if (item.pinned === true) pinned.push(item);
      else normal.push(item);
    }
    var ordered = pinned.concat(normal);
    for (var j = 0; j < ordered.length; j++) {
      wrap.appendChild(buildAnnouncement(ordered[j]));
    }
    if (empty) empty.hidden = ordered.length > 0;
  }

  function buildAnnouncement(item) {
    var open = item.pinned === true; // 置顶公告默认展开
    var article = document.createElement('article');
    article.className = 'ann';

    var head = document.createElement('button');
    head.type = 'button';
    head.className = 'ann__head';
    head.setAttribute('aria-expanded', open ? 'true' : 'false');

    var title = document.createElement('span');
    title.className = 'ann__title';
    title.textContent = item.title ? String(item.title) : '无标题公告';
    head.appendChild(title);

    if (item.pinned === true || item.tag || item.date) {
      var chips = document.createElement('span');
      chips.className = 'ann__chips';
      if (item.pinned === true) chips.appendChild(makeChip('置顶', 'chip chip--pin'));
      if (item.tag) chips.appendChild(makeChip(String(item.tag), 'chip'));
      if (item.date) chips.appendChild(makeChip(String(item.date), 'chip'));
      head.appendChild(chips);
    }

    var arrow = document.createElement('span');
    arrow.className = 'ann__arrow';
    arrow.setAttribute('aria-hidden', 'true');
    arrow.textContent = '▾';
    head.appendChild(arrow);

    var body = document.createElement('div');
    body.className = 'ann__body';
    body.textContent = item.content ? String(item.content) : '（无内容）';
    body.hidden = !open;

    head.addEventListener('click', function () {
      var expanded = head.getAttribute('aria-expanded') === 'true';
      head.setAttribute('aria-expanded', expanded ? 'false' : 'true');
      body.hidden = expanded;
    }, false);

    article.appendChild(head);
    article.appendChild(body);
    return article;
  }

  function makeChip(text, className) {
    var chip = document.createElement('span');
    chip.className = className;
    chip.textContent = text;
    return chip;
  }

  /** 拉一次面板；silent=true 时不弹错误条（后台刷新用） */
  function refreshDashboard(silent) {
    return invoke('get_dashboard').then(render, function (err) {
      var message = err && err.message ? err.message : '读取面板数据失败';
      if (silent && state.dashboard) {
        if (window.console) window.console.warn('[launcher] 后台刷新面板失败：' + message);
      } else {
        showError(message);
      }
    });
  }

  /* ============================================================
   * 四、交互
   * ============================================================ */

  /** 长任务的收尾靠 task-done 事件，其余命令返回即解锁 */
  function isLongRunning(cmd) {
    return cmd === 'sync_game' || cmd === 'forceVerify' || cmd === 'update_launcher';
  }

  function runCommand(action, args, onSuccess) {
    if (!action) return;
    if (state.busy) {
      showToast('请等待当前操作完成');
      return;
    }
    hideError();
    setBusy(true, action.id);
    if (isLongRunning(action.cmd)) showPending(action.cmd);

    invoke(action.cmd, args || {}).then(function (data) {
      if (typeof onSuccess === 'function') onSuccess(data);
      if (!isLongRunning(action.cmd)) setBusy(false);
    }, function (err) {
      setBusy(false);
      if (isLongRunning(action.cmd)) hideProgress(0);
      showError(err && err.message ? err.message : '操作失败');
    });
  }

  function onPlay() {
    runCommand(findAction('btn-play'), {}, function () {
      showToast('已发送启动指令');
      refreshDashboard(true);
    });
  }

  function onSync() {
    runCommand(findAction('btn-sync'), {}, null);
  }

  function onLauncherUpdate() {
    runCommand(findAction('btn-launcher'), {}, null);
  }

  function onOpenDir() {
    runCommand(findAction('btn-dir'), {}, function () {
      showToast('已请求打开安装目录');
    });
  }

  function onSaveSettings() {
    var serverUrl = trim($('inp-server') ? $('inp-server').value : '');
    var installDir = trim($('inp-install') ? $('inp-install').value : '');
    if (!serverUrl || !installDir) {
      showError('服务器地址与安装目录不能为空');
      return;
    }
    var skipInput = $('inp-skip');
    runCommand(findAction('btn-save'), {
      serverUrl: serverUrl,
      installDir: installDir,
      skipSignature: !!(skipInput && skipInput.checked)
    }, function (data) {
      settingsDirty = false;
      if (data && typeof data === 'object') render(data);
      flashNote('设置已保存');
      showToast('设置已保存');
    });
  }

  function flashNote(message) {
    var node = $('settings-note');
    if (!node) return;
    node.textContent = message;
    node.hidden = false;
    if (noteTimer) clearTimeout(noteTimer);
    noteTimer = setTimeout(function () {
      noteTimer = 0;
      node.hidden = true;
    }, 2600);
  }

  function onSettingsToggle() {
    var btn = $('settings-toggle');
    var body = $('settings-body');
    if (!btn || !body) return;
    var open = body.hidden;
    body.hidden = !open;
    btn.setAttribute('aria-expanded', open ? 'true' : 'false');
  }

  function markSettingsDirty() {
    settingsDirty = true;
  }

  /* ============================================================
   * 五、启动
   * ============================================================ */

  function on(id, type, handler) {
    var node = $(id);
    if (node) node.addEventListener(type, handler, false);
  }

  function init() {
    // 事件订阅
    listen('download-progress', function (e) { onGameProgress(e.payload); });
    listen('launcher-update-progress', function (e) { onLauncherProgress(e.payload); });
    listen('task-done', function (e) { onTaskDone(e.payload); });
    // 原生后台刷新（get_dashboard / onResume / 任务结束后的静默拉取）
    listen('dashboard', function (e) {
      if (e && e.payload && typeof e.payload === 'object') render(e.payload);
    });

    // DOM 事件
    on('btn-play', 'click', onPlay);
    on('btn-sync', 'click', onSync);
    on('btn-launcher', 'click', onLauncherUpdate);
    on('btn-dir', 'click', onOpenDir);
    on('btn-save', 'click', onSaveSettings);
    on('settings-toggle', 'click', onSettingsToggle);
    on('inp-server', 'input', markSettingsDirty);
    on('inp-install', 'input', markSettingsDirty);
    on('inp-skip', 'change', markSettingsDirty);
    on('error-close', 'click', hideError);

    // 无桥接：标出预览模式，数据全部走 mock
    if (!hasBridge) {
      document.body.setAttribute('data-mode', 'mock');
      var badge = $('mock-badge');
      if (badge) badge.hidden = false;
    }

    hideProgress(0);
    updateButtons();
    refreshDashboard(false);
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init, false);
  } else {
    init();
  }
})();
