/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen.ui2.model

/** 一行用什么控件；界面据此选 builder，测试据此核对「没有假控件」 */
enum class RowControl {
    SWITCH,
    VALUE,
    NAV,
    ACTION,
    STEPPER,
    SLIDER,
    SEGMENTED,
    KEY_VALUE,
}

/**
 * 一行设置的**唯一登记**：标题、控件、搜索别名、对应的旧设置项。
 *
 * 页面只按 id 取这一行，标题不再在页面里手写——搜索索引、文案预算、34 条映射
 * 三件事因此都对着同一份数据，不会各自漂移。
 */
data class RowSpec(
    val id: String,
    val title: String,
    val control: RowControl,
    val aliases: List<String> = emptyList(),
    /** 旧设置项里对应的行（34 条映射用）；null＝新 IA 新增的行 */
    val legacy: String? = null,
)

/** 一个页面：路由、标题、所属分组、可搜索的行 */
data class PageSpec(
    val route: String,
    val title: String,
    val section: Section,
    val rows: List<RowSpec> = emptyList(),
)

/** 页面归属：根页 / 键盘组 / 我的组 / 高级 / 关于 */
enum class Section {
    HOME,
    KEYBOARD,
    KEYBOARD_GROUP,
    ME,
    ME_GROUP,
    ABOUT,
    STATS,
}

/** 一条旧设置 → 新位置的映射；[hidden] 为 true 时说明为什么不上界面 */
data class LegacyRow(
    val title: String,
    val route: String?,
    val rowId: String? = null,
    val hidden: Boolean = false,
    val note: String = "",
)

/**
 * 信息架构与文案的**唯一真相源**（`docs/wanwen-UI-信息架构与文案规范-v1.md` §6.4）。
 *
 * 约束：
 * - 页面标题 2–4 字、行标题 2–8 字、不含标点；
 * - 每条设置都有落点（[legacy] 34 条逐条核对）；
 * - 假项（按下形变）与未接通项（AI 润色）**不登记**——没有登记就没有界面。
 */
object SettingsCatalog {
    // ---- 行 ----

    private val appearance =
        listOf(
            RowSpec("appearance.preview", "预览", RowControl.KEY_VALUE, legacy = "键盘预览"),
            RowSpec("appearance.themeMode", "主题基底", RowControl.SEGMENTED, listOf("深色", "浅色", "纯黑", "OLED", "动态取色", "跟随系统")),
            RowSpec("appearance.darkStyle", "深色基底", RowControl.SEGMENTED, listOf("深灰", "纯黑", "OLED", "夜间")),
            RowSpec("appearance.surfaceStyle", "浅色质感", RowControl.SEGMENTED, listOf("暖纸", "护眼", "复古", "机械")),
            RowSpec("appearance.accent", "强调色", RowControl.VALUE, listOf("配色", "主题色", "HEX", "自定义")),
            RowSpec("appearance.wallpaper", "键盘壁纸", RowControl.ACTION, listOf("背景", "相册", "自定义壁纸")),
            RowSpec("appearance.wallpaperBlur", "背景模糊", RowControl.SLIDER, listOf("壁纸模糊", "毛玻璃")),
            RowSpec("appearance.wallpaperDim", "明暗遮罩", RowControl.SLIDER, listOf("压暗", "提亮", "遮罩")),
            RowSpec("appearance.wallpaperAlpha", "键帽不透明度", RowControl.SLIDER, listOf("透明度", "透明键盘")),
            RowSpec("appearance.wallpaperCropAlign", "取景位置", RowControl.SEGMENTED, listOf("裁切", "靠上", "居中", "靠下", "壁纸位置")),
            RowSpec("appearance.capStyle", "键帽风格", RowControl.SEGMENTED, listOf("圆角", "无边框", "微立体", "描边")),
            RowSpec("appearance.fontScale", "按键字号", RowControl.SLIDER, listOf("字体大小", "字号缩放")),
            RowSpec("appearance.candFontScale", "候选字号", RowControl.SLIDER, listOf("候选字体", "候选大小")),
            RowSpec("appearance.fontWeight", "按键字重", RowControl.SEGMENTED, listOf("粗细", "轻盈", "粗体")),
            RowSpec("appearance.letterCase", "字母随Shift", RowControl.SWITCH, listOf("大小写", "小写字母")),
            RowSpec("appearance.cornerHints", "键面角标", RowControl.SWITCH, listOf("上滑符号", "角落提示")),
            RowSpec("appearance.shuangpinHints", "双拼键面提示", RowControl.SWITCH, listOf("双拼助记", "韵母提示")),
            RowSpec("appearance.height", "键盘高度", RowControl.SLIDER, listOf("拼音高度", "jianpan gaodu", "jbgd", "键盘"), legacy = "键盘高度"),
            RowSpec("appearance.bottom", "底部区域", RowControl.SLIDER, legacy = "底部区域"),
            RowSpec("appearance.side", "左右留白", RowControl.SLIDER, legacy = "左右留白"),
            RowSpec("appearance.gap", "键距", RowControl.SLIDER, listOf("键间隙"), legacy = "键距"),
            RowSpec(
                "appearance.radius",
                "键帽圆角",
                RowControl.SLIDER,
                listOf("圆角"),
                legacy = "圆角",
            ),
            RowSpec("appearance.reset", "恢复本页默认", RowControl.ACTION, listOf("恢复默认"), legacy = "恢复默认"),
        )

    private val keys =
        listOf(
            RowSpec("keys.bubble", "按键气泡", RowControl.SWITCH, legacy = "按键气泡"),
            RowSpec("keys.haptic", "触感", RowControl.SEGMENTED, listOf("音效", "震动", "振动"), legacy = "触感"),
            RowSpec(
                "keys.touch",
                "边缘触控",
                RowControl.NAV,
                listOf("触控增强", "救回"),
                legacy = "触控增强",
            ),
        )

    private val layout =
        listOf(
            RowSpec("layout.kb", "键盘布局", RowControl.VALUE, listOf("键位", "九键", "26键", "9键", "jianpan buju", "jpbj", "9j", "26j", "九宫格"), legacy = null),
            RowSpec("layout.numberRow", "独立数字行", RowControl.SWITCH, listOf("数字行", "dulishuzihang", "dlszh", "shuzihang"), legacy = null),
            RowSpec("layout.oneHand", "单手模式", RowControl.SEGMENTED, listOf("单手", "左手", "右手", "danshou moshi", "dsms", "dsm"), legacy = null),
            RowSpec("layout.row", "底排按键", RowControl.VALUE, listOf("底部按键"), legacy = null),
            RowSpec("layout.enter", "回车键", RowControl.VALUE, listOf("换行键"), legacy = null),
            RowSpec("layout.float", "悬浮键盘", RowControl.NAV, listOf("浮窗"), legacy = "悬浮键盘"),
        )

    private val smart =
        listOf(
            RowSpec(
                "smart.fuzzy",
                "模糊音",
                RowControl.SWITCH,
                listOf("模糊拼音", "zh z", "mohuyin", "mhy", "模糊拼音"),
                legacy = "模糊音",
            ),
            RowSpec(
                "smart.fuzzyGroups",
                "模糊音分组",
                RowControl.VALUE,
                listOf("平翘舌", "前后鼻音", "鼻边音"),
            ),
            RowSpec(
                "smart.scheme",
                "拼音方案",
                RowControl.VALUE,
                listOf("双拼", "小鹤", "自然码", "全拼", "小鹤双拼", "xiaohe shuangpin", "xhsp", "pinyin fangan", "pyfa", "ziranma", "zrm", "quanpin", "qp"),
            ),
            RowSpec("smart.correction", "按键纠错", RowControl.SWITCH, listOf("纠错", "智能纠错", "智能拼写纠错", "zhineng jiucuo", "znjc", "pinxie jiucuo"), legacy = "按键纠错"),
            RowSpec("smart.joint", "落点联合纠错", RowControl.SWITCH, listOf("联合纠错", "落点纠错", "luodian lianhe", "ldlhj", "joint"), legacy = null),
            RowSpec("smart.mixed", "中英混输", RowControl.SWITCH, listOf("混输", "中英混合", "zhongying hunshu", "zyhs"), legacy = null),
            RowSpec("smart.englishSuggest", "英文联想补全", RowControl.SWITCH, listOf("英文联想", "英文补全", "yingwen lianxiang"), legacy = null),
            RowSpec("smart.englishAutoSpace", "选词自动空格", RowControl.SWITCH, listOf("英文空格", "自动空格", "zidong kongge"), legacy = null),
            RowSpec("smart.englishAutoCap", "英文句首大写", RowControl.SWITCH, listOf("句首大写", "自动大写", "shouzimu daxie"), legacy = null),
            RowSpec("smart.period", "双空格句号", RowControl.SWITCH, listOf("双空格", "英文句号", "shuangkongge juhao", "skgjh"), legacy = null),
            RowSpec("smart.traditional", "简繁转换", RowControl.SWITCH, legacy = "简繁转换"),
            RowSpec("smart.predict", "联想", RowControl.SWITCH, listOf("下一词", "联想预测", "lianxiang", "lx", "yuce"), legacy = "联想"),
            RowSpec("smart.emoji", "候选表情", RowControl.SWITCH, listOf("表情候选"), legacy = "候选表情"),
            RowSpec("smart.page", "候选数量", RowControl.STEPPER, listOf("候选个数"), legacy = "候选数量"),
            RowSpec("smart.code", "码长上限", RowControl.STEPPER, listOf("最长输入长度"), legacy = "最长输入长度"),
            RowSpec("smart.hint", "拼音提示", RowControl.STEPPER, listOf("注音"), legacy = "拼音提示位数"),
            RowSpec("smart.reset", "恢复参数默认", RowControl.ACTION, listOf("重置参数", "恢复默认")),
        )

    private val voice =
        listOf(
            RowSpec("voice.url", "服务地址", RowControl.VALUE, listOf("接口地址", "Base URL"), legacy = "ASR 地址"),
            RowSpec("voice.key", "API 密钥", RowControl.VALUE, listOf("token", "api key"), legacy = "ASR 密钥"),
            RowSpec("voice.online", "在线识别", RowControl.SWITCH, listOf("语音识别"), legacy = "在线语音识别"),
            RowSpec("voice.model", "语音模型名", RowControl.VALUE, listOf("模型名"), legacy = "ASR 模型"),
            RowSpec("voice.independent", "使用独立语音接口", RowControl.SWITCH, listOf("独立语音", "语音地址"), legacy = null),
            RowSpec("voice.mic", "麦克风权限", RowControl.ACTION, listOf("录音权限"), legacy = "授权麦克风"),
            RowSpec("voice.plugin", "语音插件", RowControl.NAV, listOf("插件"), legacy = "语音插件"),
            RowSpec("llm.enabled", "AI 重写与翻译", RowControl.SWITCH, listOf("AI 助手", "翻译", "重写"), legacy = "AI 润色"),
            RowSpec("llm.model", "对话模型名", RowControl.VALUE, listOf("对话模型", "chat model"), legacy = null),
            RowSpec("llm.lang", "默认目标语言", RowControl.VALUE, listOf("翻译语言", "目标语言"), legacy = null),
        )

    private val content =
        listOf(
            RowSpec("content.clipboard", "剪贴板", RowControl.NAV, listOf("粘贴", "复制历史"), legacy = "剪贴板历史"),
            RowSpec("content.phrases", "常用语", RowControl.NAV, listOf("短语", "快捷语"), legacy = "常用语上限"),
            RowSpec("content.symbols", "表情与符号", RowControl.NAV, listOf("符号", "emoji"), legacy = null),
        )

    private val floating =
        listOf(
            RowSpec("floating.toggle", "悬浮键盘", RowControl.SWITCH, listOf("浮窗"), legacy = "悬浮键盘"),
            RowSpec("floating.autoLandscape", "横屏自动悬浮", RowControl.SWITCH, listOf("横屏", "自动悬浮"), legacy = null),
            RowSpec("floating.reset", "重置位置", RowControl.ACTION, listOf("复位"), legacy = null),
        )

    private val advanced =
        listOf(
            RowSpec("advanced.dicts", "词库", RowControl.NAV, listOf("词典", "词库包"), legacy = "词库"),
            RowSpec("advanced.extensions", "扩展", RowControl.NAV, listOf("插件", "表情包"), legacy = "插件"),
            RowSpec(
                "advanced.models",
                "语言模型",
                RowControl.NAV,
                listOf("候选模型", "语言模型", "语法", "语法模型", "统计语言模型", "万象"),
                legacy = "万象语法模型",
            ),
            RowSpec(
                "advanced.autofill",
                "密码自动填充",
                RowControl.NAV,
                listOf("自动填充", "密码"),
                legacy = "密码自动填充",
            ),
        )

    private val about =
        listOf(
            RowSpec("about.version", "版本", RowControl.KEY_VALUE, legacy = "版本与许可"),
            RowSpec("about.engine", "引擎", RowControl.KEY_VALUE),
            RowSpec("about.license", "开源许可", RowControl.NAV, listOf("许可", "GPL")),
            RowSpec("about.font", "字体", RowControl.NAV, listOf("MiSans", "字体许可")),
            RowSpec("about.privacy", "隐私", RowControl.NAV, listOf("隐私说明")),
            RowSpec("about.logs", "诊断日志", RowControl.NAV, listOf("日志", "log")),
        )

    // ---- 页 ----

    /** 所有可搜索的页面；根页的行也在里面（首页 / 键盘 / 我的） */
    val pages: List<PageSpec> =
        listOf(
            PageSpec(
                "home",
                "首页",
                Section.HOME,
                listOf(
                    RowSpec("home.ime", "当前输入法", RowControl.KEY_VALUE, listOf("输入法状态"), legacy = "输入法状态"),
                    RowSpec("home.speed", "速度", RowControl.KEY_VALUE, listOf("打字速度", "每分钟")),
                    RowSpec("home.words", "上屏字数", RowControl.KEY_VALUE, listOf("上屏", "字数")),
                    RowSpec("home.active", "活跃", RowControl.KEY_VALUE, listOf("活跃时长", "使用时长")),
                    RowSpec("home.switch", "切换输入法", RowControl.ACTION, listOf("键盘选择", "换输入法")),
                    RowSpec("home.float", "悬浮键盘", RowControl.ACTION, listOf("浮窗")),
                    RowSpec("home.clipboard", "剪贴板", RowControl.ACTION, listOf("粘贴")),
                    RowSpec("home.phrases", "常用语", RowControl.ACTION, listOf("短语")),
                    RowSpec("home.stats", "查看全部统计", RowControl.NAV, listOf("统计", "趋势")),
                ),
            ),
            PageSpec("keyboard", "键盘", Section.KEYBOARD, listOf(RowSpec("keyboard.search", "搜索设置", RowControl.VALUE))),
            PageSpec(
                "me",
                "我的",
                Section.ME,
                listOf(
                    RowSpec("me.account", "账号", RowControl.KEY_VALUE, listOf("登录", "用户名")),
                    RowSpec("me.syncConfig", "同步配置", RowControl.SWITCH, listOf("同步")),
                    RowSpec("me.syncDict", "同步词库", RowControl.SWITCH),
                    RowSpec("me.syncPhrase", "同步常用语", RowControl.SWITCH),
                    RowSpec("me.syncNow", "立即同步", RowControl.ACTION, listOf("马上同步")),
                    RowSpec("me.syncLast", "上次同步", RowControl.KEY_VALUE),
                    RowSpec("me.advanced", "高级", RowControl.NAV, listOf("插件", "词库", "模型")),
                    RowSpec("me.about", "关于", RowControl.NAV, listOf("版本", "许可", "字体")),
                ),
            ),
            PageSpec("keyboard/appearance", "外观", Section.KEYBOARD_GROUP, appearance),
            PageSpec(
                "keyboard/topbar",
                "顶栏工具栏",
                Section.KEYBOARD_GROUP,
                listOf(
                    RowSpec("topbar.order", "顶栏按钮", RowControl.KEY_VALUE, listOf("工具栏", "右上角", "排序", "自定义", "按钮")),
                    RowSpec("topbar.reset", "恢复默认", RowControl.ACTION, listOf("重置顶栏", "默认按钮")),
                ),
            ),
            PageSpec("keyboard/keys", "按键", Section.KEYBOARD_GROUP, keys),
            PageSpec("keyboard/layout", "布局", Section.KEYBOARD_GROUP, layout),
            PageSpec("keyboard/smart", "智能输入", Section.KEYBOARD_GROUP, smart),
            PageSpec("keyboard/voice", "语音", Section.KEYBOARD_GROUP),
            PageSpec("keyboard/ai", "AI服务", Section.KEYBOARD_GROUP, voice),
            PageSpec("keyboard/content", "内容", Section.KEYBOARD_GROUP, content),
            PageSpec("keyboard/floating", "悬浮键盘", Section.KEYBOARD_GROUP, floating),
            PageSpec(
                "keyboard/form",
                "键盘形态",
                Section.KEYBOARD_GROUP,
                listOf(
                    RowSpec("form.oneHand", "单手模式", RowControl.SEGMENTED, listOf("单手", "左手", "右手")),
                    RowSpec("form.float", "悬浮键盘", RowControl.NAV, listOf("浮窗")),
                    RowSpec("form.split", "横屏分体键盘", RowControl.SWITCH, listOf("分体", "横屏")),
                ),
            ),
            PageSpec(
                "keyboard/gestures",
                "手势与安全",
                Section.KEYBOARD_GROUP,
                listOf(
                    RowSpec("gestures.spaceSlide", "空格滑动光标", RowControl.SWITCH, listOf("移光标", "空格滑动")),
                    RowSpec("gestures.backspaceSwipe", "退格左滑删词", RowControl.SWITCH, listOf("左滑删除", "退格手势")),
                    RowSpec("gestures.passwordShuffle", "数字密码乱序", RowControl.SWITCH, listOf("密码键盘", "乱序", "防窥")),
                    RowSpec("gestures.autofill", "密码自动填充", RowControl.NAV, listOf("自动填充", "密码")),
                ),
            ),
            PageSpec("keyboard/keys/touch", "边缘触控", Section.KEYBOARD_GROUP),
            PageSpec("keyboard/symbols", "表情与符号", Section.KEYBOARD_GROUP),
            PageSpec("keyboard/voice/plugins", "语音插件", Section.KEYBOARD_GROUP),
            PageSpec("me/advanced", "高级", Section.ME_GROUP, advanced),
            PageSpec(
                "me/extensions",
                "扩展",
                Section.ME_GROUP,
                listOf(RowSpec("extensions.import", "导入扩展", RowControl.ACTION, listOf("插件", "表情包", "wwp"))),
            ),
            PageSpec(
                "me/models",
                "语言模型",
                Section.ME_GROUP,
                listOf(
                    RowSpec(
                        "models.import",
                        "导入模型",
                        RowControl.ACTION,
                        listOf("语言模型", "候选模型", "语法", "语法模型", "统计语言模型", "万象", "gram"),
                    ),
                ),
            ),
            PageSpec("me/models/store", "模型市场", Section.ME_GROUP),
            PageSpec("me/autofill", "密码自动填充", Section.ME_GROUP),
            PageSpec("me/about", "关于", Section.ABOUT, about),
            PageSpec("me/about/license", "开源许可", Section.ABOUT),
            PageSpec("me/about/font", "字体", Section.ABOUT),
            PageSpec("me/about/privacy", "隐私", Section.ABOUT),
            PageSpec("search", "搜索", Section.HOME),
            PageSpec(
                "keyboard/touch",
                "触控增强",
                Section.KEYBOARD_GROUP,
                listOf(
                    RowSpec("touch.enhance", "触控增强", RowControl.SWITCH, listOf("触控热区", "热区增强", "chukong zengqiang", "ckzq", "touch")),
                    RowSpec("touch.bias", "智能热区偏置", RowControl.SWITCH, listOf("动态偏置", "落点偏置", "自适应偏置", "zhineng requ pianzhi", "dongtai pianzhi", "dtpz", "bias")),
                    RowSpec("touch.guard", "误触防护", RowControl.SWITCH, listOf("防蹭锁", "误触", "wuchu fanghu", "wcfh", "guard")),
                ),
            ),
            PageSpec(
                "extensions/lua",
                "Lua工具",
                Section.ME_GROUP,
                listOf(
                    RowSpec("lua.datetime", "日期与时间", RowControl.SWITCH, listOf("日期", "时间", "riqi shijian", "rq sj", "shijian", "/rq", "/sj", "lua", "lua工具", "lua扩展"), legacy = null),
                    RowSpec("lua.lunar", "农历节气", RowControl.SWITCH, listOf("农历", "节气", "节日", "nongli", "nl", "jieqi", "jq", "/nl", "/jq", "/jr", "lua", "lua工具", "lua扩展"), legacy = null),
                    RowSpec("lua.corrector", "错音提示", RowControl.SWITCH, listOf("错音错字", "corrector", "cuoyin tishi", "cyts", "lua"), legacy = null),
                ),
            ),
            PageSpec(
                "keyboard/emoji",
                "表情面板",
                Section.KEYBOARD_GROUP,
                listOf(
                    RowSpec("emoji.toggle", "表情面板", RowControl.SWITCH, listOf("表情", "emoji", "biaoqing", "bq", "表情设置"), legacy = null),
                    RowSpec("emoji.recent", "最近使用", RowControl.NAV, listOf("最近表情", "zuijin shiyong", "zjsy", "emoji recent"), legacy = null),
                    RowSpec("emoji.categories", "表情分类", RowControl.KEY_VALUE, listOf("分类", "fenlei", "fl", "emoji category"), legacy = null),
                ),
            ),
            PageSpec("keyboard/clipboard", "剪贴板", Section.KEYBOARD_GROUP, listOf(
                RowSpec("clipboard.history", "剪贴板", RowControl.SWITCH, listOf("剪贴板历史", "粘贴", "jiantieban", "jtb", "clipboard"), legacy = "剪贴板历史"),
            )),
            PageSpec("keyboard/phrases", "常用短语", Section.KEYBOARD_GROUP, listOf(
                RowSpec("phrases.manage", "常用短语", RowControl.NAV, listOf("常用语", "短语", "changyong duanyu", "cydy", "phrases"), legacy = null),
            )),
            PageSpec(
                "me/sync",
                "云同步中心",
                Section.ME_GROUP,
                listOf(
                    RowSpec("sync.mode", "同步方式", RowControl.VALUE, listOf("云同步", "同步", "tongbu fangshi", "tbfs", "sync mode"), legacy = null),
                    RowSpec("sync.server", "服务器地址", RowControl.VALUE, listOf("自建服务器", "服务端", "ziji fuwuyi", "zfw", "server", "baseurl"), legacy = null),
                    RowSpec("sync.account", "账号登录", RowControl.NAV, listOf("登录", "账号", "zhanghao denglu", "zhdl", "login"), legacy = null),
                    RowSpec("sync.now", "立即同步", RowControl.ACTION, listOf("马上同步", "liji tongbu", "lj tb", "sync now"), legacy = "立即同步"),
                    RowSpec("sync.webdav", "WebDAV", RowControl.VALUE, listOf("webdav", "坚果云", "同步方式", "jianguoyun", "cloud"), legacy = null),
                    RowSpec("sync.passphrase", "同步口令", RowControl.VALUE, listOf("同步密码", "加密口令", "tongbu kouling", "tbkl", "passphrase"), legacy = null),
                    RowSpec("sync.clipboard", "剪贴板同步", RowControl.SWITCH, listOf("跨设备剪贴板", "E2EE", "jiantieban tongbu", "jtb tb"), legacy = null),
                    RowSpec("sync.test", "连通性测试", RowControl.ACTION, listOf("测试连接", "lian tongxing ceshi", "ltxcs", "ping"), legacy = null),
                ),
            ),
            PageSpec(
                "me/backup",
                "本地备份",
                Section.ME_GROUP,
                listOf(
                    RowSpec("backup.export", "导出备份", RowControl.ACTION, listOf("本地加密备份", "wanwen-backup", "daochu beifen", "dcbf", "export"), legacy = null),
                    RowSpec("backup.import", "恢复备份", RowControl.ACTION, listOf("本地恢复", "huifu beifen", "hfbf", "restore"), legacy = null),
                ),
            ),
            PageSpec(
                "me/background",
                "权限与后台",
                Section.ME_GROUP,
                listOf(
                    RowSpec("bg.battery", "忽略电池优化", RowControl.ACTION, listOf("电池", "后台", "保活")),
                    RowSpec("bg.notif", "通知权限", RowControl.ACTION, listOf("通知", "提醒")),
                ),
            ),
            PageSpec(
                "me/updates",
                "在线与更新",
                Section.ME_GROUP,
                listOf(
                    RowSpec("updates.online", "允许联网功能", RowControl.SWITCH, listOf("离线模式", "联网", "在线开关")),
                    RowSpec("updates.autoCheck", "自动检查更新", RowControl.SWITCH, listOf("自动更新", "后台检查")),
                    RowSpec("updates.mirror", "加速镜像", RowControl.SEGMENTED, listOf("GitHub", "镜像", "代理", "直连")),
                    RowSpec("updates.channel", "更新通道", RowControl.SEGMENTED, listOf("正式版", "Beta", "测试版", "渠道")),
                    RowSpec("updates.checkApp", "检查应用更新", RowControl.ACTION, listOf("版本更新", "新版本", "升级")),
                    RowSpec("updates.checkDicts", "检查词库更新", RowControl.ACTION, listOf("词库更新", "联想词库")),
                    RowSpec("updates.checkModels", "检查模型更新", RowControl.ACTION, listOf("模型更新", "候选模型", "语法模型")),
                ),
            ),
            PageSpec(
                "me/dicts",
                "词库",
                Section.ME_GROUP,
                listOf(
                    RowSpec("dicts.base", "基础词库", RowControl.NAV, listOf("核心词库", "白霜核心", "jichu ciku", "jcck"), legacy = null),
                    RowSpec("dicts.common_assoc", "通用联想", RowControl.NAV, listOf("通用联想", "词组联想", "word-next", "tongyong lianxiang"), legacy = null),
                    RowSpec("dicts.builtin", "自带扩展词库", RowControl.NAV, listOf("地名专题", "名人姓名", "艺人姓名", "zidai kuozhan ciku", "zdkzck"), legacy = null),
                    RowSpec("dicts.custom", "自定义扩展词库", RowControl.ACTION, listOf("导入扩展词库", "词典", "词库包", "yaml", "txt", "geren ciku", "grck", "个人词库"), legacy = null),
                    RowSpec("dicts.user", "个人词库", RowControl.NAV, listOf("个人词库", "自造词", "geren ciku", "grck"), legacy = null),
                    RowSpec("dicts.assoc", "联想词库", RowControl.NAV, listOf("联想词", "搭配", "lianxiang ciku", "lxck"), legacy = null),
                    RowSpec("dicts.import", "导入扩展词库", RowControl.ACTION, listOf("导入词库", "moetype", "雾凇"), legacy = null),
                ),
            ),
            PageSpec(
                "me/dicts/base",
                "基础词库",
                Section.ME_GROUP,
                listOf(
                    RowSpec("dicts.base.chars", "标准单字", RowControl.KEY_VALUE, listOf("rime_mint.chars", "8105", "单字表", "danzibiao"), legacy = null),
                    RowSpec("dicts.base.core", "核心基础词库", RowControl.KEY_VALUE, listOf("rime_mint.base", "白霜", "核心词库", "hexin ciku"), legacy = null),
                    RowSpec("dicts.base.correlation", "错别字容错", RowControl.KEY_VALUE, listOf("rime_mint.correlation", "纠错"), legacy = null),
                ),
            ),
            PageSpec(
                "me/dicts/common-assoc",
                "通用联想",
                Section.ME_GROUP,
                listOf(
                    RowSpec("dicts.common_assoc.search", "搜索通用联想", RowControl.KEY_VALUE, listOf("通用联想", "前词", "搭配"), legacy = null),
                    RowSpec("dicts.common_assoc.list", "内置联想词组", RowControl.KEY_VALUE, listOf("词组", "只读", "word-next"), legacy = null),
                ),
            ),
            PageSpec(
                "me/dicts/assoc",
                "联想词库",
                Section.ME_GROUP,
                listOf(
                    RowSpec("dicts.assoc.search", "搜索联想词", RowControl.KEY_VALUE, listOf("联想词", "前词", "搭配", "lianxiangci", "lxc"), legacy = null),
                    RowSpec("dicts.assoc.sort", "排序", RowControl.VALUE, listOf("按频次", "按词条", "paixu"), legacy = null),
                    RowSpec("dicts.assoc.list", "已学习联想词", RowControl.KEY_VALUE, listOf("联想词", "频次", "分页"), legacy = null),
                    RowSpec("dicts.assoc.clear", "清空联想词库", RowControl.ACTION, listOf("清空联想", "qingkong lianxiang", "qklx"), legacy = null),
                ),
            ),
            PageSpec(
                "me/dicts/user",
                "个人词库",
                Section.ME_GROUP,
                listOf(
                    RowSpec("dicts.user.search", "搜索个人词条", RowControl.KEY_VALUE, listOf("个人词库", "自造词", "geren ciku", "grck", "geren citiao"), legacy = null),
                    RowSpec("dicts.user.sort", "排序", RowControl.VALUE, listOf("按频次", "按词条", "paixu"), legacy = null),
                    RowSpec("dicts.user.edit", "编辑词条", RowControl.ACTION, listOf("改词频", "编辑", "bianji"), legacy = null),
                    RowSpec("dicts.user.delete", "删除词条", RowControl.ACTION, listOf("删除", "shanchu"), legacy = null),
                ),
            ),
            PageSpec("me/dicts/store", "词库市场", Section.ME_GROUP),
            PageSpec(
                "me/about/logs",
                "诊断日志",
                Section.ABOUT,
                listOf(
                    RowSpec("logs.export", "诊断日志", RowControl.NAV, listOf("日志", "log", "zhenduan rizhi", "zdrz"), legacy = null),
                ),
            ),
            PageSpec(
                "stats",
                "统计详情",
                Section.STATS,
                listOf(RowSpec("stats.range", "范围", RowControl.VALUE, listOf("统计", "7 天", "30 天"))),
            ),
        )

    /** 键盘根页的 7 组（顺序＝页面顺序） */
    val keyboardGroups: List<PageSpec> =
        listOf("appearance", "keys", "layout", "smart", "voice", "content", "floating")
            .mapNotNull { page("keyboard/$it") }

    fun page(route: String): PageSpec? = pages.firstOrNull { it.route == route }

    fun row(id: String): RowSpec = pages.asSequence().flatMap { it.rows.asSequence() }.firstOrNull { it.id == id }
        ?: error("没有登记这一行：$id")

    fun rowsOf(route: String): List<RowSpec> = page(route)?.rows.orEmpty()

    /** 搜索命中：页面 › 行；query 为空返回空（根页不铺全部行） */
    fun search(query: String): List<Pair<PageSpec, RowSpec>> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val lower = q.lowercase()
        return pages.flatMap { p ->
            p.rows.filter { row ->
                row.title.lowercase().contains(lower) ||
                    row.aliases.any { it.lowercase().contains(lower) } ||
                    p.title.lowercase().contains(lower)
            }.map { p to it }
        }
    }

    // ---- 旧 34 条映射 ----

    /**
     * 旧设置 34 条逐条落点（`wanwen-UI-全景与问题汇总.md` §6 全表）。
     *
     * `hidden=true` 的三条是**明确不上界面**的：
     * - 按下形变：`KEY_PRESS_SCALE=1f`、实现未读取，开关点了没有任何效果；
     * - AI 润色模式 / AI 三格：候选重排未接通（`WanwenImeService` 里仍是 TODO）。
     */
    val legacy: List<LegacyRow> =
        listOf(
            LegacyRow("按键气泡", "keyboard/keys", "keys.bubble"),
            LegacyRow("按下形变", null, hidden = true, note = "实现未读取，开关无效"),
            LegacyRow("触控增强", "keyboard/keys", "keys.touch"),
            LegacyRow("悬浮键盘", "keyboard/floating", "floating.toggle"),
            LegacyRow("触感", "keyboard/keys", "keys.haptic"),
            LegacyRow("今日/累计救回", "keyboard/keys/touch"),
            LegacyRow("模糊音", "keyboard/smart", "smart.fuzzy"),
            LegacyRow("按键纠错", "keyboard/smart", "smart.correction"),
            LegacyRow("简繁转换", "keyboard/smart", "smart.traditional"),
            LegacyRow("联想", "keyboard/smart", "smart.predict"),
            LegacyRow("候选表情", "keyboard/smart", "smart.emoji"),
            LegacyRow("万象语法模型", "me/models"),
            LegacyRow("候选数量/最长输入长度/拼音提示位数", "keyboard/smart", "smart.page"),
            LegacyRow("密码自动填充", "me/autofill"),
            LegacyRow("剪贴板历史", "keyboard/clipboard"),
            LegacyRow("常用语上限", "keyboard/phrases"),
            LegacyRow("在线语音识别", "keyboard/ai", "voice.online"),
            LegacyRow("ASR 地址/密钥/模型", "keyboard/ai", "voice.url"),
            LegacyRow("授权麦克风", "keyboard/ai", "voice.mic"),
            LegacyRow("语音插件", "keyboard/voice/plugins"),
            LegacyRow("键盘预览", "keyboard/appearance", "appearance.preview"),
            LegacyRow("键盘高度", "keyboard/appearance", "appearance.height"),
            LegacyRow("底部区域", "keyboard/appearance", "appearance.bottom"),
            LegacyRow("左右留白", "keyboard/appearance", "appearance.side"),
            LegacyRow("键距", "keyboard/appearance", "appearance.gap"),
            LegacyRow("圆角", "keyboard/appearance", "appearance.radius"),
            LegacyRow("恢复默认", "keyboard/appearance", "appearance.reset"),
            LegacyRow("AI 润色模式", null, hidden = true, note = "候选重排未接通"),
            LegacyRow("AI 地址/密钥/模型", null, hidden = true, note = "候选重排未接通"),
            LegacyRow("语法模型导入/启停", "me/models"),
            LegacyRow("插件（内置表情/导入）", "me/extensions"),
            LegacyRow("词库（基础/导入/词条数）", "me/dicts"),
            LegacyRow("版本与许可", "me/about", "about.version"),
            LegacyRow("输入法状态", "home", "home.ime"),
        )

    /**
     * 根页（主面）文案：只统计**用户一眼看到的**那些字符串。
     *
     * 预算：≤40 条、≤200 汉字、解释性长句 0、花名 0（规范 §9）。
     */
    val mainFaceCopy: List<String> =
        listOf(
            // 首页
            "首页", "当前输入法", "已启用", "未启用", "去启用", "输入法设置",
            "今日", "速度", "上屏字数", "活跃", "快捷", "切换输入法", "悬浮键盘",
            "剪贴板", "常用语", "查看全部统计",
            // 键盘
            "键盘", "搜索设置", "外观", "按键", "布局", "智能输入", "语音", "内容",
            // 我的
            "我的", "账号", "同步方式", "同步配置", "同步词库", "同步常用语", "立即同步",
            "上次同步", "高级", "关于", "未登录", "登录", "退出登录",
        )

    /** 花名 / 中二词黑名单：出现在任何登记文案里即判不合格 */
    val bannedWords: List<String> = listOf("中枢", "脉搏", "双搏", "智能中心", "灵感", "魔法", "超能力")
}
