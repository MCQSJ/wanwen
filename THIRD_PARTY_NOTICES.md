# Third-Party Notices & Attributions

本文件汇总万文输入法（Wanwen）仓库与 Android 客户端随包分发的第三方开源组件、词库、模型数据、图标与字体声明。

---

## 核心上游与引擎

| 组件 | 许可证 | 项目地址 |
| :--- | :--- | :--- |
| **万文输入法（客户端）** | GPL-3.0-or-later | 本仓库 |
| **wanwen-server（服务端）** | AGPL-3.0 | 独立仓库 |
| **Trime（客户端上游）** | GPL-3.0-or-later | https://github.com/osfans/trime |
| **RIME / librime** | BSD-3-Clause | https://github.com/rime/librime |
| **librime-octagram** | BSD-3-Clause | https://github.com/lotem/librime-octagram |
| **librime-lua** | 见上游 `LICENSE` | https://github.com/hchunhui/librime-lua |
| **OpenCC** | Apache-2.0 | https://github.com/BYVoid/OpenCC |
| **Google Snappy** | BSD-3-Clause | https://github.com/google/snappy |
| **Kotlin / AndroidX** | Apache-2.0 | https://developer.android.com/jetpack |

---

## 词库、方案与语言模型数据

| 资源 | 随包路径 | 许可证 | 项目与说明 |
| :--- | :--- | :--- | :--- |
| **万象拼音词库** (`rime-wanxiang` / `rime-wanxiang-data`) | `apps/android/app/src/main/assets/shared/dicts/rime_mint.*.dict.yaml` | **CC BY 4.0** | https://github.com/amzxyz/rime-wanxiang · https://github.com/amzxyz/rime-wanxiang-data · 许可全文：https://creativecommons.org/licenses/by/4.0/ （随包保留 `NOTICE-词库.txt`；词库经打包归一化处理） |
| **薄荷输入法方案** (`oh-my-rime`) | `apps/android/app/src/main/assets/shared/rime_mint.schema.yaml`、`opencc-mint/` | **GPL-3.0** | https://github.com/Mintimate/oh-my-rime （随包保留 `LICENSE-mint.txt`） |
| **雾凇拼音英文词库** (`rime-ice`) | `apps/android/app/src/main/assets/shared/dicts/rime_ice.en.dict.yaml` | **GPL-3.0** | https://github.com/iDvel/rime-ice （源文件头注明部分基础英文词表来自 `first20hours/google-10000-english` 与 `tumuyan/rime-melt`） |
| **octagram-data** | `apps/android/app/src/main/assets/models/LICENSE-octagram-data.txt` | **LGPL-3.0** | 随包保留完整 LGPL-3.0 许可文本 |

---

## 图标与字体

| 资源 | 随包位置 | 许可证 | 项目与说明 |
| :--- | :--- | :--- | :--- |
| **Material Symbols** | `res/drawable/ic_wf_*.xml` | Apache-2.0 | Google Material Symbols Rounded |
| **Lucide** | `res/drawable/ic_w_*.xml` | ISC | https://lucide.dev |
| **Phosphor Icons** | `PhosphorIcons.kt`、`assets/shared/LICENSE-phosphor.txt` | MIT | https://phosphoricons.com （随包保留 `LICENSE-phosphor.txt`） |
| **MiSans** | `res/raw/misans_license.txt` | 小米字体许可 | 小米科技有限责任公司 · https://hyperos.mi.com/font/zh/download （免费商用、允许嵌入应用，需注明使用 MiSans；**不得改编或二次开发字体，不得单独再分发或售卖字体文件**） |

---

## 维护说明

- 上游 Trime 原作者与贡献者名单见 [`AUTHORS`](AUTHORS)。
- Android Gradle 完整传递依赖清单可参阅 `apps/android/gradle/libs.versions.toml`。
- 新增任何随包词库、模型或第三方资产时，请同步更新本文件、App 内 `AboutScreens.kt` 的 `LicenseScreen` 与 `website/index.html` 的开源许可表。
