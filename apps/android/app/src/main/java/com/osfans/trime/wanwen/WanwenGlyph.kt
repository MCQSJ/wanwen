/*
 * SPDX-FileCopyrightText: 2026 Wanwen IME
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.wanwen

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.osfans.trime.R
import kotlin.math.roundToInt

/**
 * 线性图标清单 —— **全部来自 Lucide**（ISC 许可、24×24 网格、2px 描边）。
 *
 * 为什么换掉上一版：上一版是 Phosphor 的**填充**路径，实心块状，
 * 在 20dp 上显得又粗又糊；主人反复指出「图标素材质量很差」「大小风格不一致」。
 * Lucide 是同一套描边语言（round cap / round join），在 16–24dp 都干净，
 * 并且每枚图标都是同一个视框、同一线宽——这就是「风格一致」的机械保证。
 *
 * 生成方式：`scripts/fetch-icons.py` 从 Iconify 取 `lucide:<name>.svg`，
 * 把 circle / rect / line / polyline 一并转成 pathData，落成 `res/drawable/ic_ww_*.xml`。
 * 要加图标：在脚本的 MAP 里加一行，重跑，再在这里加一个枚举项。
 */
enum class Glyph(
    @DrawableRes internal val res: Int,
) {
    /** 选中勾 */
    CHECK(R.drawable.ic_ww_check),
    COPY(R.drawable.ic_ww_copy),
    CUT(R.drawable.ic_ww_cut),
    PASTE(R.drawable.ic_ww_paste),
    TRASH(R.drawable.ic_ww_trash),
    SELECT_ALL(R.drawable.ic_ww_select_all),
    SELECT(R.drawable.ic_ww_select),

    /** 警示三角（提醒条 / 部署失败提示条） */
    ALERT(R.drawable.ic_ww_alert),

    /** 关闭叉 */
    CLOSE(R.drawable.ic_ww_close),

    /** 键盘（切换到键盘面板） */
    KEYBOARD(R.drawable.ic_ww_keyboard),

    /** 搜索 */
    SEARCH(R.drawable.ic_ww_search),

    /** 搜索（无结果 / 清除） */
    SEARCH_X(R.drawable.ic_ww_search_x),

    /** 剪贴板 */
    CLIPBOARD(R.drawable.ic_ww_clipboard),

    /** 首页 */
    HOME(R.drawable.ic_ww_home),

    /** 配置（滑杆） */
    SLIDERS(R.drawable.ic_ww_sliders),

    /** 设置（齿轮） */
    GEAR(R.drawable.ic_ww_gear),

    /** 我的（人） */
    PERSON(R.drawable.ic_ww_person),

    /** 同步 */
    SYNC(R.drawable.ic_ww_sync),

    /** 服务器地址 / 账号来源：云 */
    CLOUD(R.drawable.ic_ww_cloud),

    /** 语音：话筒 */
    MIC(R.drawable.ic_ww_mic),

    /** 表情 */
    EMOJI(R.drawable.ic_ww_emoji),

    /** 符号：九宫格 */
    SYMBOLS(R.drawable.ic_ww_symbols),

    /** 常用语：对话气泡 + 文字 */
    PHRASE(R.drawable.ic_ww_phrase),

    /** 向下箭头 */
    CHEVRON_DOWN(R.drawable.ic_ww_chevron_down),

    /** 向左箭头（翻页） */
    CHEVRON_LEFT(R.drawable.ic_ww_chevron_left),

    /** 向右箭头（翻页） */
    CHEVRON_RIGHT(R.drawable.ic_ww_chevron_right),

    /** 收起键盘：双层向下箭头 */
    KEYBOARD_HIDE(R.drawable.ic_ww_keyboard_hide),

    /** 向上箭头（候选栏收起态） */
    CHEVRON_UP(R.drawable.ic_ww_chevron_up),

    /** 退格 */
    BACKSPACE(R.drawable.ic_ww_backspace),

    /** 回车：折线箭头 */
    ENTER(R.drawable.ic_ww_enter),

    /** 上档：向上箭头 */
    SHIFT_KEY(R.drawable.ic_ww_shift_key),

    /** 中 / 英：语言 */
    LANG(R.drawable.ic_ww_lang),

    /** 发送：纸飞机 */
    SEND(R.drawable.ic_ww_send),

    /** 插件 / 语法模型：拼图 */
    PLUGIN(R.drawable.ic_ww_plugin),

    /** 关于：圆 + 感叹号 */
    INFO(R.drawable.ic_ww_info),

    /** 向左箭头（数字键盘「←」回字母层） */
    ARROW_LEFT(R.drawable.ic_ww_arrow_left),

    /** 统计 */
    CHART(R.drawable.ic_ww_chart),

    /** 编辑（文字编辑面板） */
    EDIT(R.drawable.ic_ww_edit),

    /** 单手模式 */
    ONE_HAND(R.drawable.ic_ww_one_hand),

    /** 悬浮键盘 */
    FLOATING(R.drawable.ic_ww_floating),

    /** 智能助手 */
    AI_ASSIST(R.drawable.ic_ww_ai_assist),

    /** 外观主题 */
    PALETTE(R.drawable.ic_ww_palette),

    /** 符号面板（区分键盘选择的九宫格图标） */
    SYMBOL_PANEL(R.drawable.ic_ww_symbol_panel),
}

/**
 * 图标的唯一入口：把 `res/drawable/ic_ww_*.xml` 画进一个矩形。
 *
 * 走 VectorDrawable 而不是自己解路径，原因：
 * - Lucide 里有大量圆弧（`a` 指令），自己写解析器容易在 A 指令上出错；
 * - `setTint` 一条就能换色，不必为每个颜色重画；
 * - 线宽、圆头、圆角由 XML 固定，任何尺寸下比例一致——「风格一致」不靠自觉。
 */
object GlyphArt {
    private val cache = HashMap<Glyph, Drawable?>()
    private var appContext: Context? = null

    /**
     * **逐枚图标的光学缩放**：同一个 24dp 布局盒里，墨迹的大小天生不一样——
     * chevron 只占视框中间一小条（看着瘦小），「选择」那种括号几乎顶满（看着偏大）。
     * 布局盒一个像素都不动（间距、对齐不受影响），只把**绘制包围盒**围着中心缩放，
     * 让十枚图标在一排里看起来是同一个字号（主人：「编辑菜单的功能图标貌似也大的大小的小」）。
     *
     * 值来自截图里量的墨迹包围盒；表里没有的一律 1.0。
     */
    private val OPTICAL_SCALE: Map<Glyph, Float> =
        mapOf(
            Glyph.CHEVRON_LEFT to 1.35f,
            Glyph.CHEVRON_RIGHT to 1.35f,
            Glyph.CHEVRON_UP to 1.35f,
            Glyph.CHEVRON_DOWN to 1.35f,
            Glyph.SELECT to 0.88f,
            Glyph.SELECT_ALL to 1.12f,
        )

    /**
     * **逐枚图标的光学水平偏移（占布局盒宽度的比例）**：
     * 像退格（`BACKSPACE`）左尖右方、内部叉号偏右（x=15/24），几何居中时在圆钮和键帽里
     * 都会明显显得偏右。统一在底层图元入口补偿，键盘、表情/符号面板圆钮与展开面板共用同一光学重心。
     */
    private val OPTICAL_OFFSET_X: Map<Glyph, Float> =
        mapOf(
            Glyph.BACKSPACE to -0.08f,
        )

    private fun opticalScale(glyph: Glyph): Float = OPTICAL_SCALE[glyph] ?: 1f

    private fun opticalOffsetX(glyph: Glyph): Float = OPTICAL_OFFSET_X[glyph] ?: 0f

    /** 在 Application 里调一次 */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Phosphor 填充路径专用画笔（复用，零 draw 分配） */
    private val phosphorFill =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

    /**
     * 画一枚 Phosphor 标准矢量图标（256×256 绝对坐标路径，填充语言）。
     *
     * 与 [draw] 的 Lucide 线性图标分开入口，但同样按**墨迹包围盒居中**：
     * 缩放取 min(box 宽/墨迹宽, box 高/墨迹高) 保持原始长宽比，再把墨迹中心对齐 box 中心。
     */
    fun drawPhosphor(
        canvas: Canvas,
        icon: PhIcon,
        box: RectF,
        color: Int,
    ) {
        if (box.width() <= 0f || box.height() <= 0f) return
        val bounds = PhosphorPathData.bounds(icon)
        val bw = bounds.width()
        val bh = bounds.height()
        if (bw <= 0f || bh <= 0f) return
        val scale = minOf(box.width() / bw, box.height() / bh)
        canvas.save()
        canvas.translate(box.centerX(), box.centerY())
        canvas.scale(scale, scale)
        canvas.translate(-bounds.centerX(), -bounds.centerY())
        phosphorFill.color = color
        canvas.drawPath(PhosphorPathData.path(icon), phosphorFill)
        canvas.restore()
    }

    fun draw(
        canvas: Canvas,
        glyph: Glyph,
        box: RectF,
        color: Int,
        strokeWidth: Float = 0f,
        strokePaint: Paint? = null,
        fillPaint: Paint? = null,
    ) {
        drawRotated(canvas, glyph, box, color, 0f)
    }

    /** 绕图标中心旋转（只给「箭头翻转」这类场景用） */
    fun drawRotated(
        canvas: Canvas,
        glyph: Glyph,
        box: RectF,
        color: Int,
        rotationDeg: Float,
    ) {
        val d = drawable(glyph) ?: return
        if (box.width() <= 0f || box.height() <= 0f) return
        d.setTint(color)
        canvas.save()
        if (rotationDeg != 0f) canvas.rotate(rotationDeg, box.centerX(), box.centerY())
        // 光学缩放 + 光学水平重心补偿：布局盒（间距 / 对齐）不动，只微调绘制包围盒
        val k = opticalScale(glyph)
        val dx = box.width() * opticalOffsetX(glyph)
        val halfW = box.width() / 2f * k
        val halfH = box.height() / 2f * k
        val cx = box.centerX() + dx
        d.setBounds(
            (cx - halfW).roundToInt(),
            (box.centerY() - halfH).roundToInt(),
            (cx + halfW).roundToInt(),
            (box.centerY() + halfH).roundToInt(),
        )
        d.draw(canvas)
        canvas.restore()
    }

    private fun drawable(glyph: Glyph): Drawable? {
        val ctx = appContext ?: return null
        return cache.getOrPut(glyph) { ContextCompat.getDrawable(ctx, glyph.res)?.mutate() }
    }

    /**
     * 英文输入模式极简图标（与顶栏 Lucide 线性图标与候选栏 `⌄` 同视觉语言，零中文文字胶囊）：
     * - 智能模式（`rawMode = false`）：`Aa` + 右上微小指示点（自动大写 / 联想 / 空格 / 句号生效）
     * - 纯字母模式（`rawMode = true`）：小写 `ab` + 底部细下划线（原样直出）
     */
    fun drawEnglishModeIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        density: Float,
        rawMode: Boolean,
        color: Int,
        dotColor: Int,
        textPaint: Paint,
        linePaint: Paint,
    ) {
        val label = if (rawMode) "ab" else "Aa"
        val prevSize = textPaint.textSize
        val prevAlign = textPaint.textAlign
        val prevColor = textPaint.color
        val prevStyle = linePaint.style
        val prevStroke = linePaint.strokeWidth
        val prevLineColor = linePaint.color

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = (if (rawMode) 13.5f else 14f) * density
        textPaint.color = color
        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f - (if (rawMode) 1.0f * density else 0f)
        canvas.drawText(label, cx, baseline, textPaint)

        if (rawMode) {
            // 纯字母：下方极细基准横线，表达原样直出
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeWidth = 1.4f * density
            linePaint.color = color
            val halfW = 8.5f * density
            val ly = cy + 6.5f * density
            canvas.drawLine(cx - halfW, ly, cx + halfW, ly, linePaint)
        } else {
            // 智能辅助：右上微小圆点提示辅助生效
            linePaint.style = Paint.Style.FILL
            linePaint.color = dotColor
            canvas.drawCircle(cx + 10.5f * density, cy - 6.0f * density, 2.2f * density, linePaint)
        }

        textPaint.textSize = prevSize
        textPaint.textAlign = prevAlign
        textPaint.color = prevColor
        linePaint.style = prevStyle
        linePaint.strokeWidth = prevStroke
        linePaint.color = prevLineColor
    }
}

/**
 * 页面里用得着的线性图标（View 形态）。
 *
 * 颜色由调用方按令牌传入；形状全部走 [GlyphArt]，与工具栏 / 候选栏上直绘的同一枚图标一致。
 */
class WanwenGlyph(
    context: Context,
    glyph: Glyph,
    color: Int,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val rect = RectF()

    var glyph: Glyph = glyph
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var color: Int = color
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private var fixedSizeDp = 0f

    fun setFixedSize(dp: Float) {
        if (fixedSizeDp == dp) return
        fixedSizeDp = dp
        requestLayout()
        invalidate()
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        if (fixedSizeDp > 0f) {
            val side = (fixedSizeDp * density).toInt()
            setMeasuredDimension(side, side)
        } else {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = minOf(width, height).toFloat()
        if (side <= 0f) return
        val ox = (width - side) / 2f
        val oy = (height - side) / 2f
        rect.set(ox, oy, ox + side, oy + side)
        GlyphArt.draw(canvas, glyph, rect, color)
    }
}
