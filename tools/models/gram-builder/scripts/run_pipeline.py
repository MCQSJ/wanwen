#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""万文词级 .gram 语法模型 Docker 全流程入口。"""
from __future__ import annotations

import os
import pathlib
import subprocess
import sys


def run_step(cmd: list[str]) -> None:
    print(f"\n>>> {' '.join(cmd)}", flush=True)
    subprocess.run(cmd, check=True)


def main() -> int:
    work = pathlib.Path("/work")
    out = pathlib.Path("/output")
    dicts = pathlib.Path("/dicts")
    custom = pathlib.Path("/custom_corpora")
    corpora = pathlib.Path("/corpora")
    work.mkdir(parents=True, exist_ok=True)
    out.mkdir(parents=True, exist_ok=True)
    corpora.mkdir(parents=True, exist_ok=True)

    target_chars = os.environ.get("TARGET_CHARS", "300000000")
    tiers = os.environ.get("TIERS", "lite,balanced,plus")
    workers = os.environ.get("WORKERS", "0")

    vocab_path = work / "wanwen_vocab.txt"
    corpus_path = work / "cleaned_corpus.txt"

    if not vocab_path.exists():
        run_step(
            [
                sys.executable,
                "/app/scripts/extract_vocab.py",
                "--dict-root",
                str(dicts),
                "--out",
                str(vocab_path),
            ]
        )
    else:
        print(f"[pipeline] reusing cached vocab: {vocab_path}")

    if not corpus_path.exists():
        run_step(
            [
                sys.executable,
                "/app/scripts/fetch_corpora.py",
                "--config",
                "/app/corpus_sources.json",
                "--corpora-dir",
                str(corpora),
                "--custom-dir",
                str(custom),
                "--out",
                str(corpus_path),
                "--target-chars",
                target_chars,
            ]
        )
    else:
        print(f"[pipeline] reusing cached corpus: {corpus_path}")

    run_step(
        [
            sys.executable,
            "/app/scripts/build_gram.py",
            "--corpus",
            str(corpus_path),
            "--vocab",
            str(vocab_path),
            "--work-dir",
            str(work),
            "--out-dir",
            str(out),
            "--tiers",
            tiers,
            "--workers",
            workers,
        ]
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
