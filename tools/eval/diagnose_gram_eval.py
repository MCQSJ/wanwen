#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""L2 语法模型逐条差集诊断脚本（供自动扫参微调时快速定位退化与收益）。

用法示例：
  python3 tools/eval/diagnose_gram_eval.py \
    --raw ../rime-l2-alpha79.4-result.json \
    --target wanwen_lite_zh_hans \
    --ref alpha76_grammar_new \
    --baseline none_50_opt \
    --limit 25
"""
from __future__ import annotations

import argparse
import json
from collections import Counter
from pathlib import Path

CATS = ["daily_long", "typo_correct", "phrase_abbrev", "tech_proper", "t9_digits"]


def norm(s: str) -> str:
    return "".join((s or "").split())


def top1(case: dict) -> str:
    t5 = case.get("top5") or []
    return t5[0] if t5 else ""


def hit(case: dict, k: int = 1) -> bool:
    exp = norm(case.get("expected", ""))
    return any(norm(x) == exp for x in (case.get("top5") or [])[:k])


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--raw", type=Path, required=True, help="run_rime_eval.py 产出的原始 JSON 路径")
    ap.add_argument("--target", default="wanwen_lite_zh_hans", help="待诊断的目标变体 ID")
    ap.add_argument("--ref", default="alpha76_grammar_new", help="上限参考变体 ID（默认万象）")
    ap.add_argument("--baseline", default="none_50_opt", help="无模型基线变体 ID")
    ap.add_argument("--limit", type=int, default=25, help="展示的典型差距案例条数")
    args = ap.parse_args()

    data = json.loads(args.raw.read_text(encoding="utf-8"))
    by_id = {v["id"]: v for v in data.get("variants", [])}

    print("=== 全变体汇总 ===")
    print(f"{'variant':<30} {'Top1':>10} {'Top3':>10} {'daily':>8} {'typo':>8} {'abbr':>8} {'tech':>8}")
    for v in data.get("variants", []):
        cs = v.get("cases", [])
        n = len(cs)
        h1 = sum(1 for c in cs if hit(c, 1))
        h3 = sum(1 for c in cs if hit(c, 3))
        cat_h1 = {cat: sum(1 for c in cs if c.get("category") == cat and hit(c, 1)) for cat in CATS}
        print(
            f"{v['id']:<30} {h1:>3}/{n:<3}({h1*100/max(1,n):4.1f}%) "
            f"{h3:>3}/{n:<3}({h3*100/max(1,n):4.1f}%) "
            f"{cat_h1['daily_long']:>6} {cat_h1['typo_correct']:>8} {cat_h1['phrase_abbrev']:>8} {cat_h1['tech_proper']:>8}"
        )

    if args.target not in by_id:
        print(f"\n[warn] 未找到目标变体: {args.target}，可选: {list(by_id)}")
        return 1

    t_cases = {c["id"]: c for c in by_id[args.target].get("cases", [])}

    for label, other_id in [("vs 无模型基线", args.baseline), ("vs 参考上限", args.ref)]:
        if other_id not in by_id:
            continue
        o_cases = {c["id"]: c for c in by_id[other_id].get("cases", [])}
        wins, losses = [], []
        win_cats, loss_cats = Counter(), Counter()
        for cid, tc in t_cases.items():
            oc = o_cases.get(cid)
            if not oc:
                continue
            th, oh = hit(tc, 1), hit(oc, 1)
            if th and not oh:
                wins.append((cid, tc, oc))
                win_cats[tc.get("category", "?")] += 1
            elif oh and not th:
                losses.append((cid, tc, oc))
                loss_cats[tc.get("category", "?")] += 1

        print(f"\n=== {args.target} {label} ({other_id}) ===")
        print(f"净胜: +{len(wins)} / 净负: -{len(losses)} (净差 {len(wins) - len(losses):+d})")
        print(f"胜出分类: {dict(win_cats)} | 落后分类: {dict(loss_cats)}")
        if losses:
            print(f"\n--- 落后案例前 {min(args.limit, len(losses))} 条 ({other_id} 对, {args.target} 错) ---")
            for cid, tc, oc in losses[: args.limit]:
                print(
                    f"  [{cid}] ({tc.get('category')}) {tc.get('input')} "
                    f"| 期望={tc.get('expected')} | {args.target}={top1(tc)} | {other_id}={top1(oc)}"
                )
        if wins and other_id == args.baseline:
            print(f"\n--- 较基线救回案例前 {min(10, len(wins))} 条 ---")
            for cid, tc, oc in wins[:10]:
                print(
                    f"  [{cid}] ({tc.get('category')}) {tc.get('input')} "
                    f"| 期望={tc.get('expected')} | 基线={top1(oc)}"
                )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
