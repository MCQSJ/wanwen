#!/usr/bin/env python3
"""从随包词库生成联想 v2 的两张静态表。

产物（客户端 `SmartPredictionSources.kt` 读）：

1. `word-prefix.tsv` —— `首字<TAB>词1 词2 …`
   上一个词恰好一个字时，给以它开头的 2–3 字词。**不是**「末字补全」：
   它只在单字上下文中使用，`中国` 后面不会给「国家」拼成「中国国家」。

2. `word-bigram.tsv` —— `前词<TAB>后词1 后词2 …`
   从词库里 4–9 字的多词条目做最大词频切分，统计相邻词对。例如词条
   「中国人民」切出 `中国 / 人民`，得到 `中国 → 人民`。这是**词库搭配**，
   不是句料语言模型；没有句料时不假装有跨句概率。

两条硬纪律：
- 完全确定性：同一份词库、同一组参数，换机器/换 Python 版本输出一致；
- 不引入第三方依赖、不联网、不读用户数据。

用法：
    python3 tools/predict/build_word_next.py \
        --prefix-out apps/android/app/src/main/assets/shared/predict/word-prefix.tsv \
        --bigram-out apps/android/app/src/main/assets/shared/predict/word-bigram.tsv
"""

from __future__ import annotations

import argparse
import collections
import math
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


def is_han(ch: str) -> bool:
    o = ord(ch)
    if o in _HAN_SINGLES:
        return True
    return any(lo <= o <= hi for lo, hi in _HAN_RANGES)


def is_han_word(word: str) -> bool:
    return bool(word) and all(is_han(ch) for ch in word)


def read_dict(path: Path) -> dict[str, float]:
    """读词库，返回 `词 -> 最大权重`；跳过注释 / 表头 / 坏行。"""
    words: dict[str, float] = {}
    with path.open(encoding="utf-8") as fh:
        for line in fh:
            line = line.rstrip("\r\n")
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) < 2:
                continue
            word = parts[0].strip()
            if not word or not is_han_word(word):
                continue
            try:
                weight = float(parts[2]) if len(parts) > 2 else 1.0
            except ValueError:
                weight = 1.0
            if weight > words.get(word, 0.0):
                words[word] = weight
    return words


# 两字词里这些尾巴多是语法粘连（「中的」「我的」「好了」），不是用户点「中」时
# 想补的内容词。过滤掉，前缀表给「中国 / 中间 / 中文」这类实词；三字词不滤
# （「我觉得」「你可以」本身就是有用搭配）。
_PARTICLE_TAIL = frozenset("的了是在有和就不也都着过吗呢吧啊呀哦嘛")


def _content_candidate(word: str) -> bool:
    return not (len(word) == 2 and word[1] in _PARTICLE_TAIL)


def build_prefix(
    words: dict[str, float],
    min_weight: float,
    top: int,
) -> dict[str, list[str]]:
    """首字 → 以它开头的 2–3 字词（按词频降序）。"""
    bucket: dict[str, list[tuple[float, str]]] = collections.defaultdict(list)
    for word, weight in words.items():
        if 2 <= len(word) <= 3 and weight >= min_weight and _content_candidate(word):
            bucket[word[0]].append((weight, word))
    table: dict[str, list[str]] = {}
    for head, row in bucket.items():
        row.sort(key=lambda item: (-item[0], item[1]))
        picks: list[str] = []
        for _weight, word in row:
            if word in picks:
                continue
            picks.append(word)
            if len(picks) >= top:
                break
        if picks:
            table[head] = picks
    return table


def segment(
    entry: str,
    common: set[str],
    words: dict[str, float],
) -> list[str] | None:
    """把 4–9 字条目切成 1–3 字词；切不出全词覆盖就返回 None。

    动态规划目标 = 词频对数之和最大。只允许 1–3 字词：更长的片段会把
    「中国人民」整段吃成一个词，得不到相邻词对；更短的 1 字片段主要用来
    处理「我 / 觉得」这类真实搭配。
    """
    n = len(entry)
    best = [None] * (n + 1)
    path: list[list[str] | None] = [None] * (n + 1)
    best[0] = 0.0
    path[0] = []
    for i in range(1, n + 1):
        for length in (1, 2, 3):
            start = i - length
            if start < 0 or best[start] is None:
                continue
            token = entry[start:i]
            if token not in common:
                continue
            score = best[start] + math.log10(max(words[token], 1.0))
            if best[i] is None or score > best[i]:
                best[i] = score
                path[i] = path[start] + [token]
    return path[n]


def build_bigram(
    words: dict[str, float],
    seg_min_weight: float,
    min_weight: float,
    top: int,
    max_len: int,
) -> tuple[dict[str, list[str]], int]:
    """前词 → 后词（从 4–max_len 字多词条目的相邻词对统计）。"""
    common = {word for word, weight in words.items() if 1 <= len(word) <= 3 and weight >= seg_min_weight}
    pairs: collections.Counter[tuple[str, str]] = collections.Counter()
    used_entries = 0
    for entry, weight in words.items():
        if not (4 <= len(entry) <= max_len):
            continue
        tokens = segment(entry, common, words)
        if not tokens or len(tokens) < 2:
            continue
        used_entries += 1
        for left, right in zip(tokens, tokens[1:]):
            if left == right or len(left) > 3 or len(right) > 3:
                continue
            if not _content_candidate(right):
                continue
            pairs[(left, right)] += weight
    by_prev: dict[str, list[tuple[float, str]]] = collections.defaultdict(list)
    for (left, right), weight in pairs.items():
        if weight >= min_weight:
            by_prev[left].append((weight, right))
    table: dict[str, list[str]] = {}
    for prev, row in by_prev.items():
        row.sort(key=lambda item: (-item[0], item[1]))
        picks: list[str] = []
        for _weight, word in row:
            if word in picks:
                continue
            picks.append(word)
            if len(picks) >= top:
                break
        if picks:
            table[prev] = picks
    return table, used_entries


def load_curated(path: Path | None) -> dict[str, list[str]]:
    """读手工校订高频搭配（前词<TAB>后词…，按出现顺序优先）"""
    if path is None or not path.is_file():
        return {}
    table: dict[str, list[str]] = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "\t" not in line:
            continue
        prev, rest = line.split("\t", 1)
        prev = prev.strip()
        if not prev or not is_han_word(prev) or len(prev) > 3:
            continue
        row = table.setdefault(prev, [])
        for word in rest.split():
            if word == prev or not is_han_word(word) or len(word) > 6:
                continue
            if word not in row:
                row.append(word)
    return table


def merge_curated(table: dict[str, list[str]], curated: dict[str, list[str]], top: int) -> dict[str, list[str]]:
    """校订搭配排在最前，后面接词库挖掘结果，去重后截断到 top"""
    merged: dict[str, list[str]] = {k: list(v) for k, v in curated.items()}
    for prev, row in table.items():
        target = merged.setdefault(prev, [])
        for word in row:
            if word not in target:
                target.append(word)
    for prev, row in list(merged.items()):
        merged[prev] = row[:top]
    return merged


def write_tsv(table: dict[str, list[str]], out: Path, header: str) -> tuple[int, int]:
    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", encoding="utf-8", newline="\n") as fh:
        fh.write(header.rstrip("\n") + "\n")
        for key in sorted(table):
            fh.write(key + "\t" + " ".join(table[key]) + "\n")
    return len(table), out.stat().st_size


def main() -> int:
    ap = argparse.ArgumentParser(description="词库 → 联想 v2 静态表（prefix / bigram）")
    ap.add_argument("--dict", default=str(DEFAULT_DICT), help="词库路径")
    ap.add_argument("--prefix-out", required=True, help="word-prefix.tsv 输出路径")
    ap.add_argument("--bigram-out", required=True, help="word-bigram.tsv 输出路径")
    ap.add_argument("--prefix-min", type=float, default=1000.0, help="进入前缀表的词频下限")
    ap.add_argument("--prefix-top", type=int, default=5, help="每个首字最多几个词")
    ap.add_argument("--seg-min", type=float, default=2000.0, help="切分词表的词频下限")
    ap.add_argument("--bigram-min", type=float, default=3000.0, help="相邻词对进入 bigram 的权重下限")
    ap.add_argument("--bigram-top", type=int, default=5, help="每个前词最多几个后词")
    ap.add_argument("--max-len", type=int, default=9, help="参与切分的最长词条")
    ap.add_argument("--curated", default=None, help="手工校订高频搭配 TSV（可选，优先于词库挖掘）")
    args = ap.parse_args()

    dict_path = Path(args.dict)
    if not dict_path.is_file():
        print(f"缺词库 {dict_path}", file=sys.stderr)
        return 2
    if args.prefix_top <= 0 or args.bigram_top <= 0 or args.max_len < 4:
        print("top 必须为正，max-len 必须 >= 4", file=sys.stderr)
        return 2

    words = read_dict(dict_path)
    print(f"词库去重后 {len(words)} 条", file=sys.stderr)

    prefix = build_prefix(words, args.prefix_min, args.prefix_top)
    bigram, used_entries = build_bigram(
        words,
        args.seg_min,
        args.bigram_min,
        args.bigram_top,
        args.max_len,
    )
    curated = load_curated(Path(args.curated)) if args.curated else {}
    if curated:
        bigram = merge_curated(bigram, curated, args.bigram_top)
    print(
        f"前缀表 {len(prefix)} 个首字；bigram {len(bigram)} 个前词（切分条目 {used_entries} 条）",
        file=sys.stderr,
    )

    p_keys, p_size = write_tsv(
        prefix,
        Path(args.prefix_out),
        "# 首字<TAB>2–3 字词（按词频降序）；只用于单字上下文，避免「中国国家」",
    )
    b_keys, b_size = write_tsv(
        bigram,
        Path(args.bigram_out),
        "# 前词<TAB>后词（从词库多词条目的相邻词对统计，不是句料语言模型）",
    )
    print(
        f"写出 word-prefix: {p_keys} 键 / {p_size} B → {args.prefix_out}\n"
        f"写出 word-bigram: {b_keys} 键 / {b_size} B → {args.bigram_out}",
        file=sys.stderr,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
