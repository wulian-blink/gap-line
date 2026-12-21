package com.gaokao.score.app.ui.history

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.MotionTier
import com.gaokao.score.app.ui.components.CollapsibleTopBar
import com.gaokao.score.app.ui.components.PageDots
import com.gaokao.score.app.ui.components.rememberTopBarCollapsed
import com.gaokao.score.app.ui.components.formatDelta
import com.gaokao.score.app.ui.components.formatSigned
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.spatial
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.app.ui.theme.gapColor
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreEngine
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Stats
import com.gaokao.score.core.Subject
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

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
private val BarPaddingH = 8.dp
private val BarPaddingV = 4.dp
private val BarIconSize = 18.dp

private val ScopeLabels: List<String> = listOf("总分") + Subject.ORDER.map { it.label }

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
    val safeScope = scope.coerceIn(0, ScopeLabels.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeScope, pageCount = { ScopeLabels.size })
    val coroutine = rememberCoroutineScope()
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var scopeFromPager by remember { mutableStateOf<Int?>(null) }
    var firstScopePass by remember { mutableStateOf(true) }
    var showAllRecords by remember { mutableStateOf(false) }
    // 每个二级页一份列表滚动状态；切页时把新页滚回顶部。
    val listStates = remember { List(ScopeLabels.size) { LazyListState() } }

    LaunchedEffect(pagerState) {
        var previous = pagerState.settledPage
        snapshotFlow {
            // 拖动/滑行途中 settledPage 会跟着 currentPage 或动画目标页变；
            // 这时回写 scope 会让父层重组，进而打断正在进行的滑动。
            if (pagerState.isScrollInProgress) null else pagerState.settledPage
        }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { page ->
                if (page != previous) {
                    // 离开旧页时归零；到达新页不硬跳，避免页面闪一下。
                    listStates[previous].scrollToItem(0)
                    previous = page
                    // 首次进入时 pager 可能还停在旧页，不能把共享 scope 覆盖成旧页。
                    scopeFromPager = page
                    onScopeChange(page)
                }
            }
    }
    LaunchedEffect(safeScope) {
        // pager 自己停稳后回写的 scope 不用再对齐：它已经在整页上，
        // 此时再 scrollToPage 会把用户紧接着开始的下一次滑动取消掉。
        val fromPager = scopeFromPager == safeScope
        scopeFromPager = null
        if (fromPager) {
            firstScopePass = false
            return@LaunchedEffect
        }
        // 首次组合（含从其它页签切回后恢复的 PagerState）可能停在旧页或半截偏移；
        // 之后只有外部入口改了 scope 才需要对齐，且不再检查 offsetFraction。
        if (pagerState.currentPage != safeScope ||
            pagerState.settledPage != safeScope ||
            (firstScopePass && pagerState.currentPageOffsetFraction != 0f)
        ) {
            pagerState.scrollToPage(safeScope)
        }
        firstScopePass = false
    }

    // 当前页列表向上滚过 24dp 收起顶部整块，回到顶部才展开；横向滑页途中不动布局。
    val topBarCollapsed = rememberTopBarCollapsed {
        if (pagerState.isScrollInProgress) {
            null
        } else {
            val state = listStates[pagerState.settledPage.coerceIn(0, listStates.lastIndex)]
            if (state.firstVisibleItemIndex > 0) Int.MAX_VALUE else state.firstVisibleItemScrollOffset
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        CollapsibleTopBar(
            collapsed = topBarCollapsed,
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
            dots = {
                PageDots(
                    labels = ScopeLabels,
                    current = pagerState.currentPage.coerceIn(0, ScopeLabels.lastIndex),
                    onJump = { index -> coroutine.launch { pagerState.animateScrollToPage(index) } },
                    onPreview = { index ->
                        previewJob?.cancel()
                        previewJob = coroutine.launch { pagerState.scrollToPage(index) }
                    },
                    modifier = Modifier.padding(horizontal = Spacing.Page),
                )
            },
        )
        HorizontalPager(
            state = pagerState,
            key = { it },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            beyondViewportPageCount = 0,
        ) { index ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val offset = index - (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                        alpha = 1f - 0.22f * abs(offset).coerceAtMost(1f)
                    },
            ) {
                if (index == 0) {
                    TrendTotalPage(
                        snapshot = snapshot,
                        listState = listStates[0],
                        onOpenRecord = onOpenRecord,
                        onDeleteRecords = onDeleteRecords,
                        onOpenSubject = { subject ->
                            val target = Subject.ORDER.indexOf(subject) + 1
                            if (target > 0) {
                                coroutine.launch { pagerState.animateScrollToPage(target) }
                            }
                        },
                        onOpenAllRecords = { showAllRecords = true },
                    )
                } else {
                    TrendSubjectPage(
                        snapshot = snapshot,
                        subject = Subject.ORDER[index - 1],
                        listState = listStates[index],
                        onOpenRecord = onOpenRecord,
                    )
                }
            }
        }
    }

    if (showAllRecords) {
        Dialog(
            onDismissRequest = { showAllRecords = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            AllRecordsScreen(
                snapshot = snapshot,
                onOpenRecord = { sheet, subject ->
                    showAllRecords = false
                    onOpenRecord(sheet, subject)
                },
                onDeleteRecords = onDeleteRecords,
                onDismiss = { showAllRecords = false },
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
    onOpenAllRecords: () -> Unit,
) {
    val context = LocalContext.current
    val basis = snapshot.basis
    val complete = remember(snapshot.complete) { snapshot.complete.asReversed() }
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

    val selectedSheets = remember(selectedIds, complete) {
        complete.filter { it.id in selectedIds }
    }
    val barSlideSpec = spatial<IntOffset>(MotionTier.Default)
    val barFadeInSpec = effects<Float>(MotionTier.Default)
    val barFadeOutSpec = effects<Float>(MotionTier.Fast)
    val assessment = snapshot.assessment
    val latest = snapshot.latest

    Column(modifier = Modifier.fillMaxSize()) {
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
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = Spacing.Page),
            contentPadding = PaddingValues(top = Spacing.BetweenCards, bottom = Spacing.Page),
            verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
        ) {
            if (assessment == null || latest == null) {
                item { EmptyTrendCard(onOpenAllRecords) }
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
                                color = changeColor(improvement),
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
                        target = assessment.targetLine?.total,
                        note = "只统计六科完整记录",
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
                        selectionMode = selecting,
                        selected = sheet.id in selectedIds,
                        onClick = {
                            if (selecting) toggle(sheet.id) else onOpenRecord(sheet, null)
                        },
                        onLongClick = {
                            selecting = true
                            selectedIds = selectedIds + sheet.id
                        },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onOpenAllRecords) { Text("全部记录") }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除记录") },
            text = { Text("要删除选中的 ${selectedIds.size} 条记录吗？删除后无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteRecords(selectedIds)
                        confirmDelete = false
                        exitSelection()
                    },
                ) { Text("删除") }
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

@Composable
private fun TrendSubjectPage(
    snapshot: ScoreService.Snapshot,
    subject: Subject,
    listState: LazyListState,
    onOpenRecord: (ScoreSheet, Subject?) -> Unit,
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
    val comparison = latest?.let {
        ScoreEngine.compareSubject(subject, it.value, targetLine, basis)
    }
    val latestRank = latest?.rank
    val previousRank = points.dropLast(1).lastOrNull { it.rank != null }?.rank
    val rankDelta = if (latestRank != null && previousRank != null) latestRank - previousRank else null
    val rows = remember(points) {
        points.mapIndexed { index, point -> point to points.getOrNull(index - 1) }.asReversed()
    }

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
                        color = changeColor(summary.latestDelta),
                    ),
                    KpiItem(
                        label = "目标差",
                        value = if (comparison?.hasTarget == true) formatDelta(comparison.delta) else "—",
                        color = if (comparison?.hasTarget == true) {
                            gapColor(comparison.direction, comparison.level)
                        } else {
                            Color.Unspecified
                        },
                    ),
                    KpiItem(
                        label = "排名",
                        value = latestRank?.toString() ?: "—",
                        caption = rankDelta?.let { "较上次 ${formatSigned(it)}" },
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
                target = target,
                note = if (includeQuizzes) "含小测" else "只完整考试",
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
            val sheet = snapshot.sheets.firstOrNull { it.id == point.sheetId }
            SubjectRecordRow(
                point = point,
                prev = prev,
                onClick = { sheet?.let { onOpenRecord(it, subject) } },
            )
        }
    }
}

@Composable
private fun SubjectRecordRow(
    point: Stats.SubjectPoint,
    prev: Stats.SubjectPoint?,
    onClick: () -> Unit,
) {
    val delta = prev?.let { point.value - it.value }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "编辑这条记录", role = Role.Button, onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.CardInner, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
                    color = changeColor(delta),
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
private fun EmptyTrendCard(onOpenAllRecords: () -> Unit) {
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
                text = "单科记录可在左右滑动查看，也可以去“全部记录”里找。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onOpenAllRecords) { Text("全部记录") }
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
                if (delta != null) {
                    Text(
                        text = "较上次 ${formatSigned(delta)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = changeColor(delta),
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
                color = changeColor(delta),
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

@Composable
private fun changeColor(value: Int?): Color = when {
    value == null -> Color.Unspecified
    value > 0 -> MaterialTheme.colorScheme.primary
    value < 0 -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun rankChangeColor(value: Int?): Color = when {
    value == null -> Color.Unspecified
    value < 0 -> MaterialTheme.colorScheme.primary
    value > 0 -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
