# 万文输入法 · 模型蒸馏与 `.gram` 语法模型黄金复现手册

> **现行黄金路径（唯一推荐）**：词表强对齐 → 基座 LLM `lm_head` **V1 单 token + V2 双 token 一阶展开直接蒸馏**（`scripts/lm_head_distill.py`）→ 离线缓存 `distilled_ngrams*.tsv` → **一份缓存双向产出**（RIME 语法模型 `wanwen-distill-v2-zh-hans.gram` + 客户端词级联想表 `word-next.tsv`）。
>
> **存储与安全红线**：所有大体积缓存、语料、HF 权重与产物一律放在 `D:\wanwen-gram-work`（`DATA_ROOT`），**严禁写入 `E:`**；`HF_TOKEN` 仅允许运行时通过环境变量透传，严禁写入任何仓库文件或日志。

---

## 1. 为什么放弃旧路径，改用 `lm_head` V1+V2 纯蒸馏

| 方案 | 脚本 | 结论 | 原因 |
| --- | --- | --- | --- |
| 纯语料共现统计 | `build_gram.py` | 仅作一阶段词表/高频上下文种子 | 网页语料噪声多、口语搭配长尾断层，容易触发 `librime-octagram` 的 `-6.0` 未命中惩罚台阶 |
| 逐对 LLM 重打分 | `gpu_rescore.py` | 已淘汰（保留作对照） | 逐对前向慢 5–10 倍，且召回上限被一阶段语料候选池卡死 |
| **`lm_head` V1+V2 直接蒸馏** | **`lm_head_distill.py`** | **现行黄金路径** | 一次前向读出全词表条件概率与 PMI；V2 一阶展开补齐 2-token 核心短语（如「数字孪生」「喝一杯热茶」）；支持断点续跑与 **0 GPU 秒级重打包** |

---

## 2. 一份缓存，双向产出

蒸馏完成后会在 `D:\wanwen-gram-work\work\` 留下两份 6 列缓存（`key\teff\tclp\tpmi\tctx\ttgt`）：
- `distilled_ngrams.tsv`（V1 单 token 续接）
- `distilled_ngrams_v2.tsv`（V2 双 token 一阶展开）

后续调参或重建资产**均无需再开 GPU**：
1. **RIME 语法模型**：`DISTILL_PACK_ONLY=1` 秒级重打包 `output/distill/wanwen-distill-v2-zh-hans.gram`；
2. **客户端冷启动词级联想**：运行 `tools/predict/build_word_next_from_corpus.py` 秒级生成 `word-next.tsv`（默认 8,500 词 × 5 后继，约 364 KB）。

---

## 3. 完整复现步骤（RTX 3060 12G / Windows Docker Desktop WSL2）

在 `tools/models/gram-builder` 目录执行：

### 步骤 A：一阶段生成词表与上下文种子（已有缓存可跳过）

从万文内置词典提取 `wanwen_vocab.txt`，并生成高频上下文种子 `ranked_ngrams.tsv`：

```powershell
docker compose up --build gram-builder
```

若 `D:\wanwen-gram-work\work\wanwen_vocab.txt` 与 `ranked_ngrams.tsv` 已存在，直接跳到步骤 B。

### 步骤 B：二阶段 GPU 蒸馏（V1 + V2，支持断点续跑）

默认基座 `Qwen/Qwen3.5-9B-Base`（4-bit NF4 约占 5.5–6 GB 显存；也可切 `Qwen/Qwen3-14B-Base`，约 8.3 GB）：

```powershell
# 默认使用已验证的黄金参数（自动断点续跑，跑完后自动编译 .gram）
docker compose --profile gpu up --build gram-distill-gpu
```

### 步骤 C：0 GPU 秒级调参重打包（调整门槛或权重区间时）

```powershell
$env:DISTILL_PACK_ONLY="1"
$env:DISTILL_MIN_COND_LP="-5.65"
$env:DISTILL_MIN_PMI="2.35"
$env:OCTAGRAM_LOG_MIN="10.5"
$env:OCTAGRAM_LOG_MAX="17.5"
$env:REAR_LOG_OFFSET="-2.5"
docker compose --profile gpu up gram-distill-gpu
```

---

## 4. 已验证的黄金参数基线

| 参数 | 默认值 | 作用说明 |
| --- | --- | --- |
| `DISTILL_MODEL` | `Qwen/Qwen3.5-9B-Base` | 4-bit NF4（`DISTILL_4BIT=1`）基座模型 |
| `DISTILL_TOP_CTX` | `30000` | V1 覆盖的高频上下文词数 |
| `DISTILL_V2_TOP_CTX` | `15000` | V2 双 token 一阶展开的高频上下文词数（`DISTILL_V2_TOP_T1=6`） |
| `DISTILL_MIN_COND_LP` | `-5.65` | 最低条件对数概率门槛，防弱搭配污染 |
| `DISTILL_MIN_PMI` | `2.35` | 最低点互信息门槛，抑制「的/了/是」泛滥 |
| `DISTILL_EOS_MIN_LOGP` | `-2.2` | 仅对 2–4 字词生成句尾 `$` 标记，严格丢弃单字 `$` |
| `OCTAGRAM_LOG_MIN / MAX` | `10.5 / 17.5` | 映射到 `librime-octagram` 的对数权重区间 |
| `REAR_LOG_OFFSET` | `-2.5` | 句尾 `$` 降权偏置，对冲 `rear_penalty=-10` 宽松 5 分的问题 |
| `DISTILL_ENABLE_FUSE` | `0` | 默认关闭语料融合，输出纯蒸馏精品模型 `wanwen-distill-v2-zh-hans.gram` |

---

## 5. 验收与 L2 评测闭环

1. **金丝雀自检**：`lm_head_distill.py` 打包时会打印 23 条金丝雀查询（如「想去公园」「喝一杯热茶」「数字孪生」「容器编排」「早点睡觉」），确认核心短语均命中。
2. **L2 自动化评测**：将 `D:\wanwen-gram-work\output\distill\wanwen-distill-v2-zh-hans.gram` 放入评测目录，运行 `tools/eval/run_rime_eval.py`，与对照组比对 Top-1 / Top-3 准确率与单键 P50 / P95 延迟。
3. **同步更新词级联想**：回到仓库根目录运行 `python tools\predict\build_word_next_from_corpus.py`，确认 45 词口语抽检达到 **45/45** 后再合入客户端资产。
