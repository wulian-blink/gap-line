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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 负责把数据快照组装成 RemoteViews 并推给小组件。
 *
 * 线程分工（严格区分，不违背自己写下的 ADR-8 注释）：
 * - [prepareBitmaps]：Bitmap 绘制在 [Dispatchers.Default] 完成（一张 12 万像素的 ARGB 图解码/绘制在主线程
 *   会造成 5~20ms 卡顿）；
 * - [pushViews]：RemoteViews 组装和 `AppWidgetManager.updateAppWidget` 推送在调用方线程同步执行
 *   （内部 `refreshAll` 会切回 [Dispatchers.Main] 调用它，Provider 的 `onUpdate` 本来就在主线程）。
 */
public object WidgetUpdater {

    public const val ACTION_REFRESH_WIDGET: String = "com.gaokao.score.app.ACTION_REFRESH_WIDGET"

    private const val TAG: String = "WidgetUpdater"

    private const val DEFAULT_WIDTH_DP: Int = 300
    private const val DEFAULT_HEIGHT_DP: Int = 120
    private const val MIN_WIDTH_DP: Int = 160
    private const val MAX_WIDTH_DP: Int = 640
    private const val MIN_HEIGHT_DP: Int = 80
    private const val MAX_HEIGHT_DP: Int = 340

    private const val RESERVED_HEIGHT_DP: Int = 62
    private const val MIN_CHART_HEIGHT_DP: Int = 40
    private const val MAX_CHART_HEIGHT_DP: Int = 240

    private const val MAX_BITMAP_PIXELS: Long = 120_000L
    private const val TREND_POINT_COUNT: Int = 10

    private const val REQUEST_CODE_REFRESH: Int = 0x5C01
    private const val REQUEST_CODE_OPEN: Int = 0x5C02

    private val TEXT_LIGHT: Int = 0xFF191C1B.toInt()
    private val MUTED_LIGHT: Int = 0xFF3F4945.toInt()
    private val ACCENT_LIGHT: Int = 0xFF006B57.toInt()
    private val TEXT_NIGHT: Int = 0xFFE1E3E0.toInt()
    private val MUTED_NIGHT: Int = 0xFFBFC9C4.toInt()
    private val ACCENT_NIGHT: Int = 0xFF5EDBBB.toInt()

    /** 串行化 App 内主动触发的刷新，避免后完成的旧刷新覆盖新结果。 */
    private val refreshMutex = Mutex()

    /**
     * 在主线程调用（Provider 的 onUpdate 等）：读取尺寸并复用已预渲染好的 Bitmap 推送 RemoteViews。
     * 若 [bitmaps] 缺失则跳过对应图表绘制（宁可暂时用缓存图也不在主线程画 Bitmap）。
     */
    public fun update(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
        snapshot: ScoreService.Snapshot,
        bitmaps: Map<String, Bitmap>,
    ) {
        if (ids.isEmpty()) return
        for (id in ids) {
            try {
                val views: RemoteViews = buildViews(context, manager, id, snapshot, bitmaps)
                manager.updateAppWidget(id, views)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "更新小组件实例 $id 失败", error)
            }
        }
    }

    /** 在后台线程为指定 ids 预渲染所需尺寸的趋势图位图（key = "宽x高"）。 */
    public fun renderBitmaps(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
        snapshot: ScoreService.Snapshot?,
    ): Map<String, Bitmap> {
        if (snapshot?.latest == null || ids.isEmpty()) return emptyMap()
        val isNight = isNightMode(context)
        val result = HashMap<String, Bitmap>()
        for (id in ids) {
            val size = try {
                chartSize(context, manager, id)
            } catch (e: Exception) {
                continue
            }
            val key = size.width.toString() + "x" + size.height
            if (!result.containsKey(key)) {
                result[key] = WidgetChartRenderer.render(
                    context = context,
                    trend = snapshot.trend.takeLast(TREND_POINT_COUNT),
                    widthPx = size.width,
                    heightPx = size.height,
                    isNight = isNight,
                )
            }
        }
        return result
    }

    /** 读取最新数据 + 在后台画好 Bitmap + 回主线程推送 RemoteViews（供 App 内保存后调用）。 */
    public suspend fun refreshAll(context: Context) {
        val appContext = context.applicationContext
        val manager: AppWidgetManager = AppWidgetManager.getInstance(appContext)
        val component = ComponentName(appContext, ScoreWidgetProvider::class.java)
        refreshMutex.withLock {
            val ids: IntArray = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return
            val prepared = withContext(Dispatchers.IO) {
                try {
                    val snapshot = ScoreService.build(AppRepository.get(appContext).current())
                    val bitmaps = withContext(Dispatchers.Default) {
                        renderBitmaps(appContext, manager, ids, snapshot)
                    }
                    Pair(snapshot, bitmaps)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "读取本地数据失败，跳过小组件刷新", error)
                    null
                }
            } ?: return
            withContext(Dispatchers.Main) {
                update(appContext, manager, ids, prepared.first, prepared.second)
            }
        }
    }

    private fun buildViews(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        snapshot: ScoreService.Snapshot,
        bitmaps: Map<String, Bitmap>,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_score)
        val isNight: Boolean = isNightMode(context)

        views.setTextColor(R.id.widget_title, if (isNight) MUTED_NIGHT else MUTED_LIGHT)
        views.setTextColor(R.id.widget_gap, if (isNight) TEXT_NIGHT else TEXT_LIGHT)
        views.setTextColor(R.id.widget_countdown, if (isNight) MUTED_NIGHT else MUTED_LIGHT)
        views.setTextColor(R.id.widget_refresh, if (isNight) ACCENT_NIGHT else ACCENT_LIGHT)

        views.setTextViewText(R.id.widget_countdown, countdownText(snapshot.daysLeft))

        views.setOnClickPendingIntent(R.id.widget_refresh, refreshPendingIntent(context))
        val openIntent: PendingIntent? = openAppPendingIntent(context)
        if (openIntent != null) {
            views.setOnClickPendingIntent(R.id.widget_root, openIntent)
        }

        val latest: ScoreSheet? = snapshot.latest
        if (latest == null) {
            views.setTextViewText(R.id.widget_title, "还没有模考记录")
            views.setTextViewText(R.id.widget_gap, "去 APP 记一次成绩")
            views.setViewVisibility(R.id.widget_chart, View.GONE)
            return views
        }

        views.setTextViewText(R.id.widget_title, titleText(snapshot, latest))
        views.setTextViewText(R.id.widget_gap, gapText(snapshot, latest))
        views.setViewVisibility(R.id.widget_chart, View.VISIBLE)

        val size: ChartSize = chartSize(context, manager, appWidgetId)
        val key: String = size.width.toString() + "x" + size.height
        bitmaps[key]?.let { bitmap ->
            views.setImageViewBitmap(R.id.widget_chart, bitmap)
        }
        return views
    }

    private fun titleText(snapshot: ScoreService.Snapshot, latest: ScoreSheet): String {
        val total: Int = latest.total(snapshot.basis)
        return "${latest.date.monthValue}/${latest.date.dayOfMonth} 模考 $total 分 · ${snapshot.basis.label}"
    }

    private fun gapText(snapshot: ScoreService.Snapshot, latest: ScoreSheet): String {
        val assessment: Assessment = ScoreEngineAssess.assess(latest, snapshot) ?: return "去 APP 记一次成绩"
        val delta: Int? = assessment.totalDelta
        val target: ScoreLine? = assessment.targetLine
        if (target == null || delta == null) {
            val achieved: ScoreLine? = assessment.achievedLine
            return if (achieved == null) "已超出全部目标线" else "已超 ${achieved.basisTotal(snapshot.basis)} ${lineName(achieved.label)}"
        }
        val targetTotal = target.basisTotal(snapshot.basis)
        val name: String = lineName(target.label)
        return when {
            delta > 0 -> "还差 $delta 分 → $targetTotal $name"
            delta == 0 -> "正好压线 $targetTotal $name"
            else -> "超出 ${-delta} 分 → $targetTotal $name"
        }
    }

    private object ScoreEngineAssess {
        fun assess(latest: ScoreSheet, snapshot: ScoreService.Snapshot): Assessment? =
            runCatching {
                com.gaokao.score.core.ScoreEngine.assess(latest, snapshot.lines, snapshot.basis)
            }.getOrNull() ?: snapshot.assessment
    }

    private fun lineName(label: String): String = if (label.endsWith("线")) label else label + "线"

    private fun countdownText(daysLeft: Long): String = when {
        daysLeft > 0L -> "距高考 $daysLeft 天"
        daysLeft == 0L -> "今天高考"
        else -> "高考已过 ${-daysLeft} 天"
    }

    private fun chartSize(context: Context, manager: AppWidgetManager, appWidgetId: Int): ChartSize {
        var widthDp: Int = DEFAULT_WIDTH_DP
        var heightDp: Int = DEFAULT_HEIGHT_DP
        val options: Bundle? = try {
            manager.getAppWidgetOptions(appWidgetId)
        } catch (error: Exception) {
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
        val pixels: Long = widthPx.toLong() * heightPx.toLong()
        if (pixels > MAX_BITMAP_PIXELS) {
            val factor: Double = sqrt(MAX_BITMAP_PIXELS.toDouble() / pixels.toDouble())
            widthPx = (widthPx * factor).toInt().coerceAtLeast(1)
            heightPx = (heightPx * factor).toInt().coerceAtLeast(1)
        }
        return ChartSize(widthPx, heightPx)
    }

    private fun refreshPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, WidgetRefreshReceiver::class.java)
        intent.action = ACTION_REFRESH_WIDGET
        val flags: Int = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, REQUEST_CODE_REFRESH, intent, flags)
    }

    private fun openAppPendingIntent(context: Context): PendingIntent? {
        val launchIntent: Intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: return null
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val flags: Int = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return try {
            PendingIntent.getActivity(context, REQUEST_CODE_OPEN, launchIntent, flags)
        } catch (error: Exception) {
            Log.w(TAG, "创建打开 App 的 PendingIntent 失败", error)
            null
        }
    }

    private fun isNightMode(context: Context): Boolean {
        val mode: Int = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    private class ChartSize(val width: Int, val height: Int)
}
