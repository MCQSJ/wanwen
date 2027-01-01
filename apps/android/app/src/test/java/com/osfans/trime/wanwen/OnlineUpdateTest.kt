/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.config.AppUpdateLogic
import com.osfans.trime.wanwen.config.ModelUpdateLogic
import com.osfans.trime.wanwen.net.GitHubMirror
import com.osfans.trime.wanwen.net.GitHubMirrorMode
import com.osfans.trime.wanwen.net.UpdateChannel
import com.osfans.trime.wanwen.net.UpdateHttpClient
import com.osfans.trime.wanwen.ui2.model.SettingsCatalog
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

class OnlineUpdateTest :
    FunSpec({
        val validSha = "a".repeat(64)
        val otherSha = "b".repeat(64)

        test("GitHubMirror 直连 / 预设镜像 / 自定义 HTTPS 重写与非法前缀回退") {
            val raw = GitHubMirror.APP_UPDATE_MANIFEST_URL
            GitHubMirror.rewriteUrl(raw, GitHubMirrorMode.DIRECT) shouldBe raw
            GitHubMirror.rewriteUrl(raw, GitHubMirrorMode.GH_PROXY) shouldBe "https://gh-proxy.com/$raw"
            GitHubMirror.rewriteUrl(raw, GitHubMirrorMode.GH_FAST) shouldBe "https://ghfast.top/$raw"
            GitHubMirror.rewriteUrl(raw, GitHubMirrorMode.CUSTOM, "https://mirror.example.com") shouldBe
                "https://mirror.example.com/$raw"
            GitHubMirror.rewriteUrl(raw, GitHubMirrorMode.CUSTOM, "https://mirror.example.com/") shouldBe
                "https://mirror.example.com/$raw"

            // 拒绝明文 HTTP、空白或非法的自定义镜像，安全回退原地址
            GitHubMirror.isValidCustomPrefix("http://mirror.example.com/").shouldBeFalse()
            GitHubMirror.isValidCustomPrefix("https://user:pass@mirror.example.com/").shouldBeFalse()
            GitHubMirror.isValidCustomPrefix("https://mirror.example.com/bad path").shouldBeFalse()
            GitHubMirror.rewriteUrl(raw, GitHubMirrorMode.CUSTOM, "http://bad.example.com/") shouldBe raw

            // 非 GitHub 地址原样返回
            val nonGh = "https://example.com/file.json"
            GitHubMirror.rewriteUrl(nonGh, GitHubMirrorMode.GH_PROXY) shouldBe nonGh
        }

        test("AppUpdateLogic 解析合法清单、过滤 HTTP 与无效 SHA-256、匹配 ABI 与版本判定") {
            val json =
                """
                {
                  "version_code": 95,
                  "version_name": "0.7.0-beta.4",
                  "published_at": "2026-12-26",
                  "min_android_sdk": 24,
                  "changelog": "新增在线更新与调色盘",
                  "apks": [
                    {
                      "abi": "arm64-v8a",
                      "url": "https://github.com/MCQSJ/wanwen/releases/download/v0.7.0-beta.4/wanwen-arm64.apk",
                      "sha256": "$validSha",
                      "size_bytes": 123456
                    },
                    {
                      "abi": "armeabi-v7a",
                      "url": "http://insecure.example.com/bad.apk",
                      "sha256": "$validSha",
                      "size_bytes": 100
                    },
                    {
                      "abi": "x86_64",
                      "url": "https://github.com/MCQSJ/wanwen/releases/download/v0.7.0-beta.4/wanwen-x64.apk",
                      "sha256": "short",
                      "size_bytes": 100
                    }
                  ]
                }
                """.trimIndent()
            val manifest = AppUpdateLogic.parseLatestJson(json)
            manifest.shouldNotBeNull()
            manifest.versionCode shouldBe 95
            manifest.apks.size shouldBe 1
            manifest.apks.first().abi shouldBe "arm64-v8a"

            AppUpdateLogic.selectApkForAbis(manifest, listOf("x86_64", "arm64-v8a"))?.abi shouldBe "arm64-v8a"
            AppUpdateLogic.isNewerVersion(manifest, currentVersionCode = 94, currentSdk = 34).shouldBeTrue()
            AppUpdateLogic.isNewerVersion(manifest, currentVersionCode = 95, currentSdk = 34).shouldBeFalse()
            AppUpdateLogic.isNewerVersion(manifest, currentVersionCode = 94, currentSdk = 21).shouldBeFalse()
        }

        test("ModelUpdateLogic 解析模型清单并按 SHA-256 与 minAppVersionCode 判断可更新") {
            val json =
                """
                {
                  "models": [
                    {
                      "id": "wanxiang-zh-gram",
                      "name": "万象中文语法模型",
                      "language": "wanxiang",
                      "version": "2026.12",
                      "url": "https://github.com/MCQSJ/wanwen-dicts/releases/latest/download/wanxiang.gram",
                      "sha256": "$otherSha",
                      "size_bytes": 40960000,
                      "min_app_version_code": 90,
                      "changelog": "优化长句准确率"
                    },
                    {
                      "id": "bad-http-model",
                      "name": "非法模型",
                      "language": "bad",
                      "version": "1.0",
                      "url": "http://example.com/bad.gram",
                      "sha256": "$otherSha"
                    }
                  ]
                }
                """.trimIndent()
            val models = ModelUpdateLogic.parseManifestJson(json)
            models.size shouldBe 1
            val item = models.first()
            ModelUpdateLogic.isUpdateAvailable(item, emptySet(), currentAppVersionCode = 94).shouldBeTrue()
            ModelUpdateLogic.isUpdateAvailable(item, setOf(otherSha), currentAppVersionCode = 94).shouldBeFalse()
            ModelUpdateLogic.isUpdateAvailable(item, setOf(otherSha.uppercase()), currentAppVersionCode = 94).shouldBeFalse()
            ModelUpdateLogic.isUpdateAvailable(item, emptySet(), currentAppVersionCode = 80).shouldBeFalse()
        }

        test("UpdateChannel 三通道 URL / 默认推导与测速目标") {
            UpdateChannel.STABLE.manifestUrl shouldBe
                "https://github.com/MCQSJ/wanwen/releases/latest/download/app-latest.json"
            UpdateChannel.BETA.manifestUrl shouldBe
                "https://github.com/MCQSJ/wanwen/releases/download/channel-beta/app-latest.json"
            UpdateChannel.ALPHA.manifestUrl shouldBe
                "https://github.com/MCQSJ/wanwen/releases/download/channel-alpha/app-latest.json"

            UpdateChannel.fromKey("beta") shouldBe UpdateChannel.BETA
            UpdateChannel.fromKey("alpha") shouldBe UpdateChannel.ALPHA
            UpdateChannel.fromKey("unknown") shouldBe UpdateChannel.STABLE

            UpdateChannel.defaultForVersionName("0.7.0") shouldBe UpdateChannel.STABLE
            UpdateChannel.defaultForVersionName("0.7.0-beta.3") shouldBe UpdateChannel.BETA
            UpdateChannel.defaultForVersionName("0.7.0-rc.1") shouldBe UpdateChannel.BETA
            UpdateChannel.defaultForVersionName("0.8.0-alpha.1") shouldBe UpdateChannel.ALPHA
            UpdateChannel.defaultForVersionName("0.8.0-nightly") shouldBe UpdateChannel.ALPHA

            // 测速目标复用恒为非 prerelease Latest 的词库清单，避免仅存在 beta 时 404
            GitHubMirror.probeTarget(GitHubMirrorMode.DIRECT) shouldBe GitHubMirror.DICT_UPDATE_MANIFEST_URL
            GitHubMirror.probeTarget(GitHubMirrorMode.GH_PROXY) shouldBe
                "https://gh-proxy.com/${GitHubMirror.DICT_UPDATE_MANIFEST_URL}"
        }

        test("UpdateHttpClient.hasEnoughStorage 按可用空间准确判定") {
            val tmpDir = kotlin.io.path.createTempDirectory("wanwen-storage-test").toFile()
            try {
                UpdateHttpClient.hasEnoughStorage(tmpDir, 1L).shouldBeTrue()
                UpdateHttpClient.hasEnoughStorage(tmpDir, Long.MAX_VALUE / 2).shouldBeFalse()
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        test("SettingsCatalog 已登记 me/updates 路由与全部核心行") {
            SettingsCatalog.page("me/updates").shouldNotBeNull()
            listOf(
                "updates.online",
                "updates.autoCheck",
                "updates.mirror",
                "updates.channel",
                "updates.checkApp",
                "updates.checkDicts",
                "updates.checkModels",
            ).forEach { id ->
                SettingsCatalog.row(id).id shouldBe id
            }
        }
    })
