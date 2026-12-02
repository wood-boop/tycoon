#!/usr/bin/env bash
# gen-keys.sh —— 生成项目自己的 Ed25519 签名密钥对（清单签名用）。
#
#   tools/gen-keys.sh                 # 默认 ~/.st-keys/
#   tools/gen-keys.sh /path/to/dir    # 指定目录
#
# 产物：
#   private.pem   私钥 —— 只放服务器/自己机器，**绝对不要提交到仓库**
#   public.pem    公钥（PEM，可公开）
#   pubkey.hex    32 字节公钥的 hex，写进 app/src/main/assets/pubkey.txt
set -euo pipefail

DIR="${1:-$HOME/.st-keys}"
REPO_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"

command -v openssl >/dev/null || { echo "需要 openssl 3.x" >&2; exit 2; }
mkdir -p "$DIR"
chmod 700 "$DIR"

if [ -f "$DIR/private.pem" ]; then
  echo "$DIR/private.pem 已存在，不覆盖（删掉它才会重新生成）"
else
  openssl genpkey -algorithm ed25519 -out "$DIR/private.pem"
  chmod 600 "$DIR/private.pem"
  openssl pkey -in "$DIR/private.pem" -pubout -out "$DIR/public.pem"
  echo "已生成密钥对：$DIR"
fi

HEX=$(openssl pkey -pubin -in "$DIR/public.pem" -outform DER | tail -c 32 | od -An -tx1 | tr -d ' \n')
echo "$HEX" > "$DIR/pubkey.hex"
echo
echo "公钥 hex：$HEX"
echo
read -r -p "写入 $REPO_ROOT/app/src/main/assets/pubkey.txt ？[y/N] " ans
if [ "${ans:-n}" = "y" ] || [ "${ans:-n}" = "Y" ]; then
  printf '%s\n' "$HEX" > "$REPO_ROOT/app/src/main/assets/pubkey.txt"
  echo "已写入。记得重新打包 APK。"
else
  echo "未写入。手动填：python3 tools/sync-keys.py $HEX"
fi
