#!/usr/bin/env python3
"""sync-keys.py —— 等价于原版打包工具的子命令 `stpack sync-keys`。

原版把 Ed25519 公钥硬编码进 exe；这个移植版把公钥放在
`app/src/main/assets/pubkey.txt`（64 位 hex），由本脚本写入。

用法：
    python3 tools/sync-keys.py 3f2a...（64 位 hex）
    python3 tools/sync-keys.py --show
    python3 tools/sync-keys.py --clear

公钥为空/全 0 时，启动器行为与原版一致：
拉清单后直接报「启动器内置公钥无效，请先执行 stpack sync-keys」。
"""
from __future__ import annotations

import argparse
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
TARGET = ROOT / "app" / "src" / "main" / "assets" / "pubkey.txt"
PLACEHOLDER = "0" * 64


def normalize(value: str) -> str:
    hex_only = re.sub(r"[^0-9a-fA-F]", "", value)
    if len(hex_only) != 64:
        raise SystemExit(f"公钥必须是 32 字节（64 位 hex），当前解析出 {len(hex_only)} 位")
    return hex_only.lower()


def main() -> int:
    ap = argparse.ArgumentParser(description="写入启动器内置 Ed25519 公钥")
    ap.add_argument("key", nargs="?", help="64 位 hex 公钥")
    ap.add_argument("--show", action="store_true", help="显示当前公钥")
    ap.add_argument("--clear", action="store_true", help="恢复占位值（全 0）")
    args = ap.parse_args()

    TARGET.parent.mkdir(parents=True, exist_ok=True)

    if args.show or (not args.key and not args.clear):
        current = TARGET.read_text().strip() if TARGET.exists() else ""
        state = "未配置（会拦截更新）" if not current.strip("0") else "已配置"
        print(f"{TARGET.relative_to(ROOT)}: {current or '(空)'}  [{state}]")
        return 0

    if args.clear:
        TARGET.write_text(PLACEHOLDER + "\n")
        print(f"已清空公钥：{TARGET.relative_to(ROOT)}")
        return 0

    key = normalize(args.key or "")
    TARGET.write_text(key + "\n")
    print(f"已写入公钥：{TARGET.relative_to(ROOT)}")
    print("记得重新构建 APK（公钥是打包进 assets 的）。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
