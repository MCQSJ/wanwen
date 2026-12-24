#!/usr/bin/env python3
"""键盘几何读数：把「键帽矩形」与「真实截图里的墨迹包围盒」对起来，逐键判居中。

为什么这么麻烦：墨迹框不能由代码反推（同一公式算两边，Δ 恒等于 0，改错了也看不出来）。
所以分两步取证：
  1) 键盘自己把每个键的 cap/hit 矩形打到 logcat（`wanwen_debug_dump=1`，**不画**调试图层）
  2) 截图后由本脚本在 cap 内找真实墨迹像素，算包围盒中心与键心之差

用法：
    adb logcat -d -s WanwenKeys:* > keys.log
    adb exec-out screencap -p > kbd.png
    python3 scripts/measure-keyboard.py --log keys.log --png kbd.png [--tol 1.0]

判据：
- 文本键（mode=T）：|Δx| ≤ tol 且 |Δy| ≤ tol（默认 1.0px ≈ 0.38dp）
- 同一排 1.0 键的键宽极差 ≤ 1px
退出码：0 全 PASS / 1 有 FAIL / 2 没数据
"""
import argparse
import re
import sys
from collections import deque

from PIL import Image


def parse_log(lines):
    """只认 `WanwenKeys: G|...` / `WanwenKeys: K|...`。

    不能直接 find("G|")：键面字正好是 G 的键会造出 `...|G|496.2,...` 这样的假表头，
    把这一键吞掉（第一次跑就丢了一个 G，读数表看起来只是「少一行」，极难发现）。
    """
    header, keys = None, []
    pat = re.compile(r"WanwenKeys: (G|K)\|(.*)$")
    for line in lines:
        m = pat.search(line)
        if not m:
            continue
        kind, rest = m.group(1), m.group(2)
        p = rest.split("|")
        if kind == "G":
            if len(p) < 6:
                continue
            header = {
                "w": float(p[0]),
                "h": float(p[1]),
                "d": float(p[2]),
                "n": int(p[3]),
                "x": float(p[4]),
                "y": float(p[5]),
            }
            keys = []  # 新的表头 = 新的一次 dump，丢掉上一轮
            continue
        if len(p) < 6:
            continue
        keys.append(
            {
                "i": int(p[0]),
                "kind": p[1],
                "mode": p[2],
                "label": p[3],
                "cap": [float(v) for v in p[4].split(",")],
                "hit": [float(v) for v in p[5].split(",")],
                "corner": None if len(p) < 7 or p[6] == "-" else [float(v) for v in p[6].split(",")],
            }
        )
    return header, keys


def components(mask, w, h):
    """4 邻域连通块，返回 [(area, l, t, r, b)]"""
    seen = bytearray(w * h)
    out = []
    for start in range(w * h):
        if not mask[start] or seen[start]:
            continue
        q = deque([start])
        seen[start] = 1
        area = 0
        l = r = start % w
        t = b = start // w
        while q:
            cur = q.popleft()
            area += 1
            cx, cy = cur % w, cur // w
            if cx < l:
                l = cx
            if cx > r:
                r = cx
            if cy < t:
                t = cy
            if cy > b:
                b = cy
            for nb in (cur - 1 if cx > 0 else -1, cur + 1 if cx < w - 1 else -1, cur - w, cur + w):
                if 0 <= nb < w * h and mask[nb] and not seen[nb]:
                    seen[nb] = 1
                    q.append(nb)
        out.append((area, l, t, r, b))
    return out


def ink_bbox(im, box, inset=3, exclude=None):
    """在 box 里找「与底色明显不同」的像素，取主成分（丢掉角标这类小碎块）的包围盒"""
    x0, y0, x1, y1 = [int(round(v)) for v in box]
    x0 += inset
    y0 += inset
    x1 -= inset
    y1 -= inset
    if x1 - x0 < 6 or y1 - y0 < 6:
        return None
    crop = im.crop((x0, y0, x1, y1)).convert("RGB")
    w, h = crop.size
    px = crop.load()
    if exclude:
        # 把角标那块涂成底色再找墨迹：`@` 这种角标又大又圆，按面积/高度都滤不干净
        ex0 = max(0, int(exclude[0]) - x0 - 2)
        ey0 = max(0, int(exclude[1]) - y0 - 2)
        ex1 = min(w, int(exclude[2]) - x0 + 2)
        ey1 = min(h, int(exclude[3]) - y0 + 2)
        for yy in range(ey0, ey1):
            for xx in range(ex0, ex1):
                px[xx, yy] = (250, 250, 250)
    # 底色 = 出现最多的颜色（量化到 8 级）
    freq = {}
    for y in range(h):
        for x in range(w):
            c = px[x, y]
            q = (c[0] >> 3, c[1] >> 3, c[2] >> 3)
            freq[q] = freq.get(q, 0) + 1
    bg = max(freq.items(), key=lambda kv: kv[1])[0]
    bgl = 0.299 * (bg[0] << 3) + 0.587 * (bg[1] << 3) + 0.114 * (bg[2] << 3)

    mask = bytearray(w * h)
    for y in range(h):
        for x in range(w):
            c = px[x, y]
            lum = 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]
            if abs(lum - bgl) > 55:
                mask[y * w + x] = 1
    comps = components(mask, w, h)
    if not comps:
        return None
    # 只留「跟主字形一样高」的成分：角标数字（10sp）比主字母（20sp）矮一半多，
    # 按面积过滤会漏掉它（角标面积能到主字的 15%），按**高度**过滤才分得开。
    tallest = max(c[4] - c[2] for c in comps)
    keep = [c for c in comps if (c[4] - c[2]) >= tallest * 0.6 and c[0] >= 6]
    if not keep:
        keep = [max(comps, key=lambda c: c[0])]
    l = min(c[1] for c in keep)
    t = min(c[2] for c in keep)
    r = max(c[3] for c in keep)
    b = max(c[4] for c in keep)
    return [x0 + l, y0 + t, x0 + r + 1, y0 + b + 1]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--log", required=True)
    ap.add_argument("--png", required=True)
    ap.add_argument("--tol", type=float, default=1.0)
    args = ap.parse_args()

    header, keys = parse_log(open(args.log, encoding="utf-8", errors="replace").read().splitlines())
    if not header or not keys:
        print("NO DATA：没有 G/K 行（确认 wanwen_debug_dump=1 且键盘已重新弹出）")
        return 2
    im = Image.open(args.png).convert("RGB")
    d = header["d"]
    ox, oy = header["x"], header["y"]
    print(f"画布 {header['w']:.0f}×{header['h']:.0f}px @({ox:.0f},{oy:.0f})  density={d:.2f}  键数 {len(keys)}")
    print(f"{'#':>3} {'label':<8} {'mode':<4} {'cap(dp)':>13} {'Δx':>7} {'Δy':>7}  判定")
    fails = []
    row_widths = {}
    for k in keys:
        cap = [v + (ox if idx % 2 == 0 else oy) for idx, v in enumerate(k["cap"])]
        cw = k["cap"][2] - k["cap"][0]
        ch = k["cap"][3] - k["cap"][1]
        cx = (cap[0] + cap[2]) / 2
        cy = (cap[1] + cap[3]) / 2
        if k["kind"] == "LETTER":
            row_widths.setdefault(round(k["cap"][1], 0), []).append(cw)
        if k["mode"] != "T":
            print(f"{k['i']:>3} {k['label'][:8]:<8} {k['mode']:<4} {cw/d:6.1f}×{ch/d:<6.1f} {'-':>7} {'-':>7}  （不判：{k['mode']}）")
            continue
        excl = None
        if k.get("corner"):
            c = k["corner"]
            excl = [c[0] + ox, c[1] + oy, c[2] + ox, c[3] + oy]
        box = ink_bbox(im, cap, exclude=excl)
        if box is None:
            print(f"{k['i']:>3} {k['label'][:8]:<8} {k['mode']:<4} {cw/d:6.1f}×{ch/d:<6.1f} {'?':>7} {'?':>7}  无墨迹")
            continue
        ix = (box[0] + box[2]) / 2
        iy = (box[1] + box[3]) / 2
        dx, dy = ix - cx, iy - cy
        ok = abs(dx) <= args.tol and abs(dy) <= args.tol
        if not ok:
            fails.append((k["label"], dx, dy))
        print(f"{k['i']:>3} {k['label'][:8]:<8} {k['mode']:<4} {cw/d:6.1f}×{ch/d:<6.1f} {dx:+7.2f} {dy:+7.2f}  {'PASS' if ok else 'FAIL'}")

    print("\n— 同一排 1.0 键宽极差（只比最窄那一档，空格 / 回车这种倍键不参与）—")
    for top, ws in sorted(row_widths.items()):
        narrow = min(ws)
        unit = [w for w in ws if w <= narrow * 1.15]
        spread = max(unit) - min(unit)
        if spread > 1.0:
            fails.append((f"row@{top:.0f}", spread, 0))
        print(f"  排顶 y={top:6.0f}px：1.0 键 {len(unit)} 个（本排共 {len(ws)} 键），宽 {min(unit)/d:.2f}dp，极差 {spread:.1f}px  {'PASS' if spread <= 1.0 else 'FAIL'}")
    print(f"\n结果：{'PASS' if not fails else 'FAIL'}（判 {sum(1 for k in keys if k['mode']=='T')} 键，超标 {len(fails)} 条）")
    return 0 if not fails else 1


if __name__ == "__main__":
    sys.exit(main())
