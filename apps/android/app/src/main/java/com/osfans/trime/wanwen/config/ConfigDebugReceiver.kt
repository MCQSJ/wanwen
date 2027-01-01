/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.config

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.wanwen.config.DeployRunner
import com.osfans.trime.wanwen.pack.DictBridge
import com.osfans.trime.wanwen.pack.InstalledPack
import com.osfans.trime.wanwen.pack.PackBridge
import com.osfans.trime.wanwen.pack.PackKind
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File

/**
 * 调试入口（**仅 debug 构建注册**，见 `WanwenApplication`）。
 *
 * 存在的理由：配置生成与装包的硬判据（默认一致 / 幂等 / 恢复默认 / 插拔零残留 / 模型 sha256
 * 拒绝 / 四道包校验）必须在真机上验证，而设置页点不到、界面也没有暴露全部参数。这里让
 * `adb shell am broadcast` 走**与界面完全相同**的那套 API，不另开一条只给测试用的旁路。
 *
 * 用法：
 * ```
 * adb shell am broadcast -a io.github.miscbox.wanwen.debug.action.CONFIG \
 *   --es cmd set --es key menu/page_size --es value 10
 * adb shell am broadcast -a ... --es cmd insert --es id emoji_suggestion --ez on false --ez deploy true
 * adb shell am broadcast -a ... --es cmd model --es id wanxiang --ez on true
 * adb shell am broadcast -a ... --es cmd verify --es id wanxiang
 * adb shell am broadcast -a ... --es cmd dump
 * adb shell am broadcast -a ... --es cmd packimport --es path /sdcard/.../demo.wwp
 * adb shell am broadcast -a ... --es cmd packlist
 * adb shell am broadcast -a ... --es cmd packtoggle --es id emoji --ez on false --ez deploy true
 * adb shell am broadcast -a ... --es cmd packuninstall --es id emoji
 *
 * 词库（`kind: dict`）：**这四个命令自带部署**（装完/启停完必须 deploy 一次才生效，
 * 不靠调用方记得加 `--ez deploy true`）：
 * adb shell am broadcast -a ... --es cmd dictlist
 * adb shell am broadcast -a ... --es cmd dictimport --es path /sdcard/.../demo-dict.wwp
 * adb shell am broadcast -a ... --es cmd dicttoggle --es id demo --ez on true
 * adb shell am broadcast -a ... --es cmd dictuninstall --es id demo
 * ```
 */
class ConfigDebugReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val cmd = intent.getStringExtra("cmd") ?: return
        val appContext = context.applicationContext
        val pending = goAsync()
        executor.execute {
            try {
                handle(appContext, intent, cmd)
            } catch (e: Throwable) {
                Timber.e(e, "CONFIG_DEBUG %s crashed", cmd)
            } finally {
                pending.finish()
            }
        }
    }

    private fun handle(
        context: Context,
        intent: Intent,
        cmd: String,
    ) {
        ConfigEngine.init(context)
        val result =
            when (cmd) {
                "set" -> {
                    val key = intent.getStringExtra("key").orEmpty()
                    val value = intent.getStringExtra("value").orEmpty()
                    ConfigEngine.setParam(key, value, context)
                }

                "reset" -> ConfigEngine.resetParam(intent.getStringExtra("key").orEmpty(), context)

                // 「toggle」是 v1 的叫法，保留成别名，免得既有脚本一夜失效
                "insert", "toggle" -> {
                    val id = intent.getStringExtra("id").orEmpty()
                    val on = intent.getBooleanExtra("on", false)
                    ConfigEngine.setInsert(id, on, context)
                }

                "model" -> {
                    val id = intent.getStringExtra("id").orEmpty()
                    val on = intent.getBooleanExtra("on", false)
                    ConfigEngine.setModel(id, on, context)
                }

                "verify" -> verifyModel(context, intent.getStringExtra("id").orEmpty().ifBlank { "wanxiang" })

                "regen" -> Result.success(ConfigEngine.regenerate(context))

                // 语法模型 / 纠错：验收「唯一写者」用——写完直接 cat custom.yaml 看段
                "grammar" -> {
                    val language = intent.getStringExtra("language").orEmpty().ifBlank { null }
                    ConfigEngine.setGrammar(language, context)
                }

                "correction" -> ConfigEngine.setCorrection(intent.getBooleanExtra("on", false), context)

                // ---- Pack：四道校验 / 列清单 / 启停 / 卸载，全部走与界面相同的入口 ----
                "packimport" -> {
                    val path = intent.getStringExtra("path").orEmpty()
                    PackBridge.installFile(context, File(path))
                }

                "packlist" -> {
                    Timber.i("PACK_LIST %s", packListJson(context))
                    Result.success(Unit)
                }

                "packtoggle" -> {
                    val id = intent.getStringExtra("id").orEmpty()
                    val on = intent.getBooleanExtra("on", false)
                    val pack = PackBridge.registry(context).find(id)
                    when {
                        pack == null -> Result.failure(IllegalStateException("没有这个包：$id"))
                        pack.manifest.kind == PackKind.DICT -> DictBridge.setEnabled(context, id, on)
                        else -> PackBridge.setEnabled(context, pack, on)
                    }
                }

                // ---- 词库区（kind: dict）：装 / 启停 / 卸载，全部走与界面相同的入口 ----
                "dictlist" -> {
                    Timber.i("DICT_LIST %s", DictBridge.rowsJson(context))
                    Result.success(Unit)
                }

                "dictimport" -> {
                    val path = intent.getStringExtra("path").orEmpty()
                    DictBridge.importPath(context, File(path))
                }

                "dicttoggle" -> {
                    val id = intent.getStringExtra("id").orEmpty()
                    val on = intent.getBooleanExtra("on", false)
                    DictBridge.setEnabled(context, id, on)
                }

                "dictuninstall" -> {
                    val id = intent.getStringExtra("id").orEmpty()
                    DictBridge.uninstall(context, id)
                }

                // 词条数：界面用同一条路径数（这里给验证脚本一个不点屏幕的入口）
                "dictcount" -> {
                    val name = intent.getStringExtra("name").orEmpty()
                    val entry = DictCatalog.scan(ConfigEngine.baseDir(context)).firstOrNull { it.dictName == name }
                    if (entry == null) {
                        Result.failure(IllegalStateException("没有这个词库：$name"))
                    } else {
                        DictBridge.count(context, entry).onSuccess { n ->
                            DictBridge.remember(context, entry, n)
                            Timber.i("DICT_COUNT %s=%d", name, n)
                        }.map { }
                    }
                }

                "packuninstall" -> {
                    val id = intent.getStringExtra("id").orEmpty()
                    val registry = PackBridge.registry(context)
                    val pack = registry.find(id)
                    if (pack == null) {
                        Result.failure(IllegalStateException("没有这个包：$id"))
                    } else {
                        registry.uninstall(pack)
                    }
                }

                // 引擎里**实际生效**的开关值：给「状态必须真实」再加一道运行时证据
                "option" -> {
                    val name =
                        intent.getStringExtra("name").orEmpty()
                            .ifBlank { InsertRegistry.EMOJI_SUGGESTION }
                    readRuntimeOption(name)
                }

                else -> Result.success(Unit)
            }

        result
            .onSuccess { Timber.i("CONFIG_DEBUG %s ok", cmd) }
            .onFailure { Timber.e(it, "CONFIG_DEBUG %s failed", cmd) }
        // 包的操作与配置同源：失败原因（含四道校验的编号）就在上面那行 error 里
        if (cmd.startsWith("pack")) {
            Timber.i("PACK_STATE %s", packListJson(context))
        }
        if (cmd.startsWith("dict")) {
            Timber.i("DICT_STATE %s", DictBridge.rowsJson(context))
        }
        // 快照永远打一行，验证脚本直接抓 logcat
        Timber.i("CONFIG_SNAPSHOT %s", ConfigEngine.snapshotJson(context))

        if (intent.getBooleanExtra("deploy", false)) {
            DeployRunner.deploy(context)
                .onFailure { Timber.w(it, "CONFIG_DEBUG deploy 失败") }
        }
    }

    /** 只校验，不改配置：给「sha256 拒绝启用」的验收留一个纯读入口 */
    private fun verifyModel(
        context: Context,
        id: String,
    ): Result<Unit> {
        val loader: (String) -> String? = { path ->
            runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()
        }
        val pkg = ModelPackageLoader.load(loader, id)
            ?: return Result.failure(IllegalStateException("模型包 $id 清单缺失或格式不对"))
        return ModelStore.verify(ConfigEngine.baseDir(context), pkg)
    }

    /** 读引擎运行时开关（`Rime::getOption`）：`RIME_OPTION name=true`，验证脚本直接断言 */
    private fun readRuntimeOption(name: String): Result<Unit> {
        val session =
            RimeDaemon.getFirstSessionOrNull()
                ?: return Result.failure(IllegalStateException("无活动引擎会话，读不到运行时开关"))
        val on =
            runBlocking {
                withTimeout(5_000) { session.runOnReady { getRuntimeOption(name) } }
            }
        Timber.i("RIME_OPTION %s=%s", name, on)
        return Result.success(Unit)
    }

    /** 一行 JSON：每个包的种类 / 内置 / **从生成物反查的状态** / 依据 / 目录，验证脚本直接断言 */
    private fun packListJson(context: Context): String {
        val registry = PackBridge.registry(context)
        val array = JSONArray()
        registry.installed().forEach { pack: InstalledPack ->
            val state = registry.state(pack)
            array.put(
                JSONObject().apply {
                    put("id", pack.id)
                    put("kind", pack.manifest.kind.id)
                    put("builtin", pack.builtin)
                    put("enabled", state.enabled)
                    put("evidence", state.evidence)
                    put("unswitchable", state.unswitchable ?: JSONObject.NULL)
                    put("dir", pack.dir?.absolutePath ?: JSONObject.NULL)
                    put("files", pack.manifest.files.size)
                },
            )
        }
        return array.toString()
    }

    companion object {
        const val ACTION = "io.github.miscbox.wanwen.debug.action.CONFIG"

        private val executor =
            java.util.concurrent.Executors.newSingleThreadExecutor { r ->
                Thread(r, "wanwen-config-debug").apply { isDaemon = true }
            }
    }
}
