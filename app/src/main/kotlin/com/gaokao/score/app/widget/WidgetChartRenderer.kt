package com.gaokao.score.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import com.gaokao.score.core.Stats
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

/**
 * 小组件趋势图渲染器：把 [Stats.TrendPoint] 列表画到一张 Bitmap 上。
 *
 * 设计约束（见 docs/architecture.md · ADR-2）：
 * - 只用平台 android.graphics API，不引入任何第三方库、不用 Glance；
 * - 只依赖传入的参数（趋势数据、像素尺寸、深浅色标记），除屏幕密度外不读任何全局状态，
 *   因此行为可预期，也方便 App 内复用同一套绘制效果；
 * - 输出的位图尺寸有上限，避免 RemoteViews 通过 Binder 传输超大 Bitmap
 *   （Binder 单次事务在 1MB 量级，超了会 TransactionTooLargeException）。
 */
public object WidgetChartRenderer {

    /** 位图最大边长限制，配合调用方的像素预算一起使用。 */
    private const val MAX_WIDTH_PX: Int = 960
    private const val MAX_HEIGHT_PX: Int = 480

    /** 最多绘制多少个点；点太密会糊成一片。 */
    private const val MAX_POINTS: Int = 12

    // 折线、圆点、目标虚线、文字的颜色。
    // 取值与 ui/theme/Color.kt 的色板一一对应（折线 = primary、目标线 = error、
    // 文字 = onSurfaceVariant），否则桌面小组件会是蓝的、App 里是绿的。
    // 这里是 Int 常量而不是 Compose Color：RemoteViews 这条链路不经过 Compose。
    private val LIGHT_LINE: Int = 0xFF006B57.toInt()
    private val LIGHT_TARGET: Int = 0xFFBA1A1A.toInt()
    private val LIGHT_TEXT: Int = 0xFF3F4945.toInt()

    // 深色主题下的颜色（同一色板的 tone 80，保证在深色桌面上可读）
    private val NIGHT_LINE: Int = 0xFF5EDBBB.toInt()
    private val NIGHT_TARGET: Int = 0xFFFFB4AB.toInt()
    private val NIGHT_TEXT: Int = 0xFFBFC9C4.toInt()

    /**
     * 把趋势画成位图。
     *
     * @param context 仅用于取屏幕密度（换算线宽/字号），不读取业务数据。
     * @param trend 按时间升序的趋势点；为空时返回一张全透明位图。
     * @param widthPx 目标位图宽度（像素），会被限制到 1..960。
     * @param heightPx 目标位图高度（像素），会被限制到 1..480。
     * @param isNight 是否使用深色配色（由调用方按 uiMode 判断后传入）。
     * @return 新建的可变 Bitmap，背景透明，交由布局的圆角背景兜底。
     */
    public fun render(
        context: Context,
        trend: List<Stats.TrendPoint>,
        widthPx: Int,
        heightPx: Int,
        isNight: Boolean,
    ): Bitmap {
        val width: Int = widthPx.coerceIn(1, MAX_WIDTH_PX)
        val height: Int = heightPx.coerceIn(1, MAX_HEIGHT_PX)
        val bitmap: Bitmap = createBitmap(width, height)
        val canvas = Canvas(bitmap)

        // 只画最近 MAX_POINTS 个点
        val points: List<Stats.TrendPoint> = trend.takeLast(MAX_POINTS)
        if (points.isEmpty()) return bitmap

        // 参考密度上限取 2.0：3x 屏上按 3 倍画会让折线和圆点显得过粗
        val density: Float = context.resources.displayMetrics.density.coerceIn(1f, 2f)
        val labelSize: Float = 9f * density
        val lineWidth: Float = 1.8f * density
        val dotRadius: Float = 2.2f * density
        val padLeft: Float = 5f * density
        val padRight: Float = 5f * density
        val padTop: Float = labelSize
        val padBottom: Float = labelSize * 1.7f
        val usableWidth: Float = width - padLeft - padRight
        val usableHeight: Float = height - padTop - padBottom
        // 位图太小（例如用户把小组件拉到极限小）时只留底图，不画会重叠成一团的内容
        if (usableWidth <= 1f || usableHeight <= 1f) return bitmap

        // ---- Y 轴取值范围：数据 min/max + 目标线，再留 12% 边距 ----
        val totals: List<Float> = points.map { it.total.toFloat() }
        var lowest: Float = totals.minOrNull() ?: 0f
        var highest: Float = totals.maxOrNull() ?: 0f
        val targetValues: List<Float> = points.mapNotNull { point ->
            val gap: Int? = point.gapToTarget
            if (gap == null) null else (point.total + gap).toFloat()
        }
        if (targetValues.isNotEmpty()) {
            lowest = min(lowest, targetValues.minOrNull() ?: lowest)
            highest = max(highest, targetValues.maxOrNull() ?: highest)
        }
        // 所有分数都一样时，人为撑开一点范围，避免除零和贴边
        if (highest - lowest < 1f) {
            lowest -= 10f
            highest += 10f
        }
        val margin: Float = (highest - lowest) * 0.12f
        val axisLow: Float = lowest - margin
        val axisHigh: Float = highest + margin
        val span: Float = max(axisHigh - axisLow, 1f)
        val scale: Float = usableHeight / span

        fun yOf(value: Float): Float = padTop + (axisHigh - value) * scale

        val count: Int = points.size
        val step: Float = if (count > 1) usableWidth / (count - 1).toFloat() else 0f

        fun xOf(index: Int): Float =
            if (count > 1) padLeft + step * index else padLeft + usableWidth / 2f

        // ---- 目标线：取最近一次仍能算出目标线的记录，画虚线参考线 ----
        var latestTargetValue: Float? = null
        for (index in points.indices.reversed()) {
            val gap: Int? = points[index].gapToTarget
            if (gap != null) {
                latestTargetValue = (points[index].total + gap).toFloat()
                break
            }
        }
        val targetValue: Float? = latestTargetValue
        if (targetValue != null) {
            val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(1f, lineWidth * 0.6f)
                color = if (isNight) NIGHT_TARGET else LIGHT_TARGET
                pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
            }
            canvas.drawLine(padLeft, yOf(targetValue), width - padRight, yOf(targetValue), targetPaint)
        }

        // ---- 折线 ----
        if (count >= 2) {
            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = lineWidth
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = if (isNight) NIGHT_LINE else LIGHT_LINE
            }
            val path = Path()
            for (index in 0 until count) {
                val x: Float = xOf(index)
                val y: Float = yOf(points[index].total.toFloat())
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, linePaint)
        }

        // ---- 数据点 ----
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (isNight) NIGHT_LINE else LIGHT_LINE
        }
        for (index in 0 until count) {
            canvas.drawCircle(xOf(index), yOf(points[index].total.toFloat()), dotRadius, dotPaint)
        }

        // ---- 首尾日期文字（只标两个，避免拥挤） ----
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isNight) NIGHT_TEXT else LIGHT_TEXT
            textSize = labelSize
            typeface = Typeface.DEFAULT
        }
        val baseline: Float = height - 3f * density
        if (count == 1) {
            textPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(formatDate(points[0].date), xOf(0), baseline, textPaint)
        } else {
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(formatDate(points[0].date), padLeft, baseline, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(formatDate(points[count - 1].date), width - padRight, baseline, textPaint)
        }

        return bitmap
    }

    /** 日期显示成 12/5 这种短格式，尽量少占宽度。 */
    private fun formatDate(date: LocalDate): String = "${date.monthValue}/${date.dayOfMonth}"
}
