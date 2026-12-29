package com.gaokao.score.app.ui.history

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.components.formatSigned
import com.gaokao.score.app.ui.components.scoreChangeColor
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreEngine
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject

private enum class RecordFilter(val label: String) {
    ALL("全部"),
    COMPLETE("完整"),
    PARTIAL("未完整"),
}

/** 记录一级页：全部记录统一管理，卡片/表格两种看法，点一条编辑、长按多选。 */
@Composable
internal fun AllRecordsScreen(
    snapshot: ScoreService.Snapshot,
    onOpenRecord: (ScoreSheet, Subject?) -> Unit,
    onDeleteRecords: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val basis = snapshot.basis
    var filter by rememberSaveable { mutableStateOf(RecordFilter.ALL) }
    var subjectFilter by rememberSaveable { mutableStateOf<Subject?>(null) }
    var tableView by rememberSaveable { mutableStateOf(false) }
    val selection = rememberRecordSelectionState()

    val all = remember(snapshot.sheets) { snapshot.sheets.asReversed() }
    val records = remember(all, filter, subjectFilter, basis) {
        val selectedSubject = subjectFilter
        all.filter { sheet ->
            val typeOk = when (filter) {
                RecordFilter.ALL -> true
                RecordFilter.COMPLETE -> sheet.isComplete
                RecordFilter.PARTIAL -> !sheet.isComplete
            }
            val subjectOk = selectedSubject == null ||
                sheet.scoreOf(selectedSubject)?.hasValue(basis) == true
            typeOk && subjectOk
        }
    }
    val completeAsc = snapshot.complete
    val prevComplete = remember(completeAsc) {
        completeAsc.mapIndexed { index, sheet -> sheet.id to completeAsc.getOrNull(index - 1) }.toMap()
    }
    // 选中单科后，卡片按「该科全部记录（含小测）」算较上次/最高：
    // 和趋势页默认口径一致，完整/未完整筛选只决定列出哪些卡片，不改变参照。
    val subjectFocus = remember(snapshot, subjectFilter) {
        val subject = subjectFilter ?: return@remember emptyMap<String, SubjectCardFocus>()
        val points = snapshot.subjectStats[subject]?.points.orEmpty()
        val max = points.maxOfOrNull { it.value }
        val targetLine = snapshot.assessment?.targetLine
        points.mapIndexed { index, point ->
            val previous = points.getOrNull(index - 1)
            point.sheetId to SubjectCardFocus(
                subject = subject,
                value = point.value,
                delta = previous?.let { point.value - it.value },
                max = max,
                isMax = max != null && point.value == max,
                rank = point.rank,
                comparison = if (point.complete) {
                    ScoreEngine.compareSubject(subject, point.value, targetLine, basis)
                } else {
                    null
                },
            )
        }.toMap()
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.Page, end = Spacing.Page, top = Spacing.Page, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "记录",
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

            RecordSelectionHost(
                state = selection,
                allSheets = all,
                basis = basis,
                onDelete = onDeleteRecords,
            )

            if (records.isEmpty()) {
                Text(
                    text = "没有符合条件的记录。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Spacing.Page),
                )
            } else if (tableView) {
                val selectedSubject = subjectFilter
                if (selectedSubject != null) {
                    SubjectRecordTable(
                        records = records,
                        subject = selectedSubject,
                        focusBySheet = subjectFocus,
                        selectedIds = selection.selectedIds,
                        onRecordClick = { sheet ->
                            if (selection.selecting) selection.toggle(sheet.id) else onOpenRecord(sheet, subjectFilter)
                        },
                        onRecordLongClick = { sheet -> selection.start(sheet.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                } else {
                    RecordTable(
                        records = records,
                        basis = basis,
                        selectedIds = selection.selectedIds,
                        onRecordClick = { sheet ->
                            if (selection.selecting) selection.toggle(sheet.id) else onOpenRecord(sheet, subjectFilter)
                        },
                        onRecordLongClick = { sheet -> selection.start(sheet.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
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
                        val focus = subjectFocus[sheet.id]
                        if (focus != null) {
                            SubjectRecordCard(
                                sheet = sheet,
                                focus = focus,
                                selectionMode = selection.selecting,
                                selected = sheet.id in selection.selectedIds,
                                onClick = {
                                    if (selection.selecting) {
                                        selection.toggle(sheet.id)
                                    } else {
                                        onOpenRecord(sheet, subjectFilter)
                                    }
                                },
                                onLongClick = { selection.start(sheet.id) },
                                modifier = Modifier.animateItem(),
                            )
                        } else if (sheet.isComplete) {
                            val prev = prevComplete[sheet.id]
                            RecordCard(
                                sheet = sheet,
                                basis = basis,
                                prevTotal = prev?.total(basis),
                                prevSheet = prev,
                                selectionMode = selection.selecting,
                                selected = sheet.id in selection.selectedIds,
                                onClick = {
                                    if (selection.selecting) {
                                        selection.toggle(sheet.id)
                                    } else {
                                        onOpenRecord(sheet, subjectFilter)
                                    }
                                },
                                onLongClick = { selection.start(sheet.id) },
                                modifier = Modifier.animateItem(),
                            )
                        } else {
                            PartialRecordCard(
                                sheet = sheet,
                                basis = basis,
                                selectionMode = selection.selecting,
                                selected = sheet.id in selection.selectedIds,
                                onClick = {
                                    if (selection.selecting) {
                                        selection.toggle(sheet.id)
                                    } else {
                                        onOpenRecord(sheet, subjectFilter)
                                    }
                                },
                                onLongClick = { selection.start(sheet.id) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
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

@Composable
private fun SubjectRecordTable(
    records: List<ScoreSheet>,
    subject: Subject,
    focusBySheet: Map<String, SubjectCardFocus>,
    selectedIds: Set<String>,
    onRecordClick: (ScoreSheet) -> Unit,
    onRecordLongClick: (ScoreSheet) -> Unit,
    modifier: Modifier = Modifier,
) {
    val dateWidth = 88.dp
    val typeWidth = 56.dp
    val subjectWidth = 64.dp
    val deltaWidth = 72.dp
    val rowHeight = 44.dp

    LazyColumn(
        modifier = modifier.padding(horizontal = Spacing.Page),
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth()) {
                TableText("日期", dateWidth, header = true, rowHeight = rowHeight)
                TableText("类型", typeWidth, header = true, rowHeight = rowHeight)
                TableText(subject.label, subjectWidth, header = true, rowHeight = rowHeight)
                TableText("较上次", deltaWidth, header = true, rowHeight = rowHeight)
            }
        }
        items(records, key = { it.id }) { sheet ->
            val selected = sheet.id in selectedIds
            val click = { onRecordClick(sheet) }
            val longClick = { onRecordLongClick(sheet) }
            val focus = focusBySheet[sheet.id]
            val delta = focus?.delta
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
                TableText(
                    text = if (sheet.isComplete) "完整" else "未完整",
                    width = typeWidth,
                    rowHeight = rowHeight,
                    selected = selected,
                    onClick = click,
                    onLongClick = longClick,
                )
                TableText(
                    text = focus?.value?.toString() ?: "—",
                    width = subjectWidth,
                    rowHeight = rowHeight,
                    selected = selected,
                    onClick = click,
                    onLongClick = longClick,
                )
                TableText(
                    text = delta?.let(::formatSigned) ?: "—",
                    width = deltaWidth,
                    rowHeight = rowHeight,
                    selected = selected,
                    onClick = click,
                    onLongClick = longClick,
                    textColor = if (delta == null) null else scoreChangeColor(delta),
                )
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
    textColor: Color? = null,
) {
    // 表格单元格整格点击：方形高亮是表格语义，不需要圆角裁剪（tools/check.py 的 UI 规则豁免）。
    // clickable-rect: 表格单元格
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
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = if (header) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
            color = when {
                header -> MaterialTheme.colorScheme.onSurfaceVariant
                textColor != null -> textColor
                else -> MaterialTheme.colorScheme.onSurface
            },
            fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}
