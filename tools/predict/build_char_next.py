#!/usr/bin/env python3
"""从随包词库生成「单字 → 下一个字」表（`char-next.tsv`，客户端 `CharNextSource` 读）。

模型（写清楚，不假装是语言模型）：

    bucket[词[0]][词[1]] += 权重     （只取第二字）
    key   = 首字
    cand  = 该首字后面累计权重最高的 4 个**不同**第二字（排除第二字 == 首字）

也就是说：用户上屏**恰好一个字**「中」时，候选栏给「国 / 的 / 间 / 心」。
数据全部来自随包词库本身，不是句子语料，也没有跨词概率——它只是「以这个字开头的
最常见的词，第二个字是什么」。所以：

- 只对**单字**上下文生效（客户端 `CharNextSource` 判 `codePointCount == 1`），
  否则「中国 → 国家」会拼成「中国国家」；
- 词库换了重跑即可，不引入任何第三方语料。

用法：
    python3 tools/predict/build_char_next.py --out <路径> [--dict <词库>] [--top 4]
"""

from __future__ import annotations

import argparse
import collections
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
DEFAULT_DICT = REPO / "apps/android/app/src/main/assets/shared/dicts/rime_mint.base.dict.yaml"

# 与客户端 `ChineseWord.isHan` 同一口径：CJK 统一表意文字（含扩展 A/B–F、兼容区）
# 外加 `々`（叠字记号）与 `〇`。不含假名、谚文、标点、ASCII。
_HAN_RANGES = (
    (0x4E00, 0x9FFF),
    (0x3400, 0x4DBF),
    (0xF900, 0xFAFF),
    (0x20000, 0x2FA1F),
)
_HAN_SINGLES = frozenset((0x3005, 0x3007))

# 参与统计的词长：两字起才有「第二个字」；四字以上多半是成语 / 专名，
# 第二个字对「下一个字」的代表性反而差（且会把「一」这种高频首字挤向生僻搭配）。
MIN_LEN = 2
MAX_LEN = 4


def is_han(ch: str) -> bool:
    o = ord(ch)
    if o in _HAN_SINGLES:
        return True
    return any(lo <= o <= hi for lo, hi in _HAN_RANGES)


def is_han_word(word: str) -> bool:
    return bool(word) and all(is_han(ch) for ch in word)


def read_dict(path: Path):
    """逐行产出 (词, 权重)；跳过注释 / 表头 / 坏行。"""
    with path.open(encoding="utf-8") as fh:
        for lineno, line in enumerate(fh, 1):
            line = line.rstrip("\r\n")
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) < 2:
                continue
            word = parts[0].strip()
            if not word:
                continue
            weight = 1.0
            if len(parts) > 2:
                try:
                    weight = float(parts[2])
                except ValueError:
                    weight = 1.0
            yield lineno, word, weight


def build(dict_path: Path, top: int) -> dict[str, list[str]]:
    """首字 → 前 top 个不同第二字（按累计权重）。"""
    bucket: dict[str, dict[str, float]] = collections.defaultdict(lambda: collections.defaultdict(float))
    words = 0
    for _lineno, word, weight in read_dict(dict_path):
        if not (MIN_LEN <= len(word) <= MAX_LEN):
            continue
        if not is_han_word(word):
            continue
        head, second = word[0], word[1]
        if head == second:  # 「人人」「一一」这种叠字对下一个字没有信息量
            continue
        bucket[head][second] += weight
        words += 1

    table: dict[str, list[str]] = {}
    for head, seconds in bucket.items():
        # 权重降序，同权重按字码点升序 —— 保证换机器、换 Python 版本结果一致
        ranked = sorted(seconds.items(), key=lambda kv: (-kv[1], kv[0]))
        picks = [ch for ch, _w in ranked[:top]]
        if picks:
            table[head] = picks
    print(f"统计词条 {words} 条，首字 {len(table)} 个", file=sys.stderr)
    return table


def write_tsv(table: dict[str, list[str]], out: Path) -> tuple[int, int]:
    out.parent.mkdir(parents=True, exist_ok=True)
    keys = 0
    with out.open("w", encoding="utf-8", newline="\n") as fh:
        for head in sorted(table):  # 首字按码点排序：diff 稳定、便于人工比对
            picks = table[head]
            if not picks:
                continue
            fh.write(head + "\t" + " ".join(picks) + "\n")
            keys += 1
    return keys, out.stat().st_size


def main() -> int:
    ap = argparse.ArgumentParser(description="词库 → 单字后继表（char-next.tsv）")
    ap.add_argument("--out", required=True, help="输出 TSV 路径")
    ap.add_argument("--dict", default=str(DEFAULT_DICT), help="词库路径（默认随包 rime_mint.base）")
    ap.add_argument("--top", type=int, default=4, help="每个首字最多几个第二字")
    args = ap.parse_args()

    dict_path = Path(args.dict)
    if not dict_path.is_file():
        print(f"缺词库 {dict_path}", file=sys.stderr)
        return 2
    if args.top <= 0:
        print("--top 必须为正", file=sys.stderr)
        return 2

    table = build(dict_path, args.top)
    out = Path(args.out)
    keys, size = write_tsv(table, out)
    print(f"写出 {keys} 个首字 / {size} B → {out}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
