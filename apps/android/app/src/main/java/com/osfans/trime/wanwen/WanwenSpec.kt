/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import com.osfans.trime.wanwen.ui2.WanwenTheme

/**
 * 万文输入法 v1 的视觉与几何常量。
 *
 * 本轮写死在代码里，不做主题系统：改颜色 / 改几何只动这一个文件。
 * 数值来自 `docs/design/PAGE-SPEC.md` §2 与 `docs/design/decisions.md` 的键盘令牌。
 *
 * 带 `_MIN` / `_MAX` / `_STEP` 的几项是设置页可调项，默认值就是下面这些无后缀常量。
 */
object WanwenSpec {
    // ---- 颜色（ARGB）----
    /**
     * 薄荷色当文字用（白底 6.01:1）：候选首项、按下态、勾、已启用徽标、菜单选中竖条。
     *
     * 薄荷本身（#2FBF9A，白底 2.32:1）**只做面**——底色、指示条、开关；要绿色文字一律用它。
     */
    val COLOR_ACCENT_INK: Int get() = ImeTheme.accentText

    /**
     * 键盘画布底色：**不是纯白**——纯白键帽要靠比它暗一档的画布才浮得起来。
     * 候选栏 / 工具栏 / 键盘三层同底，全盘只有这一条底色。
     */
    val COLOR_KEYBOARD_CANVAS: Int get() = ImeTheme.keyboardCanvas

    /**
     * 字母 / 空格 / 标点键帽：**不是纯白**，取微信实测的 `#FCFCFC`。
     *
     * 纯白会让键帽和候选栏的白底粘成一片，`#FCFCFC` 只低 1/255 却足够让边界读得出来。
     */
    val COLOR_KEY_CAP: Int get() = ImeTheme.keyCap

    /** 字母 / 空格 / 标点键按下态键帽（薄荷浅底），配 [COLOR_PRESSED_INK] 文字 */
    val COLOR_KEY_CAP_PRESSED: Int get() = ImeTheme.keyCapPressed

    /**
     * 功能键（⇧ 123 😊 中/英 退格）键帽：`#C9CFD7`。
     *
     * 微信实测是 `#B6BDC5`，整屏按下去会发灰；这里浅一档，`#B6BDC5` 留给按下态。
     */
    val COLOR_FUNCTION_CAP: Int get() = ImeTheme.functionCap

    /** 功能键按下态键帽；同时用作「上档已锁定」的键帽高亮 */
    val COLOR_FUNCTION_CAP_PRESSED: Int get() = ImeTheme.functionCapPressed

    /** 按下态文字 / 图形色：薄荷浅底上唯一达标的绿（6.01:1） */
    val COLOR_PRESSED_INK: Int get() = ImeTheme.accentText

    /** 回车键帽：与动作型回车统一使用主题强调色 */
    val COLOR_ENTER_CAP: Int get() = ImeTheme.accent

    /** 回车键按下态键帽：与动作型回车统一使用主题强调色按下态 */
    val COLOR_ENTER_CAP_PRESSED: Int get() = ImeTheme.accentPressed

    /**
     * 动作型回车（发送 / 前往 / 搜索 / 下一项）：微信的绿，白字。
     *
     * 比 [COLOR_PROGRESS_ACTIVE] 深一档：白字压 2.32:1 的薄荷读不清，这条是 3.0:1。
     */
    val COLOR_ENTER_ACTION_CAP: Int get() = ImeTheme.accent

    /** 动作型回车按下态：brand accent 稍深一档 */
    val COLOR_ENTER_ACTION_CAP_PRESSED: Int get() = ImeTheme.accentPressed

    /** 动作型回车上的字：按对比度自动取白/深墨 */
    val COLOR_ENTER_ACTION_INK: Int get() = ImeTheme.onAccent

    /** 常驻主操作键（数字键盘的「←」）：同一条绿，不随 imeOptions 变 */
    val COLOR_PRIMARY_CAP: Int get() = ImeTheme.primaryCap
    val COLOR_PRIMARY_INK: Int get() = ImeTheme.onPrimary
    val COLOR_PRIMARY_CAP_PRESSED: Int get() = ImeTheme.primaryCapPressed

    /** 键字：所有键（含回车）都用它，禁白字（薄荷底上白字只有 2.3:1） */
    val COLOR_KEY_TEXT: Int get() = ImeTheme.ink

    /** 键帽下沿 1dp 投影：rgba(16,24,40,0.09) */
    val COLOR_KEY_SHADOW: Int get() = ImeTheme.keyShadow

    /** 投影外圈（2.5dp）：比 1px 芯更淡，用来做出 3–4px 的渐隐下沿 */
    val COLOR_KEY_SHADOW_SOFT: Int get() = ImeTheme.keyShadowSoft

    /** 键帽 1dp 描边：白键帽与暖灰画布之间的明确边界 */
    val COLOR_KEY_OUTLINE: Int get() = ImeTheme.keyOutline

    /** 候选栏底色：与键盘同底（微信的候选行不是一条白条，候选直接浮在画布上） */
    val COLOR_CANDIDATE_BAR: Int get() = ImeTheme.card

    /**
     * 候选槽 / 展开层的底：**纯白不透明**。
     *
     * 候选槽以前是白 68% 的玻璃，压在视频、图片、深色输入框上会透底，候选字看不干净。
     * 顶栏保持玻璃（它是品牌面），候选这一条改成实心白。
     */
    val COLOR_CANDIDATE_SURFACE: Int get() = ImeTheme.card

    /** 首候选（高亮）底色：微信同款浅薄荷 */
    val COLOR_CANDIDATE_ACTIVE_BG: Int get() = ImeTheme.accentSoft

    /** 首候选文字：深绿（浅薄荷底上 5.6:1） */
    val COLOR_CANDIDATE_ACTIVE_TEXT: Int get() = ImeTheme.accentText

    /** 其余候选文字 */
    val COLOR_CANDIDATE_TEXT: Int get() = ImeTheme.ink

    /** 无候选时的占位文字 */
    val COLOR_CANDIDATE_PLACEHOLDER: Int get() = ImeTheme.inkSecondary

    /**
     * 候选行左侧的拼音串：比候选浅一档（#6B7280）。
     *
     * 拼音是「过程」不是「结果」，不能和候选抢注意力；但也不能浅到看不见——
     * 拼音只显示在输入法里、不进编辑框，这一行就是用户确认「我打了什么」的唯一地方。
     */
    val COLOR_CANDIDATE_PREEDIT: Int get() = ImeTheme.inkSecondary

    /** 候选栏右侧两枚动作图标的颜色 */
    val COLOR_CANDIDATE_ACTION: Int get() = ImeTheme.inkSecondary
    val COLOR_CANDIDATE_ACTION_DISABLED: Int get() = ImeTheme.inkTertiary

    /** 翻页箭头（可用） */
    val COLOR_PAGER_ENABLED: Int get() = ImeTheme.ink

    /** 翻页箭头（无更多页，置灰） */
    val COLOR_PAGER_DISABLED: Int get() = ImeTheme.inkTertiary

    /** 工具栏图标：未选中 / 选中（选中另加底部指示条） */
    val COLOR_TOOLBAR_INK: Int get() = ImeTheme.ink
    val COLOR_TOOLBAR_INK_ACTIVE: Int get() = ImeTheme.accentText

    /** 关于页正文 / 次要文字 */
    val COLOR_BODY_TEXT: Int get() = ImeTheme.inkSecondary

    /** 滑杆未填充段 */
    val COLOR_SLIDER_TRACK: Int get() = WanwenTheme.track

    // ---- 几何（dp）----
    /** 键高（默认设置下的值；设置页改键盘高度时按剩余空间等比缩放） */
    const val KEY_HEIGHT_DP = 49f

    /**
     * 键高下限：再矮字就会压在键帽边缘、两行字看着像叠在一起。
     *
     * 键区高度算法在 [com.osfans.trime.wanwen.WanwenImeService.applySizes]：设置值、底部留白、
     * 组合时的拼音行**都不许把键区压到这个值以下**——不够就长总高，不压键。
     */
    const val KEY_HEIGHT_MIN_DP = 44f

    /** 水平键距（默认值，设置页可调 3–10）：收紧至 5.5dp，字母键实宽增加约 2.2dp，视觉更饱满、误触更低 */
    const val KEY_GAP_H_DP = 5.5f

    /**
     * 十列字母排的横向键距收窄量（dp）：5.5 → 4.5dp，兼顾饱满键宽与清晰分界。
     */
    const val KEY_GAP_H_LETTER_TRIM_DP = 1f

    /**
     * 每枚字母键补回的宽度（dp）。
     *
     * 十列排 9 条缝各收 1dp，省下 9dp / 10 枚 = **0.9dp**；九列排也用同一个补值，
     * 保证三排字母的键宽严格一致（九列排会多占 0.1dp，视觉不可见，居中台阶不破）。
     */
    const val KEY_LETTER_WIDTH_BONUS_DP = 0.9f

    const val KEY_GAP_H_MIN_DP = 2f
    const val KEY_GAP_H_MAX_DP = 12f
    const val KEY_GAP_H_STEP_DP = 0.5f

    /** 垂直键距（固定，不进设置页） */
    const val KEY_GAP_V_DP = 8.5f

    /** 键圆角（默认值 7.5dp，设置页可调 0–18） */
    const val KEY_RADIUS_DP = 7.5f

    const val KEY_RADIUS_MIN_DP = 0f
    const val KEY_RADIUS_MAX_DP = 18f
    const val KEY_RADIUS_STEP_DP = 0.5f

    /** 键盘左右内边距（默认值 3dp，设置页可调 0–24） */
    const val KEYBOARD_SIDE_PADDING_DP = 3f

    const val KEYBOARD_SIDE_PADDING_MIN_DP = 0f
    const val KEYBOARD_SIDE_PADDING_MAX_DP = 24f
    const val KEYBOARD_SIDE_PADDING_STEP_DP = 1f

    /** 最小单键有效宽度护栏（dp）：放宽边距与键距后仍保证每枚字母键可稳妥点按 */
    const val MIN_EFFECTIVE_KEY_WIDTH_DP = 28f

    /** 按键字号缩放区间 / 步进 / 默认 */
    const val KEY_FONT_SCALE_MIN = 0.85f
    const val KEY_FONT_SCALE_MAX = 1.25f
    const val KEY_FONT_SCALE_STEP = 0.05f
    const val KEY_FONT_SCALE_DEFAULT = 1.0f

    /** 候选字号缩放区间 / 步进 / 默认 */
    const val CANDIDATE_FONT_SCALE_MIN = 0.85f
    const val CANDIDATE_FONT_SCALE_MAX = 1.25f
    const val CANDIDATE_FONT_SCALE_STEP = 0.05f
    const val CANDIDATE_FONT_SCALE_DEFAULT = 1.0f

    /** 键盘顶部内边距（候选栏与首排键之间） */
    const val KEYBOARD_TOP_PADDING_DP = 6f

    /** 一行按 10 个 1.0 键的网格划分 */
    const val KEYBOARD_COLUMNS = 10

    /**
     * 候选栏高度：58dp = 胶囊 32 + 上下各 13 的呼吸位（组合时上面再让出 18 的拼音行 → 槽位 76）。
     *
     * 主人 T-203「候选区偏小」：52 → 58。**只加候选**——键区高度由设置值单独算
     * （服务层 `portraitKeyAreaPx`，下限 [KEY_HEIGHT_MIN_DP]），不被这里挤掉。
     */
    const val CANDIDATE_BAR_HEIGHT_DP = 58f

    /** 候选栏左右内距：首候选的左边界就是它（主人口径 ≤ 12dp） */
    const val CANDIDATE_BAR_PADDING_H_DP = 10f

    /** 候选胶囊在候选行里的竖直内距（58 − 32 = 26，上下各 13；命中区仍是整栏） */
    /** 候选胶囊高度（组件系统 `CandidatePill`：58 行里的 32 胶囊） */
    const val CANDIDATE_PILL_HEIGHT_DP = 32f

    /** 兼容保留：胶囊在行内的竖直内距由 58/32 自动算出，不再写死 */
    const val CANDIDATE_ITEM_INSET_V_DP = 0f

    /** 候选胶囊圆角 */
    const val CANDIDATE_ITEM_RADIUS_DP = 16f

    /**
     * 候选胶囊左右内距：9dp。
     *
     * 主人 T-203 的密度口径「360dp 一屏 ≥ 5 个双字候选」——360dp 上候选的可用宽只有
     * `360 − 2×10(栏内距) − 44(⌄) − 4(间隙) = 292dp`，18sp 双字候选每条
     * `2×18 + 2×内距`，内距 12 时只放得下 4 条；9 时 5 条（5×54 + 4×4 = 286 ≤ 292）。
     */
    const val CANDIDATE_ITEM_PADDING_H_DP = 9f

    /** 候选之间的间隙（两枚胶囊之间；不含胶囊自身左右内距） */
    const val CANDIDATE_ITEM_GAP_DP = 4f

    /** 候选区右缘渐变宽度：最后一个候选被裁时收边 */
    const val CANDIDATE_FADE_WIDTH_DP = 16f

    /**
     * 预编辑串（组合中输入的字母，如 `ni hao`）画在候选**上方独立一行**，这一条只定字号；
     * 行高恒为 [PREEDIT_LINE_DP]（58dp 候选栏里始终预留），有没有组合串都不变。
     *
     * 11 → 13sp：拼音是用户核对「我打的是什么」的唯一一行，11sp 在 20sp 候选旁边
     * 像残留字符；13sp 仍比候选弱一档，墨迹上界（1.2em = 15.6dp）也仍落在 18dp 带里。
     */
    const val FONT_PREEDIT_SP = 13f
    const val PREEDIT_GAP_DP = 14f
    const val PREEDIT_DIVIDER_GAP_DP = 7f

    /** 预编辑串最多占这一行宽度的比例，超了截断（候选仍要有地方站） */
    const val PREEDIT_MAX_RATIO = 0.34f

    /** 拼音行高度：组合中候选行让出这一条，整条候选栏高度不变（键盘不会跳） */
    const val PREEDIT_LINE_DP = 18f

    /** 候选栏可横向拖动：位移超过它就算滚动，不当点击（防误上屏） */
    const val CANDIDATE_SCROLL_SLOP_DP = 8f

    /** 候选栏右侧动作按钮（只剩 ⌄ 展开）的触区边长 / 图标边长 / 线宽 */
    const val CANDIDATE_ACTION_SIZE_DP = 44f
    const val CANDIDATE_ACTION_ICON_DP = 22f
    const val CANDIDATE_ACTION_STROKE_DP = 1.8f

    /**
     * 展开箭头的光学修正（dp，向上）。
     *
     * 22sp 汉字的墨迹中心比候选行行心高约 1.33dp（截图实测 Δ=3.5px @ density 2.63），
     * 箭头按行心摆会比字低这一截；减掉它，两者墨迹中心差 ≤1px。
     */
    const val CANDIDATE_ACTION_OPTICAL_DP = 1.3f

    /**
     * 展开浮层：**固定三行**，横向分页（2026-11-10 主人口径：按主流输入法，20sp、三行）。
     * 两行在 20sp 下每屏只有 6–8 条，四字词要翻 3 页；三行一屏 9–12 条。
     */
    const val CANDIDATE_EXPAND_ROWS = 3
    const val CANDIDATE_EXPAND_COLUMNS = 5

    /** 展开浮层的行高 / 圆角 / 边距 / 与候选栏的间距 */
    const val CANDIDATE_EXPAND_ROW_HEIGHT_DP = 48f
    const val CANDIDATE_EXPAND_RADIUS_DP = 16f
    const val CANDIDATE_EXPAND_PADDING_DP = 8f
    const val CANDIDATE_EXPAND_MARGIN_DP = 6f

    /** 展开浮层顶部安全区：面板最多顶到这里（状态栏 + 一点呼吸），不再往上顶出屏幕 */
    const val CANDIDATE_EXPAND_TOP_GUARD_DP = 24f
    /**
     * 展开层「这是刚被关掉的那一下」的宽限：⌄ 关闭时 PopupWindow 会先吃掉这次 DOWN，
     * 记账里已经变成「没展开」，靠这个时窗把它认回来，否则抬手就再展开（原来的 bug）。
     */
    const val CANDIDATE_EXPAND_TOGGLE_GUARD_MS = 200L

    /** 快打态候选栏底沿防误触时间窗（ms）：刚打完字母 160ms 内蹭到候选栏底边不误上屏 */
    const val CANDIDATE_TYPING_GUARD_MS = 160L

    /** 快打态候选栏底沿防误触死区高度（dp） */
    const val CANDIDATE_BOTTOM_GUARD_DP = 8f

    // ---- 触控手势（`touch.PointerTracker`：一个指针一条轨迹）----
    /**
     * 触摸滑动阈值的**基准** 8dp：取自 `android.view.ViewConfiguration#TOUCH_SLOP`
     * （`sources/android-36/android/view/ViewConfiguration.java:192`，实际值按 density 缩放）。
     *
     * 实际生效值随手势速度放大，见 [SLOP_MAX_SCALE]。
     */
    const val TOUCH_SLOP_DP = 8f

    /**
     * 快速手势把横向阈值放大到的倍数上限（1.75 倍 = 8dp → 14dp）。
     *
     * 依据：拇指快打时键帽上的横向滚动位移实测 9–15dp，固定 8dp 会把正常点按判成拖动（漏字）；
     * 而 1.75 倍约等于键宽（34.5dp）的 40%，再大就会把用户真正的拖动也当成点按。
     */
    const val SLOP_MAX_SCALE = 1.75f

    /** 平均速度达到 1.8dp/ms（≈ 手指全速划过）就用满 [SLOP_MAX_SCALE] */
    const val SLOP_FULL_SPEED_DP_PER_MS = 1.8f

    /**
     * 长按判定 400ms：取自 `ViewConfiguration#DEFAULT_LONG_PRESS_TIMEOUT`
     * （同文件 `:83`）。空格语音、退格连删全长按这一档。
     */
    const val LONG_PRESS_MS = 400L

    /**
     * 角标字符的长按判定：比 [LONG_PRESS_MS] 晚 50ms。
     * 快打时压键通常 <200ms，不会误触；真按住也能在 450ms 出字，不用等太久。
     */
    const val CORNER_LONG_PRESS_MS = 450L

    /**
     * 空格长按语音的判定：与普通长按同一档 450ms。
     *
     * 旧值 700ms 是「怕误触」的产物——主人实测「长按触发时间太长」。450ms 与角标长按
     * （[CORNER_LONG_PRESS_MS]）一档：短按抬手仍立即出空格，只有真的按住才进语音；
     * 语音不可用时由宿主回落上屏空格，不会吞掉空格。
     */
    const val SPACE_LONG_PRESS_MS = 450L

    /**
     * 上滑上档：纵向 ≥ 18dp **且** 横向 ≤ 28dp 才成立。横向放得比旧版宽 8dp：
     * 拇指上滑天然带 10–20dp 横移，20dp 的上限在真机上经常差一点点就判失败。
     */
    const val SWIPE_UP_MIN_DP = 18f
    const val SWIPE_UP_MAX_DX_DP = 28f

    /**
     * 命中区外扩比例：键的触摸矩形 = 键帽 + 相邻间隙的 50%（水平 / 纵向同理）。
     * 相邻键外扩后正好在缝隙中点相接，避免「点在缝里没反应」。
     * 触控增强不会把键帽内的点抢给邻键：可见矩形优先，只有缝隙才走兜底；把比例降到
     * 50% 以下会在缝隙中间留下死区，反而不是降低误触。
     */
    const val KEY_HIT_EXPAND_RATIO = 0.5f

    /** 手指离开键帽超过这个距离就撤掉按下态视觉（并在抬手时作废点按） */
    const val KEY_DRAG_OUT_CANCEL_DP = 24f

    /**
     * 抬手改判的位移上限 10dp（≈ 键宽 34.5dp 的三分之一）：DOWN 到 UP 的净位移不超过它才考虑改判。
     * 真滑动（候选栏滚动 / 滑出取消）位移远超这个值，不进改判。
     */
    const val KEY_RETARGET_MAX_DP = 10f

    /**
     * 「边缘落点」判定宽度 4dp：DOWN 点到原键矩形四条边的最小距离不超过它才算按在边上。
     * 键心落点距离约半个键宽（≈17dp），永远不参与改判。
     */
    const val KEY_RETARGET_EDGE_DP = 4f

    // ---- 动态纠偏（`touch.DynamicHitResolver`，alpha66 起默认开）----
    /**
     * 键帽**内核**内缩 4.5dp：`visible` 内缩得到的矩形是这一键不可侵犯的核心。
     *
     * 点落在任何键的内核里就直出该键，偏置（无论正负）一像素都不参与——这是
     * 「键心按下去永远出这个键」的硬保证，也是偏置再大也不能把字偷走的边界。
     *
     * T1 数据门禁：3dp 锁死约 83% 键宽；在 4.5 / 5.5 / 6.5dp 三档的 E1 扫描中三档均为
     * 救回 38.1%（8/21）、误杀 0.0%（0/59），按「救回最高 + 误杀 0%」并取并列中
     * 最保守档位，合入 4.5dp。
     */
    const val TOUCH_BIAS_CORE_INSET_DP = 4.5f

    /**
     * 高斯评分的横向带宽 15.5dp（≈ 半个字母键宽）。
     *
     * 评分 `z = ((x−cx)/σx)² + ((y−cy)/σy)²`：σ 越小键心附近越「陡」、偏置越难翻盘。
     * 15.5dp 在 34.5dp 键宽 + 7.5dp 键距的真机布局上，配合 1.1 的先验权重把最大边界位移
     * 压到约 2.5dp 键内（内核 4.5dp 仍绝对保护）——只在键帽最外 4.5dp 的边带里改归属。
     */
    const val TOUCH_BIAS_SIGMA_X_DP = 15.5f

    /** 高斯评分的纵向带宽 20dp（≈ 半个键高 24.5dp 减一圈）：纵向键距 11dp，边界位移更小 */
    const val TOUCH_BIAS_SIGMA_Y_DP = 20f

    /**
     * 偏置先验在评分里的权重：`score = z − 1.1 × biasDp`（按 dp 计，内部按 density 折算）。
     *
     * 1dp 偏置换 1.1 个 z 单位；±1.5/−0.5 的 2dp 落差刚好把边界推进键帽最外约 2.5dp，
     * 内核 4.5dp 仍绝对安全；再大就会把键帽内正常落点也翻掉。
     */
    const val TOUCH_BIAS_PRIOR_WEIGHT = 1.1f

    /** 正偏置上限 +1.5dp：拼音上更可能的下一个字母在键缝里多争约 2.9dp 的边界 */
    const val TOUCH_BIAS_POS_DP = 1.5f

    /** 负偏置下限 −0.5dp：更不可能的字母少争 0.5dp（只罚一点点，错了也不疼） */
    const val TOUCH_BIAS_NEG_DP = -0.5f

    /** 完整音节还能延长时的偏置 +0.8dp（`ni` 后的 `n`：nin / ning） */
    const val TOUCH_BIAS_EXTEND_DP = 0.8f

    /**
     * 偏置改出的键要被抬手收回的门槛 2.5dp。
     *
     * 偏置把 DOWN 判到隔壁后，手指只要**主动**挪了这么远、还留在原键键帽里，就按
     * 「用户在往原键修正」处理；小于它的抖动（原位轻点、垂直抬手）不撤回偏置救回的字。
     */
    const val TOUCH_BIAS_RETARGET_DP = 2.5f

    // ---- T3 商业级触控升级（alpha72）----
    /** 打字态 Shift 靠字母区右沿 / 上沿隐形内缩（dp） */
    const val TOUCH_FUNCTION_SHIFT_INSET_DP = 5f

    /** 打字态退格键靠字母区左沿隐形内缩（dp） */
    const val TOUCH_FUNCTION_BACKSPACE_INSET_DP = 3.5f

    /** 打字态空格键靠字母区上沿隐形内缩（dp） */
    const val TOUCH_FUNCTION_SPACE_INSET_DP = 4f

    /** 打字态底排模式键（符 / 123 / 中英 / 完成）上沿隐形内缩（dp） */
    const val TOUCH_FUNCTION_MODE_INSET_DP = 3.5f

    /** alpha73 首字母起手常驻轻度内缩（26 键中文、非 typingActive）：Shift 4dp / 空格 2.5dp / 底排模式键 2.5dp */
    const val TOUCH_START_SHIFT_INSET_DP = 4f
    const val TOUCH_START_SPACE_INSET_DP = 2.5f
    const val TOUCH_START_MODE_INSET_DP = 2.5f

    /** 中文首字母合法音节起始字母偏置 +0.7dp（空串 startBias）；非法 i/u/v 保持 -0.5dp，差值 1.2dp */
    const val TOUCH_BIAS_START_VALID_DP = 0.7f

    /** 九键组合态右侧功能列左沿防火墙（dp） */
    const val TOUCH_T9_RIGHT_FIREWALL_DP = 4f

    /** 九键「重输」只认中心 70% 核心区（边缘各 15% 不触发清空） */
    const val TOUCH_T9_CLEAR_CORE_RATIO = 0.70f

    /** 九键纵向轻量偏置幅值（dp）：正负同幅，内核 4.5dp 仍硬保护 */
    const val TOUCH_BIAS_T9_DP = 1.2f

    /** 模式键 / 26 键退格快打防蹭锁：距上次字母键 < 160ms 且落点处于靠字母区的 30% 边带 */
    const val TOUCH_MODE_GUARD_WINDOW_MS = 160L
    const val TOUCH_MODE_GUARD_EDGE_RATIO = 0.30f

    /** 防蹭锁向最近字母键顺滑转交的合理半径（dp） */
    const val TOUCH_MODE_GUARD_RADIUS_DP = 20f

    /** alpha75 落点坐标级联合纠错：仅当落点不在键心 4.5dp 内核、且高斯分差 ≤ 此值才采集落点亚军 */
    const val TOUCH_SPATIAL_GAP_MAX = 0.65f

    /** 空格滑移光标：横移超过 10dp 激活，之后每 9dp 移动光标一格 */
    const val SPACE_TRACKPAD_START_DP = 10f
    const val SPACE_TRACKPAD_STEP_DP = 9f

    /** 退格左滑快删：左移超过 12dp 激活，每 14dp 扩展一段选区 */
    const val BACKSPACE_SWIPE_START_DP = 12f
    const val BACKSPACE_SWIPE_STEP_DP = 14f

    /** 英文双击空格出句号的时间窗（ms） */
    const val DOUBLE_SPACE_PERIOD_MS = 600L

    // ---- EMA 落点校准（实验 P2 · `touch.ThumbOffsetCalibrator`，跟 touch_bias 同开关）----
    /**
     * 校准偏移上限 2.5dp：只修「拇指系统性偏一点」，不试图把手指拉回键心。
     *
     * 上限压得很低是有意的——校准是**慢学习**，它只该消掉几十次点按里稳定的那点偏差；
     * 偏得再多就是用户真的按偏了，交给边缘改判 / 动态偏置，不归校准管。
     */
    const val TOUCH_CALIBRATION_MAX_DP = 2.5f

    // ---- 按键气泡（R-10）----
    /** 气泡宽 */
    const val BUBBLE_W_DP = 36f

    /** 气泡高 */
    const val BUBBLE_H_DP = 44f

    /** 气泡圆角 */
    const val BUBBLE_RADIUS_DP = 12f

    /** 气泡底边距键帽顶边的上浮距离 */
    const val BUBBLE_LIFT_DP = 6f

    /** 气泡里的字（比键帽上的 22sp 大一档） */
    const val FONT_BUBBLE_SP = 28f

    // ---- 按下形变（R-13）----
    /**
     * 按下时键帽的缩放比：**恒为 1**——缩放会在快速连打时抖（主人明确不要）。
     * 按下只有「底色 + 字色」两个变化，几何一像素都不动。
     */
    const val KEY_PRESS_SCALE = 1f

    // ---- 顶栏（住在顶部固定槽里，与候选 / 剪贴板共用同一条）----
    /**
     * 工具栏的**最小行高** 52dp。
     *
     * 实际高度由顶部固定槽决定（[SLOT_BAR_HEIGHT_DP] 58）：工具栏是槽里的一层，
     * 不在键盘上单独占一行——原来「独立顶栏 52 + 候选槽 58」两条常驻，切层时总高来回跳。
     */
    const val TOP_BAR_HEIGHT_DP = 52f

    /** 品牌圆钮直径（左端，白底绿字「万」） */
    const val TOP_BRAND_SIZE_DP = 40f

    /** 右侧白圆钮直径（视觉 32dp，命中 48dp） */
    const val TOP_BUTTON_SIZE_DP = 40f

    /** 圆钮里的线性图标边长 */
    const val TOP_ICON_DP = 20f

    /** 圆钮图标线宽 */
    const val TOP_ICON_STROKE_DP = 1.6f

    /** 相邻圆钮的间隙（圆心步长 = 直径 + 它） */
    const val TOP_BUTTON_GAP_DP = 4f

    /** 顶栏左右内距 */
    const val TOP_SIDE_INSET_DP = 12f

    /** 圆钮的命中边长（≥ 48dp；横向 44dp 由「直径 + 间隙」决定，已达标） */
    const val TOP_HIT_SIZE_DP = 48f

    /** 品牌钮里「万」的字号 / 绿色（点它开宫格菜单） */
    const val FONT_BRAND_SP = 20f
    val COLOR_BRAND_INK: Int get() = ImeTheme.accentText

    // ---- 第 1/2 排角标（微信最显著的特征）----
    /** 角标字号 */
    /**
     * 角标字号 10sp：比 11sp 收一档，给「角标带 + 2dp 间隙 + 主字带」留出高度。
     *
     * 11sp 时括号 `(` `)` 的墨迹高约 10.6dp，压在 44dp 键上会侵入主字带（实测重叠 1dp）；
     * 10sp 后最坏墨迹高约 9.6dp，44dp / 49dp 两种键高都能保住 ≥2dp 间隙。
     */
    const val FONT_CORNER_SP = 10f

    /** 角标颜色：比正文浅两档，压键帽上不发黑 */
    val COLOR_CORNER: Int get() = ImeTheme.inkTertiary

    /**
     * 「中/英」键：`中 │ 英` 单行并排，当前语言一侧薄荷色加粗、另一侧 [COLOR_LANG_IDLE]。
     *
     * 选中一侧取 [COLOR_ACCENT_INK]（薄荷家族里「当文字用」的那一支）：薄荷本色 `#2FBF9A`
     * 压在功能键灰 `#C9CFD7` 上只有 1.6:1，字形读不出来。未选中 `#8A9099` 是主人口径。
     */
    /** 选中一侧的字号（绿、加粗）；未选中一侧用 [FONT_LANG_IDLE_SP]（灰、常规） */
    const val FONT_LANG_ACTIVE_SP = 15f
    const val FONT_LANG_IDLE_SP = 12.5f

    /** 语言键上的两个字（并排 + 中间 1dp 分隔线） */
    const val LANG_ZH = "中"
    const val LANG_EN = "英"
    val COLOR_LANG_IDLE: Int get() = ImeTheme.inkTertiary
    val COLOR_LANG_ACTIVE: Int get() = ImeTheme.ink

    /** 「中 │ 英」之间那道分隔线：宽 / 高 / 与两侧字的空隙（v5-C 起不再画线，保留常量给旧调用） */
    const val LANG_DIVIDER_WIDTH_DP = 1f
    const val LANG_DIVIDER_HEIGHT_DP = 12f
    const val LANG_DIVIDER_GAP_DP = 6f

    /**
     * 「中 / 英」两字的对角线偏移：左下「中」、右上「英」，各离键心这么远（横向与纵向同值）。
     *
     * 微信的键就是这个排法：两字沿 45° 斜线分开，中间留出键心的空白；
     * 并排 + 分隔线那版在 1.4 键宽的键帽上挤成一条，读起来像「中|英」两个字条。
     */
    const val LANG_DIAGONAL_OFFSET_DP = 7.0f

    /**
     * 「中 / 英」之间那道短线：就画在对角线上，长度 / 粗细 / 颜色。
     *
     * 只画在两字之间的空档（不是贯穿整键），灰色发丝线——它的作用是「分隔」，
     * 不是装饰；两字各占一侧，中间这条斜线就是分界。
     */
    /** 分隔线沿**垂直方向**画（半长 4.5dp）：它要隔开两字，不能顺着两字的连线画 */
    const val LANG_DIAGONAL_LINE_HALF_DP = 3.6f

    /** 分隔线整体往「中」侧挪 0.8dp：两字一大一小，几何中心不在视觉空档中央 */
    const val LANG_DIAGONAL_LINE_SHIFT_DP = 0.8f
    const val LANG_DIAGONAL_LINE_WIDTH_DP = 1f
    val COLOR_LANG_DIAGONAL_LINE: Int get() = ImeTheme.inkTertiary

    /** 切换语言时两侧颜色的过渡时长（只做颜色，不做位移） */
    const val LANG_SWITCH_ANIM_MS = 120L

    /**
     * 角标距键帽上 / 右边缘：3.5dp。
     *
     * 20sp 的主字母在 49dp 键帽里、按 em 框居中时，字身顶边离键帽顶只有约 15dp；
     * 角标再按 4dp 内距画，两处墨迹在 34dp 宽的键上会**贴着**（实测水平重叠 1px）。
     * 角标上收半个 dp、主字母按 [KEY_LABEL_BASELINE_SHIFT_DP] 下移，两者才分得开。
     */
    /**
     * 角标距键帽顶：4.5dp —— 「角标带」的上沿。
     *
     * 键面改成**两段式**（角标带 / 主字带，见 [KeyLabelBands]）后，角标墨迹从这里往下排，
     * 主字墨迹再排它下面，两者之间至少 [CORNER_MAIN_GAP_DP]。
     */
    const val CORNER_TOP_DP = 4.5f

    /** 角标墨迹与主字墨迹之间的最小间隙（两段式的硬口径） */
    const val CORNER_MAIN_GAP_DP = 2f

    /** 主字墨迹距键帽底的最小呼吸位（两段式下沿） */
    const val KEY_LABEL_BOTTOM_ROOM_DP = 2f

    /** 底排每一枚键的最小可点宽度（dp）——窄屏 360dp 上七键也要点得中 */
    const val KEY_MIN_TAP_DP = 40f

    /** 最后一行键下方预留的高度（dp）：键帽投影画在键帽外 2.5dp，不留就被裁 */
    const val KEYBOARD_BOTTOM_ROOM_DP = 4f

    /**
     * 键面字基线相对「em 框居中」下移的量。
     *
     * em 框居中会让大写字母的**字身**整体偏上（Roboto 的 cap 只占 em 的 0.71），
     * 键帽看着「字浮在上面」；下移 2.5dp 后字身光学居中，与右上角标也拉开了间距。
     */
    const val KEY_LABEL_BASELINE_SHIFT_DP = 2.5f

    // ---- 数字键盘顶部符号条（图 6 顶部）----
    /** 符号条上的 8 枚符号；右侧另有一枚 × 关闭数字键盘 */
    val NUMBER_STRIP_SYMBOLS = listOf("°", "?", "!", "…", "'", ".", "%", ":")

    /** 符号条字号 / 单枚命中宽 */
    const val FONT_NUMBER_STRIP_SP = 17f
    const val NUMBER_STRIP_ITEM_WIDTH_DP = 40f

    // ---- 宫格菜单（点品牌钮）----
    /** 菜单卡圆角 / 内距 / 卡片外边距 */
    const val MENU_RADIUS_DP = 16f
    const val MENU_PADDING_DP = 12f
    const val MENU_MARGIN_DP = 12f

    /** 格子边长（窄屏按可用宽度收缩） / 圆角 / 间隙 */
    const val MENU_CELL_DP = 88f
    const val MENU_CELL_RADIUS_DP = 16f
    const val MENU_GAP_DP = 8f

    /** 格子里的图标边长 / 文字 */
    const val MENU_ICON_DP = 24f
    const val FONT_MENU_CELL_SP = 13f

    /** 每页列数 / 行数 */
    const val MENU_COLUMNS = 4
    const val MENU_ROWS = 2

    /**
     * 换页：位移超过 [TOUCH_SLOP_DP] 就进入「滚动」——撤掉按下态、抬手不执行任何一格；
     * 松手按速度决定去哪一页（惯性），动画时长 [MENU_SCROLL_MS]。
     */
    const val MENU_FLING_MIN_VELOCITY_DP = 900f
    const val MENU_SCROLL_MS = 300

    /** 菜单弹出的淡入 + 上浮：位移 / 时长 */
    const val MENU_OPEN_FLOAT_DP = 8f
    const val MENU_OPEN_ANIM_MS = 160L

    /** 页码圆点：直径 / 间隙 */
    const val MENU_DOT_DP = 6f
    const val MENU_DOT_GAP_DP = 8f

    /** 遮罩：比二次确认淡，键盘还看得见 */
    val COLOR_MENU_SCRIM: Int get() = WanwenTheme.scrim

    /** 格子底 / 按下底 */
    val COLOR_MENU_CELL: Int get() = ImeTheme.card
    val COLOR_MENU_CELL_PRESSED: Int get() = WanwenTheme.sunken

    /** 格子文字色 / 页码圆点（选中 / 未选中） */
    val COLOR_MENU_TEXT: Int get() = ImeTheme.ink
    val COLOR_MENU_DOT_ON: Int get() = ImeTheme.ink
    val COLOR_MENU_DOT_OFF: Int get() = WanwenTheme.track

    // ---- 横屏（不进全屏，改压缩键高）----
    /** 横屏键距 */
    const val LANDSCAPE_GAP_H_DP = 8f

    /** 横屏左右边距 */
    const val LANDSCAPE_SIDE_PADDING_DP = 24f

    /** 竖屏键区高度安全封顶 = 屏高 × 它（放宽键高上限后防小屏把输入框顶没） */
    const val PORTRAIT_MAX_KEY_AREA_RATIO = 0.46f

    /** 横屏键区高度上限 = 屏高 × 它 */
    const val LANDSCAPE_MAX_KEY_AREA_RATIO = 0.42f

    // ---- 上档（⇧）----
    /** 双击判定窗口：两次按下间隔 ≤ 该值即为「锁定大写」 */
    const val SHIFT_DOUBLE_TAP_MS = 400L

    // ---- 设置页预览 ----
    /** 预览里总高 / 底部区按该比例折算（左右留白 / 键距 / 圆角 1:1） */
    const val PREVIEW_SCALE = 0.4f

    // ---- 字号（sp）----
    /** 字母键字 */
    const val FONT_KEY_LABEL_SP = 20f

    /**
     * 动作型回车上的字（发送 / 前往 / 搜索 / 完成）：16sp。
     *
     * 从 18sp 降到 16sp —— 底排回车加宽后键面变宽，字仍要留出左右内距，
     * 与 [FONT_SPACE_LABEL_SP] 同步各降 2sp（主人口径）。
     */
    const val FONT_ENTER_ACTION_SP = 16f

    /**
     * 「空格」两个字的字号：14sp（功能键默认 16sp 降一档）。
     *
     * 字母层空格与数字键盘右列「空格」共用——两处都是两个汉字，
     * 按功能键 16sp 会顶满键帽（数字层 2.0 键宽 / 字母层 3.2 键宽，还要给右端麦克风让位）。
     */
    const val FONT_SPACE_LABEL_SP = 14f

    /** 功能键字（功能键一律走矢量图形，这里只给兜底文字用） */
    const val FONT_FUNCTION_LABEL_SP = 16f

    /** 功能键图形边长：20dp 线性图标 */
    /** 退格图标尺寸：微信里图标墨迹 ≈ 键宽的 0.33（实测），其余键 24dp 档 */
    const val KEY_ICON_BACKSPACE_DP = 18f
    const val KEY_ICON_DP = 20f

    /** 键帽图形线宽 */
    const val KEY_ICON_STROKE_DP = 1.8f

    /** 候选词（T-203：17 → 18，与加高到 58 的候选栏同步放大一档） */
    const val FONT_CANDIDATE_SP = 20f

    /** 无候选占位 */
    const val FONT_PLACEHOLDER_SP = 13f

    // ---- 时序（毫秒）----
    /**
     * 连删间隔。退格「按下即删一个」，之后每 [LONG_PRESS_MS] 起连删、每这个间隔再删一个。
     */
    const val KEY_REPEAT_INTERVAL_MS = 80L

    // ---- 部署进度（启动即预编译 / 键盘内反馈）----
    /** 候选栏位置那句「正在准备词库…」的字号 */
    const val FONT_DEPLOY_PROGRESS_SP = 14f

    /** 候选栏底部的不确定进度条：条高 / 滑块占可用宽度的比例 */
    const val DEPLOY_PROGRESS_BAR_HEIGHT_DP = 3f
    const val DEPLOY_PROGRESS_SEGMENT_RATIO = 0.26f

    /** 滑块跑完一趟的时长（毫秒），循环播放 */
    const val DEPLOY_PROGRESS_PERIOD_MS = 1100L

    // ---- 设置（R-20 / R-21 / R-11）----
    /** 键盘高度区间 / 步进 / 默认（整块键盘可视高度，不含系统手势区） */
    // 键高是**主 token**：微信输入法 1200px 截图实测 49dp（键宽 34 / 水平 6.5 / 垂直 11）。
    // 整块键盘高度由「4 行 × 键高 + 3 条键距 + 顶距 + 槽位 + 底边」推出来，
    // 不再反过来用「整块高度」去反算键高——反算会把键拉到 56dp（主人说的「按键过高」）。
    const val KEYBOARD_HEIGHT_MIN_DP = 42
    const val KEYBOARD_HEIGHT_MAX_DP = 70
    const val KEYBOARD_HEIGHT_STEP_DP = 1
    const val KEYBOARD_HEIGHT_DEFAULT_DP = 49

    /** 底部区域区间 / 步进 / 默认（附加在系统 inset 之上；默认值不在步进网格上，首次拖动吸附） */
    const val BOTTOM_AREA_MIN_DP = 0
    const val BOTTOM_AREA_MAX_DP = 56
    const val BOTTOM_AREA_STEP_DP = 4
    const val BOTTOM_AREA_DEFAULT_DP = 13

    /** 横屏时的底部安全区下限：横屏设置值按 0 处理会让底排键直接压在手势条上 */
    const val BOTTOM_AREA_LANDSCAPE_MIN_DP = 12f

    // ---- 页面（引导三屏 / 设置页）----
    /** 页面画布：比白卡亮一档，白卡才浮得起来 */
    val COLOR_PAGE_CANVAS: Int get() = ImeTheme.canvas

    /** 卡片 / 输入框描边，同时用作进度条未到达段与 tab 基线 */
    val COLOR_DIVIDER: Int get() = ImeTheme.line

    /** 进度条当前段：强调色 */
    val COLOR_PROGRESS_ACTIVE: Int get() = ImeTheme.accent

    /** 主按钮：深墨底 + 白字（强调色只留给「正在发生的事」，不抢主操作） */
    val COLOR_PRIMARY_BG: Int get() = WanwenTheme.ink
    val COLOR_PRIMARY_TEXT: Int get() = WanwenTheme.onInk

    /** 单选卡选中底 / 图标瓦片底（accent-soft） */
    val COLOR_SELECTED_FILL: Int get() = WanwenTheme.accentSoft

    /** 单选卡选中描边：强调色 */
    val COLOR_SELECTED_STROKE: Int get() = ImeTheme.accent

    /** 提醒条底（warn-soft 叠在白底上）、文字、图标 */
    val COLOR_ALERT_BG: Int get() = WanwenTheme.dangerSoft
    val COLOR_ALERT_INK: Int get() = WanwenTheme.dangerText
    val COLOR_ALERT_ICON: Int get() = WanwenTheme.danger

    /** 部署失败提示条：底 / 图标 / 动作字 */
    val COLOR_DEPLOY_BANNER_BG: Int get() = WanwenTheme.accentSoft
    val COLOR_DEPLOY_BANNER_ICON: Int get() = ImeTheme.accentText
    val COLOR_DEPLOY_BANNER_ACTION: Int get() = ImeTheme.accentText

    // ---- 页面几何（dp）----
    const val PAGE_PADDING_H_DP = 20f
    const val PAGE_PADDING_TOP_DP = 24f
    const val PAGE_PADDING_BOTTOM_DP = 32f
    const val GROUP_GAP_DP = 16f
    const val CARD_RADIUS_DP = 20f
    const val CARD_PADDING_DP = 16f
    const val CONTROL_HEIGHT_DP = 44f
    const val CONTROL_RADIUS_DP = 12f
    const val FIELD_STROKE_DP = 1f

    /** 发丝分隔线 */
    const val HAIRLINE_DP = 1f

    /** 服务端页「配对」按钮宽度 */
    const val PAIR_BUTTON_WIDTH_DP = 72f

    /** 引导进度条：三段 24×4dp */
    const val ONB_STEP_WIDTH_DP = 24f
    const val ONB_STEP_HEIGHT_DP = 4f
    const val ONB_STEP_GAP_DP = 6f

    /** 输入方式单选卡高 */
    const val ONB_OPTION_HEIGHT_DP = 64f

    /** 状态卡图标瓦片 */
    const val ONB_TILE_SIZE_DP = 44f

    /** 提醒条最小高 */
    const val ONB_REMINDER_MIN_HEIGHT_DP = 44f

    /** 输入片段里的光标 */
    const val ONB_CARET_WIDTH_DP = 2f
    const val ONB_CARET_HEIGHT_DP = 22f

    /** 设置页 tab 下划线 */
    const val TAB_INDICATOR_HEIGHT_DP = 2f

    /** 部署失败提示条（屏 08） */
    const val DEPLOY_BANNER_HEIGHT_DP = 60f
    const val DEPLOY_BANNER_MARGIN_H_DP = 5f
    const val DEPLOY_BANNER_MARGIN_TOP_DP = 8f

    // ---- 页面字号（sp）----
    const val FONT_ONB_TITLE_SP = 28f
    const val FONT_ONB_BODY_SP = 14f
    const val FONT_ONB_OPTION_SP = 15f
    const val FONT_ONB_HINT_SP = 12f
    const val FONT_ONB_BADGE_SP = 12f
    const val FONT_PAGE_ACTION_SP = 15f
    const val FONT_TAB_SP = 14f
    const val FONT_MENU_SP = 14f
    const val FONT_BANNER_TITLE_SP = 14f
    const val FONT_BANNER_BODY_SP = 12f
    const val FONT_BANNER_ACTION_SP = 14f

    // ---- 符号 / 表情 / 剪贴板面板（R-41 / R-42 / R-43）----
    /** 面板底色：白（搜索框的 #F2F3F5 压在上面才分得清） */
    val COLOR_PANEL_BG: Int get() = ImeTheme.canvas

    /** 符号格 / 表情格底色 */
    val COLOR_PANEL_CELL_BG: Int get() = ImeTheme.card

    /** 剪贴板搜索框底 */
    val COLOR_PANEL_FIELD_BG: Int get() = ImeTheme.sunken

    /** 面板分隔线 */
    val COLOR_PANEL_DIVIDER: Int get() = ImeTheme.line

    /** 条数徽标：底 / 字 */
    val COLOR_BADGE_BG: Int get() = ImeTheme.accentSoft
    val COLOR_BADGE_TEXT: Int get() = ImeTheme.accentText

    /** 二次确认遮罩 */
    val COLOR_SCRIM: Int get() = WanwenTheme.scrim

    /** 面板顶栏（页签行）高 */
    const val PANEL_HEADER_HEIGHT_DP = 44f

    /** 面板左右内距 */
    const val PANEL_PADDING_H_DP = 10f

    /** 页签左右内距 */
    const val PANEL_TAB_PADDING_H_DP = 12f

    /** 页签下划线厚度：与设置页 tab 同一条令牌 */
    const val PANEL_TAB_MARK_HEIGHT_DP = TAB_INDICATOR_HEIGHT_DP

    // ---- 符号面板（左分类栏 + 4 列大格）----
    /** 左分类栏宽（组件系统 `PanelRail`） */
    const val PANEL_RAIL_W_DP = 72f

    /** 分类栏行高 */
    const val PANEL_RAIL_ROW_DP = 44f

    /** 页签栏高 */
    const val SYMBOL_TAB_HEIGHT_DP = 44f

    /** 页签左右内距 */
    const val SYMBOL_TAB_PADDING_H_DP = 14f

    /** 格子触区：40×40（横向会按可用宽度均分，见 [SymbolPanel]） */
    const val SYMBOL_CELL_W_DP = 40f
    const val SYMBOL_CELL_H_DP = 40f

    /** 格子圆角 */
    const val SYMBOL_CELL_RADIUS_DP = 8f

    /** 网格上下内距 / 行距 */
    const val SYMBOL_GRID_PADDING_V_DP = 8f
    const val SYMBOL_GRID_GAP_DP = 2f

    // ---- 表情面板（8 分类 + 最近）----
    /** 表情格边长 */
    const val EMOJI_CELL_SIZE_DP = 44f

    /** 表情字号（系统 emoji 字体，不引图片） */
    const val FONT_EMOJI_SP = 28f

    /** 「最近」最多留几个（落 SharedPreferences） */
    const val EMOJI_RECENT_MAX = 32

    /** 每个分类至少多少个（验收下限） */
    const val EMOJI_PER_CATEGORY_MIN = 64

    /** 网格单元格边长：符号格 / 表情格同为 44×44 */
    const val PANEL_CELL_SIZE_DP = 44f

    /** 网格横向间隙 */
    const val PANEL_CELL_GAP_DP = 4f

    /** 网格每行格数 */
    const val PANEL_CELLS_PER_ROW = 8

    /** 分组标题高 */
    const val PANEL_GROUP_HEIGHT_DP = 32f

    /** 搜索框高 / 圆角 / 前置图标边长 */
    const val PANEL_SEARCH_HEIGHT_DP = 36f
    const val PANEL_SEARCH_RADIUS_DP = 10f
    const val PANEL_SEARCH_ICON_DP = 16f

    /** 剪贴板页内页签行高 */
    const val PANEL_SUBTAB_HEIGHT_DP = 40f

    /** 条数徽标高 / 圆角 / 左右内距 */
    const val PANEL_BADGE_HEIGHT_DP = 18f
    const val PANEL_BADGE_RADIUS_DP = 9f
    const val PANEL_BADGE_PADDING_H_DP = 5f

    /** 列表行高 / 行尾动作宽 */
    const val PANEL_ROW_HEIGHT_DP = 48f
    const val PANEL_ROW_ACTION_WIDTH_DP = 56f

    /** 空态图形边长 */
    const val PANEL_EMPTY_GLYPH_DP = 48f

    /** 收起按钮命中区边长 */
    const val PANEL_CLOSE_SIZE_DP = 44f

    /** 搜索字母键条：总高 / 单键高；总高 = 3 行×26 + 2×3dp 行距 + 上下 4dp 内距 */
    const val PANEL_STRIP_HEIGHT_DP = 86f
    const val PANEL_STRIP_KEY_HEIGHT_DP = 26f

    /** 搜索行（含上下 8dp 内距）的总高，用于把它下面的内页签与列表顶下来 */
    const val PANEL_SEARCH_ROW_HEIGHT_DP = 52f

    /**
     * 面板左右滑动切页签：起手超过 [PANEL_SWIPE_LOCK_DP] 且明显横向就把这次手势
     * 从格子 / 列表手里收回来（子 View 收 CANCEL，不会顺带点中一格）；
     * 抬手位移超过 [PANEL_SWIPE_THRESHOLD_DP] 才真的翻页。
     */
    const val PANEL_SWIPE_LOCK_DP = 14f
    const val PANEL_SWIPE_THRESHOLD_DP = 40f

    /** 拖动时面板跟手的比例：0.35 是「有反馈但不跟满」，松手回位 120ms */
    const val PANEL_SWIPE_FOLLOW_RATIO = 0.35f
    const val PANEL_SWIPE_SETTLE_MS = 120L


    /** 搜索字母键的字号 */
    const val FONT_PANEL_STRIP_SP = 16f

    /** 面板收起延后：等这次触摸序列结束再把键盘露出来，抬手那一下才不会落到键盘上 */
    const val PANEL_CLOSE_DELAY_MS = 120L

    /** 常用语条数上限：区间 / 步进 / 默认 */
    const val PHRASE_LIMIT_MIN = 10
    const val PHRASE_LIMIT_MAX = 50
    const val PHRASE_LIMIT_STEP = 5
    const val PHRASE_LIMIT_DEFAULT = 50

    /** 剪贴板历史上限（条） */
    const val CLIP_HISTORY_MAX = 100

    // ---- 面板字号（sp）----
    const val FONT_PANEL_TAB_SP = 14f
    const val FONT_PANEL_GROUP_SP = 12f
    const val FONT_PANEL_CELL_SP = 20f
    const val FONT_PANEL_EMOJI_SP = FONT_EMOJI_SP
    const val FONT_PANEL_ROW_SP = 15f
    const val FONT_PANEL_ACTION_SP = 13f
    const val FONT_PANEL_BADGE_SP = 11f
    const val FONT_PANEL_EMPTY_TITLE_SP = 15f
    const val FONT_PANEL_EMPTY_BODY_SP = 12f

    // ---- 主页三 tab（屏 01 / 02 / 03：首页 · 配置 · 我的）----
    /** 主页画布：比白卡暗一档，白卡才浮得起来（#F2F3F5） */
    val COLOR_HOME_CANVAS: Int get() = ImeTheme.canvas

    /** 主页卡片：圆角 16、零描边、靠极淡投影分层 */
    const val HOME_CARD_RADIUS_DP = 16f
    const val HOME_CARD_PADDING_DP = 18f
    const val HOME_CARD_ELEVATION_DP = 2f
    const val HOME_CARD_GAP_DP = 12f

    /**
     * 卡面：**纯白**。
     *
     * 画布 #F2F3F5 比它暗一档，卡才浮得起来；拿键盘画布色（#EDEFF3）当卡面会让卡比底还暗，
     * 投影落在自己身上、看着像脏边而不是层次。
     */
    val COLOR_CARD: Int get() = WanwenTheme.card

    /** 底部三 tab 导航 */
    const val HOME_NAV_HEIGHT_DP = 62

    /** 悬浮玻璃导航：圆角 / 左右留白 / 底距 / 页面底部多留的余量（都按 dp） */
    const val NAV_FLOAT_CORNER_DP = 28f
    const val NAV_FLOAT_MARGIN_H_DP = 16
    const val NAV_FLOAT_MARGIN_BOTTOM_DP = 12
    const val NAV_FLOAT_EXTRA_BOTTOM_DP = 16

    /** 悬浮条本身别铺满：300dp 居中，两侧留出画布，读起来才是「浮起来的一块」 */
    const val NAV_FLOAT_WIDTH_DP = 276

    /** 选中药丸：薄荷底、左右各内缩 8dp、上下各 6dp */
    val COLOR_NAV_PILL: Int get() = WanwenTheme.glass

    /** 指示器只包图标：56×30dp，顶端 5dp（图标中心落在 20dp） */
    const val NAV_PILL_W_DP = 76f
    const val NAV_PILL_H_DP = 48f
    const val NAV_PILL_TOP_DP = 7f
    const val NAV_PILL_ANIM_MS = 220L
    const val HOME_NAV_ICON_DP = 24f

    /** 未选中的 tab：次要文字色；选中的 tab：薄荷墨（白底 6.01:1） */
    val COLOR_NAV_INACTIVE: Int get() = ImeTheme.inkSecondary
    val COLOR_NAV_ACTIVE: Int get() = ImeTheme.accentText

    /** 首页大数字：值 + 单位 */
    const val FONT_HOME_METRIC_SP = 30f
    const val FONT_HOME_METRIC_UNIT_SP = 12.5f
    const val FONT_HOME_TITLE_SP = 22f
    const val FONT_HOME_SECTION_SP = 12.5f
    const val FONT_HOME_BODY_SP = 13f
    const val FONT_HOME_NAV_SP = 11f

    /** 首页两张卡之间、卡与分区间 */
    const val HOME_METRIC_ROW_GAP_DP = 16f

    /** 账号页 / 登录页输入框：与设置页同高，字号略大便于点 */
    const val FIELD_HEIGHT_DP = 48f

    /** 列表行（我的页：同步开关 / 立即同步 / 设备名 / 关于） */
    const val ROW_HEIGHT_DP = 52

    /** 顶部页标题到第一张卡的距离 */
    const val HOME_TITLE_GAP_DP = 20f

    /** 首页 Top 词每行的高度 */
    const val HOME_WORD_ROW_HEIGHT_DP = 32f

    /** 网络超时（毫秒）：连接与读取都是 5 s */
    const val NET_TIMEOUT_MS = 5000

    /** 同步冲突（HTTP 409）后按词条级合并重试的次数 */
    const val SYNC_CONFLICT_RETRY = 1

    /** 首页统计区间（契约只认 7d / 30d） */
    const val STATS_RANGE = "7d"
    const val STATS_WINDOW_DAYS = 7

    /** AI 设置里的模式分段按钮高 */
    const val AI_SEGMENT_HEIGHT_DP = 40f

    // ---- 插件（规格：docs/架构-插件.md）----
    /** 语法模型只认这个扩展名 */
    const val GRAMMAR_EXTENSION = ".gram"

    /** 语法模型大小上限（规格 §二：grammar ≤ 200 MB） */
    /**
     * 语法模型体积上限。
     *
     * 原来是 200 MB——而万象 399 MiB 的 `wanxiang-lts-zh-hans.gram` 正好超限，
     * 设置页导入会直接报「文件超过 200 MB 上限」，于是只能手工往 rime 目录拷，
     * 结果就是「手写配置 + 不登记 plugins.json」那串麻烦。放到 1 GB。
     */
    const val GRAMMAR_MAX_BYTES = 1024L * 1024 * 1024

    /** zip 包上限：模型本体 ~400 MB，zip 里可能还带说明与多份模型 */
    const val GRAMMAR_ZIP_MAX_BYTES = 700L * 1024 * 1024

    /**
     * `.gram` 是 librime 的 MappedFile，开头就是 `grammar::Metadata` 的 32 字节 `format` 字段，
     * 值为 `Rime::Grammar/1.0`（librime-octagram/src/gram_db.h · gram_db.cc）。
     * 引擎加载失败时只在日志里报错、deploy 照样「成功」，所以格式得由客户端先验。
     */
    const val GRAMMAR_FORMAT_PREFIX = "Rime::Grammar/"
    const val GRAMMAR_HEADER_BYTES = 32

    /**
     * 元数据总长：32 字节 format + 4 字节 db_checksum + 4 字节 double_array_size + 4 字节相对指针。
     * 指针相对它自己（文件偏移 40）存放，指向 Darts 双数组的起点（librime/src/rime/dict/mapped_file.h
     * 的 `OffsetPtr::get()`）。
     */
    const val GRAMMAR_METADATA_BYTES = 44

    /** 写进 `<schema>.custom.yaml` 的上下文窗口（规格 §三） */
    const val GRAMMAR_COLLOCATION_MAX_LENGTH = 5
    const val GRAMMAR_COLLOCATION_MIN_LENGTH = 2

    /** patch 段的边界标记：停用只删标记之间的内容，不动用户自己的方案配置 */
    const val GRAMMAR_MARK_START = "# >>> wanwen-grammar >>>"
    const val GRAMMAR_MARK_END = "# <<< wanwen-grammar <<<"

    /** 内置方案 id：`default.yaml` 的 schema_list 只有这一项，语法模型也挂到它上面 */
    const val DEFAULT_SCHEMA_ID = "rime_mint"

    /** 一次部署的上限（引擎内部是 5 分钟，这里留一分钟余量兜住「等就绪」那一段） */
    const val GRAMMAR_DEPLOY_TIMEOUT_MS = 6 * 60 * 1000L

    /** 兼容层开关触发的部署上限（设置页在后台上等，不阻塞界面） */
    const val COMPAT_DEPLOY_TIMEOUT_MS = 6 * 60 * 1000L

    // ================================================================
    // v5-B：共用槽位 / 图标 / 主题色 / 动效（这一段的数值都是可核对的验收口径）
    // ================================================================

    // ---- 共用槽位 ----
    /**
     * 槽位高度：**工具栏 / 候选 / 剪贴板 / 系统凭据建议是同一条**，恒 58dp。
     *
     * 结构 `[ SlotBar 58 ][ 键盘区 ]`：有组合串或候选时槽里是候选，有剪贴板提示时是提示条，
     * 其余时候是工具栏（「万」品牌 + 六个动作）。组合**不再**把槽加高（拼音行 18dp 与
     * 候选胶囊 32dp 都在 58 里放得下），数字层也**不再**把槽收起——键盘顶边任何状态都不动。
     */
    const val SLOT_BAR_HEIGHT_DP = CANDIDATE_BAR_HEIGHT_DP

    /** 内联凭据槽的左右安全边距：外容器给，不是 chip 内部 padding */
    const val INLINE_SIDE_PADDING_DP = 12f

    /** 槽内切换（候选 ⇄ 工具栏）：只做交叉淡入，不做位移，避免同一条里上下抖 */
    const val ANIM_SLOT_SWITCH_MS = 120L

    // ---- 图标尺寸四档 ----
    /** 图标只允许这四个边长（dp）：16 次级 / 18 顶栏 / 20 键帽 / 24 面板与宫格 */
    const val ICON_16_DP = 16f
    const val ICON_18_DP = 18f
    const val ICON_20_DP = 20f
    const val ICON_24_DP = 24f

    // ---- 主题色（白色永远不当强调色）----
    /** 滑块轨道未选中段 */
    val COLOR_SLIDER_TRACK_UNFILLED: Int get() = WanwenTheme.track

    /** 滑块轨道选中段：薄荷本色（只做面，不写字） */
    val COLOR_SLIDER_TRACK_FILLED: Int get() = ImeTheme.accent

    /** 滑块拇指：纯白 + 1dp 描边，才在近白轨道上看得出来 */
    val COLOR_SLIDER_THUMB: Int get() = WanwenTheme.card
    val COLOR_SLIDER_THUMB_STROKE: Int get() = WanwenTheme.thumbRing
    const val SLIDER_THUMB_STROKE_DP = 1f

    /** 面板页签：未选中 / 选中文字，选中另加 [COLOR_TAB_INDICATOR] 下划线 */
    val COLOR_TAB_IDLE: Int get() = ImeTheme.inkSecondary
    val COLOR_TAB_ACTIVE: Int get() = ImeTheme.ink
    val COLOR_TAB_INDICATOR: Int get() = ImeTheme.accent

    /** 宫格菜单页码圆点：选中 / 未选中 */
    val COLOR_MENU_DOT_SELECTED: Int get() = ImeTheme.ink
    val COLOR_MENU_DOT_IDLE: Int get() = WanwenTheme.track

    // ---- 全屏宫格菜单 ----
    /** 全屏底：比纯白暗一档，白卡才浮得起来 */
    val COLOR_MENU_SHEET_BG: Int get() = ImeTheme.canvas

    /** 格卡：纯白，圆角 16，零描边 */
    val COLOR_MENU_SHEET_CELL: Int get() = ImeTheme.card
    val COLOR_MENU_SHEET_CELL_PRESSED: Int get() = ImeTheme.sunken

    /** 格内图标 / 文字（文字压白卡 7.1:1） */
    val COLOR_MENU_SHEET_ICON: Int get() = ImeTheme.ink
    val COLOR_MENU_SHEET_TEXT: Int get() = ImeTheme.ink

    /**
     * 全屏宫格的左右内距 / 格间隙 / 网格与底栏的间距。
     *
     * 10dp 是为了在 411dp 宽的机器上**放得下 4×88dp 格**（4×88 + 3×12 + 2×10 = 404 ≤ 411）；
     * 更窄的屏幕由 [CommandMenuView] 按可用宽度等比收缩，永远不溢出。
     */
    const val MENU_SHEET_SIDE_DP = 10f
    const val MENU_SHEET_GAP_DP = 12f
    const val MENU_SHEET_BOTTOM_DP = 24f

    /** 页码圆点区高度（含命中带） */
    const val MENU_SHEET_DOTS_HEIGHT_DP = 28f

    /**
     * 宫格面板与键盘区顶边（52dp 槽位下沿）之间的空隙。
     *
     * 原来面板底色从槽位下沿直接铺到底，跟上面那条槽位粘成一片、像被截断的页面；
     * 现在面板是一张浮起来的卡：上方留 8dp、上两角 16dp 圆角。
     */
    const val MENU_SHEET_TOP_DP = 8f

    /** 打开：从「万」钮位置缩放 [MENU_SHEET_SCALE_FROM]→1 + 淡入；关闭反向 */
    const val MENU_SHEET_SCALE_FROM = 0.92f
    const val ANIM_MENU_SHEET_IN_MS = 180L
    const val ANIM_MENU_SHEET_OUT_MS = 140L

    /** 格内点按底色反馈时长（只变底色，不做缩放） */
    const val MENU_SHEET_PRESS_MS = 60L

    // ---- 动效 token（与 docs/设计-界面层级与导航.md §六 同一套数）----
    /** 面板进：y +12dp → 0、alpha 0 → 1，180ms decelerate(0.2,0,0,1) */
    const val ANIM_PANEL_IN_MS = 180L

    /** 顶栏圆钮里的文字（「编辑」）字号 */
    const val FONT_TOOLBAR_LABEL_SP = 11f
    const val ANIM_PANEL_IN_OFFSET_DP = 12f

    /** 面板出：y 0 → +8dp、alpha 1 → 0，140ms accelerate(0.4,0,1,1) */
    const val ANIM_PANEL_OUT_MS = 140L
    const val ANIM_PANEL_OUT_OFFSET_DP = 8f

    /** 数字键盘层与字母层切换：左右 12dp 交叉，160ms */
    const val ANIM_LAYER_SWITCH_MS = 160L
    const val ANIM_LAYER_SWITCH_OFFSET_DP = 12f

    /** 候选出现：alpha + 上移 4dp，120ms */
    const val ANIM_CANDIDATE_IN_MS = 120L
    const val ANIM_CANDIDATE_IN_OFFSET_DP = 4f

    /** 候选栏右侧箭头翻转（收起=向上、展开=向下）：120ms 旋转 180° */
    const val ANIM_ARROW_ROTATE_MS = 120L

    // ================================================================
    // v5-C：候选按内容排版 / 面板跟手翻页 / 空格语音
    // ================================================================

    // ---- 候选横排（按内容宽度贪心放入，绝不出现整排「人…」）----
    /**
     * 横排里单个候选至少要占这么宽（T-203：96 → 88，一屏多放一条）；不够就说明这一条
     * 太长，**独占整行**并按整行宽省略。337dp 的预算放得下 3 条「人工智能」，与微信同一档密度。
     */
    const val CANDIDATE_ITEM_MIN_WIDTH_DP = 88f

    // ---- 候选展开面板（微信式网格）----
    /**
     * 网格字号 18sp：比横排的 22sp 小一档。
     *
     * 横排要「一眼读清首选」，所以大字；展开是「找词」，同样宽度里字小一档
     * 才能一屏放下 2–3 行 × 3–5 列（微信的展开网格也是比横排小）。
     */
    const val FONT_CANDIDATE_GRID_SP = 20f

    /** 网格列数上限 / 下限：列数由**内容实测宽度**反推（短词 5 列、长词 2–3 列） */
    const val CANDIDATE_GRID_COLUMNS_MAX = 5
    const val CANDIDATE_GRID_COLUMNS_MIN = 1

    /** 格子内文字左右内距：省略号按「格宽 − 2×它」算 */
    const val CANDIDATE_GRID_CELL_INSET_DP = 8f

    /** 网格行数上限：再多就靠引擎翻页，面板永远不顶出屏幕 */
    const val CANDIDATE_GRID_MAX_ROWS = 6

    /** 展开选词单次请求的候选条数（异步在引擎线程取数，兼顾整屏铺满与单字筛选） */
    const val CANDIDATE_EXPAND_PAGE_SIZE = 60

    /** 底部翻页条高度：≥44dp，箭头命中区不能比手指小（主流输入法同口径） */
    const val CANDIDATE_PAGER_HEIGHT_DP = 44f

    /** 超长候选缩字的下限；再放不下就横向压缩，不截断 */
    const val CANDIDATE_GRID_MIN_FONT_SP = 11f

    /** 页码文字 */
    const val FONT_CANDIDATE_PAGER_SP = 11f


    /** 页脚翻页行：行高 / 两枚箭头之间的间隙（两枚箭头合起来在面板里居中） */
    const val CANDIDATE_GRID_PAGER_HEIGHT_DP = 44f
    const val CANDIDATE_GRID_PAGER_GAP_DP = 16f

    // ---- 面板标签页：跟手翻页 ----
    /**
     * 松手翻页的判据：位移超过面板宽的这个比例，**或**甩动速度超过
     * [PANEL_PAGE_FLING_DP_PER_S]（dp/s）。两条都不满足就回弹。
     */
    const val PANEL_PAGE_SETTLE_RATIO = 0.28f
    const val PANEL_PAGE_FLING_DP_PER_S = 650f

    /** 翻页 / 回弹动画时长 */
    const val PANEL_PAGE_ANIM_MS = 220L

    /** 到头了还往那边拖：跟手比例降到这个值（拖得动一点，但明显拖不动） */
    const val PANEL_PAGE_EDGE_RESISTANCE = 0.32f

    /**
     * 面板左上返回钮：视觉圆底 36dp / **图标素材 16dp** / 命中 48dp。
     *
     * 图标盒从 20 收到 16：chevron 在 `GlyphArt` 里还有 1.35 的光学放大，20 的盒子
     * 实际墨迹约 27dp，装在 40 圆底里显得顶住上下（主人：「返回按钮控件有点不和谐，
     * 缩小一点图标素材」）。16 的盒子墨迹约 21.6dp，圆底与命中区都不动。
     */
    const val PANEL_BACK_SIZE_DP = 36f
    const val PANEL_BACK_ICON_DP = 16f
    const val PANEL_BACK_HIT_DP = 48f
    const val PANEL_BACK_MARGIN_DP = 6f
    const val PANEL_BACK_GAP_DP = 4f

    /** 面板标题栏高度：与返回钮的 48dp 命中区同高，返回钮不吃到内容区 */
    const val PANEL_TITLE_BAR_HEIGHT_DP = 48f

    /** 圆钮：纯白底 + 薄荷墨图标（压在键盘画布上才看得出是个按钮） */
    val COLOR_PANEL_BACK_BG: Int get() = ImeTheme.card
    val COLOR_PANEL_BACK_INK: Int get() = ImeTheme.ink

    /** 页签下划线宽度：跟着滑块一起插值移动，宽度固定，不做伸缩（伸缩会抖） */
    const val PANEL_TAB_INDICATOR_WIDTH_DP = 20f

    // ---- 空格键里的麦克风 + 语音浮层 ----
    /**
     * 空格里那枚麦克风：图标边长 18dp / 图标中心距键帽右边 22dp。
     *
     * 图标画在**正中**：空格短按是空格、长按 450ms 才是语音；
     * 命中区是**整枚空格**，不单独切右端触区。
     */
    const val KEY_MIC_SIZE_DP = 18f
    const val KEY_MIC_RIGHT_INSET_DP = 22f

    /** 语音浮层：紧凑卡片 / 7 根真实振幅竖条 / 圆角 20dp */
    const val VOICE_CARD_W_DP = 320f
    const val VOICE_CARD_H_DP = 132f
    const val VOICE_RADIUS_DP = 20f
    const val VOICE_PADDING_DP = 18f
    const val VOICE_DOT_DP = 6f
    const val VOICE_DOT_GAP_DP = 7f
    const val VOICE_DOT_MAX_HEIGHT_DP = 30f
    const val VOICE_DOT_COUNT = 7

    /** 识别中转圈一轮的时长；不是假音频波形 */
    const val VOICE_PROCESSING_PERIOD_MS = 900L

    /** 识别中至少停留这么久：网络秒回/秒失败也不能让「正在识别」闪一下就没 */
    const val VOICE_MIN_PROCESSING_MS = 600L

    /** 结果停留：成功短、失败长一点，读完再收 */
    const val VOICE_DONE_HOLD_MS = 650L
    const val VOICE_ERROR_HOLD_MS = 2600L

    // ---- 剪贴板提示（C-方案）----
    /** 剪贴板条停留 8 秒：够看清摘要，又不至于一直占着候选槽 */
    const val CLIPBOARD_HINT_HOLD_MS = 8_000L

    /** 粘贴后的撤销窗口 4 秒：错过就没了，所以比提示短 */
    const val CLIPBOARD_UNDO_HOLD_MS = 4_000L

    /**
     * 待显示的剪贴板提示最多等 60 秒。
     *
     * 「候选占用时先存着」是为了验证码场景，不是把剪贴板挂一整天：几分钟后才突然冒出来
     * 会打扰输入，所以过了这个点就当它没出现过（原文仍在系统剪贴板里）。
     */
    const val CLIPBOARD_PENDING_TTL_MS = 60_000L

    /** 上滑超过这个位移 = 松开取消 */
    const val VOICE_CANCEL_DP = 56f

    val COLOR_VOICE_SCRIM: Int get() = WanwenTheme.scrim
    val COLOR_VOICE_CARD: Int get() = ImeTheme.glass
    val COLOR_VOICE_DOT: Int get() = ImeTheme.accent
    val COLOR_VOICE_DOT_CANCEL: Int get() = ImeTheme.danger
    val COLOR_VOICE_SUCCESS: Int get() = ImeTheme.accent
    val COLOR_VOICE_ERROR: Int get() = ImeTheme.danger
    val COLOR_VOICE_TITLE: Int get() = ImeTheme.ink
    val COLOR_VOICE_HINT: Int get() = ImeTheme.inkSecondary
    const val FONT_VOICE_TITLE_SP = 15f
    const val FONT_VOICE_HINT_SP = 12f
}
