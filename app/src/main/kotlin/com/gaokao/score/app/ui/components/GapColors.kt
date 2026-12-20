package com.gaokao.score.app.ui.components

/**
 * 差距文案。
 *
 * 颜色不在这里了：色板要跟着主题（深浅色 / 动态取色）走，
 * 统一由 ui/theme/GapPalette.kt 的 gapColor() 提供。
 */

/** 把差值格式化成 "还差 19" / "超出 12" / "持平"。 */
public fun formatDelta(delta: Int?): String = when {
    delta == null -> "—"
    delta > 0 -> "还差 $delta"
    delta < 0 -> "超出 ${-delta}"
    else -> "持平"
}

/** 带符号的分数变化：+8 / -30 / 0。 */
public fun formatSigned(value: Int): String = if (value > 0) "+$value" else value.toString()
