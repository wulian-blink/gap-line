package com.gaokao.score.app.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.gaokao.score.core.Direction
import com.gaokao.score.core.Level

/**
 * 差距/超出的配色：低于目标=红，高于目标=绿，各按色阶深浅分三档。
 * 深色背景用较亮的一档，保证对比度。
 */
@Composable
public fun gapColor(direction: Direction, level: Level, dark: Boolean = false): Color = when (direction) {
    Direction.EXCEED -> when (level) {
        Level.NONE -> Color(0xFF607D8B)
        Level.LIGHT -> if (dark) Color(0xFF81C784) else Color(0xFF66BB6A)
        Level.MEDIUM -> if (dark) Color(0xFF4CAF50) else Color(0xFF2E7D32)
        Level.DEEP -> if (dark) Color(0xFF2E7D32) else Color(0xFF1B5E20)
    }
    Direction.GAP -> when (level) {
        Level.NONE -> Color(0xFF607D8B)
        Level.LIGHT -> if (dark) Color(0xFFE57373) else Color(0xFFEF5350)
        Level.MEDIUM -> if (dark) Color(0xFFE53935) else Color(0xFFC62828)
        Level.DEEP -> if (dark) Color(0xFFC62828) else Color(0xFF8E0E0E)
    }
    Direction.EVEN -> MaterialTheme.colorScheme.outline
}

/** 把差值格式化成 "+19" / "−12" / "持平"。 */
public fun formatDelta(delta: Int?): String = when {
    delta == null -> "—"
    delta > 0 -> "还差 $delta"
    delta < 0 -> "超出 ${-delta}"
    else -> "持平"
}
