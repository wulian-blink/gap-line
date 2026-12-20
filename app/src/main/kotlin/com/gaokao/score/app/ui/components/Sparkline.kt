package com.gaokao.score.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * 首页单科页的迷你趋势：只画最近几次分数和目标线，不放坐标轴。
 * 完整的刻度/标签/交互在趋势单科页，这里只负责“最近三次大概什么样”。
 */
@Composable
public fun Sparkline(
    values: List<Int>,
    target: Int?,
    modifier: Modifier = Modifier,
    description: String = "",
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val targetColor = MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
    val all = values + listOfNotNull(target)
    if (all.isEmpty()) return
    val maxValue = all.max()
    val minValue = all.min()
    val span = (maxValue - minValue).coerceAtLeast(1)
    val topPad = span * 0.18f
    val bottomPad = span * 0.18f
    val lo = minValue - bottomPad
    val hi = maxValue + topPad

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .semantics { if (description.isNotBlank()) contentDescription = description },
    ) {
        val w = size.width
        val h = size.height
        fun yOf(v: Float): Float = h - (v - lo) / (hi - lo) * h

        target?.let { t ->
            val y = yOf(t.toFloat())
            drawLine(
                color = targetColor,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
            )
        }

        if (values.isNotEmpty()) {
            fun xOf(index: Int): Float = if (values.size == 1) {
                w / 2f
            } else {
                w * index / (values.size - 1).toFloat()
            }
            if (values.size >= 2) {
                val path = Path()
                values.forEachIndexed { index, value ->
                    val x = xOf(index)
                    val y = yOf(value.toFloat())
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(
                    path = path,
                    color = lineColor,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
            values.forEachIndexed { index, value ->
                drawCircle(
                    color = lineColor,
                    radius = if (index == values.lastIndex) 3.5.dp.toPx() else 2.dp.toPx(),
                    center = Offset(xOf(index), yOf(value.toFloat())),
                )
            }
        }
    }
}
