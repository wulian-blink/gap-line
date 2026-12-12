package com.gaokao.score.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.gaokao.score.core.Direction
import com.gaokao.score.core.Level

/**
 * 语义色：差距（红）/ 超出（绿），各三档深浅。
 *
 * 为什么不直接写死 Color(0xFFC62828) 这类值：那些是 **Material 2 调色板**的颜色，
 * 跟 M3 的色板不是一套色域，放在 M3 界面上会"比主色更饱和、比背景更脏"。
 * 这里改成从同一套 tonal palette 里取 tone：
 * - 差距 = error 色板（红），亮色 45/38/30，深色 80/70/58；
 * - 超出 = primary 色板（绿），亮色 45/38/30，深色 80/72/64。
 *
 * 三档的方向按"视觉强度"排，而不是单纯"越深越好"：
 * 亮色下越深 = 越强（tone 45 → 30）；深色下越亮 = 越强（tone 80 → 58）。
 * 这样两种模式下"深红/深绿"都读作"差得多/超得多"。
 *
 * 对比度（WCAG，对着卡片底 surfaceContainerLow 算）：亮色最低 4.85:1、深色最低 5.3:1，
 * 都过 4.5:1 的正文标准。
 */
public data class GapPalette(
    val gapLight: Color,
    val gapMedium: Color,
    val gapDeep: Color,
    val exceedLight: Color,
    val exceedMedium: Color,
    val exceedDeep: Color,
    /** 没有目标 / 持平时用中性色（取 outline）。 */
    val neutral: Color,
)

internal val LightGapPalette: GapPalette = GapPalette(
    gapLight = Color(0xFFCC2925),
    gapMedium = Color(0xFFB31416),
    gapDeep = Color(0xFF93000A),
    exceedLight = Color(0xFF007962),
    exceedMedium = Color(0xFF006652),
    exceedDeep = Color(0xFF005141),
    neutral = Color(0xFF6F7975),
)

internal val DarkGapPalette: GapPalette = GapPalette(
    gapLight = Color(0xFFFFB4AB),
    gapMedium = Color(0xFFFF897D),
    gapDeep = Color(0xFFFB4C42),
    exceedLight = Color(0xFF5EDBBB),
    exceedMedium = Color(0xFF44C5A5),
    exceedDeep = Color(0xFF23AE90),
    neutral = Color(0xFF89938E),
)

/** 由 [GaokaoTheme] 提供；页面里不判断深浅色，直接读这一份。 */
public val LocalGapPalette = staticCompositionLocalOf { LightGapPalette }

/**
 * 取差距色。
 *
 * 以前这个函数的签名是 `gapColor(direction, level, dark: Boolean)`，于是"深浅色"
 * 这件事被当成参数一层层传下去（HomeScreen 传、GapBar 传、EntryScreen 传），
 * 每个调用点都要自己 isSystemInDarkTheme()。现在深浅色由主题一次性决定。
 */
@Composable
public fun gapColor(direction: Direction, level: Level): Color {
    val palette = LocalGapPalette.current
    return when (direction) {
        Direction.EXCEED -> when (level) {
            Level.NONE -> palette.neutral
            Level.LIGHT -> palette.exceedLight
            Level.MEDIUM -> palette.exceedMedium
            Level.DEEP -> palette.exceedDeep
        }
        Direction.GAP -> when (level) {
            Level.NONE -> palette.neutral
            Level.LIGHT -> palette.gapLight
            Level.MEDIUM -> palette.gapMedium
            Level.DEEP -> palette.gapDeep
        }
        Direction.EVEN -> MaterialTheme.colorScheme.outline
    }
}
