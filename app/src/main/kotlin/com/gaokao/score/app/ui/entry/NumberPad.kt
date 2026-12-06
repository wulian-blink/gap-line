package com.gaokao.score.app.ui.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 自绘数字键盘。
 *
 * 为什么不用系统输入法：滚轮下面没有输入框，硬塞一个隐形 TextField 会让 IME 顶起整页、
 * 部分机型还会把卡片遮住；而且卡片本身是固定高度，最怕布局被推。
 * 这里就地从底部升一块面板，卡片不动。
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
    var text by remember(title, initial) { mutableStateOf(initial?.toString().orEmpty()) }

    fun push(digit: Char) {
        val base = if (text == "0") "" else text
        val next = base + digit
        if (next.length > 3) return
        val value = next.toIntOrNull() ?: return
        text = if (value > range.last) next.dropLast(1) else next
    }

    val parsed = text.toIntOrNull()
    val valid = text.isBlank() || (parsed != null && parsed in range)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 12.dp,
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
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(10.dp))
            // 4 行 3 列：数字九宫格 + 清空 / 退格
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
                                    "清空" -> text = ""
                                    "退格" -> text = text.dropLast(1)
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

@Composable
private fun KeypadKey(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val isDigit = label.length == 1
    Box(
        modifier = modifier
            .height(52.dp)
            .clip(CircleShape)
            .background(
                if (isDigit) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (isDigit) {
            Text(label, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        } else if (label == "退格") {
            Icon(
                Icons.AutoMirrored.Filled.Backspace,
                contentDescription = "退格",
                modifier = Modifier.size(20.dp),
            )
        } else {
            Text(label, fontSize = 15.sp, textAlign = TextAlign.Center)
        }
    }
}
