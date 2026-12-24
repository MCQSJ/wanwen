#!/usr/bin/env python3
"""T-157 真机驱动：改写设备上的 files/wanwen/config.json（唯一用户配置）。

release 包里没有调试广播（只 debug 注册），所以真机验证用「改真相源 + 重启应用」
这条路径——它与设置页写配置走的是同一份文件、同一个生成器，只是省掉点屏幕。

子命令：
  show                       打印当前配置
  param <key> <value>        设参数
  reset <key>                恢复默认（删值）
  toggle <id> <on|off>       开关
  model <id> <on|off>        模型
"""

import json
import subprocess
import sys
from pathlib import Path

PKG = "io.github.miscbox.wanwen"
REMOTE = f"/sdcard/Android/data/{PKG}/files/wanwen/config.json"
ADB = "C:/DevKit/Android/Sdk/platform-tools/adb.exe"
LOCAL = Path("E:/Development/wanwen-t157/v/config.json")


def adb(*args: str) -> str:
    # 只补一个变量，别动 PATH：adb.exe 需要它自己的目录才能拉起 server
    import os
    env = dict(os.environ, MSYS_NO_PATHCONV="1")
    r = subprocess.run([ADB, *args], capture_output=True, text=True, env=env)
    if r.returncode != 0:
        raise SystemExit(f"adb {args} failed: {r.stderr.strip()}")
    return r.stdout


def pull() -> dict:
    LOCAL.parent.mkdir(parents=True, exist_ok=True)
    adb("pull", REMOTE, str(LOCAL))
    return json.loads(LOCAL.read_text(encoding="utf-8"))


def push(cfg: dict) -> None:
    LOCAL.write_text(json.dumps(cfg, ensure_ascii=False, indent=2), encoding="utf-8")
    adb("push", str(LOCAL), REMOTE)


def main() -> int:
    cmd = sys.argv[1] if len(sys.argv) > 1 else "show"
    if cmd == "show":
        print(json.dumps(pull(), ensure_ascii=False, indent=2))
        return 0
    cfg = pull()
    if cmd == "param":
        cfg["params"][sys.argv[2]] = {"value": int(sys.argv[3])}
    elif cmd == "reset":
        cfg["params"][sys.argv[2]] = {"value": None}
    elif cmd == "toggle":
        cfg["toggles"][sys.argv[2]] = {"on": sys.argv[3] == "on"}
    elif cmd == "model":
        cfg["models"][sys.argv[2]] = {"on": sys.argv[3] == "on"}
    else:
        raise SystemExit(f"unknown cmd {cmd}")
    push(cfg)
    print(json.dumps(cfg.get("params" if cmd in ("param", "reset") else "toggles" if cmd == "toggle" else "models"),
                     ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
