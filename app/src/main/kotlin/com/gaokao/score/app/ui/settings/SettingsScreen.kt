package com.gaokao.score.app.ui.settings

import android.content.Context
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.AppData
import com.gaokao.score.app.data.BackupManager
import com.gaokao.score.app.data.LineDto
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.SettingsDto
import com.gaokao.score.app.data.toKey
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.core.ScoreBasis
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.launch

/** 一天的毫秒数：DatePicker 用“UTC 零点的毫秒”表示某一天。 */
private const val MillisPerDay = 86_400_000L

/**
 * 设置页：展示口径、外观、高考日期、分数线管理、数据导入导出。
 *
 * 所有持久化改动都通过 `DraftCoordinator` 的回调统一走仓库写锁，不再绕过锁直调 `repository.update`。
 * 导出前通过 [onLoadLatestForExport] 先挂起落库未保存的录入草稿，保证导出的 zip 包含刚输入还没防抖完的分。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun SettingsScreen(
    snapshot: ScoreService.Snapshot,
    onUpdateSettings: suspend ((SettingsDto) -> SettingsDto) -> Unit,
    onUpdateLines: suspend ((List<LineDto>) -> List<LineDto>) -> Boolean,
    onLoadLatestForExport: suspend () -> AppData?,
    onImport: suspend (AppData) -> Result<Unit>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showLines by remember { mutableStateOf(false) }
    var showExamDatePicker by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var isErrorMessage by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<AppData?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun updateSettings(transform: (SettingsDto) -> SettingsDto) {
        if (busy) return
        scope.launch {
            busy = true
            try {
                onUpdateSettings(transform)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                isErrorMessage = true
                message = "保存设置失败：${e.message ?: "未知错误"}"
            } finally {
                busy = false
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val current = onLoadLatestForExport()
            if (current == null) {
                isErrorMessage = true
                message = "导出失败：无法读取最新数据"
                busy = false
                return@launch
            }
            val result = BackupManager.export(context, current, uri)
            isErrorMessage = result.isFailure
            message = if (result.isSuccess) {
                "已导出：成绩 ${current.sheets.size} 条，分数线 ${current.lines.size} 条"
            } else {
                "导出失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
            }
            busy = false
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (val result = BackupManager.import(context, uri)) {
                is com.gaokao.score.app.data.BackupCodec.ImportResult.Success -> {
                    isErrorMessage = false
                    pendingImport = result.data
                }
                is com.gaokao.score.app.data.BackupCodec.ImportResult.Failure -> {
                    isErrorMessage = true
                    message = result.reason
                }
            }
        }
    }

    BackHandler(enabled = showLines) { showLines = false }

    if (showLines) {
        LinesScreen(
            snapshot = snapshot,
            modifier = modifier,
            onUpdateLines = onUpdateLines,
            onBack = { showLines = false },
        )
        return
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(Spacing.Page),
        verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
    ) {
        Text("设置", style = MaterialTheme.typography.titleLarge)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(Spacing.CardInner)) {
                Text("展示口径", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScoreBasis.entries.forEach { basis ->
                        FilterChip(
                            selected = snapshot.basis == basis,
                            onClick = { updateSettings { it.copy(basis = basis.toKey()) } },
                            label = { Text(basis.label) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "默认按赋分展示。切到原始分后：总分目标按各档原始分目标之和比对；化/地原始分目标默认由赋分按估算反推（可在分数线管理里单独修改）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(Spacing.CardInner)) {
                Text("外观", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                val settings = snapshot.data.settings
                val canDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                SettingSwitchRow(
                    title = "跟随壁纸取色",
                    subtitle = if (canDynamic) {
                        "从系统壁纸生成整套配色（Material You）。关掉则固定用品牌绿。"
                    } else {
                        "需要 Android 12 及以上系统。"
                    },
                    checked = settings.dynamicColor && canDynamic,
                    enabled = canDynamic,
                    onCheckedChange = { value -> updateSettings { it.copy(dynamicColor = value) } },
                )
                SettingSwitchRow(
                    title = "纯黑背景",
                    subtitle = "深色模式下页面用纯黑，OLED 省电、夜里不刺眼；卡片仍比背景亮一档。",
                    checked = settings.pureBlack,
                    onCheckedChange = { value -> updateSettings { it.copy(pureBlack = value) } },
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(Spacing.CardInner)) {
                Text("高考日期", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { showExamDatePicker = true }) {
                    Text("${snapshot.examDate}（点击修改）")
                }
                val isAuto = snapshot.data.settings.examDateAuto ?: (snapshot.data.settings.examDate == null)
                if (!isAuto) {
                    TextButton(onClick = { updateSettings { it.copy(examDate = null, examDateAuto = true) } }) {
                        Text("恢复自动（下一个 6 月 7 日）")
                    }
                } else {
                    Spacer(Modifier.height(4.dp))
                    Text("当前：自动跟随下一个 6 月 7 日", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (snapshot.daysLeft >= 0) "距离高考还有 ${snapshot.daysLeft} 天" else "高考已过 ${-snapshot.daysLeft} 天",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(
            onClick = { showLines = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Spacing.CardInner),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("分数线管理", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "共 ${snapshot.lines.size} 档，可逐科修改、新建、删除",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(Spacing.CardInner)) {
                Text("数据备份", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { exportLauncher.launch(BackupManager.suggestedFileName()) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("导出 zip")
                    }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { importLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("导入 zip")
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "导出会先把未落库的录入草稿存好，再把成绩、分数线、设置打包成一个 zip；导入会覆盖当前数据，操作前会再确认一次。" +
                        "部分文件管理器把 zip 识别成其他类型，所以不限制文件类型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isErrorMessage) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }

        Text("关于", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        val version = remember(context) { versionName(context) }
        Text(
            "高考记分 $version · 广东 3+1+2 物理类 · 总分 750\n数据保存在本机应用内，不联网上传；跨设备迁移请用「导出 zip」。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (showExamDatePicker) {
        val examDate = snapshot.examDate
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = examDate.toEpochDay() * MillisPerDay,
        )
        DatePickerDialog(
            onDismissRequest = { showExamDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            updateSettings { it.copy(examDate = picked.toString(), examDateAuto = false) }
                        }
                        showExamDatePicker = false
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showExamDatePicker = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }

    val pending = pendingImport
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("确认覆盖当前数据？") },
            text = {
                Text(
                    "导入的备份包含 ${pending.sheets.size} 条成绩、${pending.lines.size} 条分数线。\n" +
                        "导入会覆盖当前的全部数据，且无法撤销。建议先导出一份当前数据。",
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            val result = onImport(pending)
                            isErrorMessage = result.isFailure
                            message = if (result.isSuccess) {
                                "已导入：成绩 ${pending.sheets.size} 条"
                            } else {
                                "导入失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
                            }
                            pendingImport = null
                            busy = false
                        }
                    },
                ) { Text("覆盖导入") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            thumbContent = if (checked) {
                {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        modifier = Modifier.size(SwitchDefaults.IconSize),
                    )
                }
            } else {
                null
            },
        )
    }
}

@Suppress("DEPRECATION")
private fun versionName(context: Context): String =
    runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "—"
