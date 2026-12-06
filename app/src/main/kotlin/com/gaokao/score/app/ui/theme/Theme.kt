package com.gaokao.score.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F6F5C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB8E6D5),
    onPrimaryContainer = Color(0xFF00200F),
    secondary = Color(0xFF4A635A),
    background = Color(0xFFF7FAF8),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFDDE9E3),
    error = Color(0xFFB3261E),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9CD6C0),
    onPrimary = Color(0xFF003825),
    primaryContainer = Color(0xFF00513A),
    onPrimaryContainer = Color(0xFFB8E6D5),
    secondary = Color(0xFFB1CCC1),
    background = Color(0xFF101412),
    surface = Color(0xFF181D1A),
    surfaceVariant = Color(0xFF3F4944),
    error = Color(0xFFF2B8B5),
)

/** 全局主题：Material 3，深浅色跟随系统。 */
@Composable
public fun GaokaoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        val context = LocalContext.current
        SideEffect {
            val window = (context as? Activity)?.window ?: return@SideEffect
            // 状态栏/导航栏底色从 API 35 起由系统接管（window.statusBarColor 已废弃且无效，
            // 透明由 enableEdgeToEdge() 负责），这里只留"图标明暗跟随 App 深浅色"这一件事。
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }
    MaterialTheme(colorScheme = colors, content = content)
}
