package com.gaokao.score.app.ui.history

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.MotionTier
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.motionDuration
import com.gaokao.score.app.ui.spatial
import com.gaokao.score.app.ui.theme.Spacing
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
    COMPARE("对比", Icons.AutoMirrored.Filled.CompareArrows, 2),
    EXPORT("导出", Icons.Filled.IosShare, 1),
}

/**
 * 卡片内"卡头 ↔ 内容"的呼吸。比卡片内边距（16dp）小一档：
 * 两者之间要能看出是一组，而不是两块独立内容。
 */
private val CardHeadGap = 8.dp

/** 同一行里紧挨着的两块（复选框↔日期、图标↔文字）之间的缝。 */
private val InlineGap = 4.dp

/** 六科网格的行距：六行要读成一个整体，所以比卡片内边距小得多。 */
private val SubjectRowGap = 6.dp

/** 多选操作条：它是工具栏不是内容，内边距和图标都比卡片小一档。 */
private val BarPaddingH = 8.dp
private val BarPaddingV = 4.dp
private val BarIconSize = 18.dp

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

    // Snapshot 里已经分好类（complete 升序、incomplete 新→旧），这里只把完整记录翻成新→旧。
    // 不要自己 sortedByDescending：稳定排序会让同一天的两条保持"旧在前"，顺序看起来是错的。
    val complete = remember(snapshot.complete) { snapshot.complete.asReversed() }
    val incomplete = remember(snapshot.incomplete) { snapshot.incomplete }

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

    // enter/exit 的 lambda 不是 @Composable 上下文，动画规范要先在这里取好再传进去。
    val barSlideSpec = spatial<IntOffset>(MotionTier.Default)
    val barFadeInSpec = effects<Float>(MotionTier.Default)
    val barFadeOutSpec = effects<Float>(MotionTier.Fast)

    Column(modifier = modifier.fillMaxSize()) {
        // 操作条从上方滑进来 + 淡入：直接"砰"出现会让人以为点错了什么，
        // 滑入同时交代了"它从哪来、怎么回去"。退出比进入快一档，不拖住操作。
        AnimatedVisibility(
            visible = selecting,
            enter = slideInVertically(barSlideSpec) { -it } + fadeIn(barFadeInSpec),
            exit = slideOutVertically(barSlideSpec) { -it } + fadeOut(barFadeOutSpec),
        ) {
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
                .padding(horizontal = Spacing.Page),
            contentPadding = PaddingValues(top = Spacing.BetweenCards, bottom = Spacing.Page),
            verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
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
                .padding(horizontal = BarPaddingH, vertical = BarPaddingV),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "已选 $count 条",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .padding(start = BarPaddingH)
                    .weight(1f),
            )
            actions.forEach { action ->
                TextButton(onClick = { onAction(action) }) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = null,
                        modifier = Modifier.size(BarIconSize),
                    )
                    Spacer(Modifier.width(InlineGap))
                    Text(action.label, style = MaterialTheme.typography.labelMedium)
                }
            }
            TextButton(onClick = onCancel) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = null,
                    modifier = Modifier.size(BarIconSize),
                )
                Spacer(Modifier.width(InlineGap))
                Text("取消", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

// ---------------- 列表卡片 ----------------

/**
 * 卡片底色：未选中是 surfaceContainerLow（比页面亮一档，靠色阶分层，不用阴影），
 * 选中是 secondaryContainer。
 *
 * 两态之间用 effects 缓过去而不是硬切：多选时手指一路划过去，
 * 卡片一下亮一下暗会显得很"跳"；同色阶缓变则像"被点亮"。
 */
@Composable
private fun selectionCardColors(selected: Boolean): CardColors {
    val container = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val animated by animateColorAsState(
        targetValue = container,
        animationSpec = effects<Color>(MotionTier.Fast),
        label = "cardContainer",
    )
    return CardDefaults.cardColors(containerColor = animated)
}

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
        shape = MaterialTheme.shapes.medium,
        colors = selectionCardColors(selected),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(Spacing.CardInner)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selectionMode) {
                    Checkbox(checked = selected, onCheckedChange = { onClick() })
                    Spacer(Modifier.width(InlineGap))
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
                    Spacer(Modifier.width(CardHeadGap))
                }
                Text(
                    text = "$total",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(CardHeadGap))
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
        shape = MaterialTheme.shapes.medium,
        colors = selectionCardColors(selected),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.CardInner),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectionMode) {
                Checkbox(checked = selected, onCheckedChange = { onClick() })
                Spacer(Modifier.width(InlineGap))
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
    Column(verticalArrangement = Arrangement.spacedBy(SubjectRowGap)) {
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

// 图表的尺寸与透明度：都是"看得清"层面的取值，集中在这里，调视觉只动一处。
// 线/点用 dp 而不是裸 px：不同密度下粗细要一致，否则高密度屏上点会缩成一粒沙。

/** 折线比目标虚线粗一倍，主次分明。 */
private val TrendLineWidth = 2.5.dp

/** 目标虚线线宽：它是参考线，不能和折线抢注意力。 */
private val TrendTargetWidth = 1.dp

/** 普通数据点半径。 */
private val TrendDotRadius = 3.dp

/** 最新那个点：大一号，因为"现在多少分"是最该先看到的。 */
private val TrendLastDotRadius = 5.dp

/** 最新点外的光晕半径：比点大一圈，但不至于糊成色块。 */
private val TrendHaloRadius = 11.dp

/** 目标虚线的实/虚长度。 */
private val TrendDashOn = 6.dp
private val TrendDashOff = 4.dp

/** 刻度字与绘图区之间的缝。 */
private val TrendTickGap = 6.dp

/** 绘图区贴边的余量：光晕和线头不被画布边缘裁掉。 */
private val TrendEdgePad = 2.dp

/** 线头到达前多早开始"弹"点：给点一个出现的过程，不是硬闪。 */
private val TrendDotFade = 14.dp

/** 图高：够放下 6~8 个点还看得出起伏，再高就把下面的记录挤出首屏。 */
private val TrendChartHeight = 160.dp

/** 面积渐变起点透明度：18% 够看出"下面有块面积"，又不至于盖住目标虚线。 */
private const val TrendAreaAlpha = 0.18f

/** 最新点光晕透明度。 */
private const val TrendHaloAlpha = 0.24f

/** 目标虚线透明度：它是参考，不该比折线更实。 */
private const val TrendTargetAlpha = 0.6f

@Composable
private fun TrendCard(trend: List<Stats.TrendPoint>, basis: ScoreBasis) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(Spacing.CardInner)) {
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

            // transitionSpec 不是 @Composable 上下文：规范要先在组合里取好再传进去。
            val numberFadeSpec = effects<Float>(MotionTier.Default)
            val numberShiftSpec = spatial<IntOffset>(MotionTier.Fast)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 这是整张卡的主数字：新记录进来时淡入 + 小幅竖向位移。
                // 涨了从下面顶上来、跌了从上面落下来 —— 位移方向本身就是"涨/跌"的提示，
                // 比只换一个数字更容易被注意到。
                AnimatedContent(
                    targetState = last.total,
                    transitionSpec = {
                        val direction = if (targetState >= initialState) 1f else -1f
                        val enter = fadeIn(numberFadeSpec) +
                            slideInVertically(numberShiftSpec) { (it * direction).toInt() }
                        // clip = false：数字是"滑进来的"，被容器裁一刀会变成"突然出现"
                        (enter togetherWith fadeOut(numberFadeSpec)) using SizeTransform(clip = false)
                    },
                    label = "recentTotal",
                ) { total ->
                    Text(
                        text = "最近 $total 分",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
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
            Spacer(Modifier.height(CardHeadGap))
            TrendChart(
                points = trend,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(TrendChartHeight),
            )
            Spacer(Modifier.height(CardHeadGap))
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

/**
 * 折线图：面积渐变 + 描边生长 + 目标线标注。
 *
 * 边界：只有 1 条记录时连不成线，画一个点 + 目标虚线；
 * gapToTarget 为空（化/地原始分口径）时不画目标线，图里只有自己的分数。
 */
@Composable
private fun TrendChart(points: List<Stats.TrendPoint>, modifier: Modifier = Modifier) {
    val lineColor = MaterialTheme.colorScheme.primary
    val areaColor = lineColor.copy(alpha = TrendAreaAlpha)
    val haloColor = lineColor.copy(alpha = TrendHaloAlpha)
    val targetColor = MaterialTheme.colorScheme.error.copy(alpha = TrendTargetAlpha)
    // 刻度字统一 labelSmall + onSurfaceVariant：图表里的辅助信息要退到背景层，
    // 用正文色会和折线抢视线。
    val tickStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val textMeasurer = rememberTextMeasurer()

    val totals = remember(points) { points.map { it.total } }
    val lastTarget = remember(points) {
        points.last().let { point -> point.gapToTarget?.let { point.total + it } }
    }
    val maxValue = remember(totals, lastTarget) {
        (totals + listOfNotNull(lastTarget)).max().coerceAtLeast(1)
    }
    val minValue = remember(totals, lastTarget, maxValue) {
        (totals + listOfNotNull(lastTarget)).min().coerceAtMost(maxValue - 1)
    }

    // 只标最高/最低两个刻度：画满三条横线会把折线压成背景。
    // 数字得先量出来，才知道左边要留多宽 —— 四位数不预留就会顶到图外。
    val maxTick = remember(maxValue, tickStyle, textMeasurer) {
        textMeasurer.measure(maxValue.toString(), tickStyle)
    }
    val minTick = remember(minValue, tickStyle, textMeasurer) {
        textMeasurer.measure(minValue.toString(), tickStyle)
    }
    val targetLabel = remember(lastTarget, tickStyle, textMeasurer) {
        lastTarget?.let { textMeasurer.measure("目标 $it", tickStyle) }
    }
    val gutter = with(LocalDensity.current) {
        maxOf(maxTick.size.width, minTick.size.width).toFloat() + TrendTickGap.toPx()
    }

    // 描边生长：PathMeasure 从 0 走到 length*progress，线是自己一笔画出来的。
    // 不用 clipRect 擦：擦出来的线头是一刀切，看不出"往哪长"；数据变了重放一次，
    // 也顺便告诉用户"图更新了"。
    val duration = motionDuration(Motion.Slow)
    val grow = remember { Animatable(0f) }
    LaunchedEffect(points, duration) {
        if (duration <= 0) {
            grow.snapTo(1f)
        } else {
            grow.snapTo(0f)
            grow.animateTo(1f, tween(duration, easing = Motion.Decelerate))
        }
    }

    Canvas(modifier = modifier) {
        val gap = TrendTickGap.toPx()
        val edge = TrendEdgePad.toPx()
        val halo = TrendHaloRadius.toPx()
        val left = gutter
        // 右边和上下都要给最新点的光晕留位置：光晕被画布切掉会像渲染错误。
        // 左边由 gutter 让出来（刻度字宽 + 缝），够放下第一个点的光晕。
        val right = size.width - maxOf(edge, halo)
        val top = maxOf(maxTick.size.height / 2f, halo) + edge
        val bottom = size.height - maxOf(maxTick.size.height / 2f, halo) - edge
        val plotWidth = (right - left).coerceAtLeast(1f)
        val plotHeight = (bottom - top).coerceAtLeast(1f)
        val span = (maxValue - minValue).toFloat().coerceAtLeast(1f)

        fun yOf(value: Int): Float = top + plotHeight * (1f - (value - minValue) / span)
        fun xOf(index: Int): Float = if (points.size <= 1) {
            left + plotWidth / 2f
        } else {
            left + plotWidth * index / (points.size - 1)
        }

        fun drawTargetLine() {
            val target = lastTarget ?: return
            val label = targetLabel ?: return
            val targetY = yOf(target)
            drawLine(
                color = targetColor,
                start = Offset(left, targetY),
                end = Offset(right, targetY),
                strokeWidth = TrendTargetWidth.toPx(),
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(TrendDashOn.toPx(), TrendDashOff.toPx()),
                ),
            )
            // 标注默认压在虚线上方；目标正好是最高分时上方没空间，翻到下面，免得被裁掉。
            val above = targetY - label.size.height - gap
            drawText(
                textLayoutResult = label,
                topLeft = Offset(
                    x = right - label.size.width,
                    y = if (above >= 0f) above else targetY + gap,
                ),
            )
        }

        // 刻度：右对齐贴着绘图区左边，不画满格横线
        drawText(
            textLayoutResult = maxTick,
            topLeft = Offset(left - gap - maxTick.size.width, top - maxTick.size.height / 2f),
        )
        drawText(
            textLayoutResult = minTick,
            topLeft = Offset(left - gap - minTick.size.width, bottom - minTick.size.height / 2f),
        )

        val progress = grow.value
        var tipX = left
        val grown = Path()

        if (points.size >= 2) {
            val linePath = Path()
            points.forEachIndexed { index, point ->
                val x = xOf(index)
                val y = yOf(point.total)
                if (index == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
            }
            val measure = PathMeasure()
            measure.setPath(linePath, false)
            val fullLength = measure.length
            measure.getSegment(0f, fullLength * progress, grown, true)
            tipX = measure.getPosition(fullLength * progress).x

            // 面积：整条折线闭合到底边，再裁到线头当前位置。
            // 折线的 x 单调，所以"裁到线头 x"等价于"只填已经画出来的那一段"。
            if (progress > 0f) {
                val areaPath = Path().apply {
                    addPath(linePath)
                    lineTo(xOf(points.lastIndex), bottom)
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

        // 目标线是参考信息，不跟着生长动画走：一进来就该能判断"现在离目标多远"。
        drawTargetLine()

        if (points.size >= 2) {
            drawPath(
                path = grown,
                color = lineColor,
                style = Stroke(
                    width = TrendLineWidth.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }

        // 点：线头走到哪个点，哪个点才弹出来（半径和透明度一起长）。
        // 最后一个点再强调一次：大一号 + 一圈光晕。
        val fadePx = TrendDotFade.toPx()
        points.forEachIndexed { index, point ->
            val center = Offset(xOf(index), yOf(point.total))
            val appear = if (points.size <= 1) {
                // 只有一个点：没有线头可跟，就跟着整体进度淡入
                progress
            } else {
                // 线头离这个点还剩 TrendDotFade 时开始出现，走到它时刚好满；
                // 第一个点就在线头起点上，所以开局它就在
                ((tipX - center.x) / fadePx + 1f).coerceIn(0f, 1f)
            }
            if (appear <= 0f) return@forEachIndexed
            val isLast = index == points.lastIndex
            if (isLast) {
                drawCircle(
                    color = haloColor.copy(alpha = TrendHaloAlpha * appear),
                    radius = TrendHaloRadius.toPx() * appear,
                    center = center,
                )
            }
            drawCircle(
                color = lineColor.copy(alpha = appear),
                radius = (if (isLast) TrendLastDotRadius else TrendDotRadius).toPx() * appear,
                center = center,
            )
        }
    }
}
