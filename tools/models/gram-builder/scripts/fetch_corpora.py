#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""按源分桶并发拉取并本地缓存开源中文语料（支持 JSONL/GZ 断点续传、顶层数组兼容、shard shuffle 与最低字数硬校验）。"""
from __future__ import annotations

import argparse
import datetime
import fnmatch
import hashlib
import json
import os
import pathlib
import random
import re
import sys
import threading
import time
import zlib
from concurrent.futures import ThreadPoolExecutor, as_completed
from typing import Iterable
from urllib.parse import quote

import requests
from datasets import load_dataset
from huggingface_hub import HfApi
from opencc import OpenCC

URL_RE = re.compile(r"https?://\S+|www\.\S+", re.IGNORECASE)
HTML_RE = re.compile(r"<[^>]+>")
CODE_BLOCK_RE = re.compile(r"```[\s\S]*?```")
MD_LINK_RE = re.compile(r"\[([^\]]{1,40})\]\([^)]+\)")
ASS_TAG_RE = re.compile(r"\{[^}]{1,80}\}")
SRT_TIME_RE = re.compile(r"\d{2}:\d{2}:\d{2}[,.]\d{3}\s*-->\s*\d{2}:\d{2}:\d{2}[,.]\d{3}")
PHONE_RE = re.compile(r"(?<!\d)(?:1[3-9]\d{9}|0\d{2,3}-?\d{7,8})(?!\d)")
CJK_SPACE_RE = re.compile(r"(?<=[\u4e00-\u9fff])\s+(?=[\u4e00-\u9fff])")
SENT_SPLIT_RE = re.compile(r"[。！？!?；;\r\n\t]+")
NON_CJK_KEEP_RE = re.compile(r"[^\u4e00-\u9fff，,、：:（）()《》“”\"'0-9a-zA-Z\s]")
CJK_CHAR_RE = re.compile(r"[\u4e00-\u9fff]")
REPEAT_RE = re.compile(r"(.)\1{5,}")

META_SKIP_KEYS = {
    "id",
    "uid",
    "cid",
    "url",
    "source",
    "domain",
    "task_type",
    "label",
    "emotion",
    "metadata",
    "cht_text",
    "en_text",
    "filename",
    "file_name",
    "lang",
    "language",
    "role",
    "from",
    "speaker",
}
LOW_QUALITY_KEYS = ("低质量", "重复", "is_low_quality", "is_duplicate", "low_quality", "duplicate")
_MANIFEST_LOCK = threading.Lock()


def _clean_raw_text(raw_text: str, clean_mode: str, strip_cjk_spaces: bool) -> str:
    text = raw_text
    if clean_mode == "zhihu":
        text = CODE_BLOCK_RE.sub(" ", text)
        text = MD_LINK_RE.sub(r"\1", text)
        if len(text) > 2200:
            text = text[:2200]
    elif clean_mode in ("mnbvc_subtitle", "subtitle"):
        text = SRT_TIME_RE.sub(" ", text)
        text = ASS_TAG_RE.sub("", text)
        text = re.sub(r"(?m)^\s*[-—–•]+\s*", "", text)
    elif clean_mode == "dianping":
        text = PHONE_RE.sub(" ", text)
    if strip_cjk_spaces:
        text = CJK_SPACE_RE.sub("", text)
    return text


def iter_clean_sentences(
    raw_text: str,
    cc: OpenCC,
    clean_mode: str = "",
    strip_cjk_spaces: bool = False,
) -> Iterable[str]:
    if not raw_text or len(raw_text) < 5:
        return
    text = _clean_raw_text(raw_text, clean_mode, strip_cjk_spaces)
    text = HTML_RE.sub(" ", text)
    text = URL_RE.sub(" ", text)
    text = cc.convert(text)
    min_cjk = 4 if clean_mode in ("dialogue", "mnbvc_subtitle", "subtitle") else 5
    for seg in SENT_SPLIT_RE.split(text):
        seg = NON_CJK_KEEP_RE.sub(" ", seg).strip()
        if strip_cjk_spaces:
            seg = CJK_SPACE_RE.sub("", seg)
        if len(seg) < min_cjk or len(seg) > 160:
            continue
        if REPEAT_RE.search(seg):
            continue
        cjk_count = len(CJK_CHAR_RE.findall(seg))
        if cjk_count < min_cjk:
            continue
        if cjk_count / max(1, len(seg)) < 0.72:
            continue
        yield seg


def _collect_mnbvc_zh(obj, parts: list[str]) -> None:
    if isinstance(obj, dict):
        for k in LOW_QUALITY_KEYS:
            v = obj.get(k)
            if v is True or v == 1 or (isinstance(v, str) and v.lower() in ("true", "1", "yes")):
                return
        zh = obj.get("zh_text")
        if isinstance(zh, str) and zh.strip():
            parts.append(zh)
        for k, v in obj.items():
            if k in ("zh_text", "cht_text", "en_text") or k in META_SKIP_KEYS:
                continue
            if isinstance(v, (dict, list)):
                _collect_mnbvc_zh(v, parts)
    elif isinstance(obj, list):
        for item in obj:
            _collect_mnbvc_zh(item, parts)


def _collect_any_strings(obj, parts: list[str]) -> None:
    if isinstance(obj, str):
        s = obj.strip()
        if s:
            parts.append(s)
    elif isinstance(obj, list):
        for item in obj:
            _collect_any_strings(item, parts)
    elif isinstance(obj, dict):
        for k, v in obj.items():
            if k.lower() in META_SKIP_KEYS:
                continue
            _collect_any_strings(v, parts)


def extract_text_from_row(row, fields: list[str], clean_mode: str = "") -> str:
    parts: list[str] = []
    # 兼容顶层 JSON 数组（如 LCCC / ChineseDialogue 每行 ["句1", "句2", ...]）或纯字符串行
    if isinstance(row, list):
        _collect_any_strings(row, parts)
        return "\n".join(parts)
    if isinstance(row, str):
        return row
    if not isinstance(row, dict):
        return ""

    if clean_mode == "mnbvc_subtitle":
        _collect_mnbvc_zh(row, parts)
        if parts:
            return "\n".join(parts)

    for field in fields:
        val = row.get(field)
        if isinstance(val, str) and val.strip():
            parts.append(val)
        elif isinstance(val, list):
            for item in val:
                if isinstance(item, str) and item.strip():
                    parts.append(item)
                elif isinstance(item, dict):
                    for k in ("value", "content", "text", "utterance", "zh_text", "message"):
                        v = item.get(k)
                        if isinstance(v, str) and v.strip():
                            parts.append(v)

    if not parts and clean_mode == "dialogue":
        _collect_any_strings(row, parts)
    return "\n".join(parts)


def _hf_resolve_urls(repo_id: str, patterns: list[str], hf_token: str | None) -> list[str]:
    endpoint = os.environ.get("HF_ENDPOINT", "https://hf-mirror.com").rstrip("/")
    api = HfApi(endpoint=endpoint, token=hf_token or None)
    all_files = api.list_repo_files(repo_id=repo_id, repo_type="dataset")
    matched: list[str] = []
    for pat in patterns:
        hits = [f for f in all_files if fnmatch.fnmatch(f, pat) or f == pat]
        matched.extend(hits)
    dedup = list(dict.fromkeys(matched))
    return [f"{endpoint}/datasets/{repo_id}/resolve/main/{quote(path, safe='/')}" for path in dedup]


def _is_jsonl_url(url: str) -> bool:
    low = url.lower()
    return low.endswith((".jsonl", ".jsonl.gz", ".json", ".json.gz"))


def _infer_builder(urls: list[str]) -> str:
    first = urls[0].lower()
    if first.endswith(".parquet"):
        return "parquet"
    if first.endswith(".csv") or first.endswith(".csv.gz"):
        return "csv"
    if first.endswith(".txt") or first.endswith(".txt.gz"):
        return "text"
    return "json"


def _iter_http_lines_resumable(
    url: str,
    hf_token: str | None,
    is_gzip: bool,
    max_retries: int = 8,
) -> Iterable[str]:
    """基于 HTTP Range 的字节级断点续传流式行读取，支持 .jsonl 与（多成员）.jsonl.gz。"""
    offset = 0
    decompressor = zlib.decompressobj(16 + zlib.MAX_WBITS) if is_gzip else None
    text_buf = ""
    byte_buf = b""
    headers_base = {"User-Agent": "wanwen-gram-builder/4.0"}
    if hf_token:
        headers_base["Authorization"] = f"Bearer {hf_token}"

    attempt = 0
    while True:
        headers = dict(headers_base)
        if offset > 0:
            headers["Range"] = f"bytes={offset}-"
        try:
            with requests.get(url, headers=headers, stream=True, timeout=(15, 60)) as resp:
                if offset > 0 and resp.status_code == 200:
                    # 上游不支持 Range，重置状态从头读
                    offset = 0
                    decompressor = zlib.decompressobj(16 + zlib.MAX_WBITS) if is_gzip else None
                    text_buf = ""
                    byte_buf = b""
                elif resp.status_code == 416:
                    break
                else:
                    resp.raise_for_status()

                attempt = 0
                for chunk in resp.iter_content(chunk_size=131072):
                    if not chunk:
                        continue
                    offset += len(chunk)
                    if is_gzip:
                        assert decompressor is not None
                        data = decompressor.decompress(chunk)
                        while decompressor.eof and decompressor.unused_data:
                            tail = decompressor.unused_data
                            decompressor = zlib.decompressobj(16 + zlib.MAX_WBITS)
                            data += decompressor.decompress(tail)
                    else:
                        data = chunk
                    if not data:
                        continue
                    byte_buf += data
                    nl = byte_buf.rfind(b"\n")
                    if nl == -1:
                        continue
                    complete = byte_buf[: nl + 1]
                    byte_buf = byte_buf[nl + 1 :]
                    text_buf += complete.decode("utf-8", errors="ignore")
                    lines = text_buf.split("\n")
                    text_buf = lines.pop()
                    for line in lines:
                        if line.strip():
                            yield line
                if is_gzip and decompressor is not None:
                    tail = decompressor.flush()
                    if tail:
                        byte_buf += tail
                if byte_buf:
                    text_buf += byte_buf.decode("utf-8", errors="ignore")
                if text_buf.strip():
                    yield text_buf
                break
        except (requests.RequestException, zlib.error, OSError) as exc:
            attempt += 1
            if attempt > max_retries:
                raise RuntimeError(
                    f"HTTP 流式拉取重试 {max_retries} 次仍失败 ({url}, offset={offset:,}): {exc}"
                ) from exc
            sleep_s = min(30, 2**attempt)
            print(
                f"[corpus] stream interrupted at {offset:,} B ({exc}), resuming in {sleep_s}s (retry {attempt}/{max_retries})...",
                file=sys.stderr,
                flush=True,
            )
            time.sleep(sleep_s)


def _iter_jsonl_urls(urls: list[str], hf_token: str | None) -> Iterable[object]:
    """直接用原生 JSON 逐行流式解析（同时兼容 JSON 对象与 LCCC 顶层 JSON 数组，支持断点续传）。"""
    for url in urls:
        is_gzip = url.lower().endswith(".gz")
        for line in _iter_http_lines_resumable(url, hf_token, is_gzip=is_gzip):
            try:
                yield json.loads(line)
            except json.JSONDecodeError:
                continue


def _open_stream(
    repo_id: str,
    config: str | None,
    split: str,
    data_files: list[str] | None,
    shuffle: bool,
    seed: int,
    hf_token: str | None,
):
    token_kw = {"token": hf_token} if hf_token else {}
    if data_files:
        urls = _hf_resolve_urls(repo_id, data_files, hf_token)
        if not urls:
            raise FileNotFoundError(f"{repo_id} 未匹配到文件模式：{data_files}")
        if shuffle and len(urls) > 1:
            rng = random.Random(seed)
            rng.shuffle(urls)
        if all(_is_jsonl_url(u) for u in urls):
            print(
                f"[corpus] streaming {len(urls)} jsonl/gz file(s) from {repo_id} via resumable HTTP reader",
                flush=True,
            )
            return _iter_jsonl_urls(urls, hf_token)
        builder = _infer_builder(urls)
        print(
            f"[corpus] resolved {len(urls)} file(s) from {repo_id} via {builder} builder",
            flush=True,
        )
        ds = load_dataset(builder, data_files=urls, split="train", streaming=True, **token_kw)
    else:
        ds = load_dataset(repo_id, name=config, split=split, streaming=True, **token_kw)

    if shuffle:
        try:
            ds = ds.shuffle(seed=seed, buffer_size=5000)
        except Exception:  # noqa: BLE001
            pass
    return ds


def _stream_into_bucket(
    ds,
    fields: list[str],
    clean_mode: str,
    strip_cjk_spaces: bool,
    char_budget: int,
    out_file,
    cc: OpenCC,
    seen_hashes: set[bytes],
    samples: list[str],
) -> tuple[int, int]:
    collected = 0
    lines = 0
    for row in ds:
        raw = extract_text_from_row(row, fields, clean_mode=clean_mode)
        for sent in iter_clean_sentences(
            raw, cc, clean_mode=clean_mode, strip_cjk_spaces=strip_cjk_spaces
        ):
            h = hashlib.blake2b(sent.encode("utf-8"), digest_size=8).digest()
            if h in seen_hashes:
                continue
            if len(seen_hashes) < 1_500_000:
                seen_hashes.add(h)
            out_file.write(sent + "\n")
            lines += 1
            collected += len(CJK_CHAR_RE.findall(sent))
            if len(samples) < 3 and len(sent) >= 10:
                samples.append(sent[:60])
            if collected >= char_budget:
                return collected, lines
    return collected, lines


def _count_bucket_file(path: pathlib.Path) -> tuple[int, int, list[str]]:
    chars = 0
    lines = 0
    samples: list[str] = []
    with path.open("r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            s = line.strip()
            if not s:
                continue
            lines += 1
            chars += len(CJK_CHAR_RE.findall(s))
            if len(samples) < 3 and len(s) >= 10:
                samples.append(s[:60])
    return chars, lines, samples


def _save_manifest_bucket(manifest_path: pathlib.Path, manifest: dict, name: str, meta: dict) -> None:
    with _MANIFEST_LOCK:
        manifest["buckets"][name] = meta
        manifest_path.write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )


def ensure_bucket(
    source_cfg: dict,
    char_budget: int,
    corpora_dir: pathlib.Path,
    manifest_path: pathlib.Path,
    manifest: dict,
    min_bucket_ratio: float,
    seed: int,
    hf_token: str | None,
) -> tuple[pathlib.Path, dict]:
    name = source_cfg["name"]
    bucket_path = corpora_dir / f"{name}.txt"
    min_required = int(char_budget * min_bucket_ratio)
    cc = OpenCC("t2s")

    # 1. 优先复用本地分桶缓存
    if bucket_path.exists():
        with _MANIFEST_LOCK:
            meta = manifest.get("buckets", {}).get(name)
        cached_chars = int(meta.get("chars", 0)) if isinstance(meta, dict) else 0
        if cached_chars <= 0:
            cached_chars, cached_lines, cached_samples = _count_bucket_file(bucket_path)
            meta = {
                "file": bucket_path.name,
                "chars": cached_chars,
                "lines": cached_lines,
                "repo_id": "local_cached",
                "samples": cached_samples,
            }
            _save_manifest_bucket(manifest_path, manifest, name, meta)
        if cached_chars >= min_required:
            print(
                f"[corpus] [{name}] reusing local bucket {bucket_path.name} ({cached_chars:,} >= {min_required:,} CJK chars)",
                flush=True,
            )
            return bucket_path, meta
        print(
            f"[corpus] [{name}] local bucket {bucket_path.name} too small ({cached_chars:,} < {min_required:,}), refetching...",
            flush=True,
        )

    # 2. 流式拉取并落盘到独立分桶文件
    part_path = corpora_dir / f"{name}.txt.part"
    collected = 0
    total_lines = 0
    samples: list[str] = []
    used_repos: list[str] = []
    seen_hashes: set[bytes] = set()

    with part_path.open("w", encoding="utf-8") as out_f:
        for cand in source_cfg["candidates"]:
            if collected >= char_budget:
                break
            repo_id = cand["repo_id"]
            split = cand.get("split", "train")
            config = cand.get("config")
            fields = cand.get("text_fields", ["text"])
            data_files = cand.get("data_files")
            file_weights = cand.get("file_weights")
            shuffle = bool(cand.get("shuffle", False))
            strip_cjk_spaces = bool(cand.get("strip_cjk_spaces", False))
            clean_mode = str(cand.get("clean_mode", ""))

            remaining_for_bucket = char_budget - collected
            print(
                f"[corpus] [{name}] streaming {repo_id} (need={remaining_for_bucket:,} CJK chars, mode={clean_mode or 'default'})...",
                flush=True,
            )
            try:
                if data_files and file_weights and len(data_files) == len(file_weights):
                    w_sum = sum(float(w) for w in file_weights)
                    cand_collected = 0
                    for idx, (df_pat, fw) in enumerate(zip(data_files, file_weights)):
                        sub_budget = (
                            remaining_for_bucket - cand_collected
                            if idx == len(data_files) - 1
                            else int(remaining_for_bucket * (float(fw) / w_sum))
                        )
                        if sub_budget <= 0:
                            continue
                        ds = _open_stream(
                            repo_id, config, split, [df_pat], shuffle, seed + idx, hf_token
                        )
                        c_add, l_add = _stream_into_bucket(
                            ds,
                            fields,
                            clean_mode,
                            strip_cjk_spaces,
                            sub_budget,
                            out_f,
                            cc,
                            seen_hashes,
                            samples,
                        )
                        cand_collected += c_add
                        collected += c_add
                        total_lines += l_add
                        print(
                            f"[corpus] [{name}]   {repo_id}:{df_pat} -> +{c_add:,} CJK chars ({l_add:,} lines)",
                            flush=True,
                        )
                else:
                    ds = _open_stream(
                        repo_id, config, split, data_files, shuffle, seed, hf_token
                    )
                    c_add, l_add = _stream_into_bucket(
                        ds,
                        fields,
                        clean_mode,
                        strip_cjk_spaces,
                        remaining_for_bucket,
                        out_f,
                        cc,
                        seen_hashes,
                        samples,
                    )
                    collected += c_add
                    total_lines += l_add
                used_repos.append(repo_id)
                print(
                    f"[corpus] [{name}] {repo_id} total so far: {collected:,}/{char_budget:,} CJK chars",
                    flush=True,
                )
                if collected >= min_required:
                    break
            except Exception as exc:  # noqa: BLE001
                print(
                    f"[corpus] [{name}] candidate {repo_id} failed: {exc}",
                    file=sys.stderr,
                    flush=True,
                )

    if collected < min_required:
        if part_path.exists():
            part_path.unlink(missing_ok=True)
        raise RuntimeError(
            f"分桶 [{name}] 语料不足：仅采集 {collected:,} 字，低于最低硬门槛 {min_required:,} 字"
            f"（目标 {char_budget:,} × {min_bucket_ratio:.0%}）。请检查网络或该桶数据源配置！"
        )

    part_path.replace(bucket_path)
    meta = {
        "file": bucket_path.name,
        "chars": collected,
        "lines": total_lines,
        "repo_id": ", ".join(used_repos),
        "updated_at": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
        "samples": samples,
    }
    _save_manifest_bucket(manifest_path, manifest, name, meta)
    return bucket_path, meta


def ingest_custom_corpora(
    custom_dir: pathlib.Path,
    out_file,
    cc: OpenCC,
    seen_hashes: set[bytes],
) -> int:
    if not custom_dir.exists():
        return 0
    total_chars = 0
    files = sorted(
        p for p in custom_dir.rglob("*") if p.is_file() and p.suffix.lower() in (".txt", ".jsonl", ".json")
    )
    for path in files:
        print(f"[corpus] ingesting custom file: {path}", flush=True)
        with path.open("r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                raw = line
                if path.suffix.lower() == ".jsonl":
                    try:
                        obj = json.loads(line)
                        raw = extract_text_from_row(
                            obj, ["text", "content", "conversations", "output"], clean_mode="dialogue"
                        )
                    except json.JSONDecodeError:
                        continue
                for sent in iter_clean_sentences(raw, cc):
                    h = hashlib.blake2b(sent.encode("utf-8"), digest_size=8).digest()
                    if h in seen_hashes:
                        continue
                    if len(seen_hashes) < 2_500_000:
                        seen_hashes.add(h)
                    out_file.write(sent + "\n")
                    total_chars += len(CJK_CHAR_RE.findall(sent))
    if total_chars:
        print(f"[corpus] custom corpora added {total_chars:,} CJK chars", flush=True)
    return total_chars


def append_bucket_to_corpus(bucket_path: pathlib.Path, char_budget: int, out_f) -> tuple[int, int]:
    written_chars = 0
    written_lines = 0
    with bucket_path.open("r", encoding="utf-8", errors="ignore") as src_f:
        for line in src_f:
            if not line.strip():
                continue
            out_f.write(line)
            written_lines += 1
            written_chars += len(CJK_CHAR_RE.findall(line))
            if written_chars >= char_budget:
                break
    return written_chars, written_lines


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=pathlib.Path, required=True)
    parser.add_argument("--corpora-dir", type=pathlib.Path, default=pathlib.Path("/corpora"))
    parser.add_argument("--custom-dir", type=pathlib.Path, required=True)
    parser.add_argument("--out", type=pathlib.Path, required=True)
    parser.add_argument("--target-chars", type=int, default=300_000_000)
    args = parser.parse_args()

    min_bucket_ratio = float(os.environ.get("MIN_BUCKET_RATIO", "0.70"))
    seed = int(os.environ.get("SHUFFLE_SEED", "42"))
    concurrency = max(1, min(6, int(os.environ.get("BUCKET_CONCURRENCY", "3"))))
    hf_token = os.environ.get("HF_TOKEN", "").strip() or None

    cfg = json.loads(args.config.read_text(encoding="utf-8"))
    cc = OpenCC("t2s")

    args.corpora_dir.mkdir(parents=True, exist_ok=True)
    manifest_path = args.corpora_dir / "manifest.json"
    if manifest_path.exists():
        try:
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        except json.JSONDecodeError:
            manifest = {"buckets": {}}
    else:
        manifest = {"buckets": {}}
    manifest.setdefault("buckets", {})

    args.out.parent.mkdir(parents=True, exist_ok=True)
    tmp = args.out.with_suffix(".txt.part")
    seen_hashes: set[bytes] = set()
    total = 0
    summary_rows: list[tuple[str, int, int, list[str]]] = []

    with tmp.open("w", encoding="utf-8") as out_f:
        custom_chars = ingest_custom_corpora(args.custom_dir, out_f, cc, seen_hashes)
        total += custom_chars
        remaining = max(0, args.target_chars - total)
        if remaining > 0:
            sources = cfg["sources"]
            total_w = sum(float(s["weight"]) for s in sources)
            plan = [
                (idx, src, int(remaining * (float(src["weight"]) / total_w)))
                for idx, src in enumerate(sources)
            ]

            print(
                f"[corpus] preparing {len(plan)} bucket(s) with concurrency={concurrency} -> {args.corpora_dir}",
                flush=True,
            )
            bucket_results: dict[str, tuple[pathlib.Path, dict, int]] = {}
            errors: list[str] = []
            with ThreadPoolExecutor(max_workers=concurrency) as pool:
                fut_map = {
                    pool.submit(
                        ensure_bucket,
                        src,
                        budget,
                        args.corpora_dir,
                        manifest_path,
                        manifest,
                        min_bucket_ratio,
                        seed + idx * 17,
                        hf_token,
                    ): (src["name"], budget)
                    for idx, src, budget in plan
                }
                for fut in as_completed(fut_map):
                    b_name, budget = fut_map[fut]
                    try:
                        b_path, b_meta = fut.result()
                        bucket_results[b_name] = (b_path, b_meta, budget)
                    except Exception as exc:  # noqa: BLE001
                        errors.append(f"[{b_name}] {exc}")

            if errors:
                # 已经成功的桶已落盘到 /corpora 并写入 manifest.json，重跑可直接秒级复用
                raise RuntimeError(
                    "部分分桶拉取失败（已完成的分桶已缓存至 /corpora，修复后重跑会自动复用）：\n  - "
                    + "\n  - ".join(errors)
                )

            for _, src, _ in plan:
                b_path, b_meta, budget = bucket_results[src["name"]]
                w_chars, w_lines = append_bucket_to_corpus(b_path, budget, out_f)
                total += w_chars
                summary_rows.append((src["name"], w_chars, w_lines, b_meta.get("samples", [])))

    if total < int(args.target_chars * min_bucket_ratio):
        raise RuntimeError(
            f"合并后有效语料不足（仅 {total:,} 字，低于目标 {args.target_chars:,} × {min_bucket_ratio:.0%}）。"
        )
    tmp.replace(args.out)

    print("\n[corpus] === 分桶拼装报告 ===", flush=True)
    for b_name, b_chars, b_lines, b_samples in summary_rows:
        pct = 100.0 * b_chars / max(1, total)
        sample_preview = " | ".join(b_samples[:2])
        print(
            f"  - {b_name:<18} {b_chars:>11,} 字 ({pct:5.1f}%) | {b_lines:>9,} 行 | 样句: {sample_preview}",
            flush=True,
        )
    print(f"[corpus] DONE -> {args.out} ({total:,} cleaned CJK chars)\n", flush=True)
    sys.stdout.flush()
    sys.stderr.flush()
    # 规避 Ubuntu 24.04 容器内 pyarrow/fsspec 后台线程在解释器析构时偶发 SIGABRT
    os._exit(0)


if __name__ == "__main__":
    raise SystemExit(main())
