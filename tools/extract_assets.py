#!/usr/bin/env python3
"""extract_assets.py —— 从原版 exe 里抽可复用资源。

原版是个 Tauri 2 应用（Rust + WebView2）。资源表里有 4 个文件：
  /index.html /styles.css /app.js  → 加密存储（非标准压缩），移植时重写
  /studio-logo.png                 → 明文 PNG，可直接用作安卓图标

用法：
    python3 tools/extract_assets.py <exe> [-o out_dir]

输出：
    <out_dir>/studio-logo.png
    <out_dir>/icon-rsrc.png     （PE 资源段里的窗口图标）
"""
from __future__ import annotations

import argparse
import pathlib
import struct
import sys


def find_pe_sections(data: bytes):
    if data[:2] != b"MZ":
        raise SystemExit("不是 PE 文件")
    e_lfanew = struct.unpack_from("<I", data, 0x3C)[0]
    if data[e_lfanew:e_lfanew + 4] != b"PE\0\0":
        raise SystemExit("PE 头缺失")
    nsec = struct.unpack_from("<H", data, e_lfanew + 6)[0]
    optsz = struct.unpack_from("<H", data, e_lfanew + 20)[0]
    table = e_lfanew + 24 + optsz
    sections = []
    for i in range(nsec):
        off = table + 40 * i
        name = data[off:off + 8].rstrip(b"\0").decode("latin1")
        vsize, vaddr, rawsize, rawptr = struct.unpack_from("<IIII", data, off + 8)
        sections.append((name, vaddr, vsize, rawptr, rawsize))
    return sections


def read_png(data: bytes, start: int) -> bytes:
    if data[start:start + 8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("此处不是 PNG")
    end = data.find(b"IEND", start)
    if end < 0:
        raise ValueError("PNG 没有 IEND")
    return data[start:end + 8]


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("exe")
    ap.add_argument("-o", "--out", default="assets")
    args = ap.parse_args()

    data = pathlib.Path(args.exe).read_bytes()
    out = pathlib.Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    # 1) 前端资源表里的 /studio-logo.png（名字后面紧跟 PNG 头）
    marker = data.find(b"/studio-logo.png")
    logo = None
    if marker > 0:
        png_start = data.find(b"\x89PNG\r\n\x1a\n", marker, marker + 4096)
        if png_start > 0:
            logo = read_png(data, png_start)
    if logo:
        (out / "studio-logo.png").write_bytes(logo)
        print(f"studio-logo.png: {len(logo)} B")
    else:
        print("没找到 /studio-logo.png", file=sys.stderr)

    # 2) .rsrc 段里的窗口图标
    try:
        sections = find_pe_sections(data)
        rsrc = next(s for s in sections if s[0] == ".rsrc")
        _, _, _, rawptr, rawsize = rsrc
        png_start = data.find(b"\x89PNG\r\n\x1a\n", rawptr, rawptr + rawsize)
        if png_start > 0:
            icon = read_png(data, png_start)
            (out / "icon-rsrc.png").write_bytes(icon)
            print(f"icon-rsrc.png: {len(icon)} B")
    except Exception as exc:  # noqa: BLE001
        print(f"资源段图标提取失败: {exc}", file=sys.stderr)

    # 3) 顺带报告一下加密的前端资源大小，方便对照
    for name in (b"/index.html", b"/styles.css", b"/app.js"):
        idx = data.find(name)
        if idx > 0:
            nxt = min(
                [p for p in (data.find(k, idx + len(name)) for k in (b"/styles.css", b"/app.js", b"/studio-logo.png")) if p > 0]
                or [idx + 4096]
            )
            print(f"{name.decode():14s} 占用 {nxt - idx - len(name)} B（加密，不可直接解出）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
