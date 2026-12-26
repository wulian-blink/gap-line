package com.gaokao.score.app.ui.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gaokao.score.app.ui.reject
import com.gaokao.score.app.ui.tick

private val KeypadDigitSize = 26.sp
private val KeypadActionSize = 15.sp

/**
 * 自绘数字键盘（以模态 [Dialog] 呈现）。
 *
 * 为什么用 Dialog 而不是自己往 Box 里叠一块 Surface：
 * Dialog 天然处理好了遮罩、点外部关闭、系统返回键优先关闭（不退出页面）、
 * 无障碍（TalkBack 不会聚焦到背后的滚轮/按钮上）以及窗口层级。旧版直接叠在页面里，
 * 用户点键盘上方会误触「+」新建记录，键盘还开着，再点确定就把分写进了新记录里。
 */
@Composable
internal fun NumberPad(
    title: String,
    subtitle: String,
    range: IntRange,
    initial: Int?,
    onConfirm: (Int?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        NumberPadContent(
            title = title,
            subtitle = subtitle,
            range = range,
            initial = initial,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            modifier = modifier,
        )
    }
}

@Composable
private fun NumberPadContent(
    title: String,
    subtitle: String,
    range: IntRange,
    initial: Int?,
    onConfirm: (Int?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember(title, initial, range) { mutableStateOf(initial?.toString().orEmpty()) }
    val maxDigits = range.last.toString().length.coerceAtLeast(2)
    val haptics = LocalHapticFeedback.current

    fun push(digit: Char) {
        val base = if (text == "0") "" else text
        val next = (base + digit).take(maxDigits)
        val value = next.toIntOrNull()
        if (value != null && value > range.last) {
            haptics.reject()
            return
        }
        text = next
    }

    val parsed = text.toIntOrNull()
    val valid = text.isBlank() || (parsed != null && parsed in range)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 16.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 2.dp,
            shadowElevation = 3.dp,
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = if (text.isBlank()) "未填" else text,
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(10.dp))
                val rows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("清空", "0", "退格"),
                )
                rows.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        row.forEach { key ->
                            KeypadKey(
                                label = key,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    when (key) {
                                        "清空" -> {
                                            haptics.tick()
                                            text = ""
                                        }
                                        "退格" -> {
                                            haptics.tick()
                                            text = text.dropLast(1)
                                        }
                                        else -> push(key.single())
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(
                        onClick = { onConfirm(parsed.takeIf { text.isNotBlank() }) },
                        enabled = valid,
                        modifier = Modifier.weight(2f),
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("确定")
                    }
                }
            }
        }
    }
}

@Composable
private fun KeypadKey(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val isDigit = label.length == 1
    Surface(
        onClick = onClick,
        modifier = modifier.height(52.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (isDigit) MaterialTheme.colorScheme.surfaceContainerHigh
        else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (isDigit) {
                Text(label, fontSize = KeypadDigitSize, fontWeight = FontWeight.SemiBold)
            } else if (label == "退格") {
                Icon(
                    Icons.AutoMirrored.Filled.Backspace,
                    contentDescription = "退格",
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Text(label, fontSize = KeypadActionSize, textAlign = TextAlign.Center)
            }
        }
    }
}
