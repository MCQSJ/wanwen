# 万文输入法（Wanwen）

基于 [RIME](https://github.com/rime/librime) 与 [Trime](https://github.com/osfans/trime) 的 Android 开源中文输入法。离线优先，内置自研词级语法模型与端侧神经语义模型，并支持按需开启在线扩展。

- **官方网站**：[wanwen.mcqsj.top](https://wanwen.mcqsj.top/)
- **当前版本**：`v1.1.2` 正式版
- **支持平台**：Android 8.0+
- **开源协议**：客户端 `GPL-3.0-or-later` / 服务端 `AGPL-3.0`（独立仓库 `wanwen-server`）

<p align="center">
  <img src=".github/assets/keyboard-preview.jpg" alt="万文输入法 26 键键盘预览" width="520" />
</p>

---

## 核心特性

- **离线优先与隐私保护**：开源免费，无广告、无账号体系。联网总开关默认关闭，输入记录与个人词频仅保存在本机；API 密钥经系统 Keystore 加密存储。
- **自研离线双模型协同**：随包内置词级语法模型与端侧神经语义模型（INT8 量化），断网即可完成整句重排、前文语境消歧与双层联想，并结合本地词频与双词习惯逐步适配。
- **触控增强与多形态键盘**：支持动态热区、键心保护、物理键缝联合纠错与 160ms 快打防蹭；内置全拼、小鹤双拼、自然码及 26 键、专业 9 键（引擎级音节硬锁、顶部拼音反显）、单手、悬浮与横屏分体布局，兼容 RIME 与 Lua。
- **外观与壁纸自定义**：提供浅色、深色、纯黑 OLED 与系统动态取色主题；支持本地壁纸（含模糊与遮罩调节）、键帽透明度、无边框样式及键盘高度精细调节，调整时可实时预览。
- **开源词库与备份更新**：基于纯 GPL-3.0 开源词库扩充精校；支持应用、模型、词库三通道更新（内置 GitHub 镜像测速），并提供 AES-256-GCM 加密的本地备份与恢复。
- **按需在线扩展（可选）**：支持接入用户自定义的 OpenAI 兼容接口，用于翻译、文本重写与语音识别；LLM 提案词与个人词库物理分库，不干扰日常候选排序。另支持 WebDAV 及自托管后端 `wanwen-server`（开发中）。

## 获取与安装

正式版安装包可在[官方网站](https://wanwen.mcqsj.top/)或本仓库的 **Releases** 页面获取（`arm64-v8a`），也可按照下方说明自行从源码构建。

## 从源码构建

### 环境要求

- **JDK 21**
- **Android SDK**（`platform 37` / `build-tools 37.0.0`）
- **Android NDK**（`30.0.16248370`）与 **CMake**（`3.31.6`）
- **Python 3**

### 构建命令

在仓库 `apps/android` 目录下执行（确保 `JAVA_HOME` 与 `ANDROID_HOME` 已配置）：

```bash
cd apps/android
./gradlew :app:assembleRelease
```

如需构建 Debug 包，将任务替换为 `:app:assembleDebug` 即可。

## 仓库结构

```text
wanwen/
├── apps/
│   └── android/             # Android 客户端（Gradle 根，基于 Trime）
│       ├── app/             # 应用模块（引擎层 / 键盘 / 设置界面）
│       ├── build-logic/     # Gradle 约定插件（NDK、CMake、OpenCC 数据）
│       └── codegen/         # 构建期代码生成
├── AUTHORS                  # 上游作者与署名
├── LICENSE                  # GPL-3.0-or-later 许可全文
├── PRIVACY.md               # 隐私说明
└── THIRD_PARTY_NOTICES.md   # 第三方组件、词库、图标与字体声明
```

服务端 `wanwen-server` 采用 `AGPL-3.0` 协议并独立维护。

## 隐私与安全

请参阅 [`PRIVACY.md`](PRIVACY.md)。默认情况下所有输入数据均留在设备本地；只有当你主动开启联网总开关并配置更新、同步、语音识别或 AI 辅助时，相关请求才会发送至对应接口地址。

## 许可证与致谢

- **万文客户端**：`GPL-3.0-or-later`（见 [`LICENSE`](LICENSE)）
- **wanwen-server**：`AGPL-3.0`
- **上游项目**：[RIME / librime](https://github.com/rime/librime)（`BSD-3-Clause`）、[Trime](https://github.com/osfans/trime)（`GPL-3.0-or-later`，署名见 [`AUTHORS`](AUTHORS)）
- **词库与方案**：基于[白霜词库](https://github.com/gaboolic/rime-frost)（`GPL-3.0`）持续扩充与精校，并包含[薄荷输入法方案](https://github.com/Mintimate/oh-my-rime)（`GPL-3.0`）与[雾凇拼音英文词库](https://github.com/iDvel/rime-ice)（`GPL-3.0`）
- **语言模型**：内置自研词级语法模型与端侧神经语义模型 `WanwenCharLm`
- **图标与字体**：Material Symbols（`Apache-2.0`）、Lucide（`ISC`）、Phosphor Icons（`MIT`）、MiSans（小米字体许可，仅嵌入应用显示）

完整的第三方许可清单与来源链接请参阅 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

## 开发说明

本项目采用人机协作方式开发：代码实现与日常迭代主要由 Gemini 4 Neon 与 DeepSeek Flash 辅助完成，维护者负责需求构思、改进建议、大量真机测试与最终验收。目前仍有部分功能（如自托管后端 `wanwen-server`、WebDAV 同步等）暂未完成开发与充分测试；尽管已经过持续测试与修正，由于仍处于快速迭代阶段，软件依然可能存在未知缺陷或安全漏洞，请根据自身场景谨慎评估使用。

## 反馈与贡献

欢迎通过 Issues 报告问题、安全隐患或提出改进建议。当前项目仍处于快速迭代阶段，暂不接收外部 Pull Request，待核心功能与架构稳定后再行开放。
