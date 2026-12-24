# 万文输入法（Wanwen）

基于 [RIME](https://github.com/rime/librime) 与 [Trime](https://github.com/osfans/trime) 的 Android 开源中文输入法，支持离线轻量语法模型、可选自托管后端与自定义 AI 辅助扩展。

- **当前阶段**：Beta（部分功能仍在持续开发与完善中）
- **支持平台**：Android 8.0+
- **开源协议**：客户端 `GPL-3.0-or-later` / 服务端 `AGPL-3.0`（独立仓库 `wanwen-server`）

---

## 核心特性

- **开源免费**：源码公开，无广告、无订阅付费墙，核心功能可完全离线使用。
- **本地优先与隐私保护**：输入记录与词频默认仅保存于设备本地，无需登录；联网功能默认关闭，API 密钥经系统安全存储加密保存。
- **离线轻量语法模型**：随包内置离线语法模型，断网即可进行整句重排与词汇联想，并支持导入外部 `.gram` 模型。
- **自托管后端（可选）**：配合可自行部署的 `wanwen-server`（AGPL-3.0），支持词库与配置同步、订阅分发及统一接口代理；同时支持 WebDAV 同步。
- **AI 辅助与扩展（可选）**：支持接入用户自定义的 OpenAI 兼容接口，用于翻译、文本重写与语音识别；LLM 提案词与个人词库物理分库，不干扰日常排序。
- **方案与外观自定义**：支持全拼、小鹤双拼、自然码及多形态键盘布局（26 键、9 键、单手、悬浮与横屏分体），支持尺寸与外观实时预览，兼容 RIME 与 Lua。

## 获取与安装

当前处于 Beta 测试阶段，发布版本可在仓库的 **Releases** 页面获取安装包，或按照下方说明自行从源码构建。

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
├── scripts/                 # 辅助脚本
├── tools/                   # 构建与诊断工具
├── AUTHORS                  # 上游作者与署名
├── LICENSE                  # GPL-3.0-or-later 许可全文
├── PRIVACY.md               # 隐私说明
└── THIRD_PARTY_NOTICES.md   # 第三方组件、词库、图标与字体声明
```

服务端 `wanwen-server` 采用 `AGPL-3.0` 协议并独立维护。

## 隐私与安全

请参阅 [`PRIVACY.md`](PRIVACY.md)。简言之：默认情况下所有输入数据均留在设备本地；只有当你主动开启同步、语音识别或 AI 辅助时，相关请求才会发送至你指定的服务端或接口地址。

## 许可证与致谢

- **万文客户端**：`GPL-3.0-or-later`（见 [`LICENSE`](LICENSE)）
- **wanwen-server**：`AGPL-3.0`
- **上游项目**：[RIME / librime](https://github.com/rime/librime)（`BSD-3-Clause`）、[Trime](https://github.com/osfans/trime)（`GPL-3.0-or-later`，署名见 [`AUTHORS`](AUTHORS)）
- **词库与方案**：随包包含[万象拼音词库](https://github.com/amzxyz/rime-wanxiang)（`CC BY 4.0`）、[薄荷输入法方案](https://github.com/Mintimate/oh-my-rime)（`GPL-3.0`）及[雾凇拼音英文词库](https://github.com/iDvel/rime-ice)（`GPL-3.0`）
- **图标与字体**：Material Symbols（`Apache-2.0`）、Lucide（`ISC`）、Phosphor Icons（`MIT`）、MiSans（小米字体许可，仅嵌入应用显示）

完整的第三方许可清单与来源链接请参阅 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

## 开发说明

本项目采用人机协作方式开发：代码实现与日常迭代主要由 Gemini 4 Neon 与 DeepSeek Flash 辅助完成，维护者负责需求构思、改进建议、大量真机测试与最终验收。目前仍有部分功能（如自托管后端 `wanwen-server`、WebDAV 同步等）暂未完成开发与充分测试；尽管已经过持续测试与修正，由于仍处于 Beta 阶段，软件依然可能存在未知缺陷或安全漏洞，请根据自身场景谨慎评估使用。

## 反馈与贡献

欢迎通过 Issues 报告问题、安全隐患或提出改进建议。当前项目仍处于 Beta 快速迭代阶段，暂不接收外部 Pull Request，待核心功能与架构稳定后再行开放。
