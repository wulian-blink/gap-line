package com.gaokao.score.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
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
            GaokaoTheme {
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
