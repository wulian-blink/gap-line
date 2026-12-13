package com.gaokao.score.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.gaokao.score.app.ui.LocalMotionScale
import com.gaokao.score.app.ui.rememberSystemMotionScale

/**
 * 全局主题。
 *
 * 三件事在这里一次性定下来：
 * 1. **完整色板**（[LightScheme] / [DarkScheme]）：48 个角色全给，不再让 material3 的
 *    基线紫漏进 outline / surfaceContainer* / tertiary。
 * 2. **M3 Expressive 主题**：用 [MaterialExpressiveTheme] 而不是 MaterialTheme，
 *    组件默认走 M3 Expressive 的形态与动效（[MotionScheme.expressive]），
 *    这样 Chip / NavigationBar / 进度条 / 对话框的动画都是规范里的那一套，
 *    不用每个组件单独调。
 * 3. **两个可选外观**：跟随壁纸取色（Android 12+ Material You）与纯黑（OLED）。
 *    两者都由设置页写入，默认关闭——这是学习类 App，品牌绿是识别度的一部分。
 */
@Composable
public fun GaokaoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    /** Android 12+ 从壁纸取色（Material You）。 */
    dynamicColor: Boolean = false,
    /** 深色模式下用纯黑背景（OLED 省电）。 */
    pureBlack: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val baseScheme = remember(darkTheme, dynamicColor) {
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            darkTheme -> DarkScheme
            else -> LightScheme
        }
    }
    val scheme = remember(baseScheme, darkTheme, pureBlack) {
        if (darkTheme && pureBlack) baseScheme.toPureBlack() else baseScheme
    }
    val gapPalette = if (darkTheme) DarkGapPalette else LightGapPalette

    val view = LocalView.current
    if (!view.isInEditMode) {
        val contextForWindow = LocalContext.current
        SideEffect {
            val window = (contextForWindow as? Activity)?.window ?: return@SideEffect
            // 状态栏/导航栏底色从 API 35 起由系统接管（window.statusBarColor 已废弃且无效，
            // 透明由 enableEdgeToEdge() 负责），这里只留"图标明暗跟随 App 深浅色"这一件事。
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    val motionScale = rememberSystemMotionScale()
    CompositionLocalProvider(
        LocalGapPalette provides gapPalette,
        LocalMotionScale provides motionScale,
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            shapes = GaokaoShapes,
            typography = GaokaoTypography,
            content = content,
        )
    }
}

/**
 * 纯黑（OLED）：不是把 surface 一黑了事。
 *
 * 纯黑背景上如果卡片也是纯黑，层级就没了；而品牌色留在纯黑上会显得刺眼。
 * 所以是三层：页面 #000 → 卡片 #0B0F0E / #121514 → 浮层 #191C1B / #232624，
 * 同时把 primary/secondary 压暗 6~10%、onSurface 压暗 12%（避免纯白字在纯黑上的光晕）。
 */
private fun ColorScheme.toPureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0B0F0E),
    surfaceContainer = Color(0xFF121514),
    surfaceContainerHigh = Color(0xFF191C1B),
    surfaceContainerHighest = Color(0xFF232624),
    surfaceBright = Color(0xFF2C302E),
    primary = lerp(primary, Color.Black, 0.10f),
    secondary = lerp(secondary, Color.Black, 0.06f),
    tertiary = lerp(tertiary, Color.Black, 0.06f),
    onSurface = lerp(onSurface, Color.Black, 0.12f),
    onBackground = lerp(onBackground, Color.Black, 0.12f),
);
