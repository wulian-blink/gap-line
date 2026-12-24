package com.gaokao.score.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.AppData
import com.gaokao.score.app.data.BackupManager
import kotlinx.coroutines.launch

/**
 * 本地数据读取失败时的恢复页。
 *
 * 三条路：重新读取（可能是瞬时 IO 错误）、导入之前的 zip 备份、确认后重置为空数据。
 * 在用户做出选择前不会写入任何东西，原始损坏内容仍留在 DataStore 里。
 */
@Composable
internal fun DataRecoveryScreen(
    message: String,
    onImport: suspend (AppData) -> Result<Unit>,
    onReset: suspend () -> Result<Unit>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activity = context as? Activity
    var showReset by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (val result = BackupManager.import(context, uri)) {
                is BackupManager.ImportResult.Success -> {
                    val applied = onImport(result.data)
                    status = if (applied.isSuccess) {
                        "已导入备份"
                    } else {
                        "导入失败：${applied.exceptionOrNull()?.message ?: "未知错误"}"
                    }
                }
                is BackupManager.ImportResult.Failure -> status = result.reason
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = "无法读取本地数据",
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "原始内容还没有被覆盖。可以导入之前导出的备份 zip，或确认后重置为空数据。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = { importLauncher.launch(arrayOf("*/*")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("导入备份 zip")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { showReset = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("重置为空数据")
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { activity?.recreate() }) {
                Text("重新读取")
            }
            status?.let { text ->
                Spacer(Modifier.height(16.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }

    if (showReset) {
        AlertDialog(
            onDismissRequest = { showReset = false },
            title = { Text("重置为空数据？") },
            text = { Text("当前无法读取的本地数据会被清空，且无法撤销。建议先导出或导入备份。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showReset = false
                        scope.launch {
                            val result = onReset()
                            if (result.isFailure) {
                                status = "重置失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
                            }
                        }
                    },
                ) { Text("重置") }
            },
            dismissButton = {
                TextButton(onClick = { showReset = false }) { Text("取消") }
            },
        )
    }
}
