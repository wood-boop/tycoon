#!/usr/bin/env python3
"""sign-manifest.py —— 给 manifest.json / launcher-manifest.json 签名。

签名口径必须和客户端（Kotlin / 浏览器）一致：
  1) 去掉顶层 signature 字段
  2) 递归键排序
  3) 紧凑 JSON（无空格，UTF-8 原样，不转义非 ASCII）
  4) Ed25519 分离签名（64 字节），以 hex 写回 signature 字段

用法：
    python3 tools/sign-manifest.py manifest.json                     # 原地签名
    python3 tools/sign-manifest.py manifest.json -o out.json         # 输出到新文件
    python3 tools/sign-manifest.py manifest.json --verify            # 只校验
    python3 tools/sign-manifest.py --gen-demo                        # 生成示例清单并签名

私钥默认读 ~/.st-keys/private.pem（可用 --key 指定），公钥由 --pub 指定或从私钥推导。
不依赖第三方库，只用 openssl 3.x 的 pkeyutl -rawin。
"""
from __future__ import annotations

import argparse
import json
import os
import pathlib
import subprocess
import sys
import tempfile

DEFAULT_KEY = pathlib.Path(os.path.expanduser("~/.st-keys/private.pem"))


def canonical(obj: dict) -> bytes:
    body = {k: v for k, v in obj.items() if k != "signature"}
    return json.dumps(body, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def openssl_sign(key: pathlib.Path, msg: bytes) -> bytes:
    with tempfile.TemporaryDirectory() as tmp:
        src = pathlib.Path(tmp) / "msg.bin"
        sig = pathlib.Path(tmp) / "sig.bin"
        src.write_bytes(msg)
        subprocess.run(
            ["openssl", "pkeyutl", "-sign", "-inkey", str(key), "-rawin", "-in", str(src), "-out", str(sig)],
            check=True, capture_output=True,
        )
        return sig.read_bytes()


def openssl_pubkey_hex(key: pathlib.Path) -> str:
    der = subprocess.run(
        ["openssl", "pkey", "-in", str(key), "-pubout", "-outform", "DER"],
        check=True, capture_output=True,
    ).stdout
    return der[-32:].hex()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("manifest", nargs="?", help="清单 JSON 路径")
    ap.add_argument("-k", "--key", default=str(DEFAULT_KEY), help="Ed25519 私钥 PEM")
    ap.add_argument("-o", "--out", help="输出路径（默认原地写回）")
    ap.add_argument("--verify", action="store_true", help="只校验现有签名")
    ap.add_argument("--gen-demo", action="store_true", help="生成一份示例清单并签名")
    args = ap.parse_args()

    key = pathlib.Path(args.key).expanduser()
    if not key.exists():
        print(f"私钥不存在: {key}\n先跑 tools/gen-keys.sh", file=sys.stderr)
        return 2

    if args.gen_demo:
        demo = {
            "version": "1.0.1",
            "published_at": "2026-12-01T00:00:00Z",
            "game_exe": "com.semiconductortycoon.game",
            "release_notes": "示例清单：用于验证签名链路",
            "files": [
                {
                    "path": "assets/pack.bin",
                    "url": "files/assets/pack.bin",
                    "sha256": "0" * 64,
                    "size": 1024,
                }
            ],
        }
        path = pathlib.Path(args.out or "manifest.demo.json")
        path.write_text(json.dumps(demo, ensure_ascii=False, indent=2) + "\n")
        print(f"示例清单已写入 {path}")
        args.manifest = str(path)

    if not args.manifest:
        ap.print_help()
        return 2

    path = pathlib.Path(args.manifest)
    obj = json.loads(path.read_text())

    if args.verify:
        sig = obj.get("signature")
        if not sig:
            print("清单里没有 signature 字段", file=sys.stderr)
            return 1
        pub = openssl_pubkey_hex(key)
        with tempfile.TemporaryDirectory() as tmp:
            msg = pathlib.Path(tmp) / "m.bin"
            sigf = pathlib.Path(tmp) / "s.bin"
            msg.write_bytes(canonical(obj))
            sigf.write_bytes(bytes.fromhex(sig))
            r = subprocess.run(
                ["openssl", "pkeyutl", "-verify", "-inkey", str(key), "-rawin",
                 "-in", str(msg), "-sigfile", str(sigf)],
                capture_output=True,
            )
        ok = r.returncode == 0
        print(f"验签{'通过' if ok else '失败'}\n  pub  {pub}\n  sig  {sig}")
        return 0 if ok else 1

    signature = openssl_sign(key, canonical(obj)).hex()
    obj["signature"] = signature
    out = pathlib.Path(args.out) if args.out else path
    out.write_text(json.dumps(obj, ensure_ascii=False, indent=2) + "\n")
    print(f"已签名: {out}")
    print(f"  pub  {openssl_pubkey_hex(key)}")
    print(f"  sig  {signature}")
    print("\n把这个 signature 留在清单里即可；客户端会去掉它再验签。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
