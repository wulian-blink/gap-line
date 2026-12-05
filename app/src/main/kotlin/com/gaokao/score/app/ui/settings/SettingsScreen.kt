package com.gaokao.score.app.ui.settings

import android.app.DatePickerDialog
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.BackupManager
import com.gaokao.score.app.data.ImportResult
import com.gaokao.score.app.data.SCHEMA_VERSION
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.toKey
import com.gaokao.score.core.ScoreBasis
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.coroutines.cancellation.CancellationException

/** 高考日期的展示格式，如 "2027 年 6 月 7 日"。 */
private val EXAM_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")

/**
 * 设置页：展示口径 / 高考日期 / 数据备份（导出、导入、分数线管理入口）/ 关于。
 *
 * 分数线管理不是独立页签，而是从这个页面进入的子页，所以这里用一个本地状态切换
 * [SettingsScreen] 与 [LinesScreen]，并用 BackHandler 让系统返回键也能回退。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun SettingsScreen(
    snapshot: ScoreService.Snapshot,
    modifier: Modifier = Modifier,
) {
    var showLines by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showLines) { showLines = false }

    if (showLines) {
        LinesScreen(
            snapshot = snapshot,
            modifier = modifier,
            onBack = { showLines = false },
        )
        return
    }

    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun notify(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    // 导出：系统弹"另存为"，拿到 Uri 后把当前数据打包成 zip 写进去。
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                val data = repository.current()
                BackupManager.export(context = context, data = data, uri = uri)
                notify("备份已导出")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify("导出失败：" + (e.message ?: "未知错误"))
            } finally {
                busy = false
            }
        }
    }

    // 导入第一步：选文件。选完只记下 Uri，覆盖前必须再确认一次。
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) pendingImportUri = uri
    }

    // 点"修改"打开系统日期选择器；M3 的 DatePicker 仍是实验性 API，这里用平台对话框更稳。
    val pickExamDate: () -> Unit = {
        showDatePickerDialog(context = context, current = snapshot.examDate) { picked ->
            scope.launch {
                repository.update { data ->
                    data.copy(
                        settings = data.settings.copy(
                            examDate = picked.format(DateTimeFormatter.ISO_LOCAL_DATE),
                        ),
                    )
                }
                notify("高考日期已更新")
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column {
                    Text(
                        text = "设置",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "口径、高考日期与数据备份",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ① 展示口径
            item {
                SettingsCard(title = "展示口径") {
                    Text(
                        text = "算总分、比差距时用哪一套分数。化学、地理有赋分，其余科目两种口径数值相同。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScoreBasis.values().forEach { basis ->
                            FilterChip(
                                selected = snapshot.basis == basis,
                                onClick = {
                                    if (snapshot.basis == basis) return@FilterChip
                                    scope.launch {
                                        repository.update { data ->
                                            data.copy(settings = data.settings.copy(basis = basis.toKey()))
                                        }
                                        notify("已切换到「" + basis.label + "」口径")
                                    }
                                },
                                label = { Text(basis.label) },
                            )
                        }
                    }
                }
            }

            // ② 高考日期
            item {
                SettingsCard(title = "高考日期") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = snapshot.examDate.format(EXAM_DATE_FORMAT),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = daysLeftText(snapshot.daysLeft),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = pickExamDate) { Text("修改") }
                    }
                }
            }

            // ③ 数据：导出 / 导入 / 分数线管理
            item {
                SettingsCard(title = "数据备份") {
                    Text(
                        text = "当前有 " + snapshot.sheets.size + " 条成绩记录、" +
                            snapshot.lines.size + " 条分数线。数据只存在本机，换机或刷机前请先导出。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ActionRow(
                        title = "导出一个 zip 备份",
                        subtitle = "包含成绩记录、分数线、设置项与数据版本号",
                        actionLabel = "导出",
                        enabled = !busy,
                        onClick = { exportLauncher.launch(BackupManager.defaultFileName()) },
                    )
                    ActionRow(
                        title = "从 zip 备份恢复",
                        subtitle = "会用备份内容覆盖当前数据，导入前还会再确认一次",
                        actionLabel = "导入",
                        enabled = !busy,
                        onClick = { importLauncher.launch(arrayOf("*/*")) },
                    )
                    HorizontalDivider()
                    ActionRow(
                        title = "分数线管理",
                        subtitle = "共 " + snapshot.lines.size + " 条，可改名称与总分、新建、删除、恢复默认",
                        actionLabel = "管理",
                        enabled = true,
                        onClick = { showLines = true },
                    )
                }
            }

            // ④ 关于
            item {
                SettingsCard(title = "关于") {
                    Text(
                        text = "高考记分 " + appVersionText(context),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "每次模考记一次成绩，盯住离目标线还差多少分。所有数据只保存在本机，不上传服务器。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "数据版本 " + SCHEMA_VERSION + " · 连续记录 " + snapshot.streak + " 天 · 距高考" +
                            daysLeftText(snapshot.daysLeft),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp),
        )

        if (busy) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
    }

    // 导入确认：覆盖前再问一次，避免误点导致数据丢失。
    val importTarget = pendingImportUri
    if (importTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingImportUri = null },
            title = { Text("用备份覆盖当前数据？") },
            text = {
                Text(
                    "导入后，当前的成绩记录、分数线和设置都会被备份里的内容替换，且无法撤销。" +
                        "如果备份解析失败，现有数据不会被改动。

建议先导出一份当前数据再导入。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingImportUri = null
                        scope.launch {
                            busy = true
                            try {
                                when (val result = BackupManager.importFrom(context, importTarget)) {
                                    is ImportResult.Success -> {
                                        repository.replaceAll(result.data)
                                        notify(
                                            "导入成功：成绩记录 " + result.data.sheets.size +
                                                " 条、分数线 " + result.data.lines.size + " 条",
                                        )
                                    }
                                    is ImportResult.Failure -> notify(result.reason)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                notify("导入失败：" + (e.message ?: "未知错误"))
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text("覆盖导入")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportUri = null }) { Text("取消") }
            },
        )
    }
}

/** 分组卡片：标题 + 内容。 */
@Composable
private fun SettingsCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

/** 一行"标题 + 说明 + 右侧按钮"。 */
@Composable
private fun ActionRow(
    title: String,
    subtitle: String,
    actionLabel: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        OutlinedButton(onClick = onClick, enabled = enabled) { Text(actionLabel) }
    }
}

/** 用平台 DatePickerDialog（非实验性 API），避免 M3 DatePicker 的实验性注解。 */
private fun showDatePickerDialog(
    context: Context,
    current: LocalDate,
    onPicked: (LocalDate) -> Unit,
) {
    val dialog = DatePickerDialog(
        context,
        { _, year: Int, month: Int, dayOfMonth: Int ->
            val picked = runCatching { LocalDate.of(year, month + 1, dayOfMonth) }.getOrNull()
            if (picked != null) onPicked(picked)
        },
        current.year,
        current.monthValue - 1,
        current.dayOfMonth,
    )
    dialog.show()
}

/** "还有 123 天" / "就是今天" / "已过去 5 天"。 */
private fun daysLeftText(daysLeft: Long): String = when {
    daysLeft > 0L -> "还有 " + daysLeft + " 天"
    daysLeft == 0L -> "就是今天"
    else -> "已过去 " + (-daysLeft) + " 天"
}

/** 读系统里登记的版本号；AGP 8 默认不生成 BuildConfig，所以这里走 PackageManager。 */
@Suppress("DEPRECATION")
private fun appVersionText(context: Context): String {
    val name = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull()
    return name ?: "版本未知"
}
