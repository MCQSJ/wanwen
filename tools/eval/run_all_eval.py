#!/usr/bin/env python3
"""万文输入法统一测试与量化评测入口（纯标准库，可复用）。

支持三档模式：
  fast : 仅跑并发基准（WanwenBenchmarkSuiteTest）+ 离线评测（WanwenOfflineEvalTest），秒级反馈；
  full : 跑全量 JVM 单元测试 + XML 统计 + 并发基准报告 + 可选基线 Diff；
  avd  : 在 full 基础上检测在线 adb（可选 --boot-avd 启动 wanwen AVD）并调用 run_rime_eval.py 跑真 L1 引擎评测。

用法示例：
  python tools/eval/run_all_eval.py --mode fast
  python tools/eval/run_all_eval.py --mode full --baseline D:/wanwen-gram-work/logs/wanwen-benchmark-baseline.json --strict
  python tools/eval/run_all_eval.py --mode avd --boot-avd --model-dir D:/wanwen-eval-models
"""
from __future__ import annotations

import argparse
import os
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
ANDROID_DIR = REPO_ROOT / "apps" / "android"
TEST_RESULTS_DIR = ANDROID_DIR / "app" / "build" / "test-results" / "testDebugUnitTest"
BENCH_MD = ANDROID_DIR / "app" / "build" / "reports" / "wanwen-benchmark.md"
BENCH_JSON = ANDROID_DIR / "app" / "build" / "reports" / "wanwen-benchmark.json"
DEFAULT_LOG_DIR = Path(r"D:\wanwen-gram-work\logs")
COMPARE_SCRIPT = REPO_ROOT / "tools" / "eval" / "compare_reports.py"
RIME_EVAL_SCRIPT = REPO_ROOT / "tools" / "eval" / "run_rime_eval.py"


def parse_test_xml(results_dir: Path) -> tuple[int, int, int, int, int]:
    suites = tests = failures = errors = skipped = 0
    if not results_dir.is_dir():
        return suites, tests, failures, errors, skipped
    for xml_file in results_dir.glob("TEST-*.xml"):
        root = ET.parse(xml_file).getroot()
        suites += 1
        tests += int(root.attrib.get("tests", 0))
        failures += int(root.attrib.get("failures", 0))
        errors += int(root.attrib.get("errors", 0))
        skipped += int(root.attrib.get("skipped", 0))
    return suites, tests, failures, errors, skipped


def run_gradle(args: list[str], java_home: str, log_file: Path) -> int:
    gradlew = ANDROID_DIR / ("gradlew.bat" if os.name == "nt" else "gradlew")
    cmd = [str(gradlew), *args]
    env = os.environ.copy()
    if java_home:
        env["JAVA_HOME"] = java_home
    log_file.parent.mkdir(parents=True, exist_ok=True)
    print(f"[eval] running: {' '.join(cmd)}", flush=True)
    t0 = time.monotonic()
    with log_file.open("w", encoding="utf-8", errors="replace") as lf:
        proc = subprocess.run(cmd, cwd=ANDROID_DIR, env=env, stdout=lf, stderr=subprocess.STDOUT)
    dt = time.monotonic() - t0
    print(f"[eval] gradle exit={proc.returncode} elapsed={dt:.1f}s log={log_file}", flush=True)
    if proc.returncode != 0:
        tail = log_file.read_text(encoding="utf-8", errors="replace").splitlines()[-40:]
        print("\n".join(tail), file=sys.stderr)
    return proc.returncode


def has_adb_device(adb_path: str) -> bool:
    try:
        out = subprocess.check_output([adb_path, "devices"], text=True, stderr=subprocess.STDOUT, timeout=15)
    except Exception:
        return False
    lines = [ln.strip() for ln in out.splitlines()[1:] if ln.strip()]
    return any(ln.endswith("\tdevice") for ln in lines)


def wait_for_avd(adb_path: str, emulator_path: str, avd_name: str, boot: bool, timeout_s: int = 180) -> bool:
    if has_adb_device(adb_path):
        return True
    if not boot:
        print("[eval] no online adb device (pass --boot-avd to auto-start emulator)", file=sys.stderr)
        return False
    if not Path(emulator_path).is_file():
        print(f"[eval] emulator not found: {emulator_path}", file=sys.stderr)
        return False
    print(f"[eval] starting AVD '{avd_name}' ...", flush=True)
    subprocess.Popen(
        [emulator_path, "-avd", avd_name, "-no-boot-anim"],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        if has_adb_device(adb_path):
            try:
                booted = subprocess.check_output(
                    [adb_path, "shell", "getprop", "sys.boot_completed"],
                    text=True,
                    timeout=10,
                ).strip()
                if booted == "1":
                    print(f"[eval] AVD '{avd_name}' booted.", flush=True)
                    return True
            except Exception:
                pass
        time.sleep(3)
    print(f"[eval] AVD '{avd_name}' boot timeout ({timeout_s}s).", file=sys.stderr)
    return False


def main() -> int:
    parser = argparse.ArgumentParser(description="万文输入法统一测试与量化评测工具")
    parser.add_argument("--mode", choices=["fast", "full", "avd"], default="fast")
    parser.add_argument("--abi", default="arm64-v8a")
    parser.add_argument("--java-home", default=r"C:\DevKit\jdk21" if os.name == "nt" else "")
    parser.add_argument("--baseline", type=Path, default=None, help="基线 wanwen-benchmark.json 路径")
    parser.add_argument("--strict", action="store_true", help="红线退化时返回非 0")
    parser.add_argument("--log-dir", type=Path, default=DEFAULT_LOG_DIR)
    parser.add_argument("--adb", default=r"C:\DevKit\Android\SDK\platform-tools\adb.exe" if os.name == "nt" else "adb")
    parser.add_argument("--emulator", default=r"C:\DevKit\Android\SDK\emulator\emulator.exe" if os.name == "nt" else "emulator")
    parser.add_argument("--avd-name", default="wanwen")
    parser.add_argument("--boot-avd", action="store_true")
    parser.add_argument("--model-dir", type=Path, default=None)
    args = parser.parse_args()

    args.log_dir.mkdir(parents=True, exist_ok=True)
    summary_parts: list[str] = [f"# 万文一键评测汇总（mode={args.mode}）", ""]

    gradle_args = [":app:testDebugUnitTest", f"-PbuildABI={args.abi}", "--console=plain"]
    if args.mode == "fast":
        gradle_args += [
            "--tests", "com.osfans.trime.wanwen.eval.WanwenBenchmarkSuiteTest",
            "--tests", "com.osfans.trime.wanwen.eval.WanwenOfflineEvalTest",
        ]
    log_file = args.log_dir / f"eval-{args.mode}-gradle.log"
    rc = run_gradle(gradle_args, args.java_home, log_file)
    if rc != 0:
        return rc

    suites, tests, failures, errors, skipped = parse_test_xml(TEST_RESULTS_DIR)
    summary_parts.append(
        f"- JVM 单测：**{suites} suites / {tests} tests / {failures} failed / {errors} errors / {skipped} skipped**"
    )
    summary_parts.append("")
    if failures > 0 or errors > 0:
        return 1

    if BENCH_MD.is_file():
        summary_parts.append(BENCH_MD.read_text(encoding="utf-8").strip())
        summary_parts.append("")

    overall_rc = 0
    if args.baseline and args.baseline.is_file() and BENCH_JSON.is_file():
        cmp_cmd = [sys.executable, str(COMPARE_SCRIPT), str(args.baseline), str(BENCH_JSON)]
        if args.strict:
            cmp_cmd.append("--strict")
        cmp_proc = subprocess.run(cmp_cmd, text=True, capture_output=True, encoding="utf-8", errors="replace")
        summary_parts.append(cmp_proc.stdout.strip())
        summary_parts.append("")
        if cmp_proc.returncode != 0:
            overall_rc = cmp_proc.returncode

    if args.mode == "avd":
        if not wait_for_avd(args.adb, args.emulator, args.avd_name, args.boot_avd):
            summary_parts.append("- AVD L1 真引擎评测：未检测到在线设备，已跳过")
            overall_rc = overall_rc or 2
        else:
            rime_cmd = [sys.executable, str(RIME_EVAL_SCRIPT), "--adb", args.adb]
            if args.model_dir:
                rime_cmd += ["--model-dir", str(args.model_dir)]
            print(f"[eval] running AVD L1 RIME eval: {' '.join(rime_cmd)}", flush=True)
            rime_proc = subprocess.run(rime_cmd, cwd=REPO_ROOT)
            summary_parts.append(f"- AVD L1 真引擎评测：exit={rime_proc.returncode}")
            if rime_proc.returncode != 0:
                overall_rc = overall_rc or rime_proc.returncode

    summary_path = args.log_dir / "eval-summary-latest.md"
    summary_text = "\n".join(summary_parts).rstrip() + "\n"
    summary_path.write_text(summary_text, encoding="utf-8")
    print(f"[eval] summary written -> {summary_path}", flush=True)
    return overall_rc


if __name__ == "__main__":
    raise SystemExit(main())
