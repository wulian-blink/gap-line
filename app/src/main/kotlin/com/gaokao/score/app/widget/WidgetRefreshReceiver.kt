package com.gaokao.score.app.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 小组件「刷新」按钮的接收器（`exported="false"`，只有本应用 PendingIntent 能触发）。
 */
public class WidgetRefreshReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != WidgetUpdater.ACTION_REFRESH_WIDGET) return

        val pendingResult: BroadcastReceiver.PendingResult = try {
            goAsync()
        } catch (error: Exception) {
            Log.w(TAG, "goAsync 不可用，跳过手动刷新", error)
            return
        }
        val appContext: Context = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_000L) {
                    WidgetUpdater.refreshAll(appContext)
                }
            } catch (error: CancellationException) {
                Log.i(TAG, "手动刷新被取消或超时")
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "手动刷新桌面小组件失败", error)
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
        private const val TAG: String = "WidgetRefreshReceiver"
    }
}
