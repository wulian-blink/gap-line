package com.gaokao.score.app.ui.history

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.MotionTier
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.spatial
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject

private enum class RecordFilter(val label: String) {
    ALL("全部"),
    COMPLETE("完整"),
    PARTIAL("未完整"),
}

/** 全部记录：全屏管理视图，卡片/表格两种看法，点一条编辑、长按多选。 */
@Composable
internal fun AllRecordsScreen(
    snapshot: ScoreService.Snapshot,
    onOpenRecord: (ScoreSheet, Subject?) -> Unit,
    onDeleteRecords: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val basis = snapshot.basis
    var filter by remember { mutableStateOf(RecordFilter.ALL) }
    var subjectFilter by remember { mutableStateOf<Subject?>(null) }
    var tableView by remember { mutableStateOf(false) }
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

    val all = remember(snapshot.sheets) { snapshot.sheets.asReversed() }
    val records = remember(all, filter, subjectFilter) {
        val selectedSubject = subjectFilter
        all.filter { sheet ->
            val typeOk = when (filter) {
                RecordFilter.ALL -> true
                RecordFilter.COMPLETE -> sheet.isComplete
                RecordFilter.PARTIAL -> !sheet.isComplete
            }
            val subjectOk = selectedSubject == null || sheet.scoreOf(selectedSubject) != null
            typeOk && subjectOk
        }
    }
    val selectedSheets = remember(selectedIds, all) { all.filter { it.id in selectedIds } }
    val completeAsc = snapshot.complete
    val prevComplete = remember(completeAsc) {
        completeAsc.mapIndexed { index, sheet -> sheet.id to completeAsc.getOrNull(index - 1) }.toMap()
    }

    val barSlideSpec = spatial<IntOffset>(MotionTier.Default)
    val barFadeInSpec = effects<Float>(MotionTier.Default)
    val barFadeOutSpec = effects<Float>(MotionTier.Fast)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 12.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭")
                }
                Text(
                    text = "全部记录",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${records.size} 条",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.Page),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RecordFilter.entries.forEach { item ->
                    FilterChip(
                        selected = filter == item,
                        onClick = { filter = item },
                        label = { Text(item.label) },
                    )
                }
                Spacer(Modifier.weight(1f))
                FilterChip(
                    selected = tableView,
                    onClick = { tableView = !tableView },
                    label = { Text(if (tableView) "表格" else "卡片") },
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.Page),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = subjectFilter == null,
                    onClick = { subjectFilter = null },
                    label = { Text("全部科目") },
                )
                Subject.ORDER.forEach { subject ->
                    FilterChip(
                        selected = subjectFilter == subject,
                        onClick = { subjectFilter = subject },
                        label = { Text(subject.label) },
                    )
                }
            }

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

            if (records.isEmpty()) {
                Text(
                    text = "没有符合条件的记录。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Spacing.Page),
                )
            } else if (tableView) {
                RecordTable(
                    records = records,
                    basis = basis,
                    selectedIds = selectedIds,
                    onRecordClick = { sheet ->
                        if (selecting) toggle(sheet.id) else onOpenRecord(sheet, subjectFilter)
                    },
                    onRecordLongClick = { sheet ->
                        selecting = true
                        selectedIds = selectedIds + sheet.id
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = Spacing.Page),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        top = Spacing.BetweenCards,
                        bottom = Spacing.Page,
                    ),
                    verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
                ) {
                    items(records, key = { it.id }) { sheet ->
                        if (sheet.isComplete) {
                            val prev = prevComplete[sheet.id]
                            RecordCard(
                                sheet = sheet,
                                basis = basis,
                                prevTotal = prev?.total(basis),
                                prevSheet = prev,
                                selectionMode = selecting,
                                selected = sheet.id in selectedIds,
                                onClick = {
                                    if (selecting) toggle(sheet.id) else onOpenRecord(sheet, subjectFilter)
                                },
                                onLongClick = {
                                    selecting = true
                                    selectedIds = selectedIds + sheet.id
                                },
                                modifier = Modifier.animateItem(),
                            )
                        } else {
                            PartialRecordCard(
                                sheet = sheet,
                                basis = basis,
                                selectionMode = selecting,
                                selected = sheet.id in selectedIds,
                                onClick = {
                                    if (selecting) toggle(sheet.id) else onOpenRecord(sheet, subjectFilter)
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordTable(
    records: List<ScoreSheet>,
    basis: ScoreBasis,
    selectedIds: Set<String>,
    onRecordClick: (ScoreSheet) -> Unit,
    onRecordLongClick: (ScoreSheet) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dateWidth = 88.dp
    val typeWidth = 56.dp
    val totalWidth = 56.dp
    val subjectWidth = 48.dp
    val rankWidth = 64.dp
    val rowHeight = 44.dp
    val rightScroll = rememberScrollState()

    // 用 LazyColumn 而不是 Column：删除一条时其余行才有上浮动画（animateItem）。
    // 日期列固定，右侧各列共享同一个 horizontalScroll 状态，滚动时上下对齐。
    LazyColumn(
        modifier = modifier.padding(horizontal = Spacing.Page),
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth()) {
                TableText("日期", dateWidth, header = true, rowHeight = rowHeight)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rightScroll),
                ) {
                    TableText("类型", typeWidth, header = true, rowHeight = rowHeight)
                    TableText("总分", totalWidth, header = true, rowHeight = rowHeight)
                    Subject.ORDER.forEach { subject ->
                        TableText(subject.label, subjectWidth, header = true, rowHeight = rowHeight)
                    }
                    TableText("总分排名", rankWidth, header = true, rowHeight = rowHeight)
                }
            }
        }
        items(records, key = { it.id }) { sheet ->
            val selected = sheet.id in selectedIds
            val click = { onRecordClick(sheet) }
            val longClick = { onRecordLongClick(sheet) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateItem(),
            ) {
                TableText(
                    text = sheet.date.toString().takeLast(5),
                    width = dateWidth,
                    rowHeight = rowHeight,
                    selected = selected,
                    onClick = click,
                    onLongClick = longClick,
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rightScroll),
                ) {
                    TableText(
                        text = if (sheet.isComplete) "完整" else "未完整",
                        width = typeWidth,
                        rowHeight = rowHeight,
                        selected = selected,
                        onClick = click,
                        onLongClick = longClick,
                    )
                    TableText(
                        text = if (sheet.isComplete) sheet.total(basis).toString() else "—",
                        width = totalWidth,
                        rowHeight = rowHeight,
                        selected = selected,
                        onClick = click,
                        onLongClick = longClick,
                    )
                    Subject.ORDER.forEach { subject ->
                        val score = sheet.scoreOf(subject)
                        val value = if (score != null && score.hasValue(basis)) {
                            score.value(basis).toString()
                        } else {
                            "—"
                        }
                        TableText(
                            text = value,
                            width = subjectWidth,
                            rowHeight = rowHeight,
                            selected = selected,
                            onClick = click,
                            onLongClick = longClick,
                        )
                    }
                    TableText(
                        text = if (sheet.isComplete) sheet.totalRank?.toString() ?: "—" else "—",
                        width = rankWidth,
                        rowHeight = rowHeight,
                        selected = selected,
                        onClick = click,
                        onLongClick = longClick,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TableText(
    text: String,
    width: androidx.compose.ui.unit.Dp,
    rowHeight: androidx.compose.ui.unit.Dp,
    header: Boolean = false,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val modifier = Modifier
        .width(width)
        .height(rowHeight)
        .then(
            if (selected) {
                Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
            } else {
                Modifier
            },
        )
        .then(
            when {
                onLongClick != null -> Modifier.combinedClickable(
                    onClick = onClick ?: {},
                    onLongClick = onLongClick,
                )
                onClick != null -> Modifier.clickable(onClick = onClick)
                else -> Modifier
            },
        )
    androidx.compose.foundation.layout.Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = if (header) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
            color = if (header) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}
