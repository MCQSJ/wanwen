#!/usr/bin/env python3
"""对比两份 wanwen-benchmark.json 快照，输出 Markdown 涨跌对比表与红线退化告警。

用法：
  python tools/eval/compare_reports.py <baseline.json> <candidate.json> [--strict]
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

LOWER_IS_BETTER = {
    "touch_fpr_pct",
    "correction_fpr_pct",
    "prediction_empty_pct",
}

REDLINE_METRICS = {
    "t9_rail_align_pct": ("==", 100.0),
    "t9_unlock_roundtrip_pct": ("==", 100.0),
    "rerank_grammar_preserve_pct": ("==", 100.0),
    "rerank_demote_pct": ("==", 100.0),
    "rerank_recover_pct": ("==", 100.0),
    "correction_fpr_pct": ("<", 1.0),
    "prediction_symbol_defer_pct": (">=", 100.0),
    "english_pass_pct": ("==", 100.0),
}


def check_redline(key: str, value: float) -> bool:
    rule = REDLINE_METRICS.get(key)
    if not rule:
        return True
    op, target = rule
    if op == "==":
        return abs(value - target) < 1e-9
    if op == "<":
        return value < target
    if op == ">=":
        return value >= target
    return True


def delta_label(key: str, delta: float, lower_better: bool) -> str:
    if abs(delta) < 1e-4:
        return "= 持平"
    improved = delta < 0 if lower_better else delta > 0
    arrow = "↓" if delta < 0 else "↑"
    return f"{arrow} {'改善' if improved else '退化'}"


def main() -> int:
    parser = argparse.ArgumentParser(description="对比两份万文评测 JSON 快照")
    parser.add_argument("baseline", type=Path)
    parser.add_argument("candidate", type=Path)
    parser.add_argument("--strict", action="store_true", help="出现红线退化时返回非 0 退出码")
    args = parser.parse_args()

    base = json.loads(args.baseline.read_text(encoding="utf-8"))
    cand = json.loads(args.candidate.read_text(encoding="utf-8"))

    b_metrics = base.get("metrics", {})
    c_metrics = cand.get("metrics", {})
    keys = sorted(set(b_metrics) | set(c_metrics))

    print(f"# 评测对比：`{args.baseline.name}` → `{args.candidate.name}`")
    print()
    print("| 指标 | 基线 | 新版 | Δ | 趋势 | 红线 |")
    print("|:---|---:|---:|---:|:---:|:---:|")

    regressed = False
    for key in keys:
        bv = float(b_metrics.get(key, 0.0))
        cv = float(c_metrics.get(key, 0.0))
        d = cv - bv
        lower_better = key in LOWER_IS_BETTER
        ok = check_redline(key, cv)
        if not ok:
            regressed = True
        redline = "PASS" if (key in REDLINE_METRICS and ok) else ("FAIL" if key in REDLINE_METRICS else "-")
        print(f"| `{key}` | {bv:.2f} | {cv:.2f} | {d:+.2f} | {delta_label(key, d, lower_better)} | {redline} |")

    b_lat = base.get("latencies_us", {})
    c_lat = cand.get("latencies_us", {})
    lat_keys = sorted(set(b_lat) | set(c_lat))
    if lat_keys:
        print()
        print("## 延迟微基准对比（P95 µs，越小越好）")
        print()
        print("| 链路 | 基线 P95 | 新版 P95 | Δ | 趋势 |")
        print("|:---|---:|---:|---:|:---:|")
        for k in lat_keys:
            bp = float(b_lat.get(k, {}).get("p95", 0.0))
            cp = float(c_lat.get(k, {}).get("p95", 0.0))
            d = cp - bp
            print(f"| `{k}` | {bp:.1f} | {cp:.1f} | {d:+.1f} | {delta_label(k, d, True)} |")

    if args.strict and regressed:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
