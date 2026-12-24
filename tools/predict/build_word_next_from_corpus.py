#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""从模型蒸馏缓存（distilled_ngrams*.tsv）离线生成轻量级词级联想表 word-next.tsv。

输入源（零 GPU，纯 CPU 秒级构建）：
1. D:\\wanwen-gram-work\\distilled_ngrams.tsv（V1 单 token 蒸馏，6 列：key, eff, clp, pmi, ctx, tgt）
2. D:\\wanwen-gram-work\\distilled_ngrams_v2.tsv（V2 双 token 展开蒸馏，同 6 列格式）
3. 可选：D:\\wanwen-gram-work\\wanwen_vocab.txt（用于按日常词频筛选最常用的前词）
4. 可选：tools/predict/word-bigram-curated.txt（手工精选高频搭配，优先生效并用蒸馏结果补齐空槽）

输出格式（BuiltinWordNextSource.ASSET_PATH）：
  apps/android/app/src/main/assets/shared/predict/word-next.tsv
  每行：<前词>\\t<后词1> <后词2> ... <后词K>
"""
from __future__ import annotations

import argparse
import collections
import math
import pathlib
import re
import sys

CJK_ONLY_RE = re.compile(r"^[\u4e00-\u9fff]+$")

# 联想条中极易刷屏的虚词/介词/文言单字，不作为蒸馏自动推荐的后继（手工精选表仍可显式保留）
NOISE_SINGLE_TARGETS: frozenset[str] = frozenset(
    "的了着过地得之乎者也矣焉哉与及等和或而并且但却是把被将对向从以为于中上下内外前后里"
    "其乃亦即则虽若因由按据照经至达于如似犹较颇极甚更最很太挺蛮较都也就还又再才只仅"
    "这那此该某每各全所有无非未勿莫别休时"
)

# 蒸馏基座模型的自指产物（如「你好 -> 通义」），禁止进入联想资产
LLM_ARTIFACT_TARGETS: frozenset[str] = frozenset({"通义", "千问", "通义千问"})

VALID_SHI_WORDS: frozenset[str] = frozenset({"时间", "时候", "时刻", "时代", "时尚", "时段", "时差", "时机", "时长"})

# 人工抽检口语词表（覆盖日常聊天、时间、情绪、职场、疑问续写、礼貌用语）
SPOT_CHECK_WORDS: tuple[str, ...] = (
    "今天", "明天", "晚上", "早上", "周末",
    "吃饭", "睡觉", "工作", "开会", "上班",
    "手机", "电脑", "微信", "快递", "外卖",
    "什么", "怎么", "为什么", "如果", "但是",
    "因为", "所以", "虽然", "而且", "其实",
    "觉得", "喜欢", "想要", "打算", "准备",
    "已经", "一直", "没有", "可以", "应该",
    "麻烦", "不好意思", "谢谢", "你好", "晚安",
    "朋友", "时间", "问题", "天气", "地方",
)


def load_vocab_freq(vocab_path: pathlib.Path | None) -> dict[str, int]:
    """读取词表词频（兼容 'word freq' 与 'word\\tfreq'），用于优先保留高频日常前词。"""
    freq: dict[str, int] = {}
    if vocab_path is None or not vocab_path.exists():
        return freq
    with vocab_path.open("r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parts = line.strip().split()
            if not parts:
                continue
            w = parts[0]
            if not (2 <= len(w) <= 4) or not CJK_ONLY_RE.match(w):
                continue
            try:
                val = max(1, int(parts[1])) if len(parts) >= 2 else 10
            except ValueError:
                val = 10
            prev = freq.get(w, 0)
            if val > prev:
                freq[w] = val
    return freq


def load_curated(curated_path: pathlib.Path | None) -> dict[str, list[str]]:
    """读取手工校订的高频搭配表。"""
    curated: dict[str, list[str]] = {}
    if curated_path is None or not curated_path.exists():
        return curated
    with curated_path.open("r", encoding="utf-8", errors="ignore") as f:
        for raw in f:
            line = raw.strip()
            if not line or line.startswith("#") or "\t" not in line:
                continue
            prev, rest = line.split("\t", 1)
            prev = prev.strip()
            if not (2 <= len(prev) <= 4) or not CJK_ONLY_RE.match(prev):
                continue
            targets = [
                t for t in rest.split()
                if 1 <= len(t) <= 4 and CJK_ONLY_RE.match(t) and t != prev
            ]
            if targets:
                curated[prev] = targets
    return curated


def load_distilled_candidates(
    tsv_paths: list[pathlib.Path],
    min_clp: float,
    min_pmi: float,
    allow_single_target: bool,
) -> tuple[dict[str, dict[str, float]], dict[str, int]]:
    """流式读取 V1/V2 蒸馏缓存，按前词聚合最优后继分。"""
    by_prev: dict[str, dict[str, float]] = collections.defaultdict(dict)
    stats: dict[str, int] = {}

    for path in tsv_paths:
        if not path.exists():
            continue
        accepted = 0
        with path.open("r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                parts = line.rstrip("\n").split("\t")
                if len(parts) < 6:
                    continue
                key = parts[0]
                ctx = parts[4].strip()
                tgt = parts[5].strip()
                if tgt == "$" or key.endswith("$"):
                    continue
                if not (2 <= len(ctx) <= 4) or not (1 <= len(tgt) <= 4):
                    continue
                if ctx == tgt:
                    continue
                if not CJK_ONLY_RE.match(ctx) or not CJK_ONLY_RE.match(tgt):
                    continue
                if tgt in LLM_ARTIFACT_TARGETS:
                    continue
                if len(tgt) == 1:
                    if not allow_single_target or tgt in NOISE_SINGLE_TARGETS:
                        continue
                # 避免前后词机械重叠（如「工作」->「工作人员」；保留自然复合搭配如「工作」->「人员」）
                if tgt.startswith(ctx):
                    continue
                try:
                    clp = float(parts[2])
                    pmi = float(parts[3])
                except ValueError:
                    continue
                # 双档准入：常规搭配需同时过 clp/pmi 门槛；极高自然概率（如「没有 -> 问题/办法」）放宽 pmi 下限
                if not ((clp >= min_clp and pmi >= min_pmi) or (clp >= -4.2 and pmi >= 0.6)):
                    continue

                # 联想打分：偏重口语自然流畅度（cond_lp），辅以搭配紧密度（pmi）与双/三字词偏好
                len_bonus = 0.35 if len(tgt) == 2 else (0.18 if len(tgt) == 3 else (0.0 if len(tgt) == 4 else -0.45))
                artifact_penalty = 0.0
                if len(tgt) >= 3 and tgt.endswith("的"):
                    artifact_penalty -= 0.55
                if len(tgt) >= 2 and tgt.startswith("时") and tgt not in VALID_SHI_WORDS:
                    artifact_penalty -= 0.85
                score = 0.72 * clp + 0.28 * min(10.0, pmi) + len_bonus + artifact_penalty

                bucket = by_prev[ctx]
                prev_score = bucket.get(tgt)
                if prev_score is None or score > prev_score:
                    bucket[tgt] = score
                accepted += 1
        stats[path.name] = accepted

    return by_prev, stats


def build_word_next(
    distilled: dict[str, dict[str, float]],
    curated: dict[str, list[str]],
    vocab_freq: dict[str, int],
    max_keys: int,
    max_next: int,
) -> dict[str, list[str]]:
    """合并手工精选与蒸馏候选，筛选高价值前词并截断到目标容量。"""
    all_keys = set(distilled.keys()) | set(curated.keys())

    # 前词重要度排序：手工精选词必保留，其余结合词表频次与最佳后继质量排序
    scored_keys: list[tuple[int, float, str]] = []
    for k in all_keys:
        is_curated = 1 if k in curated else 0
        vf = vocab_freq.get(k, 0)
        cand_map = distilled.get(k)
        best_next_score = max(cand_map.values()) if cand_map else -10.0
        # 若有词表频次，优先保高频常用词；否则退化到后继峰值分 + 候选丰富度
        rank_score = (
            math.log1p(vf) * 1.4 + best_next_score + min(len(cand_map or ()), 6) * 0.12
            if vf > 0
            else best_next_score + min(len(cand_map or ()), 6) * 0.15
        )
        scored_keys.append((is_curated, rank_score, k))

    scored_keys.sort(key=lambda item: (-item[0], -item[1], item[2]))
    selected_keys = [k for _, _, k in scored_keys[:max_keys]]

    result: dict[str, list[str]] = {}
    for k in sorted(selected_keys):
        merged: list[str] = []
        seen: set[str] = set()
        # 1. 手工精选优先（但不超过 max_next - 2 以便给蒸馏口语留出补位空间，除非没有蒸馏候选）
        cur_list = curated.get(k, [])
        dist_map = distilled.get(k, {})
        cur_cap = max_next if not dist_map else min(len(cur_list), max(2, max_next - 2))
        for w in cur_list[:cur_cap]:
            if w not in seen:
                merged.append(w)
                seen.add(w)
        # 2. 按蒸馏分降序补齐
        if dist_map and len(merged) < max_next:
            ranked_dist = sorted(dist_map.items(), key=lambda kv: (-kv[1], kv[0]))
            for w, _ in ranked_dist:
                if len(merged) >= max_next:
                    break
                if w not in seen:
                    merged.append(w)
                    seen.add(w)
        # 3. 若仍有空位，用剩余手工精选补齐
        if len(merged) < max_next:
            for w in cur_list[cur_cap:]:
                if len(merged) >= max_next:
                    break
                if w not in seen:
                    merged.append(w)
                    seen.add(w)
        if merged:
            result[k] = merged
    return result


def write_word_next_tsv(out_path: pathlib.Path, mapping: dict[str, list[str]], source_desc: str) -> int:
    out_path.parent.mkdir(parents=True, exist_ok=True)
    lines = [
        f"# Wanwen word-next.tsv — {source_desc}",
        f"# keys={len(mapping)} format=<prev>\\t<next1> <next2> ...",
    ]
    for prev, nexts in mapping.items():
        lines.append(f"{prev}\t{' '.join(nexts)}")
    content = "\n".join(lines) + "\n"
    out_path.write_text(content, encoding="utf-8", newline="\n")
    return len(content.encode("utf-8"))


def print_spot_check(mapping: dict[str, list[str]]) -> None:
    print("\n=== 口语联想抽检（45 词）===")
    hit = 0
    for w in SPOT_CHECK_WORDS:
        nexts = mapping.get(w)
        if nexts:
            hit += 1
            print(f"  {w:<6} -> {' / '.join(nexts)}")
        else:
            print(f"  {w:<6} -> (未命中)")
    print(f"=== 抽检命中率：{hit}/{len(SPOT_CHECK_WORDS)} ===")


def main() -> int:
    repo_root = pathlib.Path(__file__).resolve().parents[2]
    default_curated = repo_root / "tools" / "predict" / "word-bigram-curated.txt"
    default_out = repo_root / "apps" / "android" / "app" / "src" / "main" / "assets" / "shared" / "predict" / "word-next.tsv"

    parser = argparse.ArgumentParser(description="从模型蒸馏缓存生成 word-next.tsv")
    parser.add_argument(
        "--work-dir",
        type=pathlib.Path,
        default=pathlib.Path(r"D:\wanwen-gram-work\work"),
        help="蒸馏缓存目录（自动查找 distilled_ngrams.tsv / distilled_ngrams_v2.tsv / wanwen_vocab.txt）",
    )
    parser.add_argument(
        "--distill-tsv",
        type=pathlib.Path,
        action="append",
        default=[],
        help="显式指定蒸馏 TSV 文件（可多次传入，覆盖 --work-dir 自动探测）",
    )
    parser.add_argument(
        "--vocab",
        type=pathlib.Path,
        default=None,
        help="词表文件路径（默认取 <work-dir>/wanwen_vocab.txt）",
    )
    parser.add_argument(
        "--curated",
        type=pathlib.Path,
        default=default_curated,
        help="手工精选高频搭配文件（设为空字符串可禁用）",
    )
    parser.add_argument(
        "--out",
        type=pathlib.Path,
        default=default_out,
        help="输出 word-next.tsv 路径",
    )
    parser.add_argument("--max-keys", type=int, default=8500, help="最大保留前词条数（默认 8500，约 350 KB，APK 压缩后约 100 KB）")
    parser.add_argument("--max-next", type=int, default=5, help="每个前词最大保留后继词数（默认 5）")
    parser.add_argument("--min-clp", type=float, default=-6.2, help="最低条件对数概率门槛（默认 -6.2）")
    parser.add_argument("--min-pmi", type=float, default=1.8, help="最低 PMI 门槛（默认 1.8）")
    parser.add_argument(
        "--no-single-target",
        action="store_true",
        help="禁止蒸馏产物中的单字后继（仅保留 2..4 字词后继）",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="仅统计并打印抽检结果，不写入目标资产文件",
    )
    args = parser.parse_args()

    tsv_paths: list[pathlib.Path] = list(args.distill_tsv)
    if not tsv_paths:
        search_dirs = [args.work_dir, args.work_dir / "work"]
        for base in search_dirs:
            for name in ("distilled_ngrams.tsv", "distilled_ngrams_v2.tsv"):
                candidate = base / name
                if candidate.exists() and candidate not in tsv_paths:
                    tsv_paths.append(candidate)
            if tsv_paths:
                break

    if not tsv_paths:
        print(
            f"[error] 未找到蒸馏缓存文件！请确认 {args.work_dir} 下存在 distilled_ngrams.tsv / distilled_ngrams_v2.tsv，"
            "或通过 --distill-tsv 显式指定路径。",
            file=sys.stderr,
        )
        return 1

    vocab_path = args.vocab if args.vocab is not None else (args.work_dir / "wanwen_vocab.txt")
    curated_path = args.curated if str(args.curated).strip() else None

    vocab_freq = load_vocab_freq(vocab_path)
    curated = load_curated(curated_path)
    distilled, stats = load_distilled_candidates(
        tsv_paths=tsv_paths,
        min_clp=args.min_clp,
        min_pmi=args.min_pmi,
        allow_single_target=not args.no_single_target,
    )

    print(
        f"[word-next] loaded distilled={stats} unique_prev={len(distilled):,} "
        f"curated={len(curated):,} vocab_freq={len(vocab_freq):,}"
    )

    mapping = build_word_next(
        distilled=distilled,
        curated=curated,
        vocab_freq=vocab_freq,
        max_keys=args.max_keys,
        max_next=args.max_next,
    )
    print_spot_check(mapping)

    if args.dry_run:
        est_bytes = sum(len(f"{k}\t{' '.join(v)}\n".encode("utf-8")) for k, v in mapping.items())
        print(f"\n[dry-run] keys={len(mapping):,} est_size={est_bytes / 1024:.1f} KB (未写入文件)")
        return 0

    src_desc = "+".join(p.name for p in tsv_paths)
    size_bytes = write_word_next_tsv(args.out, mapping, src_desc)
    print(f"\n[word-next] wrote {len(mapping):,} keys ({size_bytes / 1024:.1f} KB) -> {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
