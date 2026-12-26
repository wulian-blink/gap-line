package com.gaokao.score.app.ui.history

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.components.formatSigned
import com.gaokao.score.app.ui.motionTween
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.app.ui.theme.gapColor
import com.gaokao.score.core.Assessment
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectComparison
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** 一个 KPI 小格。 */
public data class KpiItem(
    public val label: String,
    public val value: String,
    public val color: Color = Color.Unspecified,
    public val caption: String? = null,
    public val captionColor: Color = Color.Unspecified,
)

/** 趋势页顶部的 4 个关键数字：数字先给结论，图再看走势。 */
@Composable
public fun KpiStrip(items: List<KpiItem>, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            items.forEach { item ->
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Text(
                        text = item.value,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (item.color == Color.Unspecified) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            item.color
                        },
                        maxLines = 1,
                    )
                    item.caption?.let { caption ->
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (item.captionColor == Color.Unspecified) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                item.captionColor
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** 折线图卡片：标题 + 图 + 日期 + 口径说明。 */
@Composable
public fun TrendChartCard(
    title: String,
    values: List<Int>,
    dates: List<LocalDate>,
    target: Int?,
    note: String,
    modifier: Modifier = Modifier,
    targetValues: List<Int?>? = null,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(Spacing.CardInner)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (values.isEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "还没有足够的数据画出走势。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            Spacer(Modifier.height(6.dp))
            val description = if (values.size <= 5) {
                "$title：${values.joinToString("→")}" + (target?.let { "，目标 $it" } ?: "")
            } else {
                val max = values.max()
                val min = values.min()
                "$title：最近 ${values.size} 次，最近 ${values.last()}，最高 $max，最低 $min" +
                    (target?.let { "，目标 $it" } ?: "")
            }
            TrendLineChart(
                values = values,
                target = target,
                targetValues = targetValues,
                description = description,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp),
            )
            Spacer(Modifier.height(6.dp))
            if (dates.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val shown = if (dates.size <= 4) {
                        dates
                    } else {
                        listOf(dates.first(), dates.last())
                    }
                    shown.forEach { date ->
                        Text(
                            text = shortDate(date),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (note.isNotBlank()) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** 折线图：nice 刻度 + 网格 + 目标线 + 关键点数值。 */
@Composable
public fun TrendLineChart(
    values: List<Int>,
    target: Int?,
    description: String,
    modifier: Modifier = Modifier,
    targetValues: List<Int?>? = null,
) {
    if (values.isEmpty()) return
    val lineColor = MaterialTheme.colorScheme.primary
    val areaColor = lineColor.copy(alpha = 0.16f)
    val haloColor = lineColor.copy(alpha = 0.22f)
    val targetColor = MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
    val gridColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)
    val tickStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val valueStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val textMeasurer = rememberTextMeasurer()

    val all = values + listOfNotNull(target) + (targetValues.orEmpty().filterNotNull())
    val minValue = all.min()
    val maxValue = all.max()
    val step = niceStep(minValue, maxValue)
    val lo = floorDiv(minValue, step) * step
    val rawHi = ceilDiv(maxValue, step) * step
    val hi = if (rawHi <= lo) lo + step else rawHi
    val ticks = (lo..hi step step).toList()
    val tickLabels = remember(ticks, tickStyle, textMeasurer) {
        ticks.map { textMeasurer.measure(it.toString(), tickStyle) }
    }
    val lastTarget = targetValues?.lastOrNull { it != null } ?: target
    val targetLabel = remember(lastTarget, tickStyle, textMeasurer) {
        lastTarget?.let { textMeasurer.measure("当前目标 $it", tickStyle) }
    }
    val valueLabels = remember(values, valueStyle, textMeasurer) {
        values.map { textMeasurer.measure(it.toString(), valueStyle) }
    }
    val labelIndices = remember(values) {
        if (values.size <= 5) {
            values.indices.toSet()
        } else {
            setOfNotNull(
                values.indices.maxByOrNull { values[it] },
                values.indices.minByOrNull { values[it] },
                values.lastIndex,
            )
        }
    }
    val gutter = with(LocalDensity.current) {
        (tickLabels.maxOfOrNull { it.size.width } ?: 0).toFloat() + 6.dp.toPx()
    }

    val growSpec = motionTween<Float>(Motion.Slow, easing = Motion.Decelerate)
    val grow = remember { Animatable(0f) }
    LaunchedEffect(values, growSpec) {
        grow.snapTo(0f)
        grow.animateTo(1f, growSpec)
    }

    Canvas(
        modifier = modifier.semantics { contentDescription = description },
    ) {
        val w = size.width
        val h = size.height
        val edge = 2.dp.toPx()
        val halo = 10.dp.toPx()
        val tickHeight = tickLabels.firstOrNull()?.size?.height ?: 0
        val top = maxOf(tickHeight / 2f, halo) + edge
        val bottom = h - maxOf(tickHeight / 2f, halo) - edge
        val left = gutter
        val right = w - maxOf(edge, halo)
        val plotWidth = (right - left).coerceAtLeast(1f)
        val plotHeight = (bottom - top).coerceAtLeast(1f)
        val span = (hi - lo).toFloat().coerceAtLeast(1f)

        fun yOf(value: Int): Float = top + plotHeight * (1f - (value - lo) / span)
        fun xOf(index: Int): Float = if (values.size <= 1) {
            left + plotWidth / 2f
        } else {
            left + plotWidth * index / (values.size - 1)
        }

        // 网格与刻度：低对比，别把折线压成背景。
        ticks.forEachIndexed { index, tick ->
            val y = yOf(tick)
            drawLine(
                color = gridColor,
                start = Offset(left, y),
                end = Offset(right, y),
                strokeWidth = 1.dp.toPx(),
            )
            val label = tickLabels[index]
            drawText(
                textLayoutResult = label,
                topLeft = Offset(left - 6.dp.toPx() - label.size.width, y - label.size.height / 2f),
            )
        }

        // 目标虚线：有逐点历史目标时画随时间推进的目标虚线折线（封顶段断开）；否则画单一参考线。
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        if (!targetValues.isNullOrEmpty()) {
            var seg = Path()
            var hasOpen = false
            values.indices.forEach { idx ->
                val tv = targetValues.getOrNull(idx)
                if (tv != null) {
                    val px = xOf(idx)
                    val py = yOf(tv)
                    if (!hasOpen) { seg.moveTo(px, py); hasOpen = true } else seg.lineTo(px, py)
                } else {
                    if (hasOpen) {
                        drawPath(seg, color = targetColor, style = Stroke(width = 1.2.dp.toPx(), pathEffect = dash))
                        seg = Path()
                        hasOpen = false
                    }
                }
            }
            if (hasOpen) {
                drawPath(seg, color = targetColor, style = Stroke(width = 1.2.dp.toPx(), pathEffect = dash))
            }
            val lastNonNull = targetValues.lastOrNull { it != null } ?: target
            lastNonNull?.let { t ->
                targetLabel?.let { label ->
                    val y = yOf(t)
                    val above = y - label.size.height - 4.dp.toPx()
                    drawText(
                        textLayoutResult = label,
                        topLeft = Offset(x = right - label.size.width, y = if (above >= top) above else y + 4.dp.toPx()),
                    )
                }
            }
        } else {
            target?.let { t ->
                val y = yOf(t)
                drawLine(
                    color = targetColor,
                    start = Offset(left, y),
                    end = Offset(right, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dash,
                )
                targetLabel?.let { label ->
                    val above = y - label.size.height - 4.dp.toPx()
                    drawText(
                        textLayoutResult = label,
                        topLeft = Offset(
                            x = right - label.size.width,
                            y = if (above >= top) above else y + 4.dp.toPx(),
                        ),
                    )
                }
            }
        }

        val progress = grow.value
        var tipX = left
        val grown = Path()

        if (values.size >= 2) {
            val linePath = Path()
            values.forEachIndexed { index, value ->
                val x = xOf(index)
                val y = yOf(value)
                if (index == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
            }
            val measure = PathMeasure()
            measure.setPath(linePath, false)
            val fullLength = measure.length
            measure.getSegment(0f, fullLength * progress, grown, true)
            tipX = measure.getPosition(fullLength * progress).x

            if (progress > 0f) {
                val areaPath = Path().apply {
                    addPath(linePath)
                    lineTo(xOf(values.lastIndex), bottom)
                    lineTo(xOf(0), bottom)
                    close()
                }
                clipRect(right = tipX) {
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(areaColor, Color.Transparent),
                            startY = top,
                            endY = bottom,
                        ),
                    )
                }
            }
        }

        if (values.size >= 2) {
            drawPath(
                path = grown,
                color = lineColor,
                style = Stroke(
                    width = 2.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }

        val fadePx = 14.dp.toPx()
        values.forEachIndexed { index, value ->
            val center = Offset(xOf(index), yOf(value))
            val appear = if (values.size <= 1) {
                progress
            } else {
                ((tipX - center.x) / fadePx + 1f).coerceIn(0f, 1f)
            }
            if (appear <= 0f) return@forEachIndexed
            val isLast = index == values.lastIndex
            if (isLast) {
                drawCircle(
                    color = haloColor.copy(alpha = 0.22f * appear),
                    radius = 10.dp.toPx() * appear,
                    center = center,
                )
            }
            drawCircle(
                color = lineColor.copy(alpha = appear),
                radius = (if (isLast) 4.5.dp else 2.5.dp).toPx() * appear,
                center = center,
            )
        }

        // 关键点数值：点少全标，点多只标最高/最低/最近。
        if (progress >= 1f) {
            labelIndices.forEach { index ->
                val label = valueLabels[index]
                val center = Offset(xOf(index), yOf(values[index]))
                val above = center.y - label.size.height - 4.dp.toPx()
                drawText(
                    textLayoutResult = label,
                    topLeft = Offset(
                        x = (center.x - label.size.width / 2f).coerceIn(left, right - label.size.width),
                        y = if (above >= top) above else center.y + 4.dp.toPx(),
                    ),
                )
            }
        }
    }
}

/**
 * 目标差构成：按“实际 − 目标”（该科对总分的贡献）排序的双向条，中心为 0 贡献。
 *
 * 符号口径统一：贡献 = 实际 − 目标（负 = 拉低总分 = 红，正 = 拉高总分 = 绿）。
 * 底部展示同时换算成核心口径 `totalDelta = 目标 − 实际`（用 `formatDelta` 显示「还差 N / 超出 N / 持平」），
 * 不再出现「合计 -20  目标差 20」这种同屏正负相反、看不懂谁是谁的数字。
 */
@Composable
public fun TargetGapComposition(
    assessment: Assessment,
    onOpenSubject: (Subject) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = assessment.subjects
        .filter { it.hasTarget && it.delta != null }
        .sortedByDescending { it.delta ?: 0 }
    val maxAbs = rows.maxOfOrNull { abs(it.delta ?: 0) }?.coerceAtLeast(1) ?: 1
    val netContribution = rows.sumOf { -(it.delta ?: 0) }
    val netAsDelta = -netContribution // 与 assessment.totalDelta 同口径

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.CardInner),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = "目标差构成", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = "左红 = 比目标低（拉低总分），右绿 = 比目标高（拉高总分）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            rows.forEach { item ->
                ContributionRow(item = item, maxAbs = maxAbs, onClick = { onOpenSubject(item.subject) })
            }
            if (rows.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "合计贡献 ${formatSigned(netContribution)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    val headline = when {
                        assessment.isCapped && assessment.totalDelta == null -> "已超最高档"
                        netAsDelta != assessment.totalDelta && !assessment.isCapped ->
                            formatSigned(assessment.totalDelta ?: 0).let { "总差距 $it（部分科无目标）" }
                        netAsDelta > 0 -> "还差 $netAsDelta 分"
                        netAsDelta < 0 -> "超出 ${-netAsDelta} 分"
                        else -> "正好压线"
                    }
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = gapColor(assessment.totalDirection, assessment.totalLevel),
                    )
                }
            }
        }
    }
}

@Composable
private fun ContributionRow(
    item: SubjectComparison,
    maxAbs: Int,
    onClick: () -> Unit,
) {
    val contribution = -(item.delta ?: 0) // 实际 − 目标：负=拉低(红)，正=拉高(绿)
    val direction = when {
        contribution < 0 -> com.gaokao.score.core.Direction.GAP
        contribution > 0 -> com.gaokao.score.core.Direction.EXCEED
        else -> com.gaokao.score.core.Direction.EVEN
    }
    val color = gapColor(direction, item.level)
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val centerColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "查看${item.subject.label}", role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.subject.label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.width(52.dp),
            )
            Text(
                text = if (contribution > 0) "+$contribution" else contribution.toString(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = color,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${item.actual} / ${item.target ?: "—"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .semantics { contentDescription = "${item.subject.label}贡献 $contribution" },
        ) {
            val w = size.width
            val h = size.height
            val center = w / 2f
            val half = w / 2f
            val radius = CornerRadius(h / 2f, h / 2f)
            drawRoundRect(color = trackColor, size = Size(w, h), cornerRadius = radius)
            drawLine(color = centerColor, start = Offset(center, 0f), end = Offset(center, h), strokeWidth = 1.dp.toPx())
            val length = half * (abs(contribution).toFloat() / maxAbs).coerceIn(0f, 1f)
            if (contribution < 0) {
                drawRoundRect(color = color, topLeft = Offset(center - length, 0f), size = Size(length, h), cornerRadius = radius)
            } else if (contribution > 0) {
                drawRoundRect(color = color, topLeft = Offset(center, 0f), size = Size(length, h), cornerRadius = radius)
            }
        }
    }
}

/** 六科统计表（完整考试）：科目 / 最近 / 平均 / 最高 / 最低。 */
@Composable
public fun SubjectStatsTable(
    snapshot: com.gaokao.score.app.data.ScoreService.Snapshot,
    onOpenSubject: (Subject) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(Spacing.CardInner)) {
            Text(
                text = "六科统计",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "只统计六科完整考试",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TableCell("科目", weight = 0.9f, header = true)
                TableCell("最近", weight = 1f, header = true)
                TableCell("平均", weight = 1f, header = true)
                TableCell("最高", weight = 1f, header = true)
                TableCell("最低", weight = 1f, header = true)
            }
            Subject.ORDER.forEachIndexed { index, subject ->
                val summary = snapshot.subjectStatsComplete[subject]
                val latest = summary?.latest?.value
                val average = summary?.average
                val max = summary?.max
                val min = summary?.min
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            onClickLabel = "查看${subject.label}",
                            role = Role.Button,
                            onClick = { onOpenSubject(subject) },
                        )
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TableCell(subject.label, weight = 0.9f)
                    TableCell(latest?.toString() ?: "—", weight = 1f)
                    TableCell(average?.let { String.format(Locale.US, "%.1f", it) } ?: "—", weight = 1f)
                    TableCell(max?.toString() ?: "—", weight = 1f)
                    TableCell(min?.toString() ?: "—", weight = 1f)
                }
            }
        }
    }
}

@Composable
private fun RowScope.TableCell(
    text: String,
    weight: Float,
    header: Boolean = false,
) {
    Text(
        text = text,
        style = if (header) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodyMedium,
        color = if (header) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = Modifier.weight(weight),
    )
}

private fun shortDate(date: LocalDate): String =
    String.format(Locale.US, "%02d-%02d", date.monthValue, date.dayOfMonth)

private fun niceStep(minValue: Int, maxValue: Int): Int {
    val candidates = listOf(1, 2, 5, 10, 20, 25, 50, 100)
    for (step in candidates) {
        val lo = floorDiv(minValue, step) * step
        val hi = ceilDiv(maxValue, step) * step
        val intervals = (hi - lo) / step
        // 只有一个点时 min == max，2 个刻度就够；1 个间隔也能形成“上下留白”的刻度。
        if (intervals in 1..5) return step
    }
    return 100
}

private fun floorDiv(value: Int, divisor: Int): Int =
    floor(value.toDouble() / divisor).toInt()

private fun ceilDiv(value: Int, divisor: Int): Int =
    ceil(value.toDouble() / divisor).toInt()
