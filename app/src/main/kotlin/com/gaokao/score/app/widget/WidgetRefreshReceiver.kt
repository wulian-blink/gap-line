package com.gaokao.score.app.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 小组件"刷新"按钮的接收器。
 *
 * 按钮通过 PendingIntent 发一条 [WidgetUpdater.ACTION_REFRESH_WIDGET] 广播到这里，
 * 因为在 RemoteViews 里直接刷新数据是做不到的（RemoteViews 只能改视图）。
 * 这个 receiver 在 AndroidManifest.xml 里被注册为 exported="false"：
 * PendingIntent 由本应用创建，触发时仍以本应用身份发送广播，所以不需要导出。
 */
public class WidgetRefreshReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action: String? = intent?.action
        if (action != WidgetUpdater.ACTION_REFRESH_WIDGET) return

        val pendingResult: BroadcastReceiver.PendingResult? = try {
            goAsync()
        } catch (error: Throwable) {
            Log.w(TAG, "goAsync 不可用，跳过手动刷新", error)
            null
        }
        val appContext: Context = context.applicationContext
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                WidgetUpdater.refreshAll(appContext)
            } catch (error: Throwable) {
                Log.w(TAG, "手动刷新桌面小组件失败", error)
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
        private const val TAG: String = "WidgetRefreshReceiver"
    }
}
