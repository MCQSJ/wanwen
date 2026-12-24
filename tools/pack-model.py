#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""把上游模型文件打成万文的模型包（格式 v1）。

模型包结构（`docs/设计-配置规范-v2.md` §3）：

    models/<id>/
    ├─ model.json          # 唯一入口：元数据 + 参数 + 校验
    └─ payload/            # 本体文件，文件名保持上游原名

本工具做四件事：

1. 读**参数规格**（`tools/models/<id>.spec.json`，参数与出处的唯一真相源）；
2. 把上游本体复制进 `payload/`（默认硬链接，跨盘时退回复制），算 `size` / `sha256`；
3. 生成 `model.json`（`format: 1`），并逐条校验：
   - `format` 必须是 1；
   - `params` 非空，且每个键在 `paramsSource` 里都有出处；
   - `paramsSource` 里的键必须都存在于 `params`；
   - 本体文件头（`.gram`）必须是 `Rime::Grammar/`；
   - 给了 `--expect-size` / `--expect-sha256` 时，下载件必须与之一致。
4. 可选把生成的 `model.json` 同步进 APK assets（`--assets`），保证「清单」与「包」同源。

用法：

    python tools/pack-model.py \\
      --spec tools/models/wanxiang.spec.json \\
      --payload /path/to/wanxiang-lts-zh-hans.gram \\
      --out build/models/wanxiang \\
      --assets apps/android/app/src/main/assets/models/wanxiang \\
      --expect-size 418078764 \\
      --expect-sha256 e34500ab44626dc039a0641792ecba98ab63307646eb3d29186be56608ffe094

    # 只校验已有模型包（不写文件）
    python tools/pack-model.py --check build/models/wanxiang

退出码：0 成功；1 校验失败；2 用法错误。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import sys
from pathlib import Path

FORMAT = 1
GRAM_MAGIC = b"Rime::Grammar/"


def die(msg: str, code: int = 1) -> "None":
    print(f"pack-model: {msg}", file=sys.stderr)
    raise SystemExit(code)


def sha256_of(path: Path, chunk: int = 1 << 20) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        while True:
            block = fh.read(chunk)
            if not block:
                break
            digest.update(block)
    return digest.hexdigest()


def read_json(path: Path) -> dict:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError:
        die(f"文件不存在：{path}")
    except json.JSONDecodeError as exc:
        die(f"{path} 不是合法 JSON：{exc}")
    raise AssertionError("unreachable")


def validate_spec(spec: dict) -> None:
    for key in ("id", "name", "language", "params", "paramsSource"):
        if not spec.get(key):
            die(f"spec 缺 `{key}`")
    params = spec["params"]
    if not isinstance(params, dict) or not params:
        die("spec.params 必须是非空对象")
    sources = spec["paramsSource"]
    if not isinstance(sources, list):
        die("spec.paramsSource 必须是数组")
    sourced = {entry.get("key") for entry in sources if isinstance(entry, dict)}
    missing = [k for k in params if k not in sourced]
    if missing:
        die(f"这些参数没有写出处（paramsSource）：{missing}")
    unknown = sorted(k for k in sourced if k not in params)
    if unknown:
        die(f"paramsSource 里这些键不在 params 中：{unknown}")


def build_model_json(spec: dict, payload: Path) -> dict:
    size = payload.stat().st_size
    digest = sha256_of(payload)
    payload_rel = f"payload/{payload.name}"
    model = {
        "format": FORMAT,
        "id": spec["id"],
        "name": spec["name"],
        "version": spec.get("version", ""),
        "language": spec["language"],
        "source": spec.get("source", {}),
        "payloadSource": spec.get("payloadSource", {}),
        "files": [{"path": payload_rel, "size": size, "sha256": digest}],
        "params": spec["params"],
        "paramsSource": spec["paramsSource"],
        "minAppVersion": spec.get("minAppVersion", ""),
    }
    return model


def validate_model_json(model: dict, base: Path | None = None) -> None:
    if model.get("format") != FORMAT:
        die(f"format 必须是 {FORMAT}，实际 {model.get('format')!r}")
    params = model.get("params") or {}
    if not params:
        die("model.json 的 params 为空")
    files = model.get("files") or []
    if not files:
        die("model.json 的 files 为空")
    for entry in files:
        path = entry.get("path") or ""
        size = entry.get("size") or 0
        digest = (entry.get("sha256") or "").lower()
        if not path or size <= 0 or len(digest) != 64:
            die(f"文件条目不完整：{entry}")
        if base is not None:
            target = base / path
            if not target.is_file():
                die(f"本体缺失：{target}")
            actual_size = target.stat().st_size
            if actual_size != size:
                die(f"字节数不符：{path} 清单 {size}，实际 {actual_size}")
            actual = sha256_of(target)
            if actual != digest:
                die(f"sha256 不符：{path} 清单 {digest}，实际 {actual}")


def check_gram_magic(path: Path) -> None:
    if path.suffix != ".gram":
        return
    with path.open("rb") as fh:
        head = fh.read(len(GRAM_MAGIC))
    if not head.startswith(GRAM_MAGIC):
        die(f"{path} 的文件头不是 {GRAM_MAGIC!r}（实际 {head!r}）")


def write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    text = json.dumps(data, ensure_ascii=False, indent=2) + "\n"
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(text, encoding="utf-8")
    os.replace(tmp, path)


def copy_payload(src: Path, dest: Path) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists():
        dest.unlink()
    try:
        os.link(src, dest)  # 同一块盘：硬链接，不额外占空间
    except OSError:
        shutil.copy2(src, dest)


def do_pack(args: argparse.Namespace) -> int:
    spec = read_json(Path(args.spec))
    validate_spec(spec)
    payload = Path(args.payload)
    if not payload.is_file():
        die(f"本体不存在：{payload}")
    check_gram_magic(payload)

    size = payload.stat().st_size
    if args.expect_size and size != args.expect_size:
        die(f"本体字节数 {size} 与期望 {args.expect_size} 不一致")
    digest = sha256_of(payload)
    if args.expect_sha256 and digest.lower() != args.expect_sha256.lower():
        die(f"本体 sha256 {digest} 与期望 {args.expect_sha256} 不一致")

    out_dir = Path(args.out)
    payload_dest = out_dir / "payload" / payload.name
    copy_payload(payload, payload_dest)

    model = build_model_json(spec, payload_dest)
    validate_model_json(model, base=out_dir)
    out_model = out_dir / "model.json"
    write_json(out_model, model)

    if args.assets:
        assets_dir = Path(args.assets)
        if assets_dir.resolve() != out_dir.resolve():
            write_json(assets_dir / "model.json", model)

    summary = {
        "id": model["id"],
        "format": model["format"],
        "modelJson": str(out_model),
        "files": model["files"],
        "params": len(model["params"]),
        "assets": str(Path(args.assets) / "model.json") if args.assets else None,
    }
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return 0


def do_check(args: argparse.Namespace) -> int:
    package = Path(args.check)
    model_path = package / "model.json"
    if not model_path.is_file():
        die(f"没有 model.json：{model_path}")
    model = read_json(model_path)
    validate_model_json(model, base=package)
    for entry in model["files"]:
        check_gram_magic(package / entry["path"])
    print(
        json.dumps(
            {"ok": True, "id": model["id"], "files": model["files"], "params": len(model["params"])},
            ensure_ascii=False,
            indent=2,
        )
    )
    return 0


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="打包 / 校验万文模型包（格式 v1）")
    parser.add_argument("--spec", help="参数规格 JSON（tools/models/<id>.spec.json）")
    parser.add_argument("--payload", help="上游本体文件")
    parser.add_argument("--out", help="输出目录（build/models/<id>）")
    parser.add_argument("--assets", help="可选：把 model.json 同步进 APK assets 目录")
    parser.add_argument("--expect-size", type=int, default=0, help="校验下载件字节数")
    parser.add_argument("--expect-sha256", default="", help="校验下载件 sha256")
    parser.add_argument("--check", default="", help="只校验已有模型包目录")
    args = parser.parse_args(argv)

    if args.check:
        return do_check(args)
    if not (args.spec and args.payload and args.out):
        parser.print_help()
        return 2
    return do_pack(args)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
