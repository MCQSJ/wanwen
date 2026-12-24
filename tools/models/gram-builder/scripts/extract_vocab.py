#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""从万文基础词库提取纯汉字词表与先验权重，供分词对齐与 n-gram 词表过滤使用。"""
from __future__ import annotations

import argparse
import pathlib
import re
import sys

CJK_RE = re.compile(r"^[\u4e00-\u9fff]+$")

DEFAULT_DICTS = (
    "dicts/rime_mint.base.dict.yaml",
    "dicts/rime_mint.chars.dict.yaml",
    "dicts/rime_mint.places.dict.yaml",
    "dicts/rime_mint.famous.dict.yaml",
    "dicts/rime_mint.artists.dict.yaml",
)


def extract_vocab(dict_root: pathlib.Path, out_path: pathlib.Path) -> tuple[int, int]:
    vocab: dict[str, int] = {}
    files_read = 0

    for rel in DEFAULT_DICTS:
        path = dict_root / rel
        if not path.exists():
            print(f"[vocab] skip missing: {path}", file=sys.stderr)
            continue
        files_read += 1
        in_body = False
        with path.open("r", encoding="utf-8", errors="ignore") as f:
            for raw in f:
                line = raw.strip()
                if not in_body:
                    if line == "...":
                        in_body = True
                    continue
                if not line or line.startswith("#"):
                    continue
                parts = line.split("\t")
                word = parts[0].strip()
                if not word or len(word) > 6 or not CJK_RE.match(word):
                    continue
                weight = 1
                if len(parts) >= 3:
                    w_str = parts[2].strip().rstrip("%")
                    try:
                        weight = max(1, int(float(w_str)))
                    except ValueError:
                        weight = 1
                prev = vocab.get(word, 0)
                if weight > prev:
                    vocab[word] = weight

    if not vocab:
        raise RuntimeError(f"未能从 {dict_root} 提取到任何有效词条，请检查挂载路径。")

    out_path.parent.mkdir(parents=True, exist_ok=True)
    with out_path.open("w", encoding="utf-8") as out:
        for word, weight in sorted(vocab.items(), key=lambda kv: (-kv[1], kv[0])):
            # jieba 自定义词典格式：word freq
            out.write(f"{word} {max(3, min(weight, 500000))}\n")

    return files_read, len(vocab)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dict-root", type=pathlib.Path, required=True)
    parser.add_argument("--out", type=pathlib.Path, required=True)
    args = parser.parse_args()
    files_read, count = extract_vocab(args.dict_root, args.out)
    print(f"[vocab] extracted {count:,} CJK entries from {files_read} dict files -> {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
