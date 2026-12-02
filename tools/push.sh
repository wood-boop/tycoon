#!/usr/bin/env bash
# push.sh —— 把工程推到自己的 GitHub 仓库，推完 Actions 自动出包。
#
# 前置：先在 github.com 上建一个**空仓库**（不要勾 README / .gitignore / license）。
#
# 用法：
#   tools/push.sh https://github.com/USER/REPO.git
#   GH_TOKEN=ghp_xxx tools/push.sh https://github.com/USER/REPO.git     # 免交互
#
# 说明：
#   - 远程地址可以是 https 或 git@；带 token 时只用于本次推送，不写进 git config。
#   - 推 main 和 v1.0.0 tag；tag 也会触发一次构建。
set -euo pipefail

REPO_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
cd "$REPO_ROOT"

URL="${1:-${REPO_URL:-}}"
if [ -z "$URL" ]; then
  echo "用法: tools/push.sh https://github.com/USER/REPO.git" >&2
  exit 2
fi

if [ ! -d .git ]; then
  echo "当前目录不是 git 仓库" >&2
  exit 2
fi

PUSH_URL="$URL"
if [ -n "${GH_TOKEN:-}" ]; then
  # https://github.com/u/r.git -> https://x-access-token:TOKEN@github.com/u/r.git
  PUSH_URL="$(printf '%s' "$URL" | sed -E "s#^https://#https://x-access-token:${GH_TOKEN}@#")"
fi

echo "== 推送 main"
git push "$PUSH_URL" main:main

echo "== 推送 tag v1.0.0"
git push "$PUSH_URL" v1.0.0

# 打印 Actions 页面地址（去掉 token）
CLEAN_URL="$(printf '%s' "$URL" | sed -E 's#\.git$##')"
echo
echo "完成。构建进度：$CLEAN_URL/actions"
echo "构建结束后在该次运行页面底部下载 artifact：launcher-apk"
echo "取出 app-release.apk 手动安装即可（CI 只出文件，不安装）。"
