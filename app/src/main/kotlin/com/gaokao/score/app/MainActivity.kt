package com.gaokao.score.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gaokao.score.app.data.AppDataState
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.ui.AppRoot
import com.gaokao.score.app.ui.theme.GaokaoTheme

public class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // targetSdk 35 起系统强制边到边，这里显式声明（等价于告诉系统"我自己处理 Insets"）：
        // 内容区留白交给 Scaffold 的 contentWindowInsets，底部导航栏自己吃 navigationBars。
        // 不要再写 window.statusBarColor —— API 35 起已废弃且不生效。
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            // 外观设置（跟随壁纸取色 / 纯黑）存在 DataStore 里，主题要读到它，
            // 所以这一份订阅放在主题外层；AppRoot 内部订阅的是同一份数据（DataStore 有缓存，
            // 不会重复读盘）。
            val repository = remember { AppRepository.get(applicationContext) }
            val dataState by repository.state.collectAsStateWithLifecycle(initialValue = AppDataState.Loading)
            val settings = (dataState as? AppDataState.Ready)?.data?.settings
            GaokaoTheme(
                dynamicColor = settings?.dynamicColor == true,
                pureBlack = settings?.pureBlack == true,
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppRoot()
                }
            }
        }
    }
}
