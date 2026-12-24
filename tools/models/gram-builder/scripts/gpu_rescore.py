#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 Wanwen IME
# SPDX-License-Identifier: GPL-3.0-or-later
"""二阶段 GPU LLM 条件转移概率精洗（单次前向计算真实 log P(target | context)）。

适配 RTX 3060 12G：
- 默认以 4-bit NF4 加载官方基座模型 `Qwen/Qwen3.5-9B-Base`；
- 读取一阶段 `/work/ranked_ngrams.tsv`（含 `key\tweight\tctx\ttgt` 切分边界）；
- 将 `ctx` 部分掩码，只累加 `tgt` 的条件对数概率并按 `len(tgt)` 汉字数归一化，与 `librime-octagram` 查询语义完全对齐；
- 内置断点续跑，超参全通过环境变量开放，支持秒级扫参重打包。
"""
from __future__ import annotations

import hashlib
import json
import math
import os
import pathlib
import subprocess
import sys

import torch
import torch.nn.functional as F
from tqdm import tqdm
from transformers import AutoModelForCausalLM, AutoTokenizer, BitsAndBytesConfig

MAGIC = b"Rime::Grammar/1.0"
TIER_TARGETS_MB = {
    "lite": 30.0,
    "balanced": 40.0,
    "plus": 50.0,
}

OCTAGRAM_LOG_MIN = float(os.environ.get("OCTAGRAM_LOG_MIN", "8.8"))
OCTAGRAM_LOG_MAX = float(os.environ.get("OCTAGRAM_LOG_MAX", "14.5"))
REAR_LOG_OFFSET = float(os.environ.get("REAR_LOG_OFFSET", "-2.5"))


def load_model(model_id: str, use_4bit: bool):
    print(f"[gpu] loading tokenizer & model: {model_id} (4bit={use_4bit})", flush=True)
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


@torch.inference_mode()
def score_conditional_batch(tokenizer, model, pairs: list[tuple[str, str]]) -> list[float]:
    """计算真实条件转移对数概率：sum_{t in tgt} log P(t | ctx, tgt_<t) / len(tgt)。"""
    pad_id = tokenizer.pad_token_id if tokenizer.pad_token_id is not None else 0
    full_seqs: list[list[int]] = []
    start_indices: list[int] = []

    for ctx, tgt in pairs:
        ctx_ids = tokenizer.encode(ctx, add_special_tokens=True)
        full_ids = tokenizer.encode(ctx + tgt, add_special_tokens=True)
        if len(full_ids) > 24:
            full_ids = full_ids[:24]
        # 计算公共前缀长度；若 BPE 跨边界合并导致前缀缩短，仍确保至少对末尾 1 个 token 打分
        cp = 0
        lim = min(len(ctx_ids), len(full_ids))
        while cp < lim and ctx_ids[cp] == full_ids[cp]:
            cp += 1
        start_idx = max(1, min(cp, len(full_ids) - 1)) if len(full_ids) >= 2 else 1
        full_seqs.append(full_ids)
        start_indices.append(start_idx)

    max_len = max((len(s) for s in full_seqs), default=2)
    max_len = max(2, max_len)
    bsz = len(full_seqs)

    input_ids = torch.full((bsz, max_len), pad_id, dtype=torch.long)
    attn_mask = torch.zeros((bsz, max_len), dtype=torch.long)
    tgt_mask = torch.zeros((bsz, max_len), dtype=torch.float32)

    for i, (seq, s_idx) in enumerate(zip(full_seqs, start_indices)):
        L = len(seq)
        input_ids[i, :L] = torch.tensor(seq, dtype=torch.long)
        attn_mask[i, :L] = 1
        if s_idx < L:
            tgt_mask[i, s_idx:L] = 1.0

    input_ids = input_ids.to(model.device)
    attn_mask = attn_mask.to(model.device)
    tgt_mask = tgt_mask.to(model.device)

    logits = model(input_ids=input_ids, attention_mask=attn_mask).logits
    shift_logits = logits[:, :-1, :].float()
    shift_labels = input_ids[:, 1:]
    shift_tgt_mask = tgt_mask[:, 1:]

    log_probs = F.log_softmax(shift_logits, dim=-1)
    token_lp = log_probs.gather(dim=-1, index=shift_labels.unsqueeze(-1)).squeeze(-1)
    sum_lp = (token_lp * shift_tgt_mask).sum(dim=-1).detach().cpu().tolist()
    return [float(lp) / max(1, len(tgt)) for lp, (_, tgt) in zip(sum_lp, pairs)]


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


def rescale_entries_for_octagram(entries: list[tuple[str, int]]) -> list[str]:
    if not entries:
        return []
    parsed: list[tuple[str, float, bool]] = []
    min_lw = float("inf")
    max_lw = float("-inf")
    for key, w in entries:
        is_rear = key.endswith("$")
        lw = math.log(max(1.0, float(w)))
        if not is_rear:
            if lw < min_lw:
                min_lw = lw
            if lw > max_lw:
                max_lw = lw
        parsed.append((key, lw, is_rear))

    if min_lw == float("inf"):
        min_lw = min(x[1] for x in parsed)
        max_lw = max(x[1] for x in parsed)
    span = max(1e-6, max_lw - min_lw)

    out: list[str] = []
    for key, lw, is_rear in parsed:
        norm = max(0.0, min(1.0, (lw - min_lw) / span))
        target_lw = OCTAGRAM_LOG_MIN + norm * (OCTAGRAM_LOG_MAX - OCTAGRAM_LOG_MIN)
        if is_rear:
            target_lw = max(1.0, target_lw + REAR_LOG_OFFSET)
        scaled_w = max(1, int(round(math.exp(target_lw))))
        out.append(f"{key}\t{scaled_w}")
    return out


def pack_tier(
    all_lines: list[str],
    tier: str,
    target_mb: float,
    work_dir: pathlib.Path,
    out_dir: pathlib.Path,
) -> dict:
    total_avail = len(all_lines)
    target_bytes = int(target_mb * 1024 * 1024)
    est_k = min(total_avail, max(50_000, int(target_bytes / 16.5)))

    out_gram = out_dir / f"wanwen-llm-{tier}-zh-hans.gram"
    tier_tsv = work_dir / f"llm-tier-{tier}.tsv"

    actual_bytes = 0
    for round_idx in range(2):
        tier_tsv.write_text("\n".join(all_lines[:est_k]) + "\n", encoding="utf-8")
        actual_bytes = run_build_grammar(tier_tsv, out_gram)
        actual_mb = actual_bytes / (1024 * 1024)
        print(
            f"[gpu-pack] [{tier}] round={round_idx + 1} entries={est_k:,}/{total_avail:,} -> {actual_mb:.2f} MB (target {target_mb:.1f} MB)",
            flush=True,
        )
        if abs(actual_bytes - target_bytes) / target_bytes <= 0.08 or est_k == total_avail:
            break
        bytes_per_entry = actual_bytes / max(1, est_k)
        est_k = min(total_avail, max(50_000, int(target_bytes / bytes_per_entry)))

    return {
        "tier": tier,
        "file": out_gram.name,
        "target_mb": target_mb,
        "actual_bytes": actual_bytes,
        "actual_mb": round(actual_bytes / (1024 * 1024), 2),
        "entries": est_k,
        "total_avail": total_avail,
        "weight_log_range": [OCTAGRAM_LOG_MIN, OCTAGRAM_LOG_MAX],
        "rear_log_offset": REAR_LOG_OFFSET,
        "sha256": sha256_file(out_gram),
    }


def _fallback_split(key: str) -> tuple[str, str]:
    base = key[:-1] if key.endswith("$") else key
    mid = max(1, len(base) // 2)
    return base[:mid], base[mid:]


def main() -> int:
    work_dir = pathlib.Path("/work")
    out_dir = pathlib.Path("/output/llm")
    out_dir.mkdir(parents=True, exist_ok=True)

    src_tsv = work_dir / "ranked_ngrams.tsv"
    if not src_tsv.exists():
        raise RuntimeError(f"未找到一阶段统计文件 {src_tsv}，请先运行一阶段 gram-builder。")

    model_id = os.environ.get("RESCORE_MODEL", "Qwen/Qwen3.5-9B-Base")
    use_4bit = os.environ.get("RESCORE_4BIT", "1") != "0"
    top_k = int(os.environ.get("RESCORE_TOP_K", "800000"))
    batch_size = int(os.environ.get("RESCORE_BATCH_SIZE", "48"))
    drop_quantile = float(os.environ.get("RESCORE_DROP_QUANTILE", "0.10"))
    min_logp_floor = float(os.environ.get("RESCORE_MIN_LOGP_FLOOR", "-9.5"))
    llm_alpha = float(os.environ.get("RESCORE_LLM_ALPHA", "0.35"))
    tiers = [t.strip() for t in os.environ.get("TIERS", "lite,balanced,plus").split(",") if t.strip()]

    head_entries: list[tuple[str, int, str, str]] = []
    tail_entries: list[tuple[str, int]] = []
    with src_tsv.open("r", encoding="utf-8") as f:
        for i, line in enumerate(f):
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 2:
                continue
            key = parts[0]
            weight = int(parts[1])
            if i < top_k:
                if len(parts) >= 4 and parts[2] and parts[3]:
                    ctx, tgt = parts[2], parts[3]
                else:
                    ctx, tgt = _fallback_split(key)
                head_entries.append((key, weight, ctx, tgt))
            else:
                tail_entries.append((key, weight))

    # v3 条件转移概率缓存（key 为 ctx|tgt，避免与旧整句缓存混用）
    ckpt_path = work_dir / "gpu_rescore_cond_v3.tsv"
    scored_map: dict[str, float] = {}
    if ckpt_path.exists():
        with ckpt_path.open("r", encoding="utf-8") as f:
            for line in f:
                p = line.rstrip("\n").split("\t")
                if len(p) == 2:
                    scored_map[p[0]] = float(p[1])
        print(f"[gpu] resumed {len(scored_map):,} cached conditional scores from {ckpt_path}", flush=True)

    unique_pairs: list[tuple[str, str]] = sorted(
        {
            (ctx, tgt)
            for _, _, ctx, tgt in head_entries
            if f"{ctx}|{tgt}" not in scored_map
        }
    )

    if unique_pairs:
        if not torch.cuda.is_available():
            raise RuntimeError("未检测到可用 CUDA GPU，请确认已安装 NVIDIA Container Toolkit 并使用 --profile gpu 启动。")
        tokenizer, model = load_model(model_id, use_4bit)
        with ckpt_path.open("a", encoding="utf-8") as ckpt_f:
            for start in tqdm(range(0, len(unique_pairs), batch_size), desc="GPU conditional scoring"):
                batch = unique_pairs[start : start + batch_size]
                lps = score_conditional_batch(tokenizer, model, batch)
                for (ctx, tgt), lp in zip(batch, lps):
                    pk = f"{ctx}|{tgt}"
                    scored_map[pk] = lp
                    ckpt_f.write(f"{pk}\t{lp:.4f}\n")
                if (start // batch_size) % 200 == 0:
                    ckpt_f.flush()
        del model
        torch.cuda.empty_cache()

    head_lps = sorted(
        scored_map[f"{ctx}|{tgt}"]
        for _, _, ctx, tgt in head_entries
        if f"{ctx}|{tgt}" in scored_map
    )
    median_lp = head_lps[len(head_lps) // 2] if head_lps else -3.0
    if head_lps and 0.0 < drop_quantile < 0.5:
        q_idx = min(len(head_lps) - 1, max(0, int(len(head_lps) * drop_quantile)))
        effective_min_logp = max(min_logp_floor, head_lps[q_idx])
    else:
        effective_min_logp = min_logp_floor
    print(
        f"[gpu] head_lps={len(head_lps):,} median_lp={median_lp:.4f} drop_quantile={drop_quantile} effective_min_logp={effective_min_logp:.4f} llm_alpha={llm_alpha}",
        flush=True,
    )

    fused_head: list[tuple[float, str, int]] = []
    dropped = 0
    for key, orig_w, ctx, tgt in head_entries:
        lp = scored_map.get(f"{ctx}|{tgt}", -10.0)
        if lp < effective_min_logp:
            dropped += 1
            continue
        centered = max(-2.0, min(2.0, lp - median_lp))
        boost = math.exp(centered * llm_alpha)
        new_w = max(1, int(round(orig_w * boost)))
        rank_score = math.log1p(orig_w) + centered * llm_alpha
        fused_head.append((rank_score, key, new_w))

    fused_head.sort(key=lambda x: x[0], reverse=True)
    combined_entries: list[tuple[str, int]] = [(k, w) for _, k, w in fused_head]
    for key, orig_w in tail_entries:
        combined_entries.append((key, max(1, int(round(orig_w * 0.85)))))

    fused_lines = rescale_entries_for_octagram(combined_entries)

    llm_tsv = work_dir / "ranked_ngrams_llm.tsv"
    llm_tsv.write_text("\n".join(fused_lines) + "\n", encoding="utf-8")
    print(
        f"[gpu] head_kept={len(fused_head):,} dropped_noise={dropped:,} tail_appended={len(tail_entries):,} total_avail={len(fused_lines):,}",
        flush=True,
    )

    results = []
    for tier in tiers:
        if tier not in TIER_TARGETS_MB:
            raise ValueError(f"未知档位: {tier}")
        results.append(pack_tier(fused_lines, tier, TIER_TARGETS_MB[tier], work_dir, out_dir))

    manifest = {
        "magic": MAGIC.decode("ascii"),
        "scoring_mode": "conditional_logp_per_char",
        "rescore_model": model_id,
        "rescore_4bit": use_4bit,
        "top_k_evaluated": len(head_entries),
        "head_kept": len(fused_head),
        "tail_appended": len(tail_entries),
        "dropped_noise": dropped,
        "drop_quantile": drop_quantile,
        "llm_alpha": llm_alpha,
        "effective_min_logp": round(effective_min_logp, 4),
        "weight_log_range": [OCTAGRAM_LOG_MIN, OCTAGRAM_LOG_MAX],
        "rear_log_offset": REAR_LOG_OFFSET,
        "tiers": results,
    }
    manifest_path = out_dir / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"[gpu] ALL DONE -> {manifest_path}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
