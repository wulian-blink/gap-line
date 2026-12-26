package com.gaokao.score.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.LineDto
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.TargetDto
import com.gaokao.score.app.data.toDto
import com.gaokao.score.app.data.toDomain
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.core.DefaultScoreLines
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectTarget
import com.gaokao.score.core.TargetAllocator
import java.util.UUID
import kotlinx.coroutines.launch

/**
 * 分数线管理：列出所有档位，支持逐科修改目标分、改总分（智能等比分配）、新建、删除、恢复内置 15 档。
 *
 * 与旧版的区别（决定 #1「修改现有档位的数值」补齐）：
 * - 编辑弹窗里六科目标都能单独输入；化/地可以切「改赋分目标」或「改原始分目标」（原始分目标留空表示按赋分反推）；
 * - 只有在弹窗里**改了总分并点击“按总分重算各科”**时才调用 [TargetAllocator] 最大余数法重分，手工改的某科不会被强行抹平；
 * - 保存时校验每科目标不越界、总分 1..750，并把计算口径下的六科目标和与总分差额展示出来提醒用户。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun LinesScreen(
    snapshot: ScoreService.Snapshot,
    onUpdateLines: suspend ((List<LineDto>) -> List<LineDto>) -> Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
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

    fun persist(successMessage: String = "分数线已保存", transform: (List<LineDto>) -> List<LineDto>) {
        scope.launch {
            val ok = onUpdateLines { latest ->
                transform(latest.ifEmpty { DefaultScoreLines.ALL.map { it.toDto() } })
            }
            // 失败原因已由协调器通过全局 Snackbar 精确给出（例如哪一科越界），此处不重复弹笼统错误
            if (ok) snackbarHostState.showSnackbar(successMessage)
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
                .padding(horizontal = Spacing.Page),
            verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
        ) {
            item {
                Text(
                    "共 ${lines.size} 档。当前目标：${snapshot.assessment?.targetLine?.let { "${it.basisTotal(snapshot.basis)} · ${it.label}" } ?: "已封顶"}。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.BetweenCards),
                )
            }
            items(lines.sortedByDescending { it.total }, key = { it.id }) { line ->
                Card(modifier = Modifier.fillMaxWidth().animateItem()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Spacing.CardInner, vertical = Spacing.BetweenCards),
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
                            line.toDomain()?.let { domain ->
                                Text(
                                    text = "原始分参考目标之和：${domain.targetSum(com.gaokao.score.core.ScoreBasis.RAW)}" +
                                        "（赋分目标之和：${domain.targetSum(com.gaokao.score.core.ScoreBasis.ASSIGNED)}）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(onClick = { editing = line }) {
                            Icon(Icons.Filled.Edit, contentDescription = "编辑分数线")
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
                            Icon(Icons.Filled.Delete, contentDescription = "删除分数线")
                        }
                    }
                }
            }
            item {
                TextButton(
                    onClick = { restoring = true },
                    modifier = Modifier.padding(vertical = Spacing.BetweenCards),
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
            initial = editingLine,
            templateFallback = lines.filter { it.id != editingLine.id }.nearestOrDefault(editingLine.total),
            onDismiss = { editing = null },
            onSave = { updated ->
                persist { list ->
                    list.map { dto -> if (dto.id == editingLine.id) updated else dto }
                }
                editing = null
            },
        )
    }

    if (creating) {
        val template = lines.nearestOrDefault(600)
        LineEditDialog(
            title = "新建分数线",
            initial = LineDto(
                id = UUID.randomUUID().toString(),
                label = "我的目标",
                total = 600,
                targets = if (template != null) scaleDtoTargets(template, 600) else emptyList(),
            ),
            templateFallback = template,
            onDismiss = { creating = false },
            onSave = { newLine ->
                persist { list -> list + newLine }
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

private fun List<LineDto>.nearestOrDefault(total: Int): LineDto? {
    if (isEmpty()) return DefaultScoreLines.ALL.firstOrNull()?.toDto()
    return minByOrNull { kotlin.math.abs(it.total - total) } ?: DefaultScoreLines.ALL.first().toDto()
}

/**
 * 用最大余数法按 `base` 的形状把六科赋分目标缩放到 `newTotal`，保证总和 == newTotal。
 * 非再选科目的 raw 与化/地的 raw 也等比缩放（仅作参考，不会被清零）。
 */
private fun scaleDtoTargets(base: LineDto, newTotal: Int): List<TargetDto> {
    val domainTemplate = base.toDomain() ?: ScoreLineFallback.templateOrNull()
    val domain = domainTemplate ?: return emptyList()
    val allocated = TargetAllocator.allocateForTotal(domain, newTotal)
    return Subject.ORDER.map { subject ->
        val next = allocated[subject] ?: SubjectTarget()
        // 化/地自动重算时不写死原始分目标（置 null 表示按赋分反推），保证两种口径下都自洽
        TargetDto(subject = subject.name, raw = if (subject.hasAssigned) null else next.raw,
            assigned = if (subject.hasAssigned) next.assigned else null)
    }
}

private object ScoreLineFallback {
    fun templateOrNull(): com.gaokao.score.core.ScoreLine? =
        DefaultScoreLines.ALL.minByOrNull { kotlin.math.abs(it.total - 560) }
}

/** 把某档的各科目标拼成一行摘要：语135 数148 英147 物100 化95 地95。 */
private fun targetSummary(line: LineDto): String {
    if (line.targets.isEmpty()) return "没有分科目标，只按总分对比"
    val map = line.targets.associateBy { it.subject }
    return Subject.ORDER.mapNotNull { subject ->
        val target = map[subject.name] ?: return@mapNotNull null
        val value = target.assigned ?: target.raw ?: return@mapNotNull null
        "${subject.label.take(1)}$value"
    }.joinToString(" ")
}

/** 编辑单档对话框：支持名称、总分（可一键按总分重分各科）以及六科逐科目标输入。 */
@Composable
private fun LineEditDialog(
    title: String,
    initial: LineDto,
    templateFallback: LineDto?,
    onDismiss: () -> Unit,
    onSave: (LineDto) -> Unit,
) {
    var label by remember { mutableStateOf(initial.label) }
    var totalText by remember { mutableStateOf(initial.total.toString()) }
    // 文本状态按 Subject.name 分别保存 raw 与 assigned，便于用户看到“赋分 30..100”与“卷面 0..满分”
    var rawTexts by remember(initial.id) {
        mutableStateOf(
            Subject.ORDER.associateWith { s ->
                initial.targets.firstOrNull { it.subject == s.name }?.raw?.toString().orEmpty()
            },
        )
    }
    var assignedTexts by remember(initial.id) {
        mutableStateOf(
            Subject.ORDER.associateWith { s ->
                initial.targets.firstOrNull { it.subject == s.name }?.assigned?.toString().orEmpty()
            },
        )
    }
    // 是否让化学/地理显示原始分目标输入（默认折叠，点按钮展开，避免日常界面太挤）
    var showElectiveRaw by remember { mutableStateOf(false) }

    val totalInt = totalText.toIntOrNull()
    val labelValid = label.trim().isNotEmpty()
    val totalValid = totalInt != null && totalInt in 1..750

    fun parseMap(map: Map<Subject, String>, maxVal: Int): Pair<Map<Subject, Int?>, Boolean> {
        val result = LinkedHashMap<Subject, Int?>()
        var ok = true
        map.forEach { (subject, text) ->
            if (text.isBlank()) {
                result[subject] = null
            } else {
                val v = text.toIntOrNull()
                if (v == null || v !in 0..maxVal) ok = false else result[subject] = v
            }
        }
        return result to ok
    }

    val (rawParsed, rawOk) = parseMap(rawTexts, 150)
    val (assignedParsed, assignedOk) = parseMap(assignedTexts, 100)
    var subjectRangeOk = true
    Subject.ORDER.forEach { subject ->
        rawParsed[subject]?.let { if (it > subject.fullScore) subjectRangeOk = false }
        if (!subject.hasAssigned && assignedParsed[subject] != null) subjectRangeOk = false
    }
    val canSave = labelValid && totalValid && rawOk && assignedOk && subjectRangeOk

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(20) },
                    label = { Text("名称，如：我的目标") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = totalText,
                    onValueChange = { input -> totalText = input.filter { it.isDigit() }.take(3) },
                    label = { Text("总分（1~750）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    enabled = totalValid,
                    onClick = {
                        val t = totalInt ?: return@OutlinedButton
                        // 以当前编辑框里的目标作为模板（若当前为空则用最近默认档），把目标总分分摊到六科
                        val curTargets = Subject.ORDER.mapNotNull { s ->
                            val r = rawParsed[s]
                            val a = assignedParsed[s]
                            if (r == null && a == null) null else TargetDto(s.name, r, if (s.hasAssigned) a else null)
                        }
                        val baseDto = initial.copy(total = (curTargets.sumOf { (it.assigned ?: it.raw ?: 0) }).coerceAtLeast(1),
                            targets = curTargets).let { dto ->
                            if (curTargets.isEmpty()) (templateFallback ?: DefaultScoreLines.ALL[7].toDto()) else dto
                        }
                        val scaled = scaleDtoTargets(baseDto, t)
                        rawTexts = Subject.ORDER.associateWith { s ->
                            scaled.firstOrNull { it.subject == s.name }?.raw?.toString().orEmpty()
                        }
                        assignedTexts = Subject.ORDER.associateWith { s ->
                            scaled.firstOrNull { it.subject == s.name }?.assigned?.toString().orEmpty()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("按上面填的总分重算六科目标（最大余数法）") }

                HorizontalDivider()

                Text("各科目标分", style = MaterialTheme.typography.titleSmall)
                Text(
                    "留空表示不设该科目标；化/地原始分目标留空则按赋分反推估算。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Subject.ORDER.forEach { subject ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = subject.label,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.width(40.dp),
                        )
                        if (!subject.hasAssigned) {
                            OutlinedTextField(
                                value = rawTexts[subject].orEmpty(),
                                onValueChange = { v -> rawTexts = rawTexts + (subject to v.filter { it.isDigit() }.take(3)) },
                                label = { Text("目标（满分${subject.fullScore}）") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            OutlinedTextField(
                                value = assignedTexts[subject].orEmpty(),
                                onValueChange = { v -> assignedTexts = assignedTexts + (subject to v.filter { it.isDigit() }.take(3)) },
                                label = { Text("赋分目标(30~100)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            if (showElectiveRaw) {
                                OutlinedTextField(
                                    value = rawTexts[subject].orEmpty(),
                                    onValueChange = { v -> rawTexts = rawTexts + (subject to v.filter { it.isDigit() }.take(3)) },
                                    label = { Text("原始目标") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
                FilterChip(
                    selected = showElectiveRaw,
                    onClick = { showElectiveRaw = !showElectiveRaw },
                    label = { Text(if (showElectiveRaw) "收起化学/地理原始分目标输入" else "展开化学/地理原始分目标输入") },
                )

                // 实时合计提示（不强行拦截，尊重用户只调单科目标）
                val assSum = Subject.ORDER.sumOf { s ->
                    (if (s.hasAssigned) assignedParsed[s] else null) ?: rawParsed[s] ?: 0
                }
                Text(
                    "当前赋分目标之和：$assSum（总分目标：${totalInt ?: "—"}）" +
                        if (assSum != (totalInt ?: 0)) " · 两者不一致也可保存" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = canSave,
                onClick = {
                    val t = totalInt ?: return@Button
                    val targets = Subject.ORDER.mapNotNull { s ->
                        val r = rawParsed[s]
                        val a = if (s.hasAssigned) assignedParsed[s] else null
                        if (r == null && a == null) null else TargetDto(s.name, r, a)
                    }
                    onSave(LineDto(id = initial.id, label = label.trim(), total = t, targets = targets))
                },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
