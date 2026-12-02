#!/usr/bin/env bash
# verify-ui.sh —— 前端资产自检：语法、外链、DOM id 对齐、体积。
set -euo pipefail
DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)/app/src/main/assets/ui"
cd "$DIR"

fail=0

echo "== 文件"
ls -la index.html styles.css app.js logo.png

echo "== JS 语法"
if command -v node >/dev/null 2>&1; then
  node --check app.js && echo "   [ok] app.js 语法通过"
else
  echo "   [skip] 没有 node"
fi

echo "== 外链扫描"
if grep -nE '(src|href)="https?://|@import|url\(http' index.html styles.css app.js; then
  echo "   [!!] 存在外部资源引用"; fail=1
else
  echo "   [ok] 无外部资源"
fi

echo "== 网络 API 扫描"
if grep -nE '\b(fetch|XMLHttpRequest|WebSocket|importScripts)\s*\(' app.js; then
  echo "   [!!] 前端不应自己发请求"; fail=1
else
  echo "   [ok] 无网络调用（全部走原生）"
fi

echo "== DOM id 对齐"
python3 - <<'PY'
import re, sys
html = open('index.html').read()
js = open('app.js').read()
ids = set(re.findall(r'id="([^"]+)"', html))
refs = set(re.findall(r"\$\('([^']+)'\)", js)) | set(re.findall(r"on\('([^']+)'", js))
missing = sorted(refs - ids)
print(f"   html id {len(ids)} 个，脚本引用 {len(refs)} 个")
if missing:
    print("   [!!] 脚本引用了不存在的 id:", missing); sys.exit(1)
print("   [ok] 引用全部命中")
PY
[ $? -eq 0 ] || fail=1

echo "== 关键约定"
grep -q "__LAUNCHER_EMIT__" app.js && echo "   [ok] 事件入口"
grep -q "LauncherBridge.invoke" app.js && echo "   [ok] 原生桥入口"
for cmd in get_dashboard save_settings sync_game launch_game update_launcher open_install_dir; do
  grep -q "'$cmd'" app.js || { echo "   [!!] 缺少命令 $cmd"; fail=1; }
done
echo "   [ok] 命令表覆盖"

exit $fail
