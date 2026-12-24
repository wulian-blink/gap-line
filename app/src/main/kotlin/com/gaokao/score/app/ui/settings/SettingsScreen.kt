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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.TextButton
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
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.BackupManager
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.SettingsDto
import com.gaokao.score.app.data.toKey
import com.gaokao.score.app.ui.runCatchingCancellable
import com.gaokao.score.core.ScoreBasis
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.launch

/** 一天的毫秒数：DatePicker 用"UTC 零点的毫秒"表示某一天。 */
private const val MillisPerDay = 86_400_000L

/** 设置页：展示口径、外观、高考日期、分数线管理、数据导入导出。 */
// M3 的 DatePicker 到 material3 1.5 仍是实验 API；系统那套不跟主题色，所以选它。
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun SettingsScreen(
    snapshot: ScoreService.Snapshot,
    onDataChanged: () -> Unit,
    onImport: suspend (AppData) -> Result<Unit>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val scope = rememberCoroutineScope()

    var showLines by remember { mutableStateOf(false) }
    var showExamDatePicker by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<AppData?>(null) }

    fun updateSettings(transform: (SettingsDto) -> SettingsDto) {
        scope.launch {
            val result = runCatchingCancellable {
                repository.update { data ->
                    data.copy(settings = transform(data.settings))
                }
            }
            if (result.isSuccess) {
                onDataChanged()
            } else {
                message = "保存设置失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val current = runCatchingCancellable { repository.current() }.getOrElse { error ->
                message = "导出失败：${error.message ?: "无法读取当前数据"}"
                return@launch
            }
            val result = BackupManager.export(context, current, uri)
            message = if (result.isSuccess) {
                "已导出：成绩 ${current.sheets.size} 条，分数线 ${current.lines.size} 条"
            } else {
                "导出失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (val result = BackupManager.import(context, uri)) {
                is BackupManager.ImportResult.Success -> pendingImport = result.data
                is BackupManager.ImportResult.Failure -> message = result.reason
            }
        }
    }

    // 分数线管理是子页：系统返回键先回到设置页，而不是直接退出 App。
    BackHandler(enabled = showLines) { showLines = false }

    if (showLines) {
        LinesScreen(
            snapshot = snapshot,
            modifier = modifier,
            onLinesChanged = onDataChanged,
            onBack = { showLines = false },
        )
        return
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("设置", style = MaterialTheme.typography.titleLarge)

        // 展示口径
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("展示口径", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScoreBasis.values().forEach { basis ->
                        FilterChip(
                            selected = snapshot.basis == basis,
                            onClick = { updateSettings { it.copy(basis = basis.toKey()) } },
                            label = { Text(basis.label) },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "默认按赋分展示；切到原始分看的是卷面真实水平，化/地没有原始分目标，只显示分数。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 外观
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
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

        // 高考日期
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("高考日期", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { showExamDatePicker = true }) {
                    Text("${snapshot.examDate}（点击修改）")
                }
                if (snapshot.data.settings.examDate != null) {
                    TextButton(onClick = { updateSettings { it.copy(examDate = null) } }) {
                        Text("恢复自动（下一个 6 月 7 日）")
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (snapshot.daysLeft >= 0) {
                        "距离高考还有 ${snapshot.daysLeft} 天"
                    } else {
                        "高考已过 ${-snapshot.daysLeft} 天"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 分数线管理入口
        Card(
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("分数线管理", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "共 ${snapshot.lines.size} 档，可修改、新建、删除",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton2(onClick = { showLines = true })
            }
        }

        // 数据
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("数据备份", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { exportLauncher.launch(BackupManager.suggestedFileName()) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("导出 zip")
                    }
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("导入 zip")
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "导出会把成绩、自定义分数线、设置打包成一个 zip；导入会覆盖当前数据，操作前会再确认一次。" +
                        "部分文件管理器会把 zip 识别成其他类型，所以这里不限制文件类型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        message?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        Text(
            "关于",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        // 版本号从 PackageManager 读，不写死：写死的那个永远比 gradle 里的 versionName 落后。
        val version = remember(context) { versionName(context) }
        Text(
            "高考记分 " + version + " · 广东 3+1+2 物理类 · 总分 750\n数据仅保存在本机，不联网、不上传。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // 高考日期选择：M3 的 DatePickerDialog（系统那套不跟主题色）。
    if (showExamDatePicker) {
        val examDate = snapshot.examDate
        val pickerState = rememberDatePickerState(
            // DatePicker 内部用 UTC 零点毫秒表示"哪一天"，这里也必须按 UTC 换算，否则差一天。
            initialSelectedDateMillis = examDate.toEpochDay() * MillisPerDay,
        )
        DatePickerDialog(
            onDismissRequest = { showExamDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            updateSettings { it.copy(examDate = picked.toString()) }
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

    // 导入确认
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
                    onClick = {
                        scope.launch {
                            val result = onImport(pending)
                            message = if (result.isSuccess) {
                                "已导入：成绩 ${pending.sheets.size} 条"
                            } else {
                                "导入失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
                            }
                            pendingImport = null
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

/**
 * 一行开关。
 *
 * 勾选状态在滑块里画一个 ✓（M3 的 thumbContent）：这是 PiliPlus 的做法，
 * 好处是"开/关"不只能靠颜色区分，色弱用户也看得出来。
 */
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
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

/** 读 App 自己的版本名（getPackageInfo 的 Int 重载在 API 33 起废弃，这里按需降级）。 */
@Suppress("DEPRECATION")
private fun versionName(context: Context): String =
    runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "—"

/** 可点击的"进入"箭头（避免引入额外的图标按钮语义）。 */
@Composable
private fun IconButton2(onClick: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onClick) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "进入分数线管理",
        )
    }
}
