package com.gaokao.score.app.ui.settings

import android.app.DatePickerDialog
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import com.gaokao.score.app.data.basisFromKey
import com.gaokao.score.app.data.toKey
import com.gaokao.score.core.ScoreBasis
import java.time.LocalDate
import kotlinx.coroutines.launch

/** 设置页：展示口径、高考日期、分数线管理、数据导入导出。 */
@Composable
public fun SettingsScreen(
    snapshot: ScoreService.Snapshot,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val scope = rememberCoroutineScope()

    var showLines by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<AppData?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val current = repository.current()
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
                            onClick = {
                                scope.launch {
                                    repository.update { data ->
                                        data.copy(settings = data.settings.copy(basis = basis.toKey()))
                                    }
                                }
                            },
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

        // 高考日期
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("高考日期", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        val current = runCatching { LocalDate.parse(snapshot.data.settings.examDate) }
                            .getOrDefault(LocalDate.of(LocalDate.now().year + 1, 6, 7))
                        DatePickerDialog(
                            context,
                            { _, year, month, day ->
                                val picked = LocalDate.of(year, month + 1, day)
                                scope.launch {
                                    repository.update { data ->
                                        data.copy(settings = data.settings.copy(examDate = picked.toString()))
                                    }
                                }
                            },
                            current.year,
                            current.monthValue - 1,
                            current.dayOfMonth,
                        ).show()
                    },
                ) {
                    Text("${snapshot.examDate}（点击修改）")
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "距离高考还有 ${snapshot.daysLeft} 天",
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
        Text(
            "高考记分 0.1.0 · 广东 3+1+2 物理类 · 总分 750\n数据仅保存在本机，不联网、不上传。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
                            repository.replaceAll(pending)
                            try {
                                com.gaokao.score.app.widget.WidgetUpdater.refreshAll(context)
                            } catch (error: Throwable) {
                                // 忽略：小组件刷新是尽力而为，导入本身已经成功
                            }
                            message = "已导入：成绩 ${pending.sheets.size} 条"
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
