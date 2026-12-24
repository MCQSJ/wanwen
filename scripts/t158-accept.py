#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""T-158 验收：配置规范 v2 的机械判据（`docs/设计-配置规范-v2.md` §六 1–5）。

跑法（debug 包已装、模拟器/真机已连）：

    python scripts/t158-accept.py                       # 只验 1–5（不碰模型本体）
    python scripts/t158-accept.py --payload <gram 路径>  # 额外验模型启用 / sha256 拒绝

判据来源：`docs/设计-配置规范-v2.md` §2.2（默认值表）、§2.3（插入项）、§4（生成不变量）、
§六（验收）。每条打印 PASS / FAIL，末尾打印 `FAIL=<n>`，全通过时退出码 0。

脚本只做三件事：调 adb、读设备上的两个文件、比对文本。不碰仓库源码。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import time

# Windows 控制台默认 cp936：不改写就会把中文打成乱码，验收输出就没法贴了
try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:  # noqa: BLE001 - 老 Python 没有 reconfigure 就算了
    pass

ADB = os.environ.get("ADB", "adb")
PKG = os.environ.get("WANWEN_PKG", "io.github.miscbox.wanwen.debug")
ACTION = "io.github.miscbox.wanwen.debug.action.CONFIG"
BASE = f"/sdcard/Android/data/{PKG}/files"
CONFIG = f"{BASE}/wanwen/config.json"
YAML = f"{BASE}/rime/rime_mint.custom.yaml"

# §2.2：我们自己的默认值表（脚本侧独立写一份，故意不读仓库源码——比对的是产物）
EXPECTED_PARAMS = {
    "menu/page_size": "9",
    "codeLengthLimit_processor": "25",
    "translator/spelling_hints": "8",
}
EXPECTED_EMOJI_RESET = "1"

# §2.4：模型参数——模型停用时一行都不许出现
MODEL_KEYS = [
    "grammar/language",
    "grammar/collocation_max_length",
    "grammar/collocation_min_length",
    "grammar/collocation_penalty",
    "grammar/non_collocation_penalty",
    "grammar/weak_collocation_penalty",
    "grammar/rear_penalty",
    "translator/contextual_suggestions",
    "translator/max_homophones",
    "translator/max_homographs",
]

FAIL = 0
SKIP = 0


def check(name: str, ok: bool, detail: str = "") -> None:
    global FAIL
    if ok:
        print(f"PASS {name}")
    else:
        FAIL += 1
        print(f"FAIL {name}  {detail}")


def skip(name: str, why: str) -> None:
    global SKIP
    SKIP += 1
    print(f"SKIP {name}  {why}")


def adb(*args: str, timeout: int = 180) -> str:
    result = subprocess.run(
        [ADB, *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
    )
    return (result.stdout or "") + (result.stderr or "")


def dev_cat(path: str) -> str:
    # adb shell 第一次调用偶发空输出（进程刚起 / shell 还没就绪），重试两次
    for _ in range(3):
        out = adb("shell", "cat", path)
        if out.strip():
            return out
        time.sleep(0.5)
    return out


def cfg_json() -> dict:
    text = dev_cat(CONFIG)
    return json.loads(text)


def yaml_text() -> str:
    return dev_cat(YAML)


def sha(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def log_clear() -> None:
    adb("logcat", "-c")


def last_config_log() -> str:
    """本次操作后接收器的状态行 + 异常首行（栈帧没信息量，不要）。"""
    out = adb("logcat", "-d")
    status, errors = [], []
    for line in out.splitlines():
        if "CONFIG_DEBUG" in line:
            status.append(line)
        elif "ConfigDebugReceiver" in line and ("Exception" in line or "Error" in line):
            errors.append(line)
    return "\n".join((status + errors)[-6:])


def broadcast(**extras: str) -> str:
    args = ["shell", "am", "broadcast", "-a", ACTION]
    for key, value in extras.items():
        if value in ("true", "false"):
            args += ["--ez", key, value]
        else:
            args += ["--es", key, value]
    out = adb(*args)
    time.sleep(0.8)  # 接收器在应用主线程上跑（写文件 + 生成），给它一点时间
    return out


def ensure_app() -> None:
    """清数据 → 起进程 → 等到 pid 出现。动态注册的接收器要求进程先活着。"""
    adb("shell", "pm", "clear", PKG)
    adb("shell", "monkey", "-p", PKG, "-c", "android.intent.category.LAUNCHER", "1")
    for _ in range(40):
        if adb("shell", "pidof", PKG).strip():
            break
        time.sleep(0.5)
    time.sleep(1.5)


def set_param(key: str, value: str) -> str:
    return broadcast(cmd="set", key=key, value=value)


def reset_param(key: str) -> str:
    return broadcast(cmd="reset", key=key)


def set_insert(insert_id: str, on: bool) -> str:
    return broadcast(cmd="insert", id=insert_id, on="true" if on else "false")


def set_model(on: bool) -> str:
    return broadcast(cmd="model", id="wanxiang", on="true" if on else "false")


def verify_model() -> str:
    return broadcast(cmd="verify", id="wanxiang")


def section(title: str) -> None:
    print(f"\n--- {title} ---")


def param_line(yaml_body: str, key: str):
    match = re.search(rf'^\s*"{re.escape(key)}":\s*(\S+)\s*$', yaml_body, re.MULTILINE)
    return match.group(1) if match else None


def run_clean_install() -> None:
    section("① 全新安装：生成的 yaml 与 §2.2 表逐项一致")
    ensure_app()
    broadcast(cmd="regen")
    body = yaml_text()
    cfg = cfg_json()

    check("config.json version=2", cfg.get("version") == 2, str(cfg.get("version")))
    check("全新安装 params 为空（只存偏离项）", cfg.get("params") == {}, str(cfg.get("params")))
    check("全新安装 inserts 为空（含默认开的表情项不落盘）", cfg.get("inserts") == {}, str(cfg.get("inserts")))

    for key, want in EXPECTED_PARAMS.items():
        got = param_line(body, key)
        check(f"params {key} = {want}", got == want, f"实际 {got!r}")

    for key in MODEL_KEYS:
        check(f"模型停用时没有 {key}", key not in body, "出现了模型参数")

    check("base 段存在且钉住词库入口", '"translator/dictionary": rime_mint' in body)
    check("没有任何 insert 段（默认态不写段）", "wanwen:insert:" not in body)
    check("emoji 默认开 → 不写覆盖值", '"switches/@1/reset"' not in body)
    print("--- 生成文件全文 ---")
    print(body.rstrip())
    print("--- config.json 全文 ---")
    print(dev_cat(CONFIG).rstrip())


def run_idempotent() -> None:
    section("⑤ 生成两次 sha256 相同（幂等）")
    first_yaml, first_cfg = yaml_text(), dev_cat(CONFIG)
    broadcast(cmd="regen")
    second_yaml, second_cfg = yaml_text(), dev_cat(CONFIG)
    check("custom.yaml 两次生成字节级一致", sha(first_yaml) == sha(second_yaml), sha(second_yaml))
    check("config.json 两次生成字节级一致", sha(first_cfg) == sha(second_cfg))
    print(f"sha256(custom.yaml)={sha(second_yaml)}  size={len(second_yaml.encode('utf-8'))}")


def run_params() -> None:
    section("② params 改值生效 / reset 回到 §2.2 的值")
    set_param("menu/page_size", "12")
    body = yaml_text()
    check("改 menu/page_size=12 → 生成物里是 12", param_line(body, "menu/page_size") == "12")
    check("改值后 config.json 记下偏离项", cfg_json().get("params", {}).get("menu/page_size") == 12)

    reset_param("menu/page_size")
    body = yaml_text()
    check("reset → 回到我们的默认值 9", param_line(body, "menu/page_size") == "9", param_line(body, "menu/page_size"))
    check("reset 后 config.json 里不再有该键", "menu/page_size" not in cfg_json().get("params", {}))

    set_param("codeLengthLimit_processor", "100")
    check("改 codeLengthLimit=100 生效", param_line(yaml_text(), "codeLengthLimit_processor") == "100")
    reset_param("codeLengthLimit_processor")
    check("reset → 回到 25", param_line(yaml_text(), "codeLengthLimit_processor") == "25")

    log_clear()
    set_param("menu/page_size", "21")
    check("越界值被拒（21 超出 1–20）", "failed" in last_config_log(), last_config_log())
    check("被拒后生成物仍是 9", param_line(yaml_text(), "menu/page_size") == "9")


def run_inserts() -> None:
    section("③ inserts：开 → 段出现，关 → 段消失，零残留行")

    set_insert("fuzzy_pinyin", True)
    body = yaml_text()
    check("模糊拼音开 → 有 insert:fuzzy_pinyin 段", "wanwen:insert:fuzzy_pinyin" in body)
    check("模糊拼音段有 6 条 derive", body.count('"speller/algebra/@before') == 6, str(body.count("speller/algebra")))
    check("模糊拼音段带 switches 项", "switches/@next/name: fuzzy" in body)
    set_insert("fuzzy_pinyin", False)
    body = yaml_text()
    check("模糊拼音关 → 段消失", "wanwen:insert:fuzzy_pinyin" not in body)
    check("模糊拼音关 → 零残留行", "speller/algebra/@before" not in body and "switches/@next/name" not in body)

    set_insert("transcription_cc", True)
    body = yaml_text()
    check("简繁转换开 → 段出现", "wanwen:insert:transcription_cc" in body)
    check("简繁转换 → switches/@4/reset: 1", '"switches/@4/reset": 1' in body, body)
    set_insert("transcription_cc", False)
    check("简繁转换关 → 段与覆盖值都消失", "wanwen:insert:transcription_cc" not in yaml_text())

    set_insert("emoji_suggestion", False)
    body = yaml_text()
    check("表情关（默认开）→ 写覆盖值 switches/@1/reset: 0", '"switches/@1/reset": 0' in body, body)
    check("关闭态落进 config.json", cfg_json().get("inserts", {}).get("emoji_suggestion") is False)
    set_insert("emoji_suggestion", True)
    body = yaml_text()
    check("表情开 → 覆盖值消失、config 归一", '"switches/@1/reset"' not in body and cfg_json().get("inserts") == {})

    log_clear()
    # 联想是纯客户端开关（PredictionEngine）：开关怎么切都不许往方案里写一行，
    # 也不许因为「没有 predict.db」拒绝启用（插件已下线，那个文件不再是前置条件）。
    for want in (True, False, True):
        set_insert("predict", want)
        check(f"联想={'开' if want else '关'} → 配置成功（无前置条件）", "failed" not in last_config_log(),
              last_config_log())
        body = yaml_text()
        check(f"联想={'开' if want else '关'} → 方案里零残留",
              "wanwen:insert:predict" not in body and "predict_translator" not in body
              and "predictor" not in body and "prediction" not in body, body)


def device_byte(path: str, offset: int) -> str:
    # 整条管道必须作为**一个**参数交给 adb shell：多参数时 adb 只把第一个当命令，
    # 其余变成 $1/$2，管道就断了（踩过：返回空、于是「改坏字节」根本没写进去）。
    out = adb("shell", f"dd if={path} bs=1 skip={offset} count=1 2>/dev/null | od -An -tx1")
    return out.split()[0] if out.split() else ""


def write_byte(path: str, offset: int, hex_value: str) -> None:
    adb("shell", f"printf '\\x{hex_value}' | dd of={path} bs=1 seek={offset} count=1 conv=notrunc 2>/dev/null")


def run_model(payload: str) -> None:
    section("④ 模型：启用前置校验 + sha256 拒绝")
    target = f"{BASE}/rime/wanxiang-lts-zh-hans.gram"

    log_clear()
    set_model(True)
    body = yaml_text()
    check("没有本体 → 拒绝启用", "failed" in last_config_log(), last_config_log())
    check("拒绝启用 → 不写段", "wanwen:insert:model:wanxiang" not in body and "max_homophones" not in body)

    print(f"push {payload} → {target}（418 MB，等一会儿）")
    out = adb("push", payload, target, timeout=1800)
    print(out.strip().splitlines()[-1] if out.strip() else "")
    check("本体已就位", "1 file pushed" in out or "skipped" in out, out[-200:])

    verify = verify_model()
    check("verify 通过（size + sha256）", "ok" in last_config_log() or "verify ok" in verify, last_config_log())

    set_model(True)
    body = yaml_text()
    check("启用 → insert:model:wanxiang 段出现", "wanwen:insert:model:wanxiang" in body)
    missing = [k for k in MODEL_KEYS if f'"{k}"' not in body and f"  {k}:" not in body]
    check("模型包 10 条参数逐条落进段里", not missing, str(missing))
    check("段里 max_homophones = 5", re.search(r"translator/max_homophones:\s*5", body) is not None)
    check("段里 collocation_max_length = 7", re.search(r"grammar/collocation_max_length:\s*7", body) is not None)
    check("段里 contextual_suggestions: false", "translator/contextual_suggestions: false" in body)
    print("--- 启用模型后的段 ---")
    print(body.rstrip())

    set_model(False)
    body = yaml_text()
    check("停用 → 段消失、10 条参数零残留", "wanwen:insert:model:wanxiang" not in body and not any(k in body for k in MODEL_KEYS))

    # 故意改坏一个字节：sha256 必须拦住
    offset = 1024
    original = device_byte(target, offset)
    changed = "00" if original.lower().strip() != "00" else "01"
    print(f"改坏第 {offset} 字节：{original} → {changed}")
    write_byte(target, offset, changed)
    after = device_byte(target, offset)
    check("字节确实被改坏", after.strip().lower() == changed, f"实际 {after.strip()}")

    log_clear()
    set_model(True)
    body = yaml_text()
    log = last_config_log()
    check("sha256 不符 → 拒绝启用", "failed" in log, log)
    check("拒绝原因写明 sha256", "sha256" in log, log)
    check("拒绝启用 → 不写段", "wanwen:insert:model:wanxiang" not in body)
    print("--- 拒绝报错原文 ---")
    print(log)

    write_byte(target, offset, original.strip())
    check("改回原字节", device_byte(target, offset).strip().lower() == original.strip().lower())
    set_model(True)
    check("恢复后可以启用", "wanwen:insert:model:wanxiang" in yaml_text())
    set_model(False)


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--payload", default="", help=".gram 本体路径（给了才跑模型那一段）")
    args = parser.parse_args(argv)

    print(f"device={ADB} package={PKG}")
    run_clean_install()
    run_idempotent()
    run_params()
    run_inserts()
    if args.payload:
        run_model(args.payload)
    else:
        skip("④ 模型 sha256 拒绝", "没给 --payload")

    print(f"\nFAIL={FAIL}  SKIP={SKIP}")
    return 0 if FAIL == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
