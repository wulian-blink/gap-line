package com.gaokao.score.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.toDto
import com.gaokao.score.core.DefaultScoreLines
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreLine
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectTarget
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 分数线管理：列出全部分数线，支持编辑（名称 / 总分）、新建、删除、恢复内置默认。
 *
 * 所有修改都按"当前展示的整张列表"重算后整体写回 [AppRepository]，
 * 这样即使用户从未改过分数线（数据里 lines 为空、界面用内置默认档），
 * 第一次编辑也会把内置默认固化成用户数据，而不是写了个空列表。
 *
 * 不提供分科目标分编辑：新档位的各科目标分按总分等比例预填（见 [proportionalTargets]）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun LinesScreen(
    snapshot: ScoreService.Snapshot,
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var editing by remember { mutableStateOf<ScoreLine?>(null) }
    var deleting by remember { mutableStateOf<ScoreLine?>(null) }
    var restoreDialogVisible by remember { mutableStateOf(false) }

    val lines = snapshot.lines.sortedByDescending { it.total }
    val basis = snapshot.basis
    val currentTargetId = snapshot.assessment?.targetLine?.id

    fun notify(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    /**
     * 以当前展示的分数线列表为基础做一次变换，然后整体写回。
     * 失败（例如极端数据）只提示，不会留下半个状态。
     */
    fun saveLines(transform: (List<ScoreLine>) -> List<ScoreLine>, successMessage: String) {
        scope.launch {
            try {
                val newLines = transform(snapshot.lines).map { it.toDto() }
                repository.update { data -> data.copy(lines = newLines) }
                notify(successMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify("保存失败：" + (e.message ?: "未知错误"))
            }
        }
    }

    fun createLine() {
        val total = 600
        val name = uniqueName(lines.map { it.label }, "自定义 600 分档")
        val newLine = runCatching {
            ScoreLine(
                id = "custom-" + UUID.randomUUID().toString().take(8),
                label = name,
                total = total,
                targets = proportionalTargets(total),
            )
        }.getOrNull()
        if (newLine == null) {
            notify("新建失败，请稍后再试")
            return
        }
        saveLines({ list -> list + newLine }, "已新建一条 600 分分数线")
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(text = "分数线管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "共 " + lines.size + " 条 · 当前口径：" + basis.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "点「编辑」可改名称与总分；新建档位默认 600 分，各科目标分按总分等比例预填。至少保留 1 条。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { createLine() }) { Text(text = "新建分数线") }
                        TextButton(onClick = { restoreDialogVisible = true }) {
                            Text(text = "恢复内置默认")
                        }
                    }
                }
            }

            items(lines) { line ->
                LineCard(
                    line = line,
                    basis = basis,
                    isCurrentTarget = line.id == currentTargetId,
                    canDelete = lines.size > 1,
                    onEdit = { editing = line },
                    onDelete = { deleting = line },
                )
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    // 编辑名称 / 总分
    val editingLine = editing
    if (editingLine != null) {
        LineEditDialog(
            line = editingLine,
            onDismiss = { editing = null },
            onSave = { newLabel: String, newTotal: Int ->
                editing = null
                saveLines(
                    transform = { list ->
                        list.map { item ->
                            if (item.id == editingLine.id) {
                                item.copy(label = newLabel, total = newTotal)
                            } else {
                                item
                            }
                        }
                    },
                    successMessage = "分数线已保存",
                )
            },
        )
    }

    // 删除确认
    val deletingLine = deleting
    if (deletingLine != null) {
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(text = "删除这条分数线？") },
            text = {
                Text(
                    text = "「" + deletingLine.label + "」（" + deletingLine.total + " 分）将被删除。" +
                        "成绩记录不受影响，至少需要保留 1 条分数线。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        if (lines.size <= 1) {
                            notify("至少需要保留 1 条分数线")
                        } else {
                            saveLines(
                                transform = { list -> list.filterNot { it.id == deletingLine.id } },
                                successMessage = "已删除「" + deletingLine.label + "」",
                            )
                        }
                    },
                ) {
                    Text(text = "删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(text = "取消") }
            },
        )
    }

    // 恢复内置默认
    if (restoreDialogVisible) {
        AlertDialog(
            onDismissRequest = { restoreDialogVisible = false },
            title = { Text(text = "恢复内置默认分数线？") },
            text = {
                Text(
                    text = "当前的 " + lines.size + " 条分数线会被内置的 " +
                        DefaultScoreLines.ALL.size + " 档替换，成绩记录与设置不受影响。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        restoreDialogVisible = false
                        saveLines(
                            transform = { _ -> DefaultScoreLines.ALL },
                            successMessage = "已恢复内置默认分数线",
                        )
                    },
                ) {
                    Text(text = "恢复")
                }
            },
            dismissButton = {
                TextButton(onClick = { restoreDialogVisible = false }) { Text(text = "取消") }
            },
        )
    }
}

/** 单条分数线卡片：名称 + 总分 + 六科目标分 + 操作按钮。 */
@Composable
private fun LineCard(
    line: ScoreLine,
    basis: ScoreBasis,
    isCurrentTarget: Boolean,
    canDelete: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = line.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (isCurrentTarget) {
                    Text(
                        text = "当前目标",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = line.total.toString() + " 分",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = Subject.ORDER.joinToString(separator = "  ") { subject ->
                    subject.label + " " + (line.targetOf(subject, basis)?.toString() ?: "—")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val targetSum = line.targetSum(basis)
            if (abs(targetSum - line.total) > 5) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "各科目标分合计 " + targetSum + " 分，与总分相差 " +
                        abs(targetSum - line.total) + " 分",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onEdit) { Text(text = "编辑") }
                TextButton(onClick = onDelete, enabled = canDelete) { Text(text = "删除") }
            }
        }
    }
}

/** 编辑名称与总分的对话框。打开时用 [line] 的当前值初始化输入框。 */
@Composable
private fun LineEditDialog(
    line: ScoreLine,
    onDismiss: () -> Unit,
    onSave: (label: String, total: Int) -> Unit,
) {
    var label by remember(line.id) { mutableStateOf(line.label) }
    var totalText by remember(line.id) { mutableStateOf(line.total.toString()) }

    val totalValue = totalText.toIntOrNull()
    val labelInvalid = label.isBlank()
    val totalInvalid = totalValue == null || totalValue < 0 || totalValue > Subject.TOTAL_FULL_SCORE

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "编辑分数线") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(text = "名称") },
                    singleLine = true,
                    isError = labelInvalid,
                    supportingText = { if (labelInvalid) Text(text = "名称不能为空") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = totalText,
                    onValueChange = { input ->
                        totalText = input.filter { it.isDigit() }.take(3)
                    },
                    label = { Text(text = "总分") },
                    singleLine = true,
                    isError = totalInvalid,
                    supportingText = { if (totalInvalid) Text(text = "请填 0 ~ 750 的整数") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "分科目标分沿用原档位，不会随总分自动换算；主界面按目标线总分选档。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !labelInvalid && !totalInvalid,
                onClick = {
                    val total = totalValue
                    if (total != null) onSave(label.trim(), total)
                },
            ) {
                Text(text = "保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = "取消") }
        },
    )
}

/**
 * 新档位的各科目标分：按总分等比例分摊到六科（语数英 150、物化地 100，合计 750）。
 * 只是"预填"，用户可以之后再调整总分；分科目标分本身暂不在本页编辑。
 */
private fun proportionalTargets(total: Int): Map<Subject, SubjectTarget> =
    Subject.ORDER.associateWith { subject ->
        val value = (total.toDouble() * subject.fullScore / Subject.TOTAL_FULL_SCORE)
            .roundToInt()
            .coerceIn(0, subject.fullScore)
        if (subject.hasAssigned) {
            SubjectTarget(assigned = value)
        } else {
            SubjectTarget(raw = value)
        }
    }

/** 生成不重复的名称：[base]，若已存在则追加 " 2"、" 3"…… */
private fun uniqueName(existing: List<String>, base: String): String {
    if (!existing.contains(base)) return base
    var index = 2
    while (existing.contains(base + " " + index)) {
        index++
    }
    return base + " " + index
}
