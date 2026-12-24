#!/usr/bin/env python3
"""T-157 验收脚本：生成的 rime_mint.custom.yaml 与「方案本体」逐项比对。

判据（设计 `docs/设计-配置分层与模型包.md` §4.1）：
  全新安装、不做任何操作时，生成文件里的每个键，取值要么等于方案本体
  `assets/shared/rime_mint.schema.yaml` 的值；本体没有该键时，等于随包基线补丁
  `assets/shared/rime_mint.custom.yaml` 的值。任何一项既不在本体也不在基线里，
  或取值不同 → 判 FAIL（白名单里登记过的**有意偏离**除外）。

用法：
  python t157-verify-defaults.py <生成文件> [--json]
"""

import json
import re
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
ANDROID = REPO / "apps" / "android"
SCHEMA = ANDROID / "app/src/main/assets/shared/rime_mint.schema.yaml"
BASELINE = ANDROID / "app/src/main/assets/shared/rime_mint.custom.yaml"

# 有意偏离（设计 §3.4 与 §3.3 明确写了理由的）
INTENTIONAL = {
    "menu/page_size": "推荐值 9（薄荷 6）；设计 §3.4 有意偏离，设置页已注明",
}


def strip_comment(line: str) -> str:
    out, quote = [], None
    for i, ch in enumerate(line):
        if quote:
            out.append(ch)
            if ch == quote:
                quote = None
            continue
        if ch in "'\"":
            quote = ch
        elif ch == "#" and (i == 0 or line[i - 1] in " \t"):
            break
        out.append(ch)
    return "".join(out)


def flatten(text: str, drop_prefix: str = "") -> dict:
    out, stack = {}, []
    for raw in text.splitlines():
        line = strip_comment(raw)
        if not line.strip():
            continue
        indent = len(line) - len(line.lstrip(" "))
        body = line.strip()
        if body.startswith("- "):
            continue
        m = re.match(r"^(\"[^\"]*\"|'[^']*'|[^:]+):(.*)$", body)
        if not m:
            continue
        key = m.group(1).strip().strip("\"'")
        value = m.group(2).strip()
        while stack and stack[-1][0] >= indent:
            stack.pop()
        if not value:
            stack.append((indent, key))
            continue
        if value[0] in "[{|>" or value in ("null", "~"):
            continue
        path = "/".join([k for _, k in stack] + [key])
        if drop_prefix and path.startswith(drop_prefix):
            path = path[len(drop_prefix):]
        out[path] = value.strip().strip("\"'")
    return out


def segments(text: str) -> dict:
    """只取 `# >>> wanwen:* >>>` 段内的键（段外是别人的内容，不参与比对）"""
    out, owner = {}, None
    for raw in text.splitlines():
        s = raw.strip()
        if s.startswith("# >>> wanwen:"):
            owner = s[len("# >>> "):-len(" >>>")]
            continue
        if s.startswith("# <<< wanwen:"):
            owner = None
            continue
        if owner and ":" in s:
            m = re.match(r"^(\"[^\"]*\"|'[^']*'|[^:]+):\s*(.*)$", s)
            if m:
                out[m.group(1).strip("\"'")] = (m.group(2).strip().strip("\"'"), owner)
    return out


def main() -> int:
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass
    target = Path(sys.argv[1])
    as_json = "--json" in sys.argv
    schema = flatten(SCHEMA.read_text(encoding="utf-8"))
    baseline = flatten(BASELINE.read_text(encoding="utf-8"), drop_prefix="patch/")
    generated = segments(target.read_text(encoding="utf-8"))

    rows, failed = [], 0
    for key, (value, owner) in sorted(generated.items()):
        if key in schema:
            expected, source = schema[key], "SCHEMA"
        elif key in baseline:
            expected, source = baseline[key], "BASELINE"
        else:
            expected, source = None, "ABSENT"
        if key in INTENTIONAL:
            status = "INTENTIONAL"
        elif expected is None:
            status = "FAIL(no-default)"
            failed += 1
        elif expected == value:
            status = "MATCH"
        else:
            status = "FAIL(value)"
            failed += 1
        rows.append(
            {
                "key": key,
                "generated": value,
                "default": expected,
                "source": source,
                "owner": owner,
                "status": status,
                "note": INTENTIONAL.get(key, ""),
            }
        )

    if as_json:
        print(json.dumps({"rows": rows, "failed": failed}, ensure_ascii=False, indent=2))
        return 1 if failed else 0

    width = max(len(r["key"]) for r in rows) if rows else 10
    print(f"{'键'.ljust(width)}  {'生成值':<14}{'本体/基线值':<14}{'来源':<9}判定")
    print("-" * (width + 50))
    for r in rows:
        print(
            f"{r['key'].ljust(width)}  {str(r['generated']):<14}{str(r['default']):<14}"
            f"{r['source']:<9}{r['status']}"
        )
        if r["note"]:
            print(f"{'':<{width}}  ↳ {r['note']}")
    print("-" * (width + 50))
    print(f"共 {len(rows)} 个键，FAIL {failed} 个")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
