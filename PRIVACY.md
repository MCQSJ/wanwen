<!--
SPDX-FileCopyrightText: 2015 - 2024 Rime community
SPDX-FileCopyrightText: Wanwen contributors

SPDX-License-Identifier: GPL-3.0-or-later
-->

# 隐私说明

**万文输入法（Wanwen）** 是一款开源、本地优先的 Android 中文输入法。应用不包含广告或商业统计追踪，默认不强制登录账号。

## 1. 本地数据处理

- **输入与词频**：日常输入的文本、个人词频、剪贴板记录与常用短语默认仅保存在设备本地。
- **离线模型**：内置轻量语法模型在本地运行，不会将输入内容上传至外部服务器。
- **密钥存储**：你填写的 API 密钥与服务凭据通过 Android 系统安全存储机制加密保存于本地。

## 2. 可选的联网功能

以下功能**默认关闭**，仅在你主动配置并触发时才会发起网络请求：

- **云同步（自建 `wanwen-server` 或 WebDAV）**：用于在你指定的服务端地址同步词库或配置。
- **词库与订阅更新**：仅向你配置的订阅源或更新地址请求公开词库文件。
- **语音识别（ASR）与 AI 辅助（翻译 / 重写 / 提案）**：仅在你主动填写自定义 OpenAI 兼容接口并使用对应功能时，才将当次音频或待处理文本发送至你指定的接口地址。

第三方服务或自托管服务器对数据的处理方式，适用对应服务提供方或你自行设定的隐私政策。

## 3. 系统权限

- **网络权限（可选）**：仅用于上述你主动开启的同步、订阅更新或自定义 API 功能。
- **麦克风权限（可选）**：仅在你主动使用语音输入时申请，用于采集音频。
- **存储权限（按需）**：用于导入或导出用户词库、配置及外部语言模型文件。

## 4. 上游说明

本项目基于 [Trime](https://github.com/osfans/trime)（`GPL-3.0-or-later`）与 [RIME / librime](https://github.com/rime/librime)（`BSD-3-Clause`）开发。

---

# Privacy Policy

**Wanwen** is an open-source, local-first Android input method built on RIME and Trime. It contains no ads, no analytics trackers, and does not require an account.

- **Local by default**: Typing history, user dictionaries, clipboard items, and offline language model inference stay on your device.
- **Optional networking**: Cloud sync (self-hosted `wanwen-server` or WebDAV), dictionary subscriptions, ASR, and OpenAI-compatible AI features are disabled by default and only contact endpoints you explicitly configure.
- **Encrypted credentials**: Configured API keys and tokens are stored encrypted via Android's secure storage mechanisms.
- **Permissions**: Microphone is requested only for voice input; storage access is used only for importing/exporting dictionaries, configs, or models; network access is used only for optional user-enabled features.
