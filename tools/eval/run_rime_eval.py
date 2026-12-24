#!/usr/bin/env python3
"""R1+R2 · L2 真 RIME 引擎端到端评测（x86_64 AVD androidTest 离线基准）。

红线：只测试**词级（Word-level）模型**，不再使用 bgc 字级模型：
  - zh-hans-t-essay-bgw.gram（官方词级八股文，206,396,460 B）
  - wanxiang-lts-zh-hans.gram（万象词级大模型，418,078,764 B，如本地有）

变体（真实 librime_jni + assets/shared/rime_mint.schema.yaml + rime_mint.dict.yaml）：
  none_50_opt          codeLengthLimit=50 + 无模型 + correction=true + P2 优化
  wanxiang_4p          codeLengthLimit=50 + 万象旧 4 参数基线 + correction=true
  wanxiang_9p_opt      codeLengthLimit=50 + 万象官方 9 项参数 + correction=true + P2 优化

用法（仓库根目录）：
  python3 tools/eval/run_rime_eval.py --adb adb       --model-dir ../wanwen-eval-models       --report docs/评测/rime-l2-alpha67-perf-and-params.md       --raw-out ../rime-l2-alpha67-result.json
"""
from __future__ import annotations

import argparse
import glob
import json
import math
import os
import subprocess
import sys
import tempfile
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PKG = "io.github.miscbox.wanwen.debug"
RUNNER = "com.osfans.trime.wanwen.eval.RimeL2Instrumentation"
CATEGORY_ORDER = ["daily_long", "typo_correct", "phrase_abbrev", "tech_proper", "t9_digits"]
CATEGORY_LABEL = {
    "daily_long": "日常口语长句",
    "typo_correct": "相邻键手滑纠错",
    "phrase_abbrev": "高频短语与简拼",
    "tech_proper": "科技 / 互联网 / 专有名词",
    "t9_digits": "九键数字串",
}
MODELS = [
    ("zh-hans-t-essay-bgw.gram", "bgw 词级八股文"),
    ("wanxiang-lts-zh-hans.gram", "万象词级大模型"),
    ("wanwen-lite-zh-hans.gram", "万文 CPU lite"),
    ("wanwen-balanced-zh-hans.gram", "万文 CPU balanced"),
    ("wanwen-plus-zh-hans.gram", "万文 CPU plus"),
    ("wanwen-llm-lite-zh-hans.gram", "万文 LLM lite"),
    ("wanwen-llm-balanced-zh-hans.gram", "万文 LLM balanced"),
    ("wanwen-llm-plus-zh-hans.gram", "万文 LLM plus"),
]
DEFAULT_REPORT = "docs/评测/rime-l2-alpha67-perf-and-params.md"
# alpha66 同 AVD 报告读数为参考（环境运行态可能漂移，只作变化方向说明）
ALPHA66_BASELINE = {
    "none_50_opt": ("none_50_corr_on", 3.363, 32.352),
    "wanxiang_4p": ("wanxiang_50_corr_on", 5.559, 53.611),
    "wanxiang_9p_opt": ("wanxiang_50_corr_on", 5.559, 53.611),
}


def run(cmd, timeout=None, check=True, capture=True, quiet=False):
    print("+", " ".join(str(c) for c in cmd), flush=True)
    p = subprocess.run(cmd, text=True, encoding="utf-8", errors="replace", capture_output=capture, timeout=timeout)
    if p.stdout and not quiet:
        sys.stdout.write(p.stdout)
        sys.stdout.flush()
    if p.stderr and not quiet:
        sys.stderr.write(p.stderr)
        sys.stderr.flush()
    if check and p.returncode != 0:
        raise SystemExit(f"command failed ({p.returncode}): {cmd}")
    return p


def norm(s: str) -> str:
    return "".join((s or "").split())


def topk(case: dict, k: int) -> list[str]:
    return list(case.get("top5") or [])[:k]


def is_hit(case: dict, k: int) -> bool:
    exp = norm(case.get("expected", ""))
    return any(norm(x) == exp for x in topk(case, k))


def pct(num: int, den: int) -> str:
    if den <= 0:
        return "—"
    return f"{num}/{den} ({num * 100.0 / den:.1f}%)"


def rate(num: int, den: int) -> float:
    return 0.0 if den <= 0 else num * 100.0 / den


def percentile(values: list[float], q: float) -> float:
    if not values:
        return 0.0
    v = sorted(values)
    idx = max(0, min(len(v) - 1, math.ceil(q * len(v)) - 1))
    return v[idx]


def fmt_ms(v: float) -> str:
    return f"{v:.3f}"


def md_escape(s) -> str:
    return str(s).replace("|", "\\|").replace("\n", " ")


def by_cat(cases: list[dict], cat: str) -> list[dict]:
    return [c for c in cases if c.get("category") == cat]


def hit_counts(cases: list[dict]) -> tuple[int, int, int]:
    n = len(cases)
    return n, sum(1 for c in cases if is_hit(c, 1)), sum(1 for c in cases if is_hit(c, 3))


def comparison_lines(a: dict, b: dict, corpus: list[dict]) -> list[str]:
    """Return markdown comparison table a -> b for overall + each category."""
    ca = {c["id"]: c for c in a.get("cases", [])}
    cb = {c["id"]: c for c in b.get("cases", [])}
    ids = [r["id"] for r in corpus]
    rows = [("总计", ids)]
    for cat in CATEGORY_ORDER:
        rows.append((f"{CATEGORY_LABEL[cat]} (`{cat}`)", [r["id"] for r in corpus if r["category"] == cat]))
    lines = [
        f"| 分类 | `{a['id']}` Top-1 | `{b['id']}` Top-1 | Δ Top-1 | `{a['id']}` Top-3 | `{b['id']}` Top-3 | Δ Top-3 |",
        "|:---|:---:|---:|---:|:---:|:---:|---:|",
    ]
    for label, sub in rows:
        aa = [ca[i] for i in sub if i in ca]
        bb = [cb[i] for i in sub if i in cb]
        na, a1, a3 = hit_counts(aa)
        nb, b1, b3 = hit_counts(bb)
        d1 = rate(b1, nb) - rate(a1, na)
        d3 = rate(b3, nb) - rate(a3, na)
        lines.append(
            f"| {label} | {pct(a1, na)} | {pct(b1, nb)} | {d1:+.1f}pp | {pct(a3, na)} | {pct(b3, nb)} | {d3:+.1f}pp |"
        )
    return lines


def render_report(result: dict, corpus: list[dict], model_log: list[str] | None = None, badcase_variant: str = "none_50_opt") -> str:
    variants = result.get("variants", [])
    by_id = {v["id"]: v for v in variants}
    corpus_by_id = {r["id"]: r for r in corpus}
    cat_counts = Counter(r["category"] for r in corpus)
    L: list[str] = []
    L.append("# 万文 · L2 真 RIME 引擎端到端评测（alpha67 · P2 性能 + 万象 9 参数）")
    L.append("")
    L.append("> 生成方式：`tools/eval/run_rime_eval.py` → `RimeL2Instrumentation`（framework Instrumentation，x86_64 AVD）→ 真实 `librime_jni`。")
    L.append("> 引擎配置：`assets/shared/rime_mint.schema.yaml` + `rime_mint.dict.yaml`；**R2 红线：无任何 `bgc` 字级模型，只测万象词级模型**。")
    L.append("> 语料：`tools/eval/corpus_zh_300.jsonl`（300 条，5 类）；每条前 `clearRimeComposition` + `ascii_mode=false`，只取 Top-5 不提交。")
    L.append("> 逐变体重新生成 `rime_mint.custom.yaml` 并通过 `ConfigEngine` / `ConfigStore` 真实落盘，`Rime.startupRime` 重新部署后测。")
    L.append("")
    L.append("## 1. 评测口径")
    L.append("")
    L.append("- **Top-1 / Top-3 命中**：`expected` 与候选去空白后完全相等 / 出现在前 3 候选。")
    L.append("- **单键 P50/P95**：逐键 `processRimeKey` 的 `System.nanoTime` 差值，最近秩法（ceil），单位 ms；`caseMs` 另含取候选一次。")
    L.append("- **部署/加载耗时**：重新 `Rime.startupRime` 到 `selectRimeSchema` 探针 `nihao→你好` 就绪的墙钟毫秒，包含模型 mmap/加载与部署（非单次按键延迟）。")
    L.append("- **T9**：九键数字串先用项目 `T9Pinyin.decode` 还原拼音再送入真实引擎。")
    L.append("")
    L.append("## 2. 语料分布")
    L.append("")
    L.append("| 分类 | 条数 | 说明 |")
    L.append("|:---|---:|:---|")
    for cat in CATEGORY_ORDER:
        L.append(f"| `{cat}` | {cat_counts.get(cat, 0)} | {CATEGORY_LABEL[cat]} |")
    L.append(f"| **合计** | **{len(corpus)}** | — |")
    L.append("")

    L.append("## 3. 总览（codeLengthLimit=50 为主）")
    L.append("")
    L.append("| 变体 | 模型文件 | 码长 | 纠错 | Top-1 | Top-3 | 部署/模型加载 ms |")
    L.append("|:---|:---|---:|:---:|:---:|:---:|---:|")
    for v in variants:
        n, h1, h3 = hit_counts(v.get("cases", []))
        model = v.get("grammar") or "无模型"
        L.append(
            f"| `{v['id']}` | {model} | {v.get('codeLengthLimit', '—')} | {'开' if v.get('correction') else '关'} | {pct(h1, n)} | {pct(h3, n)} | {v.get('deployMs', 0)} |"
        )
    L.append("")

    L.append("## 3.1 核心结果并排：命中率 + 单键 P50 / P95")
    L.append("")
    L.append("| 变体 | Top-1 | Top-3 | 单键 P50 (ms) | 单键 P95 (ms) | 较 alpha66 基线 ΔP50 / ΔP95 (ms) |")
    L.append("|:---|:---:|:---:|---:|---:|:---|")
    for v in variants:
        n, h1, h3 = hit_counts(v.get("cases", []))
        key_ms = [x for c in v.get("cases", []) for x in (c.get("keyMs") or []) if isinstance(x, (int, float))]
        p50, p95 = percentile(key_ms, .50), percentile(key_ms, .95)
        base = ALPHA66_BASELINE.get(v["id"])
        delta = "—"
        if base:
            delta = f"`{base[0]}`: {p50 - base[1]:+.3f} / {p95 - base[2]:+.3f}"
        L.append(f"| `{v['id']}` | {pct(h1, n)} | {pct(h3, n)} | {fmt_ms(p50)} | {fmt_ms(p95)} | {delta} |")
    L.append("")
    L.append("> 单键 P50/P95 只测 `librime_jni` 的 `processRimeKey` 引擎耗时（不含服务层队列合并）；alpha66 基线取自 `docs/评测/rime-l2-alpha66-word-model.md`，不同轮 AVD 负载会造成波动，以同轮三组互相对照为主。")
    L.append("")

    L.append("## 4. 三组对照 · 万象旧 4 参数 → 官方 9 项参数（Top-1 / Top-3）")
    L.append("")
    if "wanxiang_4p" in by_id and "wanxiang_9p_opt" in by_id:
        L += comparison_lines(by_id["wanxiang_4p"], by_id["wanxiang_9p_opt"], corpus)
        L.append("")
        L.append("- 说明：`wanxiang_4p` 是 alpha66 的旧参数（max_length=5、min_length=2、contextual_suggestions=false），`wanxiang_9p_opt` 是 `model.json` 官方 9 项；两组同一引擎、同一语料。")
    else:
        L.append("（缺少 `wanxiang_4p` 或 `wanxiang_9p_opt` 变体）")
    L.append("")

    L.append("## 5. 无模型基线（P2 优化后）→ 万象对照")
    L.append("")
    baseline = by_id.get("none_50_opt")
    if baseline:
        for mv in [v for v in variants if v["id"] != "none_50_opt"]:
            L.append(f"### `{baseline['id']}` → `{mv['id']}`（{mv.get('modelFile')}）")
            L.append("")
            L += comparison_lines(baseline, mv, corpus)
            L.append("")
    else:
        L.append("（缺少基线 `none_50_opt`）")
    L.append("")

    L.append("## 6. 全变体 · 分分类 Top-1 / Top-3")
    L.append("")
    header = "| 分类 | " + " | ".join(f"`{v['id']}`" for v in variants) + " |"
    L.append(header)
    L.append("|:---|" + "|".join([":---:"] * len(variants)) + "|")
    for cat in CATEGORY_ORDER:
        cells = []
        for v in variants:
            cs = by_cat(v.get("cases", []), cat)
            n, h1, h3 = hit_counts(cs)
            cells.append(f"{pct(h1, n)} / {pct(h3, n)}")
        L.append(f"| {CATEGORY_LABEL[cat]} (`{cat}`) | " + " | ".join(cells) + " |")
    L.append("")

    L.append("## 7. 单键耗时与部署/模型加载耗时")
    L.append("")
    L.append("| 变体 | 按键样本 | 单键 P50 (ms) | 单键 P95 (ms) | 每案例 P50 | 每案例 P95 | 部署/加载 ms |")
    L.append("|:---|---:|---:|---:|---:|---:|---:|")
    for v in variants:
        cases = v.get("cases", [])
        key_ms = [x for c in cases for x in (c.get("keyMs") or []) if isinstance(x, (int, float))]
        case_ms = [c.get("caseMs", 0.0) for c in cases if isinstance(c.get("caseMs"), (int, float))]
        L.append(
            f"| `{v['id']}` | {len(key_ms)} | {fmt_ms(percentile(key_ms, .50))} | {fmt_ms(percentile(key_ms, .95))} | {fmt_ms(percentile(case_ms, .50))} | {fmt_ms(percentile(case_ms, .95))} | {v.get('deployMs', 0)} |"
        )
    L.append("")
    L.append("> 计时是同一台 x86_64 AVD 的确定性相对读数；模型部署/加载耗时不是打字延迟。")
    L.append("")

    L.append("## 8. 模型文件与加载核对")
    L.append("")
    models = result.get("models", [])
    if models:
        L.append("| 模型文件 | 类型 | 可用 | 字节 |")
        L.append("|:---|:---:|:---:|---:|")
        for m in models:
            L.append(f"| `{m.get('file')}` | {m.get('kind')} | {'是' if m.get('available') else '否'} | {m.get('bytes')} |")
        L.append("")
    L.append("| 变体 | grammar/language | 模型文件 | 部署/加载 ms |")
    L.append("|:---|:---|:---|---:|")
    for v in variants:
        L.append(f"| `{v['id']}` | `{v.get('grammar')}` | `{v.get('modelFile')}` | {v.get('deployMs', 0)} |")
    L.append("")
    if model_log:
        L.append("logcat 实测加载/语法日志（摘录）：")
        L.append("")
        L.append("```text")
        for line in model_log[:30]:
            L.append(line)
        L.append("```")
    else:
        L.append("logcat 未捕获模型加载日志（运行脚本会附带 `adb logcat -d` 过滤结果；见本轮回执）。")
    L.append("")
    if result.get("errors"):
        L.append("执行器记录的错误：")
        L.append("")
        for e in result["errors"]:
            L.append(f"- {e}")
        L.append("")
    L.append("## 9. Top 20 Badcase")
    L.append("")
    target = by_id.get(badcase_variant) or by_id.get("none_50_opt") or (variants[0] if variants else None)
    if target:
        bad = [c for c in target.get("cases", []) if not is_hit(c, 1)]
        by_cat_bad = {
            cat: sorted([c for c in bad if c.get("category") == cat], key=lambda c: c.get("id", ""))
            for cat in CATEGORY_ORDER
        }
        take = []
        while len(take) < 20 and any(by_cat_bad.values()):
            for cat in CATEGORY_ORDER:
                if by_cat_bad[cat] and len(take) < 20:
                    take.append(by_cat_bad[cat].pop(0))
        n_all, h1, h3 = hit_counts(target.get("cases", []))
        L.append(f"来源变体：`{target['id']}`；Top-1 未命中 **{len(bad)} / {n_all}** 条，按 5 类轮取前 20 条（类内按 id）：")
        L.append("")
        L.append("| # | id | 分类 | 输入 | 期望 | 实际 Top-3 |")
        L.append("|---:|:---|:---|:---|:---|:---|")
        for i, c in enumerate(take, 1):
            top = " / ".join(md_escape(x) for x in topk(c, 3)) or "（空）"
            L.append(f"| {i} | `{c.get('id')}` | `{c.get('category')}` | `{md_escape(c.get('input'))}` | {md_escape(c.get('expected'))} | {top} |")
        if not take:
            L.append("| — | — | — | — | — | 无未命中 |")
    else:
        L.append("（无可用变体）")
    L.append("")
    L.append("## 10. 一键复跑（x86_64 AVD）")
    L.append("")
    L.append("```bash")
    L.append("# 1) 构建 debug + androidTest（x86_64）并启动 AVD")
    L.append("cmd //c gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest --console=plain -PbuildABI=x86_64 --no-daemon")
    L.append("# 2) 万象词级模型放同目录（不放 assets、不进 APK）：")
    L.append("#    wanxiang-lts-zh-hans.gram")
    L.append("python3 tools/eval/run_rime_eval.py --adb adb \\")
    L.append("  --model-dir ../wanwen-eval-models \\")
    L.append("  --report docs/评测/rime-l2-alpha67-perf-and-params.md \\")
    L.append("  --raw-out ../rime-l2-alpha67-result.json")
    L.append("```")
    L.append("")
    return "\n".join(L)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--adb", default=os.environ.get("ADB", "adb"))
    ap.add_argument("--serial", default=None)
    ap.add_argument("--apk", default=None, help="debug APK（缺省自动取最新 *x86_64-debug.apk）")
    ap.add_argument("--test-apk", default=None, help="androidTest APK（缺省自动取最新 *androidTest.apk）")
    ap.add_argument("--corpus", default=str(ROOT / "tools/eval/corpus_zh_300.jsonl"))
    ap.add_argument("--model-dir", default=str(ROOT.parent / "wanwen-eval-models"))
    ap.add_argument("--report", default=str(ROOT / DEFAULT_REPORT))
    ap.add_argument("--raw-out", default=None, help="拉回的原始 JSON 路径")
    ap.add_argument("--model-log", default=None, help="可选：已有 logcat 文本，用于报告中的加载日志")
    ap.add_argument("--render-only", default=None, help="不跑设备，直接把已有 rime-l2-result.json 渲染成报告")
    ap.add_argument("--badcase-variant", default="none_50_opt")
    args = ap.parse_args()

    corpus = [json.loads(x) for x in Path(args.corpus).read_text(encoding="utf-8").splitlines() if x.strip()]
    if len(corpus) != 300:
        raise SystemExit(f"语料应为 300 条，实际 {len(corpus)}")

    model_log: list[str] = []
    if args.render_only:
        result = json.loads(Path(args.render_only).read_text(encoding="utf-8"))
        if args.model_log:
            raw = Path(args.model_log).read_text(encoding="utf-8", errors="replace")
            model_log = [l for l in raw.splitlines() if any(k in l for k in ("use grammar", "loading gram db", "zh-hans-t-essay-bgw", "wanxiang-lts-zh-hans", "wanwen-", "grammar"))][:30]
    else:
        def latest(pattern):
            cands = sorted(glob.glob(pattern), key=lambda p: os.path.getmtime(p), reverse=True)
            return cands[0] if cands else None

        apk = args.apk or latest(str(ROOT / "apps/android/app/build/outputs/apk/debug/*x86_64-debug.apk"))
        test_apk = args.test_apk or latest(str(ROOT / "apps/android/app/build/outputs/apk/androidTest/debug/*androidTest.apk"))
        if not apk or not test_apk:
            raise SystemExit(f"找不到 APK：apk={apk} test_apk={test_apk}")

        def adb(*a, **kw):
            cmd = [args.adb] + (["-s", args.serial] if args.serial else []) + list(a)
            return run(cmd, **kw)

        adb("install", "-r", apk, timeout=300)
        adb("install", "-r", test_apk, timeout=300)
        adb("shell", "pm", "clear", PKG)
        remote_dir = f"/sdcard/Android/data/{PKG}/files"
        adb("shell", "mkdir", "-p", remote_dir + "/models")
        # adb shell 建的目录属主是 shell；给 app 打开目录权限，否则 app 的 File.isFile 看不到模型
        adb("shell", "chmod", "0777", remote_dir + "/models", check=False)
        adb("push", str(Path(args.corpus).resolve()), f"{remote_dir}/corpus_zh_300.jsonl")
        for fname, label in MODELS:
            src = Path(args.model_dir) / fname
            if src.is_file():
                print(f"model: {label} {src} ({src.stat().st_size} B)", flush=True)
                adb("push", str(src.resolve()), f"{remote_dir}/models/{fname}", timeout=900)
            else:
                print(f"WARNING: missing model {src}", flush=True)

        adb("logcat", "-c", check=False)
        p = adb("shell", "am", "instrument", "-w", "-r", f"{PKG}.test/{RUNNER}", timeout=3600, check=False)
        raw_path = args.raw_out or str(Path(tempfile.gettempdir()) / "rime-l2-alpha66-result.json")
        Path(raw_path).parent.mkdir(parents=True, exist_ok=True)
        adb("pull", f"{remote_dir}/rime-l2-result.json", raw_path, check=False)
        if not Path(raw_path).is_file():
            raise SystemExit(f"instrumentation 未产出结果文件（exit={p.returncode}）：{raw_path}")
        result = json.loads(Path(raw_path).read_text(encoding="utf-8"))
        if p.returncode != 0 and not result.get("variants"):
            raise SystemExit(f"instrumentation failed exit={p.returncode}")
        try:
            logp = adb("logcat", "-d", check=False, timeout=60, quiet=True)
            model_log = [
                l for l in (logp.stdout or "").splitlines()
                if any(k in l for k in ("use grammar", "loading gram db", "zh-hans-t-essay-bgw", "wanxiang-lts-zh-hans"))
            ][:30]
            if args.raw_out:
                log_path = Path(raw_path).with_suffix(".logcat.txt")
                log_path.write_text("\n".join(model_log) + "\n", encoding="utf-8")
        except Exception as exc:
            print("logcat filter skipped:", exc, flush=True)

    md = render_report(result, corpus, model_log=model_log, badcase_variant=args.badcase_variant)
    out = Path(args.report)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(md, encoding="utf-8")
    print("report ->", out, flush=True)
    for v in result.get("variants", []):
        cases = v.get("cases", [])
        n, h1, h3 = hit_counts(cases)
        print(f"  {v['id']}: Top1 {h1}/{n} ({rate(h1,n):.1f}%) Top3 {h3}/{n} ({rate(h3,n):.1f}%) deployMs={v.get('deployMs')}")
    if result.get("errors"):
        print("ERRORS:", result["errors"])


if __name__ == "__main__":
    main()
