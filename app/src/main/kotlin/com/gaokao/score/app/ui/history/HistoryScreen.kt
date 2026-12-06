package com.gaokao.score.app.ui.history

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.motionDuration
import com.gaokao.score.core.Stats
import kotlinx.coroutines.launch

/** 趋势页：总分走势折线 + 历史记录列表。 */
@Composable
public fun HistoryScreen(
    snapshot: ScoreService.Snapshot,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val scope = rememberCoroutineScope()
    val trend = snapshot.trend

    // 排序只在数据变化时做一次：原来写在 items() 参数里，每次重组都会重排一遍。
    val sheets = remember(snapshot.sheets) { snapshot.sheets.sortedByDescending { it.date } }

    LazyColumn(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("总分趋势", style = MaterialTheme.typography.titleLarge)
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    if (trend.size < 2) {
                        Text(
                            "至少需要两次记录才能画出趋势。先再记一次成绩吧。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        TrendChart(
                            points = trend,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                trend.first().date.toString(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                trend.last().date.toString(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        item {
            Text("历史记录（${snapshot.sheets.size} 次）", style = MaterialTheme.typography.titleMedium)
        }
        // key 用记录 id：删除一条时只有那一条消失，其余条目不会重新绑定；
        // animateItem() 让删除/新增有淡入淡出和让位位移。
        items(sheets, key = { it.id }) { sheet ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateItem(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sheet.date.toString(), style = MaterialTheme.typography.bodyMedium)
                        Row {
                            sheet.scores.values.sortedBy { it.subject.ordinal }.forEach { s ->
                                Text(
                                    text = "${s.subject.label}${s.value(snapshot.basis)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(end = 6.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = "${sheet.total(snapshot.basis)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(
                        onClick = {
                            scope.launch {
                                repository.update { data ->
                                    data.copy(sheets = data.sheets.filterNot { it.id == sheet.id })
                                }
                            }
                        },
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "删除这条记录")
                    }
                }
            }
        }
    }
}

/** 折线图：总分走势 + 最新目标线（虚线）。 */
@Composable
private fun TrendChart(points: List<Stats.TrendPoint>, modifier: Modifier = Modifier) {
    val lineColor = MaterialTheme.colorScheme.primary
    val dotColor = MaterialTheme.colorScheme.primary
    val targetColor = MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant

    val totals = remember(points) { points.map { it.total } }
    val lastTarget = remember(points) {
        points.last().let { p -> p.gapToTarget?.let { p.total + it } }
    }
    val maxValue = remember(totals, lastTarget) {
        (totals + listOfNotNull(lastTarget)).max().coerceAtLeast(1)
    }
    val minValue = remember(totals, lastTarget, maxValue) {
        (totals + listOfNotNull(lastTarget)).min().coerceAtMost(maxValue - 1)
    }

    // 折线从左到右"长"出来：数据变了就重放一次，比整张图瞬间闪更容易看出"更新了"。
    val duration = motionDuration(Motion.Slow)
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(points, duration) {
        if (duration <= 0) {
            reveal.snapTo(1f)
        } else {
            reveal.snapTo(0f)
            reveal.animateTo(1f, tween(duration, easing = Motion.Decelerate))
        }
    }

    Canvas(modifier = modifier) {
        val padX = 12.dp.toPx()
        val padY = 12.dp.toPx()
        val width = size.width - padX * 2
        val height = size.height - padY * 2
        val span = (maxValue - minValue).toFloat().coerceAtLeast(1f)

        fun yOf(value: Int): Float = padY + height * (1f - (value - minValue) / span)
        fun xOf(index: Int): Float =
            if (points.size <= 1) padX + width / 2 else padX + width * index / (points.size - 1)

        clipRect(right = size.width * reveal.value) {
            // 三条水平参考线
            for (i in 0..2) {
                val y = padY + height * i / 2f
                drawLine(
                    color = gridColor,
                    start = Offset(padX, y),
                    end = Offset(padX + width, y),
                    strokeWidth = 1f,
                )
            }

            // 目标线（虚线）
            if (lastTarget != null) {
                drawLine(
                    color = targetColor,
                    start = Offset(padX, yOf(lastTarget)),
                    end = Offset(padX + width, yOf(lastTarget)),
                    strokeWidth = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)),
                )
            }

            // 总分折线
            val path = Path()
            points.forEachIndexed { index, point ->
                val x = xOf(index)
                val y = yOf(point.total)
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = lineColor,
                style = Stroke(width = 3f, cap = StrokeCap.Round),
            )
            points.forEachIndexed { index, point ->
                drawCircle(
                    color = dotColor,
                    radius = 4f,
                    center = Offset(xOf(index), yOf(point.total)),
                )
            }
        }
    }
}
