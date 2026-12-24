"""把万文配色与键高直接写进 trime.yaml 的 default 方案（只动 default 块，不碰其他方案）。"""
import re, pathlib, sys

p = pathlib.Path("app/src/main/assets/shared/trime.yaml")
src = p.read_text(encoding="utf-8")
lines = src.split("\n")

# 1) 定位 preset_color_schemes: 之后的第一个 "  default:" 块
start = None
for i, ln in enumerate(lines):
    if ln.rstrip() == "preset_color_schemes:":
        for j in range(i + 1, len(lines)):
            if lines[j].rstrip() == "  default:":
                start = j
                break
        break
if start is None:
    print("ERR: 找不到 default 方案块"); sys.exit(1)
end = len(lines)
for j in range(start + 1, len(lines)):
    # 下一个同级方案（两空格缩进的 xxx:）
    if re.match(r"^  [a-zA-Z0-9_]+:\s*$", lines[j]):
        end = j
        break

COLORS = {
    "back_color": "0xf2f3f5",
    "keyboard_back_color": "0xf2f3f5",
    "key_back_color": "0xffffff",
    "key_text_color": "0x16181d",
    "key_symbol_color": "0x6b7280",
    "border_color": "0xe5e7ea",
    "candidate_separator_color": "0xe5e7ea",
    "hilited_key_back_color": "0xe8f8f2",
    "hilited_key_text_color": "0x16181d",
    "hilited_key_symbol_color": "0x12705b",
    "on_key_back_color": "0x2fbf9a",
    "on_key_text_color": "0x16181d",
    "hilited_on_key_back_color": "0x22a382",
    "hilited_on_key_text_color": "0x16181d",
    "off_key_back_color": "0xe5e7ea",
    "off_key_text_color": "0x9aa3ab",
    "hilited_off_key_back_color": "0xd8dbe0",
    "hilited_off_key_text_color": "0x6b7280",
    "text_back_color": "0xffffff",
    "text_color": "0x5a6169",
    "hilited_text_color": "0x12705b",
    "candidate_text_color": "0x3a4149",
    "comment_text_color": "0x8b939b",
    "hilited_candidate_back_color": "0x2fbf9a",
    "hilited_candidate_text_color": "0x16181d",
    "hilited_comment_text_color": "0x16181d",
    "hilited_back_color": "0xe8f8f2",
    "preview_back_color": "0x2fbf9a",
    "preview_text_color": "0x16181d",
    "label_color": "0x16181d",
}

changed, missing = 0, []
for k, v in COLORS.items():
    hit = False
    for i in range(start + 1, end):
        m = re.match(r"^    (#?)" + re.escape(k) + r":\s*(\S+)(.*)$", lines[i])
        if m:
            lines[i] = f"    {k}: {v}{m.group(3)}"
            changed += 1; hit = True; break
    if not hit:
        missing.append(k)

# 名称改「万文」
for i in range(start + 1, end):
    if re.match(r"^    name:", lines[i]):
        lines[i] = "    name: 万文"; break

out = "\n".join(lines)

# 2) style.key_height: 44 -> 49
out, n = re.subn(r"^(  key_height:\s*)44(\s*#.*)?$", r"\g<1>49\g<2>", out, count=1, flags=re.M)

p.write_text(out, encoding="utf-8")
print(f"default 方案改色 {changed} 项；缺失键 {missing}")
print(f"key_height 替换 {n} 处")
