# 万文客户端联想资产构建说明

> **现行架构**：万文联想完全在客户端由 `SmartPredictionEngine` 驱动，不依赖 RIME 的 `librime-predict` / `predict.db` 插件。
> 完整排序、符号分层、遗忘与配额不变量见 `docs/设计-预测与候选管线规范.md`。

---

## 1. 客户端内置静态资产清单

全部位于 `apps/android/app/src/main/assets/shared/predict/`：

| 文件 | 消费来源 | 作用 | 构建脚本 |
| --- | --- | --- | --- |
| `word-next.tsv` | `BuiltinWordNextSource` | 多字词冷启动下一词联想（核心口语质感来源） | `tools/predict/build_word_next_from_corpus.py` |
| `char-next.tsv` | `CharNextPredictionSource` | 单字上下文「下一字」补全（如 `我 → 们`） | `tools/predict/build_char_next.py` |
| `word-prefix.tsv` | `WordPrefixPredictionSource` | 单字上下文剥离首字的续写后缀（如 `不 → 知道`） | 随包词库派生 |
| `word-bigram.tsv` | `WordBigramPredictionSource` | 词库多词条静态搭配兜底 | 随包词库派生 |

---

## 2. 生成 `word-next.tsv`（推荐，0 GPU 秒级构建）

直接复用模型蒸馏阶段产出的 `D:\wanwen-gram-work\work\distilled_ngrams.tsv` 与 `distilled_ngrams_v2.tsv`，结合 `wanwen_vocab.txt` 词频和 `tools/predict/word-bigram-curated.txt` 手工精选表，生成轻量级口语词级联想表：

```powershell
# 先只抽检不写盘
python tools\predict\build_word_next_from_corpus.py --dry-run

# 确认 45 词抽检满意后正式写入 assets/shared/predict/word-next.tsv
python tools\predict\build_word_next_from_corpus.py
```

默认参数与红线：
- **容量**：`--max-keys 8500 --max-next 5`（约 364 KB 未压缩 TSV，APK 内压缩后约 100 KB）。
- **过滤**：自动剔除基座模型自指词（`通义 / 千问 / 通义千问`）、虚词噪声单字（含截断单字 `时`），并对 3 字碎尾降权。
- **双档准入**：常规 `(clp >= -6.2 && pmi >= 1.8)`，高自然概率兜底 `(clp >= -4.2 && pmi >= 0.6)`。
- **抽检基线**：内置 45 词口语抽检（日常聊天、时间、职场、续写疑问词、礼貌语）须保持 **45/45** 命中；若发现高频万能词被蒸馏预过滤裁掉（如 `没有`、`为什么`、`开会`、`晚安`），优先补入 `tools/predict/word-bigram-curated.txt`。

---

## 3. 生成 `char-next.tsv`

从随包词库提取单字后继（词库更新后重跑即可）：

```powershell
python tools\predict\build_char_next.py --out apps\android\app\src\main\assets\shared\predict\char-next.tsv
```

---

## 4. 废弃说明

旧 `librime-predict` 工具链（`predict-zhs.db`、`mkpredict.cc`、`build_predict_tsv.py`）已彻底弃用，不再随包、不再维护，可直接移除。
