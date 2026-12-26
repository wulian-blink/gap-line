package com.gaokao.score.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 桌面小组件的 AppWidgetProvider。
 *
 * 广播回调只有约 10 秒生存期，所以：
 * - 统一 `goAsync()` 拿到 [BroadcastReceiver.PendingResult]；拿不到就直接返回（绝不脱离 PendingResult 裸跑后台任务）；
 * - 后台在 IO/Default 线程读数据、算快照、画 Bitmap，主线程组装 RemoteViews 并推送；
 * - 全程包 `withTimeout(8_000)`，并且 `finally { pendingResult.finish() }`，杜绝广播 ANR；
 * - 协程挂在进程级共享 scope 上（不是每次 new 一个永不销毁的 Scope）；
 * - 校验 intent action：本 provider 是 `exported=true`（系统 launcher 必须能发更新），只响应系统标准的
 *   `APPWIDGET_UPDATE` / `APPWIDGET_OPTIONS_CHANGED`，外部 App 发其它 action 不会白白触发出图。
 */
public class ScoreWidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != AppWidgetManager.ACTION_APPWIDGET_UPDATE &&
            action != AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED
        ) {
            // 非预期广播：不处理（也不要调 super.onReceive，避免外部触发 onDeleted 等回调）
            if (action == AppWidgetManager.ACTION_APPWIDGET_DELETED ||
                action == AppWidgetManager.ACTION_APPWIDGET_ENABLED ||
                action == AppWidgetManager.ACTION_APPWIDGET_DISABLED
            ) {
                super.onReceive(context, intent)
            }
            return
        }
        super.onReceive(context, intent)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        refreshAsync(context, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        refreshAsync(context, intArrayOf(appWidgetId))
    }

    override fun onDisabled(context: Context) {
        Log.d(TAG, "桌面小组件已全部移除")
    }

    private fun refreshAsync(context: Context, requestedIds: IntArray) {
        val appContext: Context = context.applicationContext
        val manager: AppWidgetManager = AppWidgetManager.getInstance(appContext)
        val component = ComponentName(appContext, ScoreWidgetProvider::class.java)
        val validIds: IntArray = runCatching { manager.getAppWidgetIds(component) }.getOrDefault(intArrayOf())
        val ids = if (requestedIds.isEmpty()) validIds else requestedIds.filter { it in validIds }.toIntArray()
        if (ids.isEmpty()) return

        val pendingResult: BroadcastReceiver.PendingResult = try {
            goAsync()
        } catch (error: Exception) {
            Log.w(TAG, "goAsync 不可用，跳过本次刷新", error)
            return
        }

        processScope.launch {
            try {
                withTimeout(8_000L) {
                    val snapshot: ScoreService.Snapshot = withContext(Dispatchers.IO) {
                        ScoreService.build(AppRepository.get(appContext).current())
                    }
                    val bitmaps = withContext(Dispatchers.Default) {
                        WidgetUpdater.renderBitmaps(appContext, manager, ids, snapshot)
                    }
                    withContext(Dispatchers.Main) {
                        WidgetUpdater.update(appContext, manager, ids, snapshot, bitmaps)
                    }
                }
            } catch (error: CancellationException) {
                Log.i(TAG, "小组件刷新被取消或超时")
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "刷新桌面小组件失败", error)
            } finally {
                try {
                    pendingResult.finish()
                } catch (error: Exception) {
                    Log.w(TAG, "结束 PendingResult 失败", error)
                }
            }
        }
    }

    private companion object {
        private const val TAG: String = "ScoreWidgetProvider"
        private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
