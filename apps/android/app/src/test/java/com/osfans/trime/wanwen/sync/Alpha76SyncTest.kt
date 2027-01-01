/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.sync

import com.osfans.trime.wanwen.config.DeployRecovery
import com.osfans.trime.wanwen.predict.BigramExport
import com.osfans.trime.wanwen.predict.LocalBigramStore
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.file.Files

class Alpha76SyncTest :
    FunSpec({
        context("E2eeBox / 剪贴板") {
            test("AES-256-GCM v2 随机盐往返 + 错口令返回 null + 同明文密文不同") {
                val sealed1 = E2eeBox.encrypt("你好，时间胶囊", "pw-123")
                val sealed2 = E2eeBox.encrypt("你好，时间胶囊", "pw-123")
                sealed1.startsWith("v2:") shouldBe true
                sealed2.startsWith("v2:") shouldBe true
                (sealed1 != sealed2) shouldBe true
                E2eeBox.decrypt(sealed1, "pw-123") shouldBe "你好，时间胶囊"
                E2eeBox.decrypt(sealed2, "pw-123") shouldBe "你好，时间胶囊"
                E2eeBox.decrypt(sealed1, "wrong") shouldBe null
            }

            test("剪贴板 10 分钟 TTL 阅后即焚 + 密文不含明文") {
                val now = 1_800_000_000_000L
                val encoded = E2eeBox.sealClipboard("验证码 123456", "pw", now)!!
                encoded.contains("123456") shouldBe false
                E2eeBox.openClipboard(encoded, "pw", now + 60_000L) shouldBe "验证码 123456"
                E2eeBox.openClipboard(encoded, "pw", now + 10 * 60_000L + 1) shouldBe null
                E2eeBox.openClipboard(encoded, "wrong", now + 1000) shouldBe null
            }

            test("敏感标记 / 密码框 / 空文本 / 超 10KB 一律跳过") {
                E2eeBox.shouldSkipClipboard("abc", sensitiveFlag = true) shouldBe true
                E2eeBox.shouldSkipClipboard("abc", passwordField = true) shouldBe true
                E2eeBox.shouldSkipClipboard("   ") shouldBe true
                E2eeBox.shouldSkipClipboard("a".repeat(10 * 1024 + 1)) shouldBe true
                E2eeBox.shouldSkipClipboard("a".repeat(10 * 1024)) shouldBe false
                E2eeBox.sealClipboard("".trim(), "pw", 1L) shouldBe null
            }
        }

        context("BigramSyncMerge") {
            val now = 1_800_000_000_000L
            fun p(a: String, b: String, c: Int, t: Long) = BigramSyncMerge.PairEntry(a, b, c, t)

            test("只同步 count >= 2 的稳定词对（单次隐私输入被过滤）") {
                val merged = BigramSyncMerge.merge(listOf(p("发个", "PR", 1, now), p("中国", "人民", 2, now)), emptyList(), emptyMap(), emptyMap(), now)
                merged.pairs.map { it.prev to it.next } shouldContainExactly listOf("中国" to "人民")
            }

            test("同 (prev,next) 取 max(count) 无冲突合并") {
                val merged =
                    BigramSyncMerge.merge(
                        listOf(p("今天", "天气", 2, now), p("我们", "的", 2, now)),
                        listOf(p("今天", "天气", 5, now), p("我们", "的", 3, now)),
                        emptyMap(), emptyMap(), now,
                    )
                val map = merged.pairs.associate { it.prev + "|" + it.next to it.count }
                map["今天|天气"] shouldBe 5
                map["我们|的"] shouldBe 3
            }

            test("30 天墓碑阻止远端把已删词对拉回；过期墓碑失效") {
                val tomb = mapOf(BigramSyncMerge.keyOf("中国", "人民") to now)
                val merged =
                    BigramSyncMerge.merge(emptyList(), listOf(p("中国", "人民", 9, now - 1000)), emptyMap(), tomb, now)
                merged.pairs shouldBe emptyList()
                val expired =
                    BigramSyncMerge.merge(
                        emptyList(),
                        listOf(p("中国", "人民", 9, now)),
                        emptyMap(),
                        mapOf(BigramSyncMerge.keyOf("中国", "人民") to now - 31L * 24 * 3600 * 1000),
                        now,
                    )
                expired.pairs.size shouldBe 1
            }
        }

        context("LocalBigramStore 同步与墓碑") {
            test("exportStable 过滤 count=1；remove 写墓碑；mergeSynced 不被远端拉回") {
                val dir = Files.createTempDirectory("wanwen-bigram-sync").toFile()
                try {
                    val file = File(dir, LocalBigramStore.FILE_NAME)
                    val store = LocalBigramStore(file, flushDelayMs = 60_000L)
                    store.record("中国", "人民")
                    store.record("中国", "人民")
                    store.record("发个", "PR")
                    store.exportStable(2).map { it.next } shouldContainExactly listOf("人民")
                    store.remove("中国", "人民")
                    store.tombstonesSnapshot().size shouldBe 1
                    val merged =
                        store.mergeSynced(
                            listOf(BigramExport("中国", "人民", 9)),
                            emptyMap(),
                        )
                    merged shouldBe false
                    store.topNext("中国", 3) shouldBe emptyList()
                    store.mergeSynced(listOf(BigramExport("今天", "天气", 2)), emptyMap()) shouldBe true
                    store.topNext("今天", 3) shouldContainExactly listOf("天气")
                    store.close()

                    // 验证重启重读后 updatedMs 已持久化（较早远端墓碑不得误删本地刚重打词对）
                    val reloaded = LocalBigramStore(file, flushDelayMs = 60_000L)
                    val exported = reloaded.exportStable(2).first { it.prev == "今天" && it.next == "天气" }
                    (exported.updatedAtMs > 0L) shouldBe true
                    val olderTomb = mapOf("今天\u0001天气" to (exported.updatedAtMs - 10_000L))
                    reloaded.mergeSynced(emptyList(), olderTomb)
                    reloaded.topNext("今天", 3) shouldContainExactly listOf("天气")
                    reloaded.close()
                } finally {
                    dir.deleteRecursively()
                }
            }
        }

        context("WebDavClient") {
            class FakeTransport : WebDavTransport {
                val calls = mutableListOf<Triple<String, String, Map<String, String>>>()
                val files = HashMap<String, ByteArray>()
                override fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?): WebDavResponse {
                    calls += Triple(method, url, headers)
                    return when (method) {
                        "GET" -> files[url]?.let { WebDavResponse(200, it) } ?: WebDavResponse(404)
                        "PUT" -> {
                            files[url] = body ?: ByteArray(0)
                            WebDavResponse(201)
                        }
                        "PROPFIND" -> WebDavResponse(207, "<D:href>/dav/a</D:href><D:href>/dav/b</D:href>".toByteArray())
                        else -> WebDavResponse(405)
                    }
                }
            }

            test("PROPFIND / GET / PUT + Basic Auth 头") {
                val fake = FakeTransport()
                val client = WebDavClient("https://dav.example/dav/", "user", "pw", fake)
                client.propfind() shouldContainExactly listOf("/dav/a", "/dav/b")
                client.put("wanwen-sync/config.wanwen", "hello".toByteArray()) shouldBe true
                String(client.get("wanwen-sync/config.wanwen")!!) shouldBe "hello"
                client.get("missing") shouldBe null
                client.getWithStatus("missing").status shouldBe 404
                client.mkcol("wanwen-sync") shouldBe true
                val auth = fake.calls.first().third["Authorization"]!!
                auth.startsWith("Basic ") shouldBe true
                val putCall = fake.calls.first { it.first == "PUT" }
                putCall.second shouldBe "https://dav.example/dav/wanwen-sync/config.wanwen"
            }
        }

        context("本地加密备份") {
            test("BackupBundle 编码往返 + 加密写入读取 + 错口令失败") {
                val bundle =
                    BackupBundle(
                        configJson = "keyboardHeightDp=49\noneHand=left",
                        phrases = listOf("你好", "收到，谢谢"),
                        bigram = listOf("中国\t人民\t3", "发个\tPR\t2"),
                        calibration = "1.0,2.0,3,4.0,5.0,6",
                    )
                val sealed = LocalBackup.seal(bundle, "backup-pw")
                val opened = LocalBackup.unseal(sealed, "backup-pw")!!
                opened shouldBe bundle
                LocalBackup.unseal(sealed, "bad") shouldBe null
                val dir = Files.createTempDirectory("wanwen-backup").toFile()
                try {
                    val file = File(dir, "x.wanwen-backup")
                    LocalBackup.write(file, sealed)
                    LocalBackup.read(file) shouldBe sealed
                } finally {
                    dir.deleteRecursively()
                }
            }
        }

        context("UserdbTextSync") {
            test("文本解析/合并与编码往返") {
                val now = 1_800_000_000_000L
                val old = now - 40L * 24 * 3600 * 1000
                val local = listOf(UserWordEntry("中国", 2, old))
                val remote = listOf(UserWordEntry("中国", 4, old), UserWordEntry("人民", 1, now))
                val merged = UserdbTextSync.merge(local, remote)
                merged.first { it.word == "中国" }.count shouldBe 4
                val text = UserdbTextSync.encode(merged)
                UserdbTextSync.parse(text).size shouldBe merged.size
            }
        }

        context("调度与部署自愈") {
            test("SyncScheduler.eligible：脏数据 + 20 分钟节流") {
                val now = 1_000_000_000L
                SyncScheduler.eligible(0L, now, true) shouldBe true
                SyncScheduler.eligible(now - 5 * 60_000L, now, true) shouldBe false
                SyncScheduler.eligible(now - 21 * 60_000L, now, true) shouldBe true
                SyncScheduler.eligible(now - 60 * 60_000L, now, false) shouldBe false
            }

            test("DeployRecovery：残留 .deploying 清理 .bin 并删除标记；正常无标记不动文件") {
                val dir = Files.createTempDirectory("wanwen-deploy").toFile()
                try {
                    File(dir, "rime_mint.table.bin").writeText("x")
                    File(dir, "rime_mint.prism.bin").writeText("y")
                    File(dir, "keep.txt").writeText("z")
                    DeployRecovery.recoverIfStale(dir) shouldBe false
                    File(dir, "rime_mint.table.bin").exists() shouldBe true
                    DeployRecovery.begin(dir)
                    DeployRecovery.marker(dir).exists() shouldBe true
                    DeployRecovery.recoverIfStale(dir) shouldBe true
                    DeployRecovery.marker(dir).exists() shouldBe false
                    File(dir, "rime_mint.table.bin").exists() shouldBe false
                    File(dir, "rime_mint.prism.bin").exists() shouldBe false
                    File(dir, "keep.txt").exists() shouldBe true
                    DeployRecovery.begin(dir)
                    DeployRecovery.finish(dir)
                    DeployRecovery.marker(dir).exists() shouldBe false
                } finally {
                    dir.deleteRecursively()
                }
            }

            test("部署 15 秒前/后文案切换") {
                DeployRecovery.progressText(14_999) shouldBe "正在准备词库…"
                DeployRecovery.progressText(15_000) shouldBe DeployRecovery.PROGRESS_LONG_TEXT
            }
        }
    })
