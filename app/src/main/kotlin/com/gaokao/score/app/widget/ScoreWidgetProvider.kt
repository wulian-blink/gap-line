package com.gaokao.score.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.util.Log
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 桌面小组件的 AppWidgetProvider。
 *
 * 广播回调（onUpdate 等）运行在主线程且只有约 10 秒生存期，所以这里统一走
 * [goAsync] + 协程：在 IO 线程读 DataStore，再回到主线程推送 RemoteViews，
 * 最后在 finally 里 [BroadcastReceiver.PendingResult.finish]，避免系统判定超时 ANR。
 */
public class ScoreWidgetProvider : AppWidgetProvider() {

    /** 系统需要刷新小组件（首次添加、updatePeriodMillis 到期、重启等）。 */
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        refreshAsync(context, appWidgetManager, appWidgetIds)
    }

    /** 用户拖动调整了小组件大小：按新尺寸重新出图。 */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        refreshAsync(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    /** 第一个小组件被添加。 */
    override fun onEnabled(context: Context) {
        val manager: AppWidgetManager = AppWidgetManager.getInstance(context)
        val component = ComponentName(context, ScoreWidgetProvider::class.java)
        refreshAsync(context, manager, manager.getAppWidgetIds(component))
    }

    /** 最后一个小组件被移除。本实现没有常驻后台任务/闹钟，无需清理。 */
    override fun onDisabled(context: Context) {
        Log.d(TAG, "桌面小组件已全部移除")
    }

    /** 异步刷新：读数据 -> 计算快照 -> 推 RemoteViews。 */
    private fun refreshAsync(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult: BroadcastReceiver.PendingResult? = try {
            goAsync()
        } catch (error: Throwable) {
            // 极少数情况下拿不到 PendingResult（例如回调不是由 onReceive 触发的），
            // 这时直接放弃本次刷新，等系统下一次 onUpdate 或用户点"刷新"。
            Log.w(TAG, "goAsync 不可用，跳过本次刷新", error)
            null
        }
        val appContext: Context = context.applicationContext
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                val data = AppRepository.get(appContext).current()
                val snapshot: ScoreService.Snapshot = ScoreService.build(data)
                // RemoteViews 的组装与推送放在主线程，避免和主线程的 AppWidgetManager 调用交叉
                withContext(Dispatchers.Main) {
                    WidgetUpdater.update(appContext, appWidgetManager, appWidgetIds, snapshot)
                }
            } catch (error: Throwable) {
                Log.w(TAG, "刷新桌面小组件失败", error)
            } finally {
                try {
                    pendingResult?.finish()
                } catch (error: Throwable) {
                    Log.w(TAG, "结束 PendingResult 失败", error)
                }
            }
        }
    }

    private companion object {
        private const val TAG: String = "ScoreWidgetProvider"
    }
}
