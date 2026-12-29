package com.gaokao.score.app.ui.history

import android.content.Context
import android.content.Intent
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.MotionTier
import com.gaokao.score.app.ui.components.ScopeLabels
import com.gaokao.score.app.ui.components.ScopePagerScaffold
import com.gaokao.score.app.ui.components.rememberTopBarCollapsed
import com.gaokao.score.app.ui.components.rememberScopePager
import com.gaokao.score.app.ui.components.formatDelta
import com.gaokao.score.app.ui.components.formatSigned
import com.gaokao.score.app.ui.components.rankChangeColor
import com.gaokao.score.app.ui.components.scoreChangeColor
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.app.ui.theme.gapColor
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreEngine
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Stats
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectComparison
import java.util.Locale

/** 多选态下能做的事。 */
internal enum class HistoryAction(
    val label: String,
    val icon: ImageVector,
    val minSelection: Int,
) {
    DELETE("删除", Icons.Filled.Delete, 1),
    COMPARE("对比", Icons.AutoMirrored.Filled.CompareArrows, 2),
    EXPORT("导出", Icons.Filled.IosShare, 1),
}

private val CardHeadGap = 8.dp
private val InlineGap = 4.dp
private val SubjectRowGap = 6.dp
/**
 * 单科卡片内容区的最小高度：默认字号下六科网格两行（12/16 + 14/20 + 12/16）× 2 + 行距 6 = 110。
 * 选中单科后撑住同样的卡片高度，多出来的空间用来放趋势文字。
 */
private val SubjectCardBodyMinHeight = 110.dp
private val FocusScoreWidth = 100.dp
private val FocusScoreGap = 20.dp
private val FocusTrendRowHeight = 28.dp
private val BarPaddingH = 8.dp
private val BarPaddingV = 4.dp
private val BarIconSize = 18.dp

/** 趋势页：总分 + 6 科的“过去”视图，点状二级页左右切换。 */
@Composable
public fun HistoryScreen(
    snapshot: ScoreService.Snapshot,
    scope: Int,
    onScopeChange: (Int) -> Unit,
    onOpenRecord: (ScoreSheet, Subject?) -> Unit,
    onDeleteRecords: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 每个二级页一份列表滚动状态；切页时把新页滚回顶部。
    val listStates = remember { List(ScopeLabels.size) { LazyListState() } }
    val pagerState = rememberScopePager(
        scope = scope,
        onScopeChange = onScopeChange,
        onPageLeft = { index -> listStates[index].scrollToItem(0) },
    )

    // 当前页列表向上滚过 24dp 收起顶部整块，回到顶部才展开；横向滑页途中不动布局。
    val topBarCollapsed = rememberTopBarCollapsed {
        if (pagerState.isScrollInProgress) {
            null
        } else {
            val state = listStates[pagerState.currentPage.coerceIn(0, listStates.lastIndex)]
            if (state.firstVisibleItemIndex > 0) Int.MAX_VALUE else state.firstVisibleItemScrollOffset
        }
    }

    ScopePagerScaffold(
        pagerState = pagerState,
        collapsed = topBarCollapsed,
        onScopeChange = onScopeChange,
        modifier = modifier,
        header = {
            Text(
                text = "趋势",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(
                    start = Spacing.Page,
                    end = Spacing.Page,
                    top = Spacing.Page,
                    bottom = 4.dp,
                ),
            )
        },
    ) { index, pager ->
        if (index == 0) {
            TrendTotalPage(
                snapshot = snapshot,
                listState = listStates[0],
                onOpenRecord = onOpenRecord,
                onDeleteRecords = onDeleteRecords,
                onOpenSubject = { subject ->
                    val target = Subject.ORDER.indexOf(subject) + 1
                    if (target > 0) onScopeChange(target)
                },
            )
        } else {
            TrendSubjectPage(
                snapshot = snapshot,
                subject = Subject.ORDER[index - 1],
                listState = listStates[index],
                onOpenRecord = onOpenRecord,
                onDeleteRecords = onDeleteRecords,
            )
        }
    }
}

@Composable
private fun TrendTotalPage(
    snapshot: ScoreService.Snapshot,
    listState: LazyListState,
    onOpenRecord: (ScoreSheet, Subject?) -> Unit,
    onDeleteRecords: (Set<String>) -> Unit,
    onOpenSubject: (Subject) -> Unit,
) {
    val basis = snapshot.basis
    val complete = remember(snapshot.complete) { snapshot.complete.asReversed() }
    val selection = rememberRecordSelectionState()
    val assessment = snapshot.assessment
    val latest = snapshot.latest

    Column(modifier = Modifier.fillMaxSize()) {
        RecordSelectionHost(
            state = selection,
            allSheets = complete,
            basis = basis,
            onDelete = onDeleteRecords,
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = Spacing.Page),
            contentPadding = PaddingValues(top = Spacing.BetweenCards, bottom = Spacing.Page),
            verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
        ) {
            if (assessment == null || latest == null) {
                item { EmptyTrendCard() }
            } else {
                val improvement = snapshot.improvement
                val targetGapText = if (assessment.isCapped) {
                    "封顶"
                } else {
                    formatDelta(assessment.totalDelta)
                }
                item {
                    KpiStrip(
                        items = listOf(
                            KpiItem("最近总分", latest.total(basis).toString()),
                            KpiItem(
                                label = "较上次",
                                value = improvement?.let { formatSigned(it) } ?: "—",
                            color = scoreChangeColor(improvement),
                            ),
                            KpiItem(
                                label = "目标差",
                                value = targetGapText,
                                color = if (assessment.isCapped) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    gapColor(assessment.totalDirection, assessment.totalLevel)
                                },
                            ),
                            KpiItem("总分排名", latest.totalRank?.toString() ?: "—"),
                        ),
                    )
                }
                item {
                    TrendChartCard(
                        title = "总分趋势",
                        values = snapshot.trend.map { it.total },
                        dates = snapshot.trend.map { it.date },
                        target = assessment.targetTotal,
                        targetValues = snapshot.trend.map { it.targetTotal },
                        note = "只统计六科完整记录；虚线为历次考试当时的目标线",
                    )
                }
                item { TargetGapComposition(assessment = assessment, onOpenSubject = onOpenSubject) }
                item { SubjectStatsTable(snapshot = snapshot, onOpenSubject = onOpenSubject) }
                item {
                    Text(
                        text = "完整考试记录（${complete.size} 次）",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (complete.isEmpty()) {
                    item {
                        Text(
                            text = "还没有六科完整成绩。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                itemsIndexed(complete, key = { _, sheet -> "ok-" + sheet.id }) { index, sheet ->
                    val prev = complete.getOrNull(index + 1)
                    RecordCard(
                        sheet = sheet,
                        basis = basis,
                        prevTotal = prev?.total(basis),
                        prevSheet = prev,
                        selectionMode = selection.selecting,
                        selected = sheet.id in selection.selectedIds,
                        onClick = {
                            if (selection.selecting) selection.toggle(sheet.id) else onOpenRecord(sheet, null)
                        },
                        onLongClick = { selection.start(sheet.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }

}

@Composable
private fun TrendSubjectPage(
    snapshot: ScoreService.Snapshot,
    subject: Subject,
    listState: LazyListState,
    onOpenRecord: (ScoreSheet, Subject?) -> Unit,
    onDeleteRecords: (Set<String>) -> Unit,
) {
    val basis = snapshot.basis
    var includeQuizzes by rememberSaveable(subject) { mutableStateOf(true) }
    val summary = if (includeQuizzes) {
        snapshot.subjectStats[subject]
    } else {
        snapshot.subjectStatsComplete[subject]
    } ?: return
    val points = summary.points
    val targetLine = snapshot.assessment?.targetLine
    val target = targetLine?.targetOf(subject, basis)
    val latest = summary.latest
    // 小测（未完整记录）没有总分，不能拿它的单科分跟“整份六科完整考试”推出来的目标线比差距：
    // 只有最新点本身是完整考试时才算目标差；否则提示“小测不计目标差”。
    val comparison = latest?.takeIf { it.complete }?.let {
        ScoreEngine.compareSubject(subject, it.value, targetLine, basis)
    }
    // 排名对比：在最近两条带排名的记录之间比；名次差值 = 本次名次 - 上次名次（负数 = 名次前进 = 进步 = 绿，与 rankChangeColor 一致）。
    val rankedPoints = points.filter { it.rank != null }
    val latestRank = latest?.rank ?: rankedPoints.lastOrNull()?.rank
    val lastRankedIndex = rankedPoints.lastIndex
    val prevRankPoint = if (lastRankedIndex >= 1) rankedPoints[lastRankedIndex - 1] else null
    val rankDelta = latestRank?.let { cur -> prevRankPoint?.rank?.let { prev -> cur - prev } }
    val rows = remember(points) {
        points.mapIndexed { index, point -> point to points.getOrNull(index - 1) }.asReversed()
    }
    val sheetsById = remember(snapshot.sheets) { snapshot.sheets.associateBy { it.id } }
    val selection = rememberRecordSelectionState()
    val selectableSheets = remember(points, sheetsById) {
        points.asReversed().mapNotNull { sheetsById[it.sheetId] }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        RecordSelectionHost(
            state = selection,
            allSheets = selectableSheets,
            basis = basis,
            onDelete = onDeleteRecords,
        )
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = Spacing.Page),
            contentPadding = PaddingValues(top = Spacing.BetweenCards, bottom = Spacing.Page),
            verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = includeQuizzes,
                        onClick = { includeQuizzes = true },
                        label = { Text("含小测") },
                    )
                    FilterChip(
                        selected = !includeQuizzes,
                        onClick = { includeQuizzes = false },
                        label = { Text("只完整考试") },
                    )
                }
            }
            item {
                KpiStrip(
                    items = listOf(
                        KpiItem("最近", latest?.value?.toString() ?: "—"),
                        KpiItem(
                            label = "较上次",
                            value = summary.latestDelta?.let { formatSigned(it) } ?: "—",
                            color = scoreChangeColor(summary.latestDelta),
                        ),
                        KpiItem(
                            label = "目标差",
                            value = when {
                                comparison?.hasTarget == true -> formatDelta(comparison.delta)
                                latest != null && !latest.complete -> "小测不计"
                                else -> "—"
                            },
                            color = if (comparison?.hasTarget == true) {
                                gapColor(comparison.direction, comparison.level)
                            } else {
                                Color.Unspecified
                            },
                        ),
                        KpiItem(
                            label = "排名",
                            value = latestRank?.toString() ?: "—",
                            caption = when {
                                rankDelta == null -> null
                                rankDelta < 0 -> "前进 ${-rankDelta} 名"
                                rankDelta > 0 -> "后退 $rankDelta 名"
                                else -> "名次持平"
                            },
                            captionColor = rankChangeColor(rankDelta),
                        ),
                    ),
                )
            }
            item {
                TrendChartCard(
                    title = "${subject.label}趋势",
                    values = points.map { it.value },
                    dates = points.map { it.date },
                    // 混合了小测时不画完整考试目标虚线，避免把单科小测的 y 轴拉开
                    target = if (includeQuizzes) null else target,
                    note = if (includeQuizzes) "含小测（目标差与参考线只在完整考试口径展示）" else "只完整考试",
                )
            }
            item {
                KpiStrip(
                    items = listOf(
                        KpiItem("平均", summary.average?.let { String.format(Locale.US, "%.1f", it) } ?: "—"),
                        KpiItem("最高", summary.max?.toString() ?: "—"),
                        KpiItem("最低", summary.min?.toString() ?: "—"),
                        KpiItem("波动", summary.range?.toString() ?: "—"),
                    ),
                )
            }
            item {
                Text(
                    text = "单科记录（${points.size} 条）",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (points.isEmpty()) {
                item {
                    Text(
                        text = "这一科还没有记录。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(rows, key = { it.first.sheetId }) { (point, prev) ->
                val sheet = sheetsById[point.sheetId]
                if (sheet != null) {
                    SubjectRecordRow(
                        point = point,
                        prev = prev,
                        selectionMode = selection.selecting,
                        selected = point.sheetId in selection.selectedIds,
                        onClick = {
                            if (selection.selecting) {
                                selection.toggle(point.sheetId)
                            } else {
                                onOpenRecord(sheet, subject)
                            }
                        },
                        onLongClick = { selection.start(point.sheetId) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SubjectRecordRow(
    point: Stats.SubjectPoint,
    prev: Stats.SubjectPoint?,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val delta = prev?.let { point.value - it.value }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = selectionCardColors(selected),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClickLabel = if (selectionMode) "选择这条记录" else "编辑这条记录",
                    role = Role.Button,
                    onLongClickLabel = "多选",
                    onLongClick = onLongClick,
                    onClick = onClick,
                )
                .padding(horizontal = Spacing.CardInner, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectionMode) {
                Checkbox(checked = selected, onCheckedChange = { onClick() })
                Spacer(Modifier.width(InlineGap))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(point.date.toString(), style = MaterialTheme.typography.bodyMedium)
                if (!point.complete) {
                    Text(
                        text = "小测/未完整",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = point.value.toString(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            if (delta != null && delta != 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatSigned(delta),
                    style = MaterialTheme.typography.labelMedium,
                    color = scoreChangeColor(delta),
                )
            }
            point.rank?.let { rank ->
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "排名 $rank",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EmptyTrendCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.CardInner),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("还没有六科完整成绩", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "单科记录可在左右滑动查看；全部记录在底部「记录」页。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------------- 多选操作条 ----------------

@Composable
internal fun SelectionBar(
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

@Composable
internal fun selectionCardColors(selected: Boolean): CardColors {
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
internal fun RecordCard(
    sheet: ScoreSheet,
    basis: ScoreBasis,
    prevTotal: Int?,
    prevSheet: ScoreSheet?,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val total = sheet.total(basis)
    val delta = prevTotal?.let { total - it }
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = selectionCardColors(selected),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClickLabel = if (selectionMode) "选择或取消选择这条记录" else "编辑这条记录",
                    role = Role.Button,
                    onLongClickLabel = "多选",
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(Spacing.CardInner),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selectionMode) {
                    Checkbox(checked = selected, onCheckedChange = { onClick() })
                    Spacer(Modifier.width(InlineGap))
                }
                Text(sheet.date.toString(), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.weight(1f))
                if (delta != null) {
                    Text(
                        text = "较上次 ${formatSigned(delta)}",
                        style = MaterialTheme.typography.labelMedium,
            color = scoreChangeColor(delta),
                    )
                    Spacer(Modifier.width(CardHeadGap))
                }
                Text(
                    text = "$total",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            sheet.totalRank?.let { rank ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "总分排名 $rank",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(CardHeadGap))
            SubjectGrid(sheet = sheet, basis = basis, prevSheet = prevSheet)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PartialRecordCard(
    sheet: ScoreSheet,
    basis: ScoreBasis,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = selectionCardColors(selected),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClickLabel = if (selectionMode) "选择或取消选择这条记录" else "编辑这条记录",
                    role = Role.Button,
                    onLongClickLabel = "多选",
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(Spacing.CardInner),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selectionMode) {
                    Checkbox(checked = selected, onCheckedChange = { onClick() })
                    Spacer(Modifier.width(InlineGap))
                }
                Text(sheet.date.toString(), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.weight(1f))
                SmallTag("未完整")
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = "已填 ${sheet.enteredCount}/6 科 · 仅参与单科分析",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(CardHeadGap))
            SubjectGrid(sheet = sheet, basis = basis, prevSheet = null)
        }
    }
}

/** 记录页选中单科时，一张卡片展示这一科所需的派生数据。 */
internal data class SubjectCardFocus(
    val subject: Subject,
    val value: Int,
    /** 相对上一条有该科记录的变化；没有更早的记录时为 null。 */
    val delta: Int?,
    /** 该科当前所有记录里的最高分（含小测，和趋势页默认口径一致）。 */
    val max: Int?,
    val isMax: Boolean,
    /** 该科排名；没有填排名时为 null。 */
    val rank: Int?,
    /** 仅完整记录且拿到当前目标线时有值；小测/未完整的卡片不拿它算目标差。 */
    val comparison: SubjectComparison?,
)

/**
 * 选中某个科目时的记录卡片。
 *
 * 外框和六科卡片同高：日期行 + 8dp 间距 + 110dp 内容区 + 16dp 内边距。
 * 内容区左侧放大号单科分，右侧三行文字补「较上次 / 距最高 / 距目标」。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SubjectRecordCard(
    sheet: ScoreSheet,
    focus: SubjectCardFocus,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val targetText: String
    val targetColor: Color
    if (!sheet.isComplete) {
        targetText = "小测不计"
        targetColor = MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        val comparison = focus.comparison
        if (comparison?.hasTarget == true) {
            targetText = formatDelta(comparison.delta)
            targetColor = gapColor(comparison.direction, comparison.level)
        } else {
            targetText = "未设目标"
            targetColor = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }
    val maxText = when {
        focus.max == null -> "—"
        focus.isMax -> "历史最高"
        else -> (focus.max - focus.value).toString()
    }
    val subjectText = if (focus.rank != null) {
        "${focus.subject.label} · 排名 ${focus.rank}"
    } else {
        focus.subject.label
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = selectionCardColors(selected),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClickLabel = if (selectionMode) "选择或取消选择这条记录" else "编辑这条记录",
                    role = Role.Button,
                    onLongClickLabel = "多选",
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(Spacing.CardInner),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selectionMode) {
                    Checkbox(checked = selected, onCheckedChange = { onClick() })
                    Spacer(Modifier.width(InlineGap))
                }
                Text(sheet.date.toString(), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.weight(1f))
                if (!sheet.isComplete) {
                    SmallTag("未完整")
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = subjectText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = CardHeadGap)
                    .heightIn(min = SubjectCardBodyMinHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FocusScoreGap),
            ) {
                Text(
                    text = focus.value.toString(),
                    modifier = Modifier.width(FocusScoreWidth),
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Column(modifier = Modifier.weight(1f)) {
                    SubjectTrendRow(
                        label = "较上次",
                        value = focus.delta?.let(::formatSigned) ?: "首次记录",
                        valueColor = if (focus.delta == null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            scoreChangeColor(focus.delta)
                        },
                    )
                    SubjectTrendRow(
                        label = "距最高",
                        value = maxText,
                        valueColor = if (focus.isMax) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            Color.Unspecified
                        },
                    )
                    SubjectTrendRow(
                        label = "距目标",
                        value = targetText,
                        valueColor = targetColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun SubjectTrendRow(
    label: String,
    value: String,
    valueColor: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(FocusTrendRowHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = valueColor,
            maxLines = 1,
        )
    }
}

@Composable
internal fun SubjectGrid(
    sheet: ScoreSheet,
    basis: ScoreBasis,
    prevSheet: ScoreSheet?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(SubjectRowGap)) {
        Subject.ORDER.chunked(3).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                row.forEach { subject ->
                    SubjectCell(
                        subject = subject,
                        sheet = sheet,
                        basis = basis,
                        prevSheet = prevSheet,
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
    prevSheet: ScoreSheet?,
    modifier: Modifier = Modifier,
) {
    val score = sheet.scoreOf(subject)
    val current = score?.takeIf { it.hasValue(basis) }?.value(basis)
    val prev = prevSheet?.scoreOf(subject)?.takeIf { it.hasValue(basis) }?.value(basis)
    val delta = if (current != null && prev != null) current - prev else null
    Column(modifier = modifier) {
        Text(
            text = subject.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            text = current?.toString() ?: "—",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        if (delta != null && delta != 0) {
            Text(
                text = formatSigned(delta),
                style = MaterialTheme.typography.labelSmall,
                color = scoreChangeColor(delta),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SmallTag(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

// ---------------- 对比 ----------------

@Composable
internal fun CompareDialog(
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

internal fun exportSelection(context: Context, sheets: List<ScoreSheet>, basis: ScoreBasis) {
    if (sheets.isEmpty()) return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "高考记分导出")
        putExtra(Intent.EXTRA_TEXT, exportText(sheets, basis))
    }
    context.startActivity(Intent.createChooser(intent, "导出选中记录"))
}

internal fun exportText(sheets: List<ScoreSheet>, basis: ScoreBasis): String {
    val header = "高考记分导出（${basis.label}口径）· 共 ${sheets.size} 条"
    val body = sheets.joinToString("\n\n") { sheet ->
        val head = if (sheet.isComplete) {
            "${sheet.date}  总分 ${sheet.total(basis)}"
        } else {
            "${sheet.date}  未完整（${sheet.enteredCount}/6 科）"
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
