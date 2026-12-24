#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""词表对齐分词 + 平滑条件概率 n-gram 统计 + 句尾控权 + 多档位 .gram 编译与校验。"""
from __future__ import annotations

import argparse
import collections
import hashlib
import json
import math
import os
import pathlib
import re
import subprocess
import sys
from concurrent.futures import ProcessPoolExecutor

import jieba

CJK_RUN_RE = re.compile(r"[\u4e00-\u9fff]+")
MAGIC = b"Rime::Grammar/1.0"

# 目标体积档位（MB）与初始条目数估算；后续自动按实际字节/条目比二次校准
TIER_TARGETS_MB = {
    "lite": 30.0,
    "balanced": 40.0,
    "plus": 50.0,
}

# 排序打分模式：raw（默认，RIME/万象原生共现频次 cnt，不惩罚高频日常词前缀）| cond（历史条件缩放）
SCORE_MODE = os.environ.get("SCORE_MODE", "raw").strip().lower()
# 可扫参调优的 octagram 对数权重区间（万象 -15/-5 门槛为 ln(w) > 10.0）
# REAR_LOG_OFFSET 对句尾 $ 条目额外降权，对冲 rear_penalty=-10 比 collocation_penalty=-15 宽松 5 分的问题。
OCTAGRAM_LOG_MIN = float(os.environ.get("OCTAGRAM_LOG_MIN", "9.5"))
OCTAGRAM_LOG_MAX = float(os.environ.get("OCTAGRAM_LOG_MAX", "15.5"))
REAR_LOG_OFFSET = float(os.environ.get("REAR_LOG_OFFSET", "-2.5"))

CANARY_QUERIES = (
    "想去公园",
    "去公园散步",
    "今天想去",
    "想喝",
    "喝一杯",
    "喝一杯热茶",
    "一杯热茶",
    "妈妈晚上",
    "晚上打算",
    "在家看书",
    "打算在家",
    "朋友下午",
    "下午想去",
    "吃火锅",
    "早点睡觉",
    "超市买菜",
    "打电话",
    "数字孪生",
    "思想和",
    "国际象棋的",
)

_WORKER_VOCAB: set[str] = set()


def _init_worker(vocab_path: str) -> None:
    global _WORKER_VOCAB
    jieba.setLogLevel(60)
    jieba.load_userdict(vocab_path)
    vocab = set()
    with open(vocab_path, "r", encoding="utf-8") as f:
        for line in f:
            w = line.split(" ", 1)[0]
            if w:
                vocab.add(w)
    _WORKER_VOCAB = vocab


def _count_chunk(lines: list[str]) -> tuple[dict[str, int], dict[str, int], int]:
    uni: dict[str, int] = collections.Counter()
    colloc: dict[str, int] = collections.Counter()
    total_tokens = 0
    vocab = _WORKER_VOCAB

    for line in lines:
        for run in CJK_RUN_RE.findall(line):
            if len(run) < 2:
                continue
            words = [w for w in jieba.cut(run, cut_all=False) if w]
            if not words:
                continue
            n = len(words)
            for i, w in enumerate(words):
                uni[w] += 1
                total_tokens += 1
                # Bigram（总字长 2..8，保留 ctx|tgt 边界供条件概率计算与二阶段 LLM 条件打分）
                if i + 1 < n:
                    w2 = words[i + 1]
                    pair_len = len(w) + len(w2)
                    if 2 <= pair_len <= 8 and w in vocab and w2 in vocab:
                        k2 = f"{w}|{w2}"
                        colloc[k2] += 1
                        if i + 2 == n:
                            colloc[k2 + "$"] += 1
                # Trigram（总字长 3..8，前缀为 w+w2，后继为 w3）
                if i + 2 < n:
                    w2 = words[i + 1]
                    w3 = words[i + 2]
                    tri_len = len(w) + len(w2) + len(w3)
                    if 3 <= tri_len <= 8 and w in vocab and w2 in vocab and w3 in vocab:
                        k3 = f"{w}{w2}|{w3}"
                        colloc[k3] += 1
                        if i + 3 == n:
                            colloc[k3 + "$"] += 1
    return dict(uni), dict(colloc), total_tokens


def count_corpus(
    corpus_path: pathlib.Path,
    vocab_path: pathlib.Path,
    workers: int,
    stats_out: pathlib.Path,
) -> pathlib.Path:
    print(f"[count] tokenizing {corpus_path} with {workers} workers...", flush=True)
    uni_total: collections.Counter[str] = collections.Counter()
    colloc_total: collections.Counter[str] = collections.Counter()
    total_tokens = 0

    chunk_size = 25_000
    merged_chunks = 0

    with ProcessPoolExecutor(
        max_workers=workers,
        initializer=_init_worker,
        initargs=(str(vocab_path),),
    ) as pool:
        futures = []
        with corpus_path.open("r", encoding="utf-8") as f:
            buf: list[str] = []
            for line in f:
                buf.append(line)
                if len(buf) >= chunk_size:
                    futures.append(pool.submit(_count_chunk, buf))
                    buf = []
                    if len(futures) >= workers * 2:
                        u, c, t = futures.pop(0).result()
                        uni_total.update(u)
                        colloc_total.update(c)
                        total_tokens += t
                        merged_chunks += 1
                        if merged_chunks % 40 == 0 and len(colloc_total) > 12_000_000:
                            before = len(colloc_total)
                            colloc_total = collections.Counter(
                                {k: v for k, v in colloc_total.items() if v >= 2}
                            )
                            print(
                                f"[count] memory guard pruned singletons: {before:,} -> {len(colloc_total):,}",
                                flush=True,
                            )
            if buf:
                futures.append(pool.submit(_count_chunk, buf))
        for fut in futures:
            u, c, t = fut.result()
            uni_total.update(u)
            colloc_total.update(c)
            total_tokens += t

    print(
        f"[count] tokens={total_tokens:,} unique_uni={len(uni_total):,} raw_colloc={len(colloc_total):,}",
        flush=True,
    )

    min_cnt = int(os.environ.get("MIN_COLLOC_COUNT", "2"))

    # 构造前缀计数表（单字/单词来自 uni_total，双词前缀来自非句尾 bigram 汇总）
    prefix_cnt: dict[str, int] = dict(uni_total)
    for raw_key, cnt in colloc_total.items():
        if not raw_key.endswith("$"):
            plain = raw_key.replace("|", "", 1)
            prev = prefix_cnt.get(plain, 0)
            if cnt > prev:
                prefix_cnt[plain] = cnt

    # 按拼接后的最终 key 归并（不同切分方式累加频次，保留主切分边界 ctx|tgt 供二阶段 LLM 条件打分）
    merged: dict[str, list] = {}
    for raw_key, cnt in colloc_total.items():
        if cnt < min_cnt:
            continue
        is_rear = raw_key.endswith("$")
        body = raw_key[:-1] if is_rear else raw_key
        if "|" not in body:
            continue
        ctx, tgt = body.split("|", 1)
        plain_key = (ctx + tgt) + ("$" if is_rear else "")
        rec = merged.get(plain_key)
        if rec is None:
            merged[plain_key] = [cnt, cnt, ctx, tgt]
        else:
            rec[0] += cnt
            if cnt > rec[1]:
                rec[1] = cnt
                rec[2] = ctx
                rec[3] = tgt

    # 打分排序：raw=原生共现频次 cnt（对齐 RIME/万象）；cond=平滑条件缩放（历史对照）
    scored: list[tuple[float, str, int, str, str]] = []
    if SCORE_MODE == "cond":
        for plain_key, (total_cnt, _, ctx, tgt) in merged.items():
            p_cnt = prefix_cnt.get(ctx, total_cnt)
            cond_score = total_cnt / math.sqrt(p_cnt + 50.0)
            weight = max(1, int(round(cond_score * 100.0)))
            scored.append((cond_score, plain_key, weight, ctx, tgt))
    else:
        for plain_key, (total_cnt, _, ctx, tgt) in merged.items():
            scored.append((float(total_cnt), plain_key, int(total_cnt), ctx, tgt))

    scored.sort(key=lambda x: (-x[0], x[1]))
    stats_out.parent.mkdir(parents=True, exist_ok=True)
    with stats_out.open("w", encoding="utf-8") as out:
        for _, plain_key, weight, ctx, tgt in scored:
            out.write(f"{plain_key}\t{weight}\t{ctx}\t{tgt}\n")

    print(
        f"[count] mode={SCORE_MODE} entries={len(scored):,} (min_cnt={min_cnt}) -> {stats_out}",
        flush=True,
    )
    return stats_out


def run_build_grammar(tsv_path: pathlib.Path, out_gram: pathlib.Path) -> int:
    out_gram.parent.mkdir(parents=True, exist_ok=True)
    stem = out_gram.stem
    with tsv_path.open("rb") as stdin_f:
        proc = subprocess.run(
            ["/usr/local/bin/build_grammar", stem],
            stdin=stdin_f,
            cwd=str(out_gram.parent),
            check=True,
            capture_output=True,
        )
    if proc.stderr:
        sys.stderr.write(proc.stderr.decode("utf-8", errors="ignore"))
    if not out_gram.exists():
        raise RuntimeError(f"build_grammar 未生成目标文件：{out_gram}")
    header = out_gram.read_bytes()[:32]
    if not header.startswith(MAGIC):
        raise RuntimeError(f"产物缺少 {MAGIC!r} 文件头：{header[:20]!r}")
    return out_gram.stat().st_size


def sha256_file(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def rescale_lines_for_octagram(lines: list[str]) -> list[str]:
    parsed: list[tuple[str, float, bool]] = []
    min_lw = float("inf")
    max_lw = float("-inf")
    for line in lines:
        parts = line.split("\t")
        if len(parts) < 2:
            continue
        try:
            w = float(parts[1])
        except ValueError:
            continue
        key = parts[0]
        is_rear = key.endswith("$")
        lw = math.log(max(1.0, w))
        if not is_rear:
            if lw < min_lw:
                min_lw = lw
            if lw > max_lw:
                max_lw = lw
        parsed.append((key, lw, is_rear))

    if not parsed:
        return []
    if min_lw == float("inf"):
        min_lw = min(x[1] for x in parsed)
        max_lw = max(x[1] for x in parsed)
    span = max(1e-6, max_lw - min_lw)

    out: list[str] = []
    for key, lw, is_rear in parsed:
        norm = max(0.0, min(1.0, (lw - min_lw) / span))
        target_lw = OCTAGRAM_LOG_MIN + norm * (OCTAGRAM_LOG_MAX - OCTAGRAM_LOG_MIN)
        if is_rear:
            target_lw = max(1.0, target_lw + REAR_LOG_OFFSET)
        scaled_w = max(1, int(round(math.exp(target_lw))))
        out.append(f"{key}\t{scaled_w}")
    return out


def pack_tier(
    all_lines: list[str],
    tier: str,
    target_mb: float,
    work_dir: pathlib.Path,
    out_dir: pathlib.Path,
) -> dict:
    total_avail = len(all_lines)
    target_bytes = int(target_mb * 1024 * 1024)
    est_k = min(total_avail, max(50_000, int(target_bytes / 16.5)))

    out_gram = out_dir / f"wanwen-{tier}-zh-hans.gram"
    tier_tsv = work_dir / f"tier-{tier}.tsv"

    actual_bytes = 0
    for round_idx in range(2):
        subset = all_lines[:est_k]
        tier_tsv.write_text("\n".join(subset) + "\n", encoding="utf-8")
        actual_bytes = run_build_grammar(tier_tsv, out_gram)
        actual_mb = actual_bytes / (1024 * 1024)
        print(
            f"[pack] [{tier}] round={round_idx + 1} entries={est_k:,}/{total_avail:,} -> {actual_mb:.2f} MB (target {target_mb:.1f} MB)",
            flush=True,
        )
        if abs(actual_bytes - target_bytes) / target_bytes <= 0.08 or est_k == total_avail:
            break
        bytes_per_entry = actual_bytes / max(1, est_k)
        est_k = min(total_avail, max(50_000, int(target_bytes / bytes_per_entry)))

    return {
        "tier": tier,
        "file": out_gram.name,
        "target_mb": target_mb,
        "actual_bytes": actual_bytes,
        "actual_mb": round(actual_bytes / (1024 * 1024), 2),
        "entries": est_k,
        "total_avail": total_avail,
        "weight_log_range": [OCTAGRAM_LOG_MIN, OCTAGRAM_LOG_MAX],
        "rear_log_offset": REAR_LOG_OFFSET,
        "sha256": sha256_file(out_gram),
    }


def _print_canary_report(raw_lines: list[str]) -> None:
    """统计完成后自动打印 14 个口语/科技/百科金丝雀词对的命中排名，便于打包前快速验货。"""
    exact: dict[str, tuple[int, str]] = {}
    substr_hits: dict[str, list[tuple[str, int, str]]] = {q: [] for q in CANARY_QUERIES}
    for rank, line in enumerate(raw_lines, start=1):
        parts = line.split("\t")
        if len(parts) < 2:
            continue
        k, w = parts[0], parts[1]
        if k in substr_hits and k not in exact:
            exact[k] = (rank, w)
        for q in CANARY_QUERIES:
            if len(substr_hits[q]) < 2 and q in k:
                substr_hits[q].append((k, rank, w))
    print(f"\n[canary] === 金丝雀词对诊断（总条目 {len(raw_lines):,}）===", flush=True)
    for q in CANARY_QUERIES:
        if q in exact:
            r, w = exact[q]
            print(f"  - {q:<8} 精确命中 #{r:,} (w={w})", flush=True)
        elif substr_hits[q]:
            desc = "；".join(f"{k} #{r:,}(w={w})" for k, r, w in substr_hits[q])
            print(f"  - {q:<8} 近邻命中 {desc}", flush=True)
        else:
            print(f"  - {q:<8} 未命中 (0)", flush=True)
    print("", flush=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--corpus", type=pathlib.Path, required=True)
    parser.add_argument("--vocab", type=pathlib.Path, required=True)
    parser.add_argument("--work-dir", type=pathlib.Path, required=True)
    parser.add_argument("--out-dir", type=pathlib.Path, required=True)
    parser.add_argument("--tiers", default="lite,balanced,plus")
    parser.add_argument("--workers", type=int, default=0)
    args = parser.parse_args()

    workers = args.workers if args.workers > 0 else min(8, os.cpu_count() or 2)
    ranked_tsv = args.work_dir / "ranked_ngrams.tsv"
    if not ranked_tsv.exists():
        count_corpus(args.corpus, args.vocab, workers, ranked_tsv)
    else:
        print(f"[count] reusing cached {ranked_tsv}", flush=True)

    raw_lines = ranked_tsv.read_text(encoding="utf-8").splitlines()
    _print_canary_report(raw_lines)
    scaled_lines = rescale_lines_for_octagram(raw_lines)

    tiers = [t.strip() for t in args.tiers.split(",") if t.strip()]
    results = []
    for tier in tiers:
        if tier not in TIER_TARGETS_MB:
            raise ValueError(f"未知档位: {tier}（支持 {list(TIER_TARGETS_MB)}）")
        results.append(pack_tier(scaled_lines, tier, TIER_TARGETS_MB[tier], args.work_dir, args.out_dir))

    manifest = {
        "magic": MAGIC.decode("ascii"),
        "weight_log_range": [OCTAGRAM_LOG_MIN, OCTAGRAM_LOG_MAX],
        "rear_log_offset": REAR_LOG_OFFSET,
        "tiers": results,
    }
    manifest_path = args.out_dir / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"[pack] ALL DONE -> {manifest_path}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
