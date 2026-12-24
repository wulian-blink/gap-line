package com.gaokao.score.app.ui.settings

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.LineDto
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.TargetDto
import com.gaokao.score.app.data.toDto
import com.gaokao.score.app.ui.runCatchingCancellable
import com.gaokao.score.core.DefaultScoreLines
import com.gaokao.score.core.Subject
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 分数线管理：列出所有档位，支持改名/改总分、新建、删除、恢复内置 15 档。
 *
 * 内置数据只是种子，用户改过之后以用户数据为准（storage 里 lines 为空时才会回退到内置）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun LinesScreen(
    snapshot: ScoreService.Snapshot,
    onLinesChanged: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var editing by remember { mutableStateOf<LineDto?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<LineDto?>(null) }
    var restoring by remember { mutableStateOf(false) }

    val lines: List<LineDto> = snapshot.data.lines.ifEmpty {
        DefaultScoreLines.ALL.map { it.toDto() }
    }
    val currentTargetId: String? = snapshot.assessment?.targetLine?.id

    fun persist(transform: (List<LineDto>) -> List<LineDto>) {
        scope.launch {
            val result = runCatchingCancellable {
                repository.update { data ->
                    val base = data.lines.ifEmpty { DefaultScoreLines.ALL.map { it.toDto() } }
                    data.copy(lines = transform(base))
                }
            }
            if (result.isSuccess) {
                onLinesChanged()
                snackbarHostState.showSnackbar("分数线已保存")
            } else {
                snackbarHostState.showSnackbar(
                    "保存失败：${result.exceptionOrNull()?.message ?: "未知错误"}",
                )
            }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("分数线管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("新建") },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "共 ${lines.size} 档。当前目标是 ${snapshot.assessment?.targetLine?.let { "${it.total} ${it.label}" } ?: "已封顶"}。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            // key = 档位 id：删除/新建/恢复默认时，Compose 能认出"哪一条没了、哪一条是新的"，
            // 配合 Modifier.animateItem() 才会是淡出 + 其余条目滑上来，而不是整列闪一下。
            items(lines.sortedByDescending { it.total }, key = { it.id }) { line ->
                Card(modifier = Modifier.fillMaxWidth().animateItem()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${line.total}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(
                                    text = "  ${line.label}",
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                if (line.id == currentTargetId) {
                                    Text(
                                        text = "  当前目标",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Text(
                                text = targetSummary(line),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { editing = line }) {
                            Icon(Icons.Filled.Edit, contentDescription = "编辑")
                        }
                        IconButton(
                            onClick = {
                                if (lines.size > 1) {
                                    deleting = line
                                } else {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("至少需要保留 1 条分数线")
                                    }
                                }
                            },
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "删除")
                        }
                    }
                }
            }
            item {
                TextButton(
                    onClick = { restoring = true },
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    Text("恢复内置 15 档默认分数线")
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    val editingLine = editing
    if (editingLine != null) {
        LineEditDialog(
            title = "编辑分数线",
            initialLabel = editingLine.label,
            initialTotal = editingLine.total,
            onDismiss = { editing = null },
            onConfirm = { label, total ->
                persist { list ->
                    list.map { dto ->
                        if (dto.id != editingLine.id) {
                            dto
                        } else if (dto.total == total) {
                            dto.copy(label = label)
                        } else {
                            // 改了总分就等比缩放分科目标，避免"总分和分科目标对不上"
                            dto.copy(label = label, total = total, targets = rescaleTargets(dto, total))
                        }
                    }
                }
                editing = null
            },
        )
    }

    if (creating) {
        LineEditDialog(
            title = "新建分数线",
            initialLabel = "我的目标",
            initialTotal = 600,
            onDismiss = { creating = false },
            onConfirm = { label, total ->
                persist { list ->
                    val template = nearestLine(list, total)
                    list + LineDto(
                        id = UUID.randomUUID().toString(),
                        label = label,
                        total = total,
                        targets = template?.let { rescaleTargets(it, total) } ?: emptyList(),
                    )
                }
                creating = false
            },
        )
    }

    val deletingLine = deleting
    if (deletingLine != null) {
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除这条分数线？") },
            text = { Text("${deletingLine.total} ${deletingLine.label} 将被删除，且无法撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        persist { list -> list.filterNot { it.id == deletingLine.id } }
                        deleting = null
                    },
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }

    if (restoring) {
        AlertDialog(
            onDismissRequest = { restoring = false },
            title = { Text("恢复内置默认？") },
            text = { Text("你自定义的分数线会被 15 档默认数据覆盖，且无法撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        persist { _ -> DefaultScoreLines.ALL.map { it.toDto() } }
                        restoring = false
                    },
                ) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { restoring = false }) { Text("取消") } },
        )
    }
}

/** 找总分最接近的一档，作为缩放模板。 */
private fun nearestLine(lines: List<LineDto>, total: Int): LineDto? =
    lines.minByOrNull { kotlin.math.abs(it.total - total) }

/**
 * 按新总分等比缩放各科目标分。
 * 新建档位时从最接近的内置档继承，改总分时原地缩放，避免出现"没有分科目标、单科差距显示 —"。
 */
private fun rescaleTargets(base: LineDto, newTotal: Int): List<TargetDto> {
    if (base.total <= 0 || base.targets.isEmpty()) return emptyList()
    val ratio = newTotal.toDouble() / base.total.toDouble()
    return base.targets.map { target ->
        val full = Subject.values().firstOrNull { it.name == target.subject }?.fullScore ?: 150
        target.copy(
            raw = target.raw?.let { (it * ratio).roundToInt().coerceIn(0, full) },
            assigned = target.assigned?.let { (it * ratio).roundToInt().coerceIn(0, full) },
        )
    }
}

/** 把某档的各科目标拼成一行摘要：语135 数148 英147 物100 化95 地95。 */
private fun targetSummary(line: LineDto): String {
    if (line.targets.isEmpty()) return "没有分科目标，只按总分对比"
    val map = line.targets.associateBy { it.subject }
    return Subject.ORDER.mapNotNull { subject ->
        val target = map[subject.name] ?: return@mapNotNull null
        val value = target.assigned ?: target.raw ?: return@mapNotNull null
        val short = subject.label.take(1)
        "$short$value"
    }.joinToString(" ")
}

@Composable
private fun LineEditDialog(
    title: String,
    initialLabel: String,
    initialTotal: Int,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
) {
    var label by remember { mutableStateOf(initialLabel) }
    var total by remember { mutableStateOf(initialTotal.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(20) },
                    label = { Text("名称，如：我的目标") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = total,
                    onValueChange = { input -> total = input.filter { it.isDigit() }.take(3) },
                    label = { Text("总分（0~750）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = label.isNotBlank() && (total.toIntOrNull() ?: -1) in 0..750,
                onClick = {
                    val value = total.toIntOrNull() ?: return@TextButton
                    onConfirm(label.trim(), value)
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
