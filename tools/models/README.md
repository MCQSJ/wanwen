# 语言模型与 L2 评测模型

- **alpha66 起 APK 不再内置任何 `.gram` 模型**（撤下负优化的字级 `bgc-compact`）；APK 默认走无模型 + `codeLengthLimit_processor=50` + 纠错开。
- 语言模型页仍支持导入 `.gram` / `.zip` 并切换、启停；没有内置文件时展示「未内置 · 可导入万象/八股文词级模型」。
- **模型红线**：`bgc` = BiGram Char（单字/字级），禁止再冒充词级模型；只接受词级（Word-level）模型：
  - `zh-hans-t-essay-bgw.gram`（RIME 官方词级八股文，Release 20260712，206,396,460 B，sha256 `b91e4be2d9fee62bfda0aa0d87df94ef95c8d7ffd7302365b90a3e888dc60773`，LGPL-3.0）
  - `wanxiang-lts-zh-hans.gram`（万象词级大模型，LTS，418,078,764 B，sha256 `e34500ab44626dc039a0641792ecba98ab63307646eb3d29186be56608ffe094`）
- L2 评测模型放在**仓库外**的 `../wanwen-eval-models/`（由 `tools/eval/run_rime_eval.py --model-dir` 推送到 AVD），不打入 APK；许可文本仍随 APK 放在 `assets/models/LICENSE-octagram-data.txt`。
- `fetch-bundled-grammar.py` 现只负责拉取/校验词级 `bgw` 到仓库外评测目录，不再下载/保留 `bgc-compact`。
