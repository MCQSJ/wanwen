#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""直接读取基座 LLM lm_head 输出矩阵蒸馏 RIME .gram 语法模型（V1 单 token + V2 双 token 一阶展开）。

参考社区 mizorewww/rime-qwen-freq 最佳实践并适配 RTX 3060 12G（4-bit NF4）：
1. V1 阶段：按词长分组零填充批量前向，一次前向同时读取全部单 token 后续词的条件对数概率与 PMI；
2. V2 阶段：对高频上下文取高概率首 token t1，做 1-step 展开计算 2-token 中文目标词的精确链式概率与 PMI，
   补齐被 BPE 拆成两段的核心短语与专有名词（如「数字孪生」「容器编排」「喝一杯热茶」）；
3. 严格双门槛准入（cond_lp >= -5.65 且 PMI >= 2.35），杜绝弱搭配跨过 -6.0/-5.0 未命中惩罚台阶；
4. 严格只为 2..4 字词生成句尾 $ 标记，丢弃单字 $；
5. V1 / V2 独立离线缓存（distilled_ngrams.tsv / distilled_ngrams_v2.tsv），均支持断点续跑与 0 GPU 秒级重打包；
6. 默认直接输出纯蒸馏精品模型 wanwen-distill-v2-zh-hans.gram（默认关闭语料融合，可按需开启 DISTILL_ENABLE_FUSE=1）。
"""
from __future__ import annotations

import collections
import hashlib
import json
import math
import os
import pathlib
import re
import subprocess
import sys

import torch
import torch.nn.functional as F
from tqdm import tqdm
from transformers import AutoModelForCausalLM, AutoTokenizer, BitsAndBytesConfig

MAGIC = b"Rime::Grammar/1.0"
CJK_ONLY_RE = re.compile(r"^[\u4e00-\u9fff]+$")

TIER_TARGETS_MB = {
    "lite": 30.0,
    "balanced": 40.0,
    "plus": 50.0,
}

CANARY_QUERIES = (
    "想去公园",
    "去公园散步",
    "今天想去",
    "想喝",
    "喝一杯",
    "喝一杯热茶",
    "一杯热茶",
    "妈妈晚上",
    "晚上打算",
    "在家看书",
    "打算在家",
    "朋友下午",
    "下午想去",
    "吃火锅",
    "早点睡觉",
    "超市买菜",
    "打电话",
    "数字孪生",
    "容器编排",
    "计算机科学",
    "生日快乐",
    "思想和",
    "国际象棋的",
)


def load_model(model_id: str, use_4bit: bool):
    print(f"[distill] loading tokenizer & model: {model_id} (4bit={use_4bit})", flush=True)
    tokenizer = AutoTokenizer.from_pretrained(model_id, trust_remote_code=True)
    if tokenizer.pad_token is None:
        tokenizer.pad_token = tokenizer.eos_token
    tokenizer.padding_side = "right"

    dtype = torch.bfloat16 if torch.cuda.is_bf16_supported() else torch.float16
    kwargs: dict = {
        "device_map": "auto",
        "trust_remote_code": True,
        "torch_dtype": dtype,
    }
    if use_4bit:
        kwargs["quantization_config"] = BitsAndBytesConfig(
            load_in_4bit=True,
            bnb_4bit_compute_dtype=dtype,
            bnb_4bit_quant_type="nf4",
            bnb_4bit_use_double_quant=True,
        )

    model = AutoModelForCausalLM.from_pretrained(model_id, **kwargs)
    model.eval()
    return tokenizer, model


def load_vocab_set(vocab_path: pathlib.Path) -> set[str]:
    vocab: set[str] = set()
    with vocab_path.open("r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            w = line.split(" ", 1)[0].split("\t", 1)[0].strip()
            if w and 1 <= len(w) <= 4 and CJK_ONLY_RE.match(w):
                vocab.add(w)
    print(f"[distill] loaded {len(vocab):,} CJK vocab words (1..4 chars) from {vocab_path}", flush=True)
    return vocab


def select_context_words(
    ranked_tsv: pathlib.Path,
    vocab: set[str],
    top_n: int,
) -> list[str]:
    """从 v5 ranked_ngrams.tsv 汇总高频上下文词作为蒸馏起点，确保贴近日常真人输入分布。"""
    freq: dict[str, int] = collections.Counter()
    with ranked_tsv.open("r", encoding="utf-8", errors="ignore") as f:
        for i, line in enumerate(f):
            if i >= 6_000_000:
                break
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 4:
                continue
            try:
                w = int(parts[1])
            except ValueError:
                continue
            ctx, tgt = parts[2], parts[3]
            if ctx in vocab:
                freq[ctx] += w
            if tgt in vocab:
                freq[tgt] += w

    # 强制保底一批日常高频口语词与常见技术短语起点
    must_have = [
        "我", "你", "他", "她", "我们", "你们", "他们", "大家", "朋友", "妈妈", "爸爸",
        "今天", "明天", "昨天", "晚上", "下午", "中午", "早上", "周末", "现在", "时候",
        "想", "想去", "想喝", "想吃", "想给", "打算", "准备", "决定", "喜欢", "觉得",
        "应该", "可以", "记得", "需要", "不要", "没有", "已经", "还是", "或者", "因为",
        "去", "去公园", "公园", "在家", "去超市", "超市", "家里", "公司", "学校", "地铁", "打车",
        "喝", "喝一杯", "一杯", "吃", "看书", "散步", "睡觉", "早点", "火锅", "热茶",
        "打电话", "发消息", "买菜", "休息", "工作", "开会", "天气", "下雨", "出门", "回家",
        "什么", "有点", "不客气", "生日", "电脑", "数字", "容器", "计算机", "代码", "机器",
    ]
    ranked = [w for w, _ in freq.most_common(top_n * 2) if 1 <= len(w) <= 4]
    selected: list[str] = []
    seen: set[str] = set()
    for w in must_have:
        if w in vocab and w not in seen:
            seen.add(w)
            selected.append(w)
    for w in ranked:
        if len(selected) >= top_n:
            break
        if w not in seen:
            seen.add(w)
            selected.append(w)
    print(f"[distill] selected {len(selected):,} context words (target top_n={top_n:,})", flush=True)
    return selected


def build_single_token_targets(tokenizer, vocab: set[str]) -> tuple[list[int], list[str]]:
    """找出词表中本身就是单个 tokenizer token 的 1..4 字中文词（一次矩阵切片即可覆盖全集）。"""
    id_to_word: dict[int, str] = {}
    for w in sorted(vocab, key=lambda s: (len(s), s)):
        ids = tokenizer.encode(w, add_special_tokens=False)
        if len(ids) == 1:
            tid = ids[0]
            if tid not in id_to_word:
                id_to_word[tid] = w
    tok_ids = sorted(id_to_word.keys())
    tok_words = [id_to_word[t] for t in tok_ids]
    print(f"[distill] mapped {len(tok_ids):,} single-token CJK continuation words", flush=True)
    return tok_ids, tok_words


def build_two_token_targets(tokenizer, vocab: set[str]) -> tuple[list[int], dict[int, list[tuple[int, str]]]]:
    """找出词表中编码为恰好 2 个 token 的 2..4 字中文词，按首 token t1 分组索引。"""
    t1_to_t2: dict[int, list[tuple[int, str]]] = collections.defaultdict(list)
    seen_pair: set[tuple[int, int]] = set()
    total_words = 0
    for w in sorted(vocab, key=lambda s: (len(s), s)):
        if len(w) < 2 or len(w) > 4:
            continue
        ids = tokenizer.encode(w, add_special_tokens=False)
        if len(ids) == 2:
            t1, t2 = int(ids[0]), int(ids[1])
            if (t1, t2) not in seen_pair:
                seen_pair.add((t1, t2))
                t1_to_t2[t1].append((t2, w))
                total_words += 1
    t1_ids = sorted(t1_to_t2.keys())
    print(
        f"[distill-v2] mapped {total_words:,} two-token CJK continuation words across {len(t1_ids):,} first-tokens",
        flush=True,
    )
    return t1_ids, dict(t1_to_t2)


def build_eos_token_ids(tokenizer) -> list[int]:
    eos_set: set[int] = set()
    if tokenizer.eos_token_id is not None:
        eos_set.add(int(tokenizer.eos_token_id))
    for s in ("。", "！", "？", "；", "\n", "。\n", ".", "!", "?", "<|endoftext|>"):
        ids = tokenizer.encode(s, add_special_tokens=False)
        if len(ids) == 1:
            eos_set.add(int(ids[0]))
    eos_ids = sorted(eos_set)
    print(f"[distill] sentence-end token ids ({len(eos_ids)}): {eos_ids[:12]}", flush=True)
    return eos_ids


@torch.inference_mode()
def compute_full_unconditional_prior(tokenizer, model) -> torch.Tensor:
    """用中性标点/换行前文平均，计算全词表无条件对数先验 log P(token)。"""
    prompts = ["。", "！", "\n"]
    acc: torch.Tensor | None = None
    for p in prompts:
        ids = tokenizer.encode(p, add_special_tokens=True)
        if not ids:
            ids = tokenizer.encode(p, add_special_tokens=False)
        inp = torch.tensor([ids], dtype=torch.long, device=model.device)
        logits = model(input_ids=inp).logits[0, -1, :].float()
        log_probs = F.log_softmax(logits, dim=-1)
        acc = log_probs if acc is None else (acc + log_probs)
    assert acc is not None
    acc /= float(len(prompts))
    print(
        f"[distill] computed full unconditional prior over {acc.shape[0]:,} vocab tokens",
        flush=True,
    )
    return acc


@torch.inference_mode()
def compute_two_token_priors(
    tokenizer,
    model,
    full_prior_lp: torch.Tensor,
    t1_ids: list[int],
    t1_to_t2: dict[int, list[tuple[int, str]]],
    batch_size: int,
) -> dict[int, tuple[torch.Tensor, torch.Tensor, list[str]]]:
    """按精确链式法则计算全部 2-token 目标词的无条件先验：
    log P_prior(t1, t2) = log P(t1 | neutral) + log P(t2 | "。", t1)。

    返回按 t1 索引的紧凑张量表：{t1: (t2_ids_gpu, prior_lp_gpu, words)}，供 V2 批量前向高速切片。
    """
    period_ids = tokenizer.encode("。", add_special_tokens=False)
    if not period_ids:
        period_ids = [tokenizer.eos_token_id or 0]
    prefix_id = int(period_ids[-1])

    # seq_len = 2 非常短，显存占用极低，适当用 2x batch 加速先验计算
    prior_bs = max(32, min(128, batch_size * 2))
    prior_table: dict[int, tuple[torch.Tensor, torch.Tensor, list[str]]] = {}
    full_prior_cpu = full_prior_lp.cpu().tolist()

    total_batches = (len(t1_ids) + prior_bs - 1) // prior_bs
    with tqdm(total=total_batches, desc="v2 two-token prior") as pbar:
        for start in range(0, len(t1_ids), prior_bs):
            chunk_t1 = t1_ids[start : start + prior_bs]
            inp = torch.tensor([[prefix_id, t1] for t1 in chunk_t1], dtype=torch.long, device=model.device)
            logits = model(input_ids=inp).logits[:, -1, :].float()
            log_probs = F.log_softmax(logits, dim=-1)

            for bi, t1 in enumerate(chunk_t1):
                pairs = t1_to_t2[t1]
                t2_list = [p[0] for p in pairs]
                words = [p[1] for p in pairs]
                t2_t = torch.tensor(t2_list, dtype=torch.long, device=model.device)
                lp_t2 = log_probs[bi].index_select(0, t2_t)
                prior_lp = lp_t2 + float(full_prior_cpu[t1])
                prior_table[t1] = (t2_t, prior_lp, words)
            pbar.update(1)

    print(f"[distill-v2] computed exact 2-token priors for {len(prior_table):,} first-tokens", flush=True)
    return prior_table


@torch.inference_mode()
def run_distillation_v1(
    tokenizer,
    model,
    full_prior_lp: torch.Tensor,
    pending: list[str],
    vocab: set[str],
    distill_tsv: pathlib.Path,
    done_path: pathlib.Path,
    batch_size: int,
    min_cond_lp: float,
    min_pmi: float,
    eos_min_logp: float,
    topk_per_ctx: int,
) -> int:
    v1_ids, v1_words = build_single_token_targets(tokenizer, vocab)
    v1_ids_t = torch.tensor(v1_ids, dtype=torch.long, device=model.device)
    prior_v1 = full_prior_lp.index_select(0, v1_ids_t)
    eos_ids = build_eos_token_ids(tokenizer)
    eos_ids_t = torch.tensor(eos_ids, dtype=torch.long, device=model.device)

    by_len: dict[int, list[tuple[str, list[int]]]] = collections.defaultdict(list)
    for w in pending:
        ids = tokenizer.encode(w, add_special_tokens=False)
        if not ids:
            continue
        by_len[len(ids)].append((w, ids))

    emitted = 0
    total_batches = sum((len(items) + batch_size - 1) // batch_size for items in by_len.values())
    with (
        distill_tsv.open("a", encoding="utf-8") as out_f,
        done_path.open("a", encoding="utf-8") as done_f,
        tqdm(total=total_batches, desc="lm_head distillation v1") as pbar,
    ):
        for seq_len in sorted(by_len.keys()):
            items = by_len[seq_len]
            for start in range(0, len(items), batch_size):
                chunk = items[start : start + batch_size]
                words_batch = [c[0] for c in chunk]
                inp = torch.tensor([c[1] for c in chunk], dtype=torch.long, device=model.device)
                logits = model(input_ids=inp).logits[:, -1, :].float()
                log_probs = F.log_softmax(logits, dim=-1)

                # 1) 句尾标记（严格仅限 2..4 字词，丢弃单字 $）
                eos_lp_batch = torch.logsumexp(log_probs.index_select(1, eos_ids_t), dim=-1).cpu().tolist()

                # 2) 单 token 后续词条件概率与 PMI 矩阵切片
                cond_v1 = log_probs.index_select(1, v1_ids_t)
                pmi_v1 = cond_v1 - prior_v1.unsqueeze(0)

                combo = cond_v1 + 0.5 * pmi_v1
                valid_mask = (cond_v1 >= min_cond_lp) & (pmi_v1 >= min_pmi)
                masked_combo = combo.masked_fill(~valid_mask, -1e9)
                k = min(topk_per_ctx, masked_combo.shape[1])
                top_vals, top_idx = torch.topk(masked_combo, k=k, dim=-1)

                top_vals_cpu = top_vals.cpu().tolist()
                top_idx_cpu = top_idx.cpu().tolist()
                cond_sel_cpu = cond_v1.gather(1, top_idx).cpu().tolist()
                pmi_sel_cpu = pmi_v1.gather(1, top_idx).cpu().tolist()

                lines_buf: list[str] = []
                for bi, ctx in enumerate(words_batch):
                    eos_lp = eos_lp_batch[bi]
                    if 2 <= len(ctx) <= 4 and eos_lp >= eos_min_logp:
                        score = round(1000.0 * math.exp(min(0.0, eos_lp)), 2)
                        lines_buf.append(f"{ctx}$\t{max(1, int(round(score)))}\t{eos_lp:.4f}\t0.0000\t{ctx}\t$\n")
                        emitted += 1
                    for j in range(k):
                        if top_vals_cpu[bi][j] < -1e8:
                            break
                        tgt = v1_words[top_idx_cpu[bi][j]]
                        pair_len = len(ctx) + len(tgt)
                        if pair_len < 2 or pair_len > 8:
                            continue
                        clp = cond_sel_cpu[bi][j]
                        pmi = pmi_sel_cpu[bi][j]
                        eff = 0.65 * clp + 0.35 * min(12.0, pmi)
                        lines_buf.append(f"{ctx}{tgt}\t{eff:.4f}\t{clp:.4f}\t{pmi:.4f}\t{ctx}\t{tgt}\n")
                        emitted += 1

                if lines_buf:
                    out_f.writelines(lines_buf)
                done_f.writelines(w + "\n" for w in words_batch)
                if (start // batch_size) % 20 == 0:
                    out_f.flush()
                    done_f.flush()
                pbar.update(1)

    print(f"[distill-v1] emitted {emitted:,} new entries -> {distill_tsv}", flush=True)
    return emitted


@torch.inference_mode()
def run_distillation_v2(
    tokenizer,
    model,
    full_prior_lp: torch.Tensor,
    pending: list[str],
    vocab: set[str],
    distill_v2_tsv: pathlib.Path,
    done_v2_path: pathlib.Path,
    batch_size: int,
    min_cond_lp: float,
    min_pmi: float,
    v2_top_t1: int,
    v2_t1_min_lp: float,
) -> int:
    """V2 2-token 续接一阶展开：
    1. 前向计算 ctx -> 选出属于 2-token 词首且 log P(t1 | ctx) >= v2_t1_min_lp 的 top-K 个 t1；
    2. 按等长子批前向计算 ctx + t1 -> 只切片 t1 对应的合法中文 t2；
    3. 按精确链式法则与严格双门槛（cond_lp >= min_cond_lp 且 PMI >= min_pmi）写入 V2 缓存。
    """
    t1_ids, t1_to_t2 = build_two_token_targets(tokenizer, vocab)
    if not t1_ids:
        print("[distill-v2] no 2-token CJK words found, skipping V2.", flush=True)
        return 0

    t1_ids_t = torch.tensor(t1_ids, dtype=torch.long, device=model.device)
    prior_table = compute_two_token_priors(tokenizer, model, full_prior_lp, t1_ids, t1_to_t2, batch_size)

    by_len: dict[int, list[tuple[str, list[int]]]] = collections.defaultdict(list)
    for w in pending:
        ids = tokenizer.encode(w, add_special_tokens=False)
        if not ids:
            continue
        by_len[len(ids)].append((w, ids))

    emitted = 0
    step2_forwards = 0
    total_batches = sum((len(items) + batch_size - 1) // batch_size for items in by_len.values())
    with (
        distill_v2_tsv.open("a", encoding="utf-8") as out_f,
        done_v2_path.open("a", encoding="utf-8") as done_f,
        tqdm(total=total_batches, desc="lm_head distillation v2") as pbar,
    ):
        for seq_len in sorted(by_len.keys()):
            items = by_len[seq_len]
            for start in range(0, len(items), batch_size):
                chunk = items[start : start + batch_size]
                words_batch = [c[0] for c in chunk]
                ids_batch = [c[1] for c in chunk]

                # Step 1: 计算 ctx 后的首 token t1 分布
                inp1 = torch.tensor(ids_batch, dtype=torch.long, device=model.device)
                logits1 = model(input_ids=inp1).logits[:, -1, :].float()
                lp1 = F.log_softmax(logits1, dim=-1).index_select(1, t1_ids_t)

                k1 = min(v2_top_t1, lp1.shape[1])
                top_lp1, top_idx1 = torch.topk(lp1, k=k1, dim=-1)
                top_lp1_cpu = top_lp1.cpu().tolist()
                top_idx1_cpu = top_idx1.cpu().tolist()

                # 收集所有过门槛的 (ctx, ctx_ids + [t1_id], t1_id, lp_t1)
                expand_tasks: list[tuple[str, list[int], int, float]] = []
                for bi, ctx in enumerate(words_batch):
                    c_ids = ids_batch[bi]
                    for j in range(k1):
                        lp_t1 = top_lp1_cpu[bi][j]
                        if lp_t1 < v2_t1_min_lp:
                            break
                        t1_id = t1_ids[top_idx1_cpu[bi][j]]
                        expand_tasks.append((ctx, c_ids + [t1_id], t1_id, lp_t1))

                # Step 2: 等长 (seq_len + 1) 子批前向计算 t2 条件概率与精确 PMI
                lines_buf: list[str] = []
                for e_start in range(0, len(expand_tasks), batch_size):
                    sub = expand_tasks[e_start : e_start + batch_size]
                    inp2 = torch.tensor([t[1] for t in sub], dtype=torch.long, device=model.device)
                    logits2 = model(input_ids=inp2).logits[:, -1, :].float()
                    lp2 = F.log_softmax(logits2, dim=-1)
                    step2_forwards += 1

                    for ri, (ctx, _ext_ids, t1_id, lp_t1) in enumerate(sub):
                        t2_t, prior_lp_t, words_t2 = prior_table[t1_id]
                        lp_t2 = lp2[ri].index_select(0, t2_t)
                        clp_t = lp_t2 + lp_t1
                        pmi_t = clp_t - prior_lp_t
                        mask = (clp_t >= min_cond_lp) & (pmi_t >= min_pmi)
                        if not bool(mask.any().item()):
                            continue
                        hit_idx = torch.nonzero(mask, as_tuple=False).squeeze(-1).cpu().tolist()
                        if isinstance(hit_idx, int):
                            hit_idx = [hit_idx]
                        clp_hits = clp_t[mask].cpu().tolist()
                        pmi_hits = pmi_t[mask].cpu().tolist()
                        for local_i, orig_i in enumerate(hit_idx):
                            tgt = words_t2[orig_i]
                            pair_len = len(ctx) + len(tgt)
                            if pair_len < 2 or pair_len > 8:
                                continue
                            clp = clp_hits[local_i]
                            pmi = pmi_hits[local_i]
                            eff = 0.65 * clp + 0.35 * min(12.0, pmi)
                            lines_buf.append(f"{ctx}{tgt}\t{eff:.4f}\t{clp:.4f}\t{pmi:.4f}\t{ctx}\t{tgt}\n")
                            emitted += 1

                if lines_buf:
                    out_f.writelines(lines_buf)
                done_f.writelines(w + "\n" for w in words_batch)
                if (start // batch_size) % 20 == 0:
                    out_f.flush()
                    done_f.flush()
                pbar.update(1)

    print(
        f"[distill-v2] emitted {emitted:,} new 2-token entries (step2_batches={step2_forwards:,}) -> {distill_v2_tsv}",
        flush=True,
    )
    return emitted


def _print_canary_report(label: str, items: list[tuple[str, float]]) -> None:
    exact: dict[str, tuple[int, float]] = {}
    substr_hits: dict[str, list[tuple[str, int, float]]] = {q: [] for q in CANARY_QUERIES}
    for rank, (k, s) in enumerate(items, start=1):
        if k in substr_hits and k not in exact:
            exact[k] = (rank, s)
        for q in CANARY_QUERIES:
            if len(substr_hits[q]) < 2 and q in k:
                substr_hits[q].append((k, rank, s))
    print(f"\n[canary:{label}] === 金丝雀词对诊断（总条目 {len(items):,}）===", flush=True)
    for q in CANARY_QUERIES:
        if q in exact:
            r, s = exact[q]
            print(f"  - {q:<8} 精确命中 #{r:,} (s={s:.2f})", flush=True)
        elif substr_hits[q]:
            desc = "；".join(f"{k} #{r:,}(s={s:.2f})" for k, r, s in substr_hits[q])
            print(f"  - {q:<8} 近邻命中 {desc}", flush=True)
        else:
            print(f"  - {q:<8} 未命中 (0)", flush=True)
    print("", flush=True)


def run_build_grammar(tsv_path: pathlib.Path, out_gram: pathlib.Path) -> int:
    out_gram.parent.mkdir(parents=True, exist_ok=True)
    stem = out_gram.stem
    with tsv_path.open("rb") as stdin_f:
        proc = subprocess.run(
            ["/usr/local/bin/build_grammar", stem],
            stdin=stdin_f,
            cwd=str(out_gram.parent),
            check=True,
            capture_output=True,
        )
    if proc.stderr:
        sys.stderr.write(proc.stderr.decode("utf-8", errors="ignore"))
    header = out_gram.read_bytes()[:32]
    if not header.startswith(MAGIC):
        raise RuntimeError(f"产物缺少 {MAGIC!r} 文件头：{header[:20]!r}")
    return out_gram.stat().st_size


def sha256_file(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def rescale_to_octagram(
    items: list[tuple[str, float]],
    log_min: float,
    log_max: float,
    rear_offset: float,
) -> list[str]:
    if not items:
        return []
    non_rear = [s for k, s in items if not k.endswith("$")]
    min_s = min(non_rear) if non_rear else min(s for _, s in items)
    max_s = max(non_rear) if non_rear else max(s for _, s in items)
    span = max(1e-6, max_s - min_s)
    out: list[str] = []
    for k, s in items:
        norm = max(0.0, min(1.0, (s - min_s) / span))
        target_lw = log_min + norm * (log_max - log_min)
        if k.endswith("$"):
            target_lw = max(1.0, target_lw + rear_offset)
        out.append(f"{k}\t{max(1, int(round(math.exp(target_lw))))}")
    return out


def build_pure_unigram_lines(
    vocab_path: pathlib.Path,
    existing_keys: set[str],
    top_k: int,
    min_len: int,
    max_len: int,
    uni_log_min: float,
    uni_log_max: float,
    add_rear: bool,
    rear_offset: float,
) -> list[str]:
    """为纯蒸馏模型补充低权重高频整词（Unigram）托底，直接映射到独立 octagram 对数权重区间，
    绝不压缩或干扰已有 bigram 搭配权重，专攻 3~4 字独立词拼写纠错反杀。"""
    if top_k <= 0 or not vocab_path.exists():
        return []

    candidates: list[tuple[str, int]] = []
    seen: set[str] = set()
    with vocab_path.open("r", encoding="utf-8", errors="ignore") as vf:
        for line in vf:
            parts = line.strip().split()
            if not parts:
                continue
            w = parts[0]
            if not (min_len <= len(w) <= max_len) or not CJK_ONLY_RE.match(w):
                continue
            if w in existing_keys or w in seen:
                continue
            try:
                freq = max(1, int(parts[1])) if len(parts) >= 2 else 10
            except ValueError:
                freq = 10
            seen.add(w)
            candidates.append((w, freq))

    candidates.sort(key=lambda x: (-x[1], x[0]))
    selected = candidates[:top_k]
    if not selected:
        return []

    log_freqs = [math.log1p(f) for _, f in selected]
    min_lf = min(log_freqs)
    max_lf = max(log_freqs)
    span = max(1e-6, max_lf - min_lf)

    out: list[str] = []
    rear_added = 0
    probe_words = ("什么时候", "不客气", "欢迎光临", "生日快乐", "好好吃饭", "手机没电", "计算机科学")
    probe_hits: list[str] = []
    for (w, _f), lf in zip(selected, log_freqs):
        norm = max(0.0, min(1.0, (lf - min_lf) / span))
        lw = uni_log_min + norm * (uni_log_max - uni_log_min)
        out.append(f"{w}\t{max(1, int(round(math.exp(lw))))}")
        if w in probe_words:
            probe_hits.append(f"{w}(lw={lw:.2f})")
        if add_rear:
            rk = f"{w}$"
            if rk not in existing_keys:
                rlw = max(1.0, lw + rear_offset)
                out.append(f"{rk}\t{max(1, int(round(math.exp(rlw))))}")
                rear_added += 1

    print(
        f"[pure-unigram] added={len(selected):,} rear_added={rear_added:,} len=[{min_len}..{max_len}] "
        f"log_range=[{uni_log_min:.2f}, {uni_log_max:.2f}] probes={probe_hits}",
        flush=True,
    )
    return out


def pack_by_target_mb(
    scaled_lines: list[str],
    out_gram: pathlib.Path,
    tmp_tsv: pathlib.Path,
    target_mb: float,
) -> dict:
    total_avail = len(scaled_lines)
    if target_mb <= 0:
        est_k = total_avail
    else:
        target_bytes = int(target_mb * 1024 * 1024)
        est_k = min(total_avail, max(50_000, int(target_bytes / 16.5)))

    actual_bytes = 0
    for round_idx in range(2):
        tmp_tsv.write_text("\n".join(scaled_lines[:est_k]) + "\n", encoding="utf-8")
        actual_bytes = run_build_grammar(tmp_tsv, out_gram)
        actual_mb = actual_bytes / (1024 * 1024)
        print(
            f"[distill-pack] {out_gram.name} round={round_idx + 1} entries={est_k:,}/{total_avail:,} -> {actual_mb:.2f} MB",
            flush=True,
        )
        if target_mb <= 0 or abs(actual_bytes - target_bytes) / target_bytes <= 0.08 or est_k == total_avail:
            break
        bpe = actual_bytes / max(1, est_k)
        est_k = min(total_avail, max(50_000, int(target_bytes / bpe)))

    return {
        "file": out_gram.name,
        "actual_bytes": actual_bytes,
        "actual_mb": round(actual_bytes / (1024 * 1024), 2),
        "entries": est_k,
        "total_avail": total_avail,
        "sha256": sha256_file(out_gram),
    }


def load_distilled_maps(
    tsv_paths: list[pathlib.Path],
    min_cond_lp: float,
    min_pmi: float,
) -> tuple[dict[str, tuple[float, float]], list[tuple[str, float]], dict[str, int]]:
    """合并读取 V1/V2 蒸馏缓存，按当前双门槛过滤（支持 CPU 秒级重调门槛）。"""
    best_pair: dict[str, tuple[float, float]] = {}
    eos_items: dict[str, float] = {}
    per_file_added: dict[str, int] = {}

    for path in tsv_paths:
        if not path.exists():
            continue
        before = len(best_pair)
        with path.open("r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                parts = line.rstrip("\n").split("\t")
                if len(parts) < 4:
                    continue
                key = parts[0]
                try:
                    clp = float(parts[2])
                    pmi = float(parts[3])
                except ValueError:
                    continue
                if key.endswith("$"):
                    word = key[:-1]
                    if not (2 <= len(word) <= 4):
                        continue
                    prev = eos_items.get(key)
                    if prev is None or clp > prev:
                        eos_items[key] = clp
                    continue
                if clp < min_cond_lp or pmi < min_pmi:
                    continue
                prev = best_pair.get(key)
                if prev is None or (clp + 0.5 * pmi) > (prev[0] + 0.5 * prev[1]):
                    best_pair[key] = (clp, pmi)
        per_file_added[path.name] = len(best_pair) - before

    pure_items: list[tuple[str, float]] = [
        (k, (0.65 * clp + 0.35 * min(12.0, pmi)))
        for k, (clp, pmi) in best_pair.items()
    ]
    for k, clp in eos_items.items():
        pure_items.append((k, clp))
    pure_items.sort(key=lambda x: (-x[1], x[0]))
    print(
        f"[distill-merge] pairs={len(best_pair):,} eos={len(eos_items):,} total={len(pure_items):,} "
        f"unique_added={per_file_added}",
        flush=True,
    )
    return best_pair, pure_items, per_file_added


def build_fused_entries(
    ranked_tsv: pathlib.Path,
    distilled_map: dict[str, tuple[float, float]],
    corpus_min_count: int,
    llm_bonus: float,
    llm_only_base: float,
    drop_single_char_rear: bool,
    vocab_path: pathlib.Path | None = None,
    unigram_top_k: int = 0,
    unigram_base: float = 2.0,
) -> list[tuple[str, float]]:
    """可选：融合 v5 原生频次语料与 lm_head 高置信度蒸馏表。"""
    scores: dict[str, float] = {}
    corpus_seen = 0
    dropped_single_rear = 0

    with ranked_tsv.open("r", encoding="utf-8", errors="ignore") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 2:
                continue
            key = parts[0]
            try:
                cnt = int(parts[1])
            except ValueError:
                continue
            if drop_single_char_rear and key.endswith("$") and len(key[:-1]) < 2:
                dropped_single_rear += 1
                continue
            if cnt < corpus_min_count and key not in distilled_map:
                continue
            s = math.log(max(1.0, float(cnt)))
            llm = distilled_map.get(key)
            if llm is not None:
                clp, pmi = llm
                lift = llm_bonus * max(0.0, min(1.5, (clp + 6.0) / 4.0 + pmi / 10.0))
                s += lift
            scores[key] = s
            corpus_seen += 1

    llm_added = 0
    for key, (clp, pmi) in distilled_map.items():
        if key in scores:
            continue
        strength = max(0.0, min(1.5, (clp + 6.0) / 4.0 + pmi / 10.0))
        scores[key] = llm_only_base + llm_bonus * strength
        llm_added += 1

    uni_added = 0
    if unigram_top_k > 0 and vocab_path is not None and vocab_path.exists():
        with vocab_path.open("r", encoding="utf-8", errors="ignore") as vf:
            for line in vf:
                if uni_added >= unigram_top_k:
                    break
                parts = line.strip().split()
                if not parts:
                    continue
                w = parts[0]
                if not (2 <= len(w) <= 4) or not CJK_ONLY_RE.match(w) or w in scores:
                    continue
                try:
                    freq = max(1, int(parts[1])) if len(parts) >= 2 else 10
                except ValueError:
                    freq = 10
                scores[w] = unigram_base + 0.15 * math.log1p(freq)
                uni_added += 1

    fused = sorted(scores.items(), key=lambda x: (-x[1], x[0]))
    print(
        f"[fuse] corpus_kept={corpus_seen:,} dropped_single_char_rear={dropped_single_rear:,} "
        f"llm_added_new={llm_added:,} unigram_added={uni_added:,} fused_total={len(fused):,}",
        flush=True,
    )
    return fused


def _load_done_set(done_path: pathlib.Path, label: str) -> set[str]:
    if not done_path.exists():
        return set()
    done_set = {line.strip() for line in done_path.read_text(encoding="utf-8").splitlines() if line.strip()}
    print(f"[{label}] resumed {len(done_set):,} completed contexts from {done_path}", flush=True)
    return done_set


def main() -> int:
    work_dir = pathlib.Path("/work")
    out_dir = pathlib.Path("/output/distill")
    out_dir.mkdir(parents=True, exist_ok=True)

    ranked_tsv = work_dir / "ranked_ngrams.tsv"
    vocab_path = work_dir / "wanwen_vocab.txt"
    if not ranked_tsv.exists() or not vocab_path.exists():
        raise RuntimeError("请先运行一阶段生成 /work/ranked_ngrams.tsv 和 /work/wanwen_vocab.txt。")

    model_id = os.environ.get("DISTILL_MODEL", os.environ.get("RESCORE_MODEL", "Qwen/Qwen3.5-9B-Base"))
    use_4bit = os.environ.get("DISTILL_4BIT", "1") != "0"
    top_ctx = int(os.environ.get("DISTILL_TOP_CTX", "30000"))
    batch_size = int(os.environ.get("DISTILL_BATCH_SIZE", "16"))
    min_cond_lp = float(os.environ.get("DISTILL_MIN_COND_LP", "-5.65"))
    min_pmi = float(os.environ.get("DISTILL_MIN_PMI", "2.35"))
    eos_min_logp = float(os.environ.get("DISTILL_EOS_MIN_LOGP", "-2.2"))
    topk_per_ctx = int(os.environ.get("DISTILL_TOPK_PER_CTX", "80"))

    enable_v2 = os.environ.get("DISTILL_ENABLE_V2", "1") != "0"
    v2_top_ctx = int(os.environ.get("DISTILL_V2_TOP_CTX", "15000"))
    v2_top_t1 = int(os.environ.get("DISTILL_V2_TOP_T1", "6"))
    v2_t1_min_lp = float(os.environ.get("DISTILL_V2_T1_MIN_LP", "-5.5"))

    log_min = float(os.environ.get("OCTAGRAM_LOG_MIN", "10.5"))
    log_max = float(os.environ.get("OCTAGRAM_LOG_MAX", "17.5"))
    rear_offset = float(os.environ.get("REAR_LOG_OFFSET", "-2.5"))

    pure_uni_top_k = int(os.environ.get("PURE_UNIGRAM_TOP_K", "0"))
    pure_uni_min_len = int(os.environ.get("PURE_UNIGRAM_MIN_LEN", "3"))
    pure_uni_max_len = int(os.environ.get("PURE_UNIGRAM_MAX_LEN", "4"))
    pure_uni_log_min = float(os.environ.get("PURE_UNIGRAM_LOG_MIN", "8.5"))
    pure_uni_log_max = float(os.environ.get("PURE_UNIGRAM_LOG_MAX", "10.5"))
    pure_uni_add_rear = os.environ.get("PURE_UNIGRAM_ADD_REAR", "0") == "1"

    enable_fuse = os.environ.get("DISTILL_ENABLE_FUSE", "0") == "1"
    corpus_min_cnt = int(os.environ.get("FUSE_CORPUS_MIN_COUNT", "3"))
    llm_bonus = float(os.environ.get("FUSE_LLM_BONUS", "1.2"))
    llm_only_base = float(os.environ.get("FUSE_LLM_ONLY_BASE", "1.8"))
    unigram_top_k = int(os.environ.get("FUSE_UNIGRAM_TOP_K", "0"))
    unigram_base = float(os.environ.get("FUSE_UNIGRAM_BASE", "2.0"))
    tiers = [t.strip() for t in os.environ.get("TIERS", "lite").split(",") if t.strip()]
    skip_gpu = os.environ.get("DISTILL_PACK_ONLY", "0") == "1"

    distill_v1_tsv = work_dir / "distilled_ngrams.tsv"
    done_v1_path = work_dir / "distilled_ctx.done"
    distill_v2_tsv = work_dir / "distilled_ngrams_v2.tsv"
    done_v2_path = work_dir / "distilled_v2_ctx.done"

    if not skip_gpu:
        vocab = load_vocab_set(vocab_path)
        ctx_words = select_context_words(ranked_tsv, vocab, max(top_ctx, v2_top_ctx if enable_v2 else 0))

        done_v1 = _load_done_set(done_v1_path, "distill-v1")
        pending_v1 = [w for w in ctx_words[:top_ctx] if w not in done_v1]

        pending_v2: list[str] = []
        if enable_v2:
            done_v2 = _load_done_set(done_v2_path, "distill-v2")
            pending_v2 = [w for w in ctx_words[:v2_top_ctx] if w not in done_v2]

        if not pending_v1 and not pending_v2:
            print("[distill] V1 & V2 contexts already distilled, skipping GPU pass!", flush=True)
        else:
            if not torch.cuda.is_available():
                raise RuntimeError("未检测到可用 CUDA GPU，请确认已使用 --profile gpu 启动并透传 GPU。")
            tokenizer, model = load_model(model_id, use_4bit)
            full_prior_lp = compute_full_unconditional_prior(tokenizer, model)

            if pending_v1:
                run_distillation_v1(
                    tokenizer=tokenizer,
                    model=model,
                    full_prior_lp=full_prior_lp,
                    pending=pending_v1,
                    vocab=vocab,
                    distill_tsv=distill_v1_tsv,
                    done_path=done_v1_path,
                    batch_size=batch_size,
                    min_cond_lp=min_cond_lp,
                    min_pmi=min_pmi,
                    eos_min_logp=eos_min_logp,
                    topk_per_ctx=topk_per_ctx,
                )
            else:
                print("[distill-v1] all V1 contexts already done, reusing cache.", flush=True)

            if enable_v2 and pending_v2:
                run_distillation_v2(
                    tokenizer=tokenizer,
                    model=model,
                    full_prior_lp=full_prior_lp,
                    pending=pending_v2,
                    vocab=vocab,
                    distill_v2_tsv=distill_v2_tsv,
                    done_v2_path=done_v2_path,
                    batch_size=batch_size,
                    min_cond_lp=min_cond_lp,
                    min_pmi=min_pmi,
                    v2_top_t1=v2_top_t1,
                    v2_t1_min_lp=v2_t1_min_lp,
                )
            elif enable_v2:
                print("[distill-v2] all V2 contexts already done, reusing cache.", flush=True)

            del model
            torch.cuda.empty_cache()
    else:
        print(
            f"[distill] DISTILL_PACK_ONLY=1, reusing caches: v1={distill_v1_tsv.exists()} v2={distill_v2_tsv.exists()}",
            flush=True,
        )

    tsv_inputs = [distill_v1_tsv]
    if enable_v2 and distill_v2_tsv.exists():
        tsv_inputs.append(distill_v2_tsv)
    if not any(p.exists() for p in tsv_inputs):
        raise RuntimeError(f"未找到蒸馏缓存 {distill_v1_tsv}")

    distilled_map, pure_items, per_file_added = load_distilled_maps(tsv_inputs, min_cond_lp, min_pmi)
    tag = "pure_distill_v2" if (enable_v2 and distill_v2_tsv.exists()) else "pure_distill"
    _print_canary_report(tag, pure_items)

    # 1) 纯蒸馏紧凑模型（不设死体积目标，宁缺毋滥；可选附加独立区间的高频整词托底）
    pure_name = "wanwen-distill-v2-zh-hans.gram" if (enable_v2 and distill_v2_tsv.exists()) else "wanwen-distill-zh-hans.gram"
    pure_scaled = rescale_to_octagram(pure_items, log_min, log_max, rear_offset)
    if pure_uni_top_k > 0:
        existing_keys = {k for k, _ in pure_items}
        pure_scaled.extend(
            build_pure_unigram_lines(
                vocab_path=vocab_path,
                existing_keys=existing_keys,
                top_k=pure_uni_top_k,
                min_len=pure_uni_min_len,
                max_len=pure_uni_max_len,
                uni_log_min=pure_uni_log_min,
                uni_log_max=pure_uni_log_max,
                add_rear=pure_uni_add_rear,
                rear_offset=rear_offset,
            )
        )
    pure_info = pack_by_target_mb(
        pure_scaled,
        out_dir / pure_name,
        work_dir / "distill-pure.tsv",
        target_mb=0.0,
    )

    # 2) 可选：v5 语料 + 大模型融合模型（默认关闭，仅当 DISTILL_ENABLE_FUSE=1 时产出）
    fused_results = []
    if enable_fuse:
        fused_items = build_fused_entries(
            ranked_tsv=ranked_tsv,
            distilled_map=distilled_map,
            corpus_min_count=corpus_min_cnt,
            llm_bonus=llm_bonus,
            llm_only_base=llm_only_base,
            drop_single_char_rear=True,
            vocab_path=vocab_path,
            unigram_top_k=unigram_top_k,
            unigram_base=unigram_base,
        )
        _print_canary_report("fused", fused_items)
        fused_scaled = rescale_to_octagram(fused_items, log_min, log_max, rear_offset)

        for tier in tiers:
            if tier not in TIER_TARGETS_MB:
                raise ValueError(f"未知档位: {tier}")
            fused_results.append(
                pack_by_target_mb(
                    fused_scaled,
                    out_dir / f"wanwen-fused-{tier}-zh-hans.gram",
                    work_dir / f"distill-fused-{tier}.tsv",
                    target_mb=TIER_TARGETS_MB[tier],
                )
            )

    manifest = {
        "magic": MAGIC.decode("ascii"),
        "mode": "lm_head_distill_v2" if (enable_v2 and distill_v2_tsv.exists()) else "lm_head_distill",
        "model": model_id,
        "use_4bit": use_4bit,
        "top_ctx": top_ctx,
        "enable_v2": enable_v2,
        "v2_top_ctx": v2_top_ctx,
        "v2_top_t1": v2_top_t1,
        "v2_t1_min_lp": v2_t1_min_lp,
        "min_cond_lp": min_cond_lp,
        "min_pmi": min_pmi,
        "eos_min_logp": eos_min_logp,
        "unique_added_per_cache": per_file_added,
        "enable_fuse": enable_fuse,
        "weight_log_range": [log_min, log_max],
        "rear_log_offset": rear_offset,
        "pure_distill": pure_info,
        "fused_tiers": fused_results,
    }
    manifest_path = out_dir / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"[distill] ALL DONE -> {manifest_path}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
