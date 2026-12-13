package com.gaokao.score.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * 完整 M3 色板（48 个角色），由一个种子色推出来。
 *
 * 为什么不是手写十来个角色：
 * 以前这里只写了 primary / background / surface / surfaceVariant 这几个，剩下的角色
 * （outline、surfaceContainer* 五档、tertiary、inverse*、fixed*）全部落回 material3
 * 的**基线紫**默认值。于是同一个界面里，绿色主色配着带紫调的分割线、卡片容器和浮层，
 * 深色模式下尤其明显——这不是"没配全"，是配错了色相。
 *
 * 生成方式（可复现）：种子色 [SEED] 交给 material-color-utilities 的
 * CorePalette.of()，按 M3 (2021 tonal spec) 的角色表取 tone：
 *   primary 40/80、primaryContainer 90/30、surface 99/10、outline 50/60 …
 * 全部是常量，运行时不依赖任何取色库。
 *
 * 想换主色：把 [SEED] 换掉重新生成这 96 个常量即可（不要只改 primary，那会重新出现色相打架）。
 */
private const val SEED: Long = 0xFF1F6F5C

/** 亮色方案：种子 #1F6F5C 的 TonalSpot 色板，tone 取 M3 2021 规范值。 */
internal val LightScheme = lightColorScheme(
    primary = Color(0xFF006B57),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF7DF8D6),
    onPrimaryContainer = Color(0xFF002019),
    inversePrimary = Color(0xFF5EDBBB),
    secondary = Color(0xFF4B635B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCDE9DE),
    onSecondaryContainer = Color(0xFF072019),
    tertiary = Color(0xFF416277),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC5E7FF),
    onTertiaryContainer = Color(0xFF001E2D),
    background = Color(0xFFFBFDFA),
    onBackground = Color(0xFF191C1B),
    surface = Color(0xFFFBFDFA),
    onSurface = Color(0xFF191C1B),
    surfaceVariant = Color(0xFFDBE5DF),
    onSurfaceVariant = Color(0xFF3F4945),
    surfaceTint = Color(0xFF006B57),
    inverseSurface = Color(0xFF2E312F),
    inverseOnSurface = Color(0xFFEFF1EE),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF6F7975),
    outlineVariant = Color(0xFFBFC9C4),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF8FAF7),
    surfaceContainer = Color(0xFFECEEEB),
    surfaceContainerHigh = Color(0xFFE6E9E6),
    surfaceContainerHighest = Color(0xFFE1E3E0),
    surfaceContainerLow = Color(0xFFF2F4F1),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFD8DBD8),
    primaryFixed = Color(0xFF7DF8D6),
    primaryFixedDim = Color(0xFF5EDBBB),
    onPrimaryFixed = Color(0xFF002019),
    onPrimaryFixedVariant = Color(0xFF005141),
    secondaryFixed = Color(0xFFCDE9DE),
    secondaryFixedDim = Color(0xFFB2CCC2),
    onSecondaryFixed = Color(0xFF072019),
    onSecondaryFixedVariant = Color(0xFF344C44),
    tertiaryFixed = Color(0xFFC5E7FF),
    tertiaryFixedDim = Color(0xFFA9CBE2),
    onTertiaryFixed = Color(0xFF001E2D),
    onTertiaryFixedVariant = Color(0xFF284B5E),
)

/** 深色方案：同一套色板的 tone 80/30/10 一侧。 */
internal val DarkScheme = darkColorScheme(
    primary = Color(0xFF5EDBBB),
    onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF005141),
    onPrimaryContainer = Color(0xFF7DF8D6),
    inversePrimary = Color(0xFF006B57),
    secondary = Color(0xFFB2CCC2),
    onSecondary = Color(0xFF1D352E),
    secondaryContainer = Color(0xFF344C44),
    onSecondaryContainer = Color(0xFFCDE9DE),
    tertiary = Color(0xFFA9CBE2),
    onTertiary = Color(0xFF0E3446),
    tertiaryContainer = Color(0xFF284B5E),
    onTertiaryContainer = Color(0xFFC5E7FF),
    background = Color(0xFF191C1B),
    onBackground = Color(0xFFE1E3E0),
    surface = Color(0xFF191C1B),
    onSurface = Color(0xFFE1E3E0),
    surfaceVariant = Color(0xFF3F4945),
    onSurfaceVariant = Color(0xFFBFC9C4),
    surfaceTint = Color(0xFF5EDBBB),
    inverseSurface = Color(0xFFE1E3E0),
    inverseOnSurface = Color(0xFF2E312F),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF89938E),
    outlineVariant = Color(0xFF3F4945),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF363A38),
    surfaceContainer = Color(0xFF1D201F),
    surfaceContainerHigh = Color(0xFF272B29),
    surfaceContainerHighest = Color(0xFF323634),
    surfaceContainerLow = Color(0xFF191C1B),
    surfaceContainerLowest = Color(0xFF0B0F0E),
    surfaceDim = Color(0xFF111413),
    primaryFixed = Color(0xFF7DF8D6),
    primaryFixedDim = Color(0xFF5EDBBB),
    onPrimaryFixed = Color(0xFF002019),
    onPrimaryFixedVariant = Color(0xFF005141),
    secondaryFixed = Color(0xFFCDE9DE),
    secondaryFixedDim = Color(0xFFB2CCC2),
    onSecondaryFixed = Color(0xFF072019),
    onSecondaryFixedVariant = Color(0xFF344C44),
    tertiaryFixed = Color(0xFFC5E7FF),
    tertiaryFixedDim = Color(0xFFA9CBE2),
    onTertiaryFixed = Color(0xFF001E2D),
    onTertiaryFixedVariant = Color(0xFF284B5E),
)
