package com.gaokao.score.app.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * 分数变化的颜色：涨 = 品牌绿（primary），跌 = 红（error）。
 * 首页/趋势/记录卡以前各写了一份同名函数，现在统一从这里取。
 */
@Composable
public fun scoreChangeColor(delta: Int?): Color = when {
    delta == null -> Color.Unspecified
    delta > 0 -> MaterialTheme.colorScheme.primary
    delta < 0 -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** 排名变化的颜色是反的：名次变小 = 进步 = 绿。 */
@Composable
public fun rankChangeColor(delta: Int?): Color = when {
    delta == null -> Color.Unspecified
    delta < 0 -> MaterialTheme.colorScheme.primary
    delta > 0 -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
