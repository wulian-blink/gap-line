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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gaokao.score.app.ui.tick

/**
 * 键盘数字字号：比正文大得多，是因为手指要按的是一块 52dp 高的圆角块，
 * 字小会显得"块很大字很小"。这个尺寸不属于 M3 的字号阶梯，所以单独定。
 */
private val KeypadDigitSize = 26.sp

/** 清空/退格的标签字号：它们不是数字，略小一档才不会被误读成可输入的字符。 */
private val KeypadActionSize = 15.sp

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
    val maxDigits = range.last.toString().length

    fun push(digit: Char) {
        val base = if (text == "0") "" else text
        val next = base + digit
        if (next.length > maxDigits) return
        val value = next.toIntOrNull() ?: return
        text = if (value > range.last) next.dropLast(1) else next
    }

    val parsed = text.toIntOrNull()
    val valid = text.isBlank() || (parsed != null && parsed in range)

    val haptics = LocalHapticFeedback.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        // 底部面板用主题里的 extraLarge(28dp)：底部在屏幕外，只看得见上面两个圆角。
        // 底色用 surfaceContainerLow、抬升靠 tonalElevation，不用大阴影（M3 Expressive 的做法）。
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
                    // 输入回显用 headlineLarge（32sp）：和主界面的总分同一个量级，
                    // 让人一眼确认"我输的就是这个数"。
                    style = MaterialTheme.typography.headlineLarge,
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
                                // 每次按键给一次极轻的触觉：自绘键盘没有系统键盘的按键音/触感，
                                // 不加的话打字完全没有反馈。
                                haptics.tick()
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
            // 数字键用 surfaceContainerHigh（可点、更亮一档），
            // 清空/退格用 surfaceContainer（次要动作、更暗）。用色阶区分主次，不靠透明度。
            .background(
                if (isDigit) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.surfaceContainer,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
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
