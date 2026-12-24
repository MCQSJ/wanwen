#!/usr/bin/env python3
"""chinese-ime-lm 4M 重排模型的最小可用打分器（纯 NumPy）。

实现依据：仓库 docs/format.md（safetensors + 字级 Transformer + 按字数归一的 log P）。
用途：在没有 Rust 工具链的机器上验证「这个模型能不能用、多快、准不准」。
"""
import json
import math
import struct
import sys
import time

import numpy as np

PAD, UNK, BOS = 0, 1, 2


class Model:
    def __init__(self, path: str):
        with open(path, "rb") as f:
            n = struct.unpack("<Q", f.read(8))[0]
            self.header = json.loads(f.read(n))
            self.blob = f.read()
        self.meta = self.header.pop("__metadata__")
        self.cfg = json.loads(self.meta["config"])
        self.vocab = json.loads(self.meta["vocab"])
        self.tok2id = {c: i for i, c in enumerate(self.vocab) if len(c) == 1}
        self.cache = {}

    def _raw(self, name):
        d = self.header[name]
        s, e = d["data_offsets"]
        buf = self.blob[s:e]
        dt = {"F32": "<f4", "F16": "<f2", "I8": "i1"}[d["dtype"]]
        return np.frombuffer(buf, dtype=np.dtype(dt)).reshape(d["shape"])

    def t(self, name):
        """取张量；int8 权重按输出行乘 scale 还原成 float32。"""
        if name in self.cache:
            return self.cache[name]
        v = self._raw(name)
        if v.dtype == np.int8:
            scale = self._raw(name + ".scale").astype(np.float32)
            v = v.astype(np.float32) * scale[:, None]
        else:
            v = v.astype(np.float32)
        self.cache[name] = v
        return v

    def ids(self, text):
        return [self.tok2id.get(c, UNK) for c in text]

    def _ln(self, x, name):
        mu = x.mean(-1, keepdims=True)
        var = x.var(-1, keepdims=True)
        return (x - mu) / np.sqrt(var + 1e-5) * self.t(name + ".weight") + self.t(name + ".bias")

    def _linear(self, x, name):
        return x @ self.t(name + ".weight").T + self.t(name + ".bias")

    def _block(self, x, i):
        n_head = self.cfg["n_head"]
        d = self.cfg["n_embd"]
        hd = d // n_head
        y = self._ln(x, f"blocks.{i}.ln1")
        qkv = self._linear(y, f"blocks.{i}.qkv")
        q, k, v = np.split(qkv, 3, axis=-1)
        L = x.shape[0]
        q = q.reshape(L, n_head, hd).transpose(1, 0, 2)
        k = k.reshape(L, n_head, hd).transpose(1, 0, 2)
        v = v.reshape(L, n_head, hd).transpose(1, 0, 2)
        att = (q @ k.transpose(0, 2, 1)) / math.sqrt(hd)
        mask = np.triu(np.ones((L, L), dtype=bool), k=1)
        att = np.where(mask, -np.inf, att)
        att = np.exp(att - att.max(-1, keepdims=True))
        att = att / att.sum(-1, keepdims=True)
        o = (att @ v).transpose(1, 0, 2).reshape(L, d)
        x = x + self._linear(o, f"blocks.{i}.proj")
        y = self._ln(x, f"blocks.{i}.ln2")
        h = self._linear(y, f"blocks.{i}.fc")
        h = 0.5 * h * (1.0 + np.vectorize(math.erf)(h / math.sqrt(2.0)))
        x = x + self._linear(h, f"blocks.{i}.out")
        return x

    def logits(self, ids):
        ids = ids[-self.cfg["context"]:]
        x = self.t("tok.weight")[ids] + self.t("pos.weight")[: len(ids)]
        for i in range(self.cfg["n_layer"]):
            x = self._block(x, i)
        x = self._ln(x, "ln_f")
        return x @ self.t("tok.weight").T

    def score(self, context, candidates):
        """返回每个候选的 log P 均值（按字数归一）。"""
        ctx = self.ids(context)
        out = []
        for cand in candidates:
            c = self.ids(cand)
            room = self.cfg["context"] - len(c)
            prefix = [BOS] + (ctx[-room:] if room > 0 else [])
            if not c:
                out.append(-99.0)
                continue
            lg = self.logits(prefix + c)
            base = len(prefix) - 1
            s = 0.0
            for j, t in enumerate(c):
                row = lg[base + j]
                row = row - row.max()
                s += float(row[t] - np.log(np.exp(row).sum()))
            out.append(s / len(c))
        return out


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else "model-4m.safetensors"
    t0 = time.time()
    m = Model(path)
    load = time.time() - t0
    ctx = "今天天气不错，我们"
    cands = ["出去走走", "除去走走", "出气走走"]
    t0 = time.time()
    sc = m.score(ctx, cands)
    dt = time.time() - t0
    print(f"加载 {load*1000:.0f} ms | {len(cands)} 候选打分 {dt*1000:.0f} ms（每候选 {dt/len(cands)*1000:.1f} ms）")
    for c, s in sorted(zip(cands, sc), key=lambda x: -x[1]):
        print(f"  {s:8.4f}  {c}")


if __name__ == "__main__":
    main()
