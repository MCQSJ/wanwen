#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""拉取并校验 L2 评测用词级模型 `zh-hans-t-essay-bgw.gram`（不入 APK）。

R2：alpha66 起 APK 不再内置任何 `.gram`；`bgc` 字级模型已被撤下，红线禁止再用它冒充词级模型。
本脚本仅把 RIME 官方词级八股文模型下载到仓库外 `../wanwen-eval-models/`，供
`tools/eval/run_rime_eval.py` 做 L2 对照；模型文件不入库、不打入 APK。

来源：https://github.com/lotem/rime-octagram-data （LGPL-3.0）Release 20260712
大小：206,396,460 B
sha256：b91e4be2d9fee62bfda0aa0d87df94ef95c8d7ffd7302365b90a3e888dc60773
"""
from __future__ import annotations

import argparse
import hashlib
import pathlib
import shutil
import sys
import urllib.request

REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
MODEL_DIR = REPO_ROOT.parent / "wanwen-eval-models"
ASSET_NAME = "zh-hans-t-essay-bgw.gram"
ASSET_REL = MODEL_DIR / ASSET_NAME
URL = "https://github.com/lotem/rime-octagram-data/releases/download/20260712/" + ASSET_NAME
EXPECTED_SIZE = 206_396_460
EXPECTED_SHA256 = "b91e4be2d9fee62bfda0aa0d87df94ef95c8d7ffd7302365b90a3e888dc60773"
MAGIC = b"Rime::Grammar/1.0"


def sha256_of(path: pathlib.Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def validate(path: pathlib.Path) -> list[str]:
    errors: list[str] = []
    if not path.exists():
        return [f"缺少模型：{path}"]
    size = path.stat().st_size
    if size != EXPECTED_SIZE:
        errors.append(f"体积不符：{size} != {EXPECTED_SIZE}")
    digest = sha256_of(path)
    if digest != EXPECTED_SHA256:
        errors.append(f"sha256 不符：{digest} != {EXPECTED_SHA256}")
    with path.open("rb") as f:
        header = f.read(32)
    if not header.startswith(MAGIC):
        errors.append(f"缺少 Rime::Grammar/1.0 头：{header[:20]!r}")
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true", help="只校验，不下载")
    parser.add_argument("--force", action="store_true", help="校验失败时重新下载")
    args = parser.parse_args()

    target = ASSET_REL
    target.parent.mkdir(parents=True, exist_ok=True)
    errors = validate(target)
    if errors and not args.check and (not target.exists() or args.force):
        print(f"下载 {URL}")
        tmp = target.with_suffix(".gram.part")
        with urllib.request.urlopen(URL, timeout=120) as resp, tmp.open("wb") as out:
            shutil.copyfileobj(resp, out, length=1 << 20)
        tmp.replace(target)
        errors = validate(target)

    if errors:
        for e in errors:
            print("ERROR:", e, file=sys.stderr)
        return 1

    print(f"OK: {target}")
    print(f"size={target.stat().st_size} sha256={sha256_of(target)}")
    print("source=https://github.com/lotem/rime-octagram-data/releases/tag/20260712 license=LGPL-3.0")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
