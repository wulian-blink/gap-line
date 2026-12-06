package com.gaokao.score.app.ui.history

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.motionDuration
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Stats
import com.gaokao.score.core.Subject

/**
 * 多选态下能做的事。
 *
 * 写成枚举而不是"顶部直接摆三个按钮"，是因为以后动作会越来越多（用户明确要求留扩展位）：
 * 新增一个动作 = 加一个枚举项 + 在 [onAction] 的 when 里补一支，UI 不用改。
 */
internal enum class HistoryAction(
    val label: String,
    val icon: ImageVector,
    /** 至少选中几条才可用。 */
    val minSelection: Int,
) {
    DELETE("删除", Icons.Filled.Delete, 1),
    COMPARE("对比", Icons.Filled.CompareArrows, 2),
    EXPORT("导出", Icons.Filled.IosShare, 1),
}

/**
 * 趋势页：总分走势 + 待补全 + 历史记录。
 *
 * 交互：
 * - 点一条记录 → 交给 AppRoot 载入录入页继续编辑（改完按 id 原地更新，不会多出一条）；
 * - 长按 → 进多选态，点一下切换选中，顶部条给删除/对比/导出。
 */
@Composable
public fun HistoryScreen(
    snapshot: ScoreService.Snapshot,
    onOpenRecord: (ScoreSheet) -> Unit,
    onDeleteRecords: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val basis = snapshot.basis

    // snapshot.sheets 是"日期升序 + 同一天按录入顺序"，反转就是"新→旧、同一天后记的在前"。
    // 不要再 sortedByDescending：稳定排序会让同一天的两条保持旧在前，顺序看起来是错的。
    val complete = remember(snapshot.sheets) {
        snapshot.sheets.asReversed().filter { it.isComplete }
    }
    val incomplete = remember(snapshot.sheets) {
        snapshot.sheets.asReversed().filterNot { it.isComplete }
    }

    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var compareOpen by remember { mutableStateOf(false) }

    fun exitSelection() {
        selecting = false
        selectedIds = emptySet()
    }

    fun toggle(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    val selectedSheets = remember(selectedIds, complete, incomplete) {
        (complete + incomplete).filter { it.id in selectedIds }
    }

    Column(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(visible = selecting) {
            SelectionBar(
                count = selectedIds.size,
                actions = HistoryAction.entries.filter { selectedIds.size >= it.minSelection },
                onAction = { action ->
                    when (action) {
                        HistoryAction.DELETE -> confirmDelete = true
                        HistoryAction.COMPARE -> compareOpen = true
                        HistoryAction.EXPORT -> exportSelection(context, selectedSheets, basis)
                    }
                },
                onCancel = { exitSelection() },
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text("总分趋势", style = MaterialTheme.typography.titleLarge) }
            item { TrendCard(trend = snapshot.trend, basis = basis) }

            if (incomplete.isNotEmpty()) {
                item { Text("待补全（${incomplete.size} 条）", style = MaterialTheme.typography.titleMedium) }
                itemsIndexed(incomplete, key = { _, sheet -> "inc-" + sheet.id }) { _, sheet ->
                    IncompleteCard(
                        sheet = sheet,
                        selectionMode = selecting,
                        selected = sheet.id in selectedIds,
                        onClick = {
                            if (selecting) toggle(sheet.id) else onOpenRecord(sheet)
                        },
                        onLongClick = {
                            selecting = true
                            selectedIds = selectedIds + sheet.id
                        },
                        modifier = Modifier.animateItem(),
                    )
                }
            }

            item { Text("历史记录（${complete.size} 次）", style = MaterialTheme.typography.titleMedium) }
            if (complete.isEmpty()) {
                item {
                    Text(
                        "还没有填满六科的成绩。填满之后就会出现在这里，并画出趋势。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            itemsIndexed(complete, key = { _, sheet -> "ok-" + sheet.id }) { index, sheet ->
                // 列表是新→旧，所以"上一次"是下标 +1 的那条
                val prev = complete.getOrNull(index + 1)?.total(basis)
                RecordCard(
                    sheet = sheet,
                    basis = basis,
                    prevTotal = prev,
                    selectionMode = selecting,
                    selected = sheet.id in selectedIds,
                    onClick = {
                        if (selecting) toggle(sheet.id) else onOpenRecord(sheet)
                    },
                    onLongClick = {
                        selecting = true
                        selectedIds = selectedIds + sheet.id
                    },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除记录") },
            text = {
                Text("要删除选中的 ${selectedIds.size} 条记录吗？删除后无法恢复。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteRecords(selectedIds)
                        confirmDelete = false
                        exitSelection()
                    },
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            },
        )
    }

    if (compareOpen && selectedSheets.size >= 2) {
        CompareDialog(
            sheets = selectedSheets,
            basis = basis,
            onDismiss = { compareOpen = false },
        )
    }
}

// ---------------- 多选操作条 ----------------

@Composable
private fun SelectionBar(
    count: Int,
    actions: List<HistoryAction>,
    onAction: (HistoryAction) -> Unit,
    onCancel: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "已选 $count 条",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .weight(1f),
            )
            actions.forEach { action ->
                TextButton(onClick = { onAction(action) }) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(action.label, style = MaterialTheme.typography.labelMedium)
                }
            }
            TextButton(onClick = onCancel) {
                Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("取消", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

// ---------------- 列表卡片 ----------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordCard(
    sheet: ScoreSheet,
    basis: ScoreBasis,
    prevTotal: Int?,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val total = sheet.total(basis)
    val delta = prevTotal?.let { total - it }
    Card(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        colors = if (selected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selectionMode) {
                    Checkbox(checked = selected, onCheckedChange = { onClick() })
                    Spacer(Modifier.width(4.dp))
                }
                Text(sheet.date.toString(), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.weight(1f))
                if (delta != null && delta != 0) {
                    Text(
                        text = if (delta > 0) "+$delta" else "$delta",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (delta > 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = "$total",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(8.dp))
            // 六科用固定三列网格：以前是一行 Text 平铺，宽度不够就逐字换行（"化/学/61"竖排）
            SubjectGrid(sheet = sheet, basis = basis)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun IncompleteCard(
    sheet: ScoreSheet,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        colors = if (selected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectionMode) {
                Checkbox(checked = selected, onCheckedChange = { onClick() })
                Spacer(Modifier.width(4.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(sheet.date.toString(), style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = "已填 ${sheet.filledCount}/6 科 · 点一下继续填",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SubjectGrid(sheet: ScoreSheet, basis: ScoreBasis) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Subject.ORDER.chunked(3).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEach { subject ->
                    SubjectCell(
                        subject = subject,
                        sheet = sheet,
                        basis = basis,
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun SubjectCell(
    subject: Subject,
    sheet: ScoreSheet,
    basis: ScoreBasis,
    modifier: Modifier = Modifier,
) {
    val score = sheet.scoreOf(subject)
    Column(modifier = modifier) {
        Text(
            text = subject.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = if (score != null && score.hasValue(basis)) score.value(basis).toString() else "—",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

// ---------------- 对比 ----------------

@Composable
private fun CompareDialog(
    sheets: List<ScoreSheet>,
    basis: ScoreBasis,
    onDismiss: () -> Unit,
) {
    val hScroll = rememberScrollState()
    val labelWidth = 52.dp
    val cellWidth = 68.dp
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("对比 ${sheets.size} 条记录") },
        text = {
            // 整张表一起横向滚动（科目列也跟着走），否则每行各自滚动会错位
            Column(modifier = Modifier.horizontalScroll(hScroll)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "科目",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(labelWidth),
                    )
                    sheets.forEach { sheet ->
                        Text(
                            text = "${sheet.date.monthValue}/${sheet.date.dayOfMonth}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.width(cellWidth),
                        )
                    }
                }
                Subject.ORDER.forEach { subject ->
                    val values = sheets.mapNotNull { sheet ->
                        sheet.scoreOf(subject)?.takeIf { it.hasValue(basis) }?.value(basis)
                    }
                    val max = values.maxOrNull()
                    val min = values.minOrNull()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = subject.label,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.width(labelWidth),
                            maxLines = 1,
                        )
                        sheets.forEach { sheet ->
                            val score = sheet.scoreOf(subject)
                            val value = score?.takeIf { it.hasValue(basis) }?.value(basis)
                            Text(
                                text = value?.toString() ?: "—",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (value != null && value == max && max != min) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                                color = when {
                                    value == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    value == min && max != min -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier.width(cellWidth),
                            )
                        }
                    }
                }
                // 总分：只有完整记录才有意义
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "总分",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.width(labelWidth),
                        maxLines = 1,
                    )
                    sheets.forEach { sheet ->
                        Text(
                            text = if (sheet.isComplete) sheet.total(basis).toString() else "—",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.width(cellWidth),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

// ---------------- 导出 ----------------

/** 导出成纯文本，交给系统分享面板（可直接存到文件 / 发给自己）。不写应用私有目录，不需要新权限。 */
private fun exportSelection(context: Context, sheets: List<ScoreSheet>, basis: ScoreBasis) {
    if (sheets.isEmpty()) return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "高考记分导出")
        putExtra(Intent.EXTRA_TEXT, exportText(sheets, basis))
    }
    context.startActivity(Intent.createChooser(intent, "导出选中记录"))
}

private fun exportText(sheets: List<ScoreSheet>, basis: ScoreBasis): String {
    val header = "高考记分导出（${basis.label}口径）· 共 ${sheets.size} 条"
    val body = sheets.joinToString("\n\n") { sheet ->
        val head = if (sheet.isComplete) {
            "${sheet.date}  总分 ${sheet.total(basis)}"
        } else {
            "${sheet.date}  未填完（${sheet.filledCount}/6 科）"
        }
        val line = Subject.ORDER.joinToString(" · ") { subject ->
            val score = sheet.scoreOf(subject)
            val value = if (score != null && score.hasValue(basis)) {
                score.value(basis).toString()
            } else {
                "—"
            }
            subject.label + " " + value
        }
        head + "\n" + line
    }
    return header + "\n\n" + body
}

// ---------------- 趋势图 ----------------

@Composable
private fun TrendCard(trend: List<Stats.TrendPoint>, basis: ScoreBasis) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (trend.isEmpty()) {
                Text(
                    text = "还没有填满六科的成绩。先记一次完整成绩，这里就会画出走势。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            val last = trend.last()
            val delta = if (trend.size >= 2) last.total - trend[trend.size - 2].total else null
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "最近 ${last.total} 分",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (delta != null && delta != 0) {
                    Text(
                        text = if (delta > 0) "比上次 +$delta" else "比上次 $delta",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (delta > 0) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            TrendChart(
                points = trend,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp),
            )
            Spacer(Modifier.height(6.dp))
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
                    last.date.toString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (trend.size == 1) {
                Text(
                    text = "只有一次完整成绩，再记一次就能连成折线。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 折线图：总分走势 + 最新目标线（虚线）。单条记录也能画（一个点）。 */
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

            // 总分折线（只有一个点时画不出来，只有点）
            if (points.size >= 2) {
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
            }
            points.forEachIndexed { index, point ->
                drawCircle(
                    color = dotColor,
                    radius = if (points.size == 1) 6f else 4f,
                    center = Offset(xOf(index), yOf(point.total)),
                )
            }
        }
    }
}
