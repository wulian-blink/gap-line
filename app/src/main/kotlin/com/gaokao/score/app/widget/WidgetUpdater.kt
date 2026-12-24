package com.gaokao.score.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.gaokao.score.app.R
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.core.Assessment
import com.gaokao.score.core.ScoreLine
import com.gaokao.score.core.ScoreSheet
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 负责把一次数据快照组装成 RemoteViews 并推给所有小组件实例。
 *
 * 与 Provider / Receiver 分开的原因：App 内保存记录后也要立刻刷新小组件（[refreshAll]），
 * 这条路径不应该重新走一遍广播。
 */
public object WidgetUpdater {

    /** "刷新"按钮发出的自定义广播 action，与 AndroidManifest.xml 里注册的一致。 */
    public const val ACTION_REFRESH_WIDGET: String = "com.gaokao.score.app.ACTION_REFRESH_WIDGET"

    private const val TAG: String = "WidgetUpdater"

    /** 拿不到 AppWidgetOptions 时的兜底尺寸（任务约定 300x120dp）。 */
    private const val DEFAULT_WIDTH_DP: Int = 300
    private const val DEFAULT_HEIGHT_DP: Int = 120

    private const val MIN_WIDTH_DP: Int = 160
    private const val MAX_WIDTH_DP: Int = 640
    private const val MIN_HEIGHT_DP: Int = 80
    private const val MAX_HEIGHT_DP: Int = 340

    /** 小组件里除趋势图以外的部分（标题行 + 文案行 + 内边距）大约占多少 dp。 */
    private const val RESERVED_HEIGHT_DP: Int = 62
    private const val MIN_CHART_HEIGHT_DP: Int = 40
    private const val MAX_CHART_HEIGHT_DP: Int = 240

    /** 单张位图的像素预算，约 480KB（ARGB_8888），远低于 Binder 事务上限。 */
    private const val MAX_BITMAP_PIXELS: Long = 120_000L

    /** 趋势图最多显示最近几次模考。 */
    private const val TREND_POINT_COUNT: Int = 10

    private const val REQUEST_CODE_REFRESH: Int = 0x5C01
    private const val REQUEST_CODE_OPEN: Int = 0x5C02

    // 文字颜色：浅色 / 深色各一套。取值与 ui/theme/Color.kt 对齐
    // （onSurface / onSurfaceVariant / primary），否则小组件和 App 内是两套配色。
    private val TEXT_LIGHT: Int = 0xFF191C1B.toInt()
    private val MUTED_LIGHT: Int = 0xFF3F4945.toInt()
    private val ACCENT_LIGHT: Int = 0xFF006B57.toInt()
    private val TEXT_NIGHT: Int = 0xFFE1E3E0.toInt()
    private val MUTED_NIGHT: Int = 0xFFBFC9C4.toInt()
    private val ACCENT_NIGHT: Int = 0xFF5EDBBB.toInt()

    /**
     * 用一份数据快照刷新指定的小组件实例。
     *
     * 注意：内部只做"组装 RemoteViews + 推给系统"，不做 IO；
     * 数据由调用方先用 [ScoreService.build] 算好传进来。
     */
    public fun update(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
        snapshot: ScoreService.Snapshot,
    ) {
        if (ids.isEmpty()) return
        // 同一尺寸只渲染一次：用户放了多个同尺寸小组件时省掉重复绘制
        val bitmapCache: MutableMap<String, Bitmap> = HashMap()
        for (id in ids) {
            try {
                val views: RemoteViews = buildViews(context, manager, id, snapshot, bitmapCache)
                manager.updateAppWidget(id, views)
            } catch (error: Throwable) {
                // 单个实例失败不影响其他实例
                Log.w(TAG, "更新小组件实例 $id 失败", error)
            }
        }
    }

    /**
     * App 内保存记录后调用：刷新桌面上所有小组件。
     *
     * 需要从协程里调用（DataStore 读取是挂起函数）。
     *
     * 读盘与 ScoreService.build 放 IO，RemoteViews 组装与推送放主线程
     * （与 Provider 路径一致）。位图最多 12 万像素，不能留在 UI 线程上画。
     * 注意 [update] 本身保持同步 —— Provider / Receiver 那条路径还需要它。
     */
    public suspend fun refreshAll(context: Context) {
        val manager: AppWidgetManager = AppWidgetManager.getInstance(context)
        val component = ComponentName(context, ScoreWidgetProvider::class.java)
        val ids: IntArray = manager.getAppWidgetIds(component)
        if (ids.isEmpty()) return
        val snapshot = withContext(Dispatchers.IO) {
            try {
                ScoreService.build(AppRepository.get(context).current())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // 读数据失败不应该影响 App 自身的保存流程
                Log.w(TAG, "读取本地数据失败，跳过小组件刷新", error)
                null
            }
        }
        if (snapshot == null) return
        withContext(Dispatchers.Main) {
            update(context, manager, ids, snapshot)
        }
    }

    private fun buildViews(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        snapshot: ScoreService.Snapshot,
        bitmapCache: MutableMap<String, Bitmap>,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_score)
        val isNight: Boolean = isNightMode(context)

        // ---- 颜色在代码里设置：RemoteViews 无法可靠地解析主题属性 ----
        views.setTextColor(R.id.widget_title, if (isNight) MUTED_NIGHT else MUTED_LIGHT)
        views.setTextColor(R.id.widget_gap, if (isNight) TEXT_NIGHT else TEXT_LIGHT)
        views.setTextColor(R.id.widget_countdown, if (isNight) MUTED_NIGHT else MUTED_LIGHT)
        views.setTextColor(R.id.widget_refresh, if (isNight) ACCENT_NIGHT else ACCENT_LIGHT)

        // ---- 倒计时（有没有记录都显示） ----
        views.setTextViewText(R.id.widget_countdown, countdownText(snapshot.daysLeft))

        // ---- 按钮：刷新；整个卡片：打开 App ----
        views.setOnClickPendingIntent(R.id.widget_refresh, refreshPendingIntent(context))
        val openIntent: PendingIntent? = openAppPendingIntent(context)
        if (openIntent != null) {
            views.setOnClickPendingIntent(R.id.widget_root, openIntent)
        }

        val latest: ScoreSheet? = snapshot.latest
        if (latest == null) {
            // 空状态：藏掉趋势图，只留引导文案
            views.setTextViewText(R.id.widget_title, "还没有模考记录")
            views.setTextViewText(R.id.widget_gap, "去 APP 记一次成绩")
            views.setViewVisibility(R.id.widget_chart, View.GONE)
            return views
        }

        views.setTextViewText(R.id.widget_title, titleText(snapshot, latest))
        views.setTextViewText(R.id.widget_gap, gapText(snapshot))
        views.setViewVisibility(R.id.widget_chart, View.VISIBLE)

        val size: ChartSize = chartSize(context, manager, appWidgetId)
        val cacheKey: String = size.width.toString() + "x" + size.height
        val cached: Bitmap? = bitmapCache[cacheKey]
        val bitmap: Bitmap = cached ?: WidgetChartRenderer.render(
            context = context,
            trend = snapshot.trend.takeLast(TREND_POINT_COUNT),
            widthPx = size.width,
            heightPx = size.height,
            isNight = isNight,
        ).also { bitmapCache[cacheKey] = it }
        views.setImageViewBitmap(R.id.widget_chart, bitmap)
        return views
    }

    /** 标题：日期 + 总分 + 口径，例如"12/5 模考 501 分 · 赋分"。 */
    private fun titleText(snapshot: ScoreService.Snapshot, latest: ScoreSheet): String {
        val total: Int = latest.total(snapshot.basis)
        val month: Int = latest.date.monthValue
        val day: Int = latest.date.dayOfMonth
        return "$month/$day 模考 $total 分 · ${snapshot.basis.label}"
    }

    /**
     * 差距文案，例如"还差 19 分 → 520 强势211线"。
     * 封顶（已超过全部分数线）时改成"已超 xxx"。
     */
    private fun gapText(snapshot: ScoreService.Snapshot): String {
        val assessment: Assessment = snapshot.assessment ?: return "去 APP 记一次成绩"
        val delta: Int? = assessment.totalDelta
        val target: ScoreLine? = assessment.targetLine
        if (target == null || delta == null) {
            val achieved: ScoreLine? = assessment.achievedLine
            return if (achieved == null) {
                "已超出全部目标线"
            } else {
                "已超 ${achieved.total} ${lineName(achieved.label)}"
            }
        }
        val name: String = lineName(target.label)
        return when {
            delta > 0 -> "还差 $delta 分 → ${target.total} $name"
            delta == 0 -> "正好压线 ${target.total} $name"
            else -> "超出 ${-delta} 分 → ${target.total} $name"
        }
    }

    /** 分数线名称兜底加"线"，但名字本身已带"线"就不重复加。 */
    private fun lineName(label: String): String = if (label.endsWith("线")) label else label + "线"

    /** 倒计时文案。 */
    private fun countdownText(daysLeft: Long): String = when {
        daysLeft > 0L -> "距高考 $daysLeft 天"
        daysLeft == 0L -> "今天高考"
        else -> "高考已过 ${-daysLeft} 天"
    }

    /**
     * 趋势图位图尺寸。
     *
     * 宽取 AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH（竖屏下的最小可用宽度，按它排最稳），
     * 高取 OPTION_APPWIDGET_MAX_HEIGHT 再扣掉文字区；拿不到时用 300x120dp 兜底。
     */
    private fun chartSize(context: Context, manager: AppWidgetManager, appWidgetId: Int): ChartSize {
        var widthDp: Int = DEFAULT_WIDTH_DP
        var heightDp: Int = DEFAULT_HEIGHT_DP
        val options: Bundle? = try {
            manager.getAppWidgetOptions(appWidgetId)
        } catch (error: Throwable) {
            Log.w(TAG, "读取小组件尺寸失败，使用兜底尺寸", error)
            null
        }
        if (options != null) {
            val optionWidth: Int = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            val optionHeight: Int = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            if (optionWidth > 0) widthDp = optionWidth
            if (optionHeight > 0) heightDp = optionHeight
        }
        widthDp = widthDp.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP)
        heightDp = heightDp.coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)
        val chartHeightDp: Int = (heightDp - RESERVED_HEIGHT_DP).coerceIn(MIN_CHART_HEIGHT_DP, MAX_CHART_HEIGHT_DP)

        val density: Float = context.resources.displayMetrics.density
        var widthPx: Int = (widthDp * density).toInt().coerceAtLeast(1)
        var heightPx: Int = (chartHeightDp * density).toInt().coerceAtLeast(1)
        // 高密度屏幕上按像素预算等比缩小，保证 Bitmap 不超预算
        val pixels: Long = widthPx.toLong() * heightPx.toLong()
        if (pixels > MAX_BITMAP_PIXELS) {
            val factor: Double = sqrt(MAX_BITMAP_PIXELS.toDouble() / pixels.toDouble())
            widthPx = (widthPx * factor).toInt().coerceAtLeast(1)
            heightPx = (heightPx * factor).toInt().coerceAtLeast(1)
        }
        return ChartSize(widthPx, heightPx)
    }

    /** "刷新"按钮：给 WidgetRefreshReceiver 发一条显式广播。 */
    private fun refreshPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, WidgetRefreshReceiver::class.java)
        intent.action = ACTION_REFRESH_WIDGET
        val flags: Int = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, REQUEST_CODE_REFRESH, intent, flags)
    }

    /** 点卡片打开 App：用 launch intent，不直接引用 Activity 类，避免和 UI 模块耦合。 */
    private fun openAppPendingIntent(context: Context): PendingIntent? {
        val launchIntent: Intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: return null
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val flags: Int = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return try {
            PendingIntent.getActivity(context, REQUEST_CODE_OPEN, launchIntent, flags)
        } catch (error: Throwable) {
            Log.w(TAG, "创建打开 App 的 PendingIntent 失败", error)
            null
        }
    }

    /** 系统是否处于深色模式。 */
    private fun isNightMode(context: Context): Boolean {
        val mode: Int = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    /** 趋势图的像素尺寸。 */
    private class ChartSize(val width: Int, val height: Int)
}
