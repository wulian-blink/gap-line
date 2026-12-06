package com.gaokao.score.app.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.components.SubjectGapRow
import com.gaokao.score.app.ui.components.gapColor
import com.gaokao.score.app.ui.motionDuration
import com.gaokao.score.core.Direction
import com.gaokao.score.core.Level

/** 主视图：只盯一个目标线 + 分科差距。 */
@Composable
public fun HomeScreen(
    snapshot: ScoreService.Snapshot,
    onAddRecord: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val assessment = snapshot.assessment
    val latest = snapshot.latest

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶栏：倒计时 + 连续记录
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "距高考 ${snapshot.daysLeft} 天",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (snapshot.streak > 0) "连续记录 ${snapshot.streak} 天" else "今天还没记录",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (assessment == null || latest == null) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("还没有成绩记录", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "记下第一次模考成绩，就能看到离目标线还差多少分。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onAddRecord) { Text("记录一次成绩") }
                }
            }
            return@Column
        }

        // 目标卡片
        val target = assessment.targetLine
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = if (target != null) "目标：${target.total} 分 · ${target.label}" else "已封顶：你已跨过最高档",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))

                val delta = assessment.totalDelta
                val headlineColorTarget = if (assessment.isCapped) {
                    gapColor(Direction.EXCEED, Level.MEDIUM, dark)
                } else {
                    gapColor(assessment.totalDirection, assessment.totalLevel, dark)
                }
                // 颜色跟着分数变化缓过去，比"红一下绿一下"的硬切更容易读。
                val headlineColor by animateColorAsState(
                    targetValue = headlineColorTarget,
                    animationSpec = tween(motionDuration(Motion.Normal)),
                    label = "headlineColor",
                )
                // 总分差用整数补间：从 19 变成 25 时数字是滚上去的，
                // 只重组这一个 Text，不牵动整页。
                val animatedDelta by animateIntAsState(
                    targetValue = delta ?: 0,
                    animationSpec = tween(motionDuration(Motion.Slow), easing = Motion.Decelerate),
                    label = "delta",
                )
                val headline = when {
                    assessment.isCapped -> "已达最高档 🎉"
                    delta == null -> "—"
                    else -> deltaText(animatedDelta)
                }
                Text(
                    text = headline,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = headlineColor,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "当前总分 ${assessment.actualTotal} / 750（${snapshot.basis.label}口径）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                val progressTarget = remember(assessment.actualTotal, target?.total) {
                    if (target != null && target.total > 0) {
                        (assessment.actualTotal.toFloat() / target.total.toFloat()).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                }
                val progress by animateFloatAsState(
                    targetValue = progressTarget,
                    animationSpec = tween(motionDuration(Motion.Slow), easing = Motion.Decelerate),
                    label = "progress",
                )
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                )
            }
        }

        // 分科差距
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("分科差距", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                if (target != null) {
                    Text(
                        text = "目标线分科：${target.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                assessment.subjects.forEachIndexed { index, item ->
                    SubjectGapRow(item = item, dark = dark)
                    if (index != assessment.subjects.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                }
            }
        }

        // 督促文案
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            ),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = encouragement(snapshot),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        // 口径提示
        if (snapshot.basis == com.gaokao.score.core.ScoreBasis.RAW) {
            Text(
                text = "当前按原始分口径展示：化/地没有原始分目标，只显示分数。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 总分差文案：动画途中也可能正好路过 0，所以三档都要覆盖。 */
private fun deltaText(delta: Int): String = when {
    delta > 0 -> "还差 $delta 分"
    delta < 0 -> "超出 ${-delta} 分"
    else -> "正好压线"
}

/** 一句鼓励/提醒的话。 */
private fun encouragement(snapshot: ScoreService.Snapshot): String {
    val a = snapshot.assessment ?: return "先记一次成绩，我们一起看差距。"
    val parts = mutableListOf<String>()
    val improvement = snapshot.improvement
    when {
        improvement == null -> parts += "这是第一条记录，起点已经记下了。"
        improvement > 0 -> parts += "比上次涨了 $improvement 分，保持这个势头！"
        improvement < 0 -> parts += "这次比上次低 ${-improvement} 分，别慌，看看哪科掉了。"
        else -> parts += "和上次持平，稳住就是进步。"
    }
    if (snapshot.streak >= 2) parts += "已连续记录 ${snapshot.streak} 天。"
    val weak = a.subjects.filter { it.hasTarget && it.direction == Direction.GAP }
        .maxByOrNull { it.delta ?: 0 }
    if (weak != null && (weak.delta ?: 0) > 0) {
        parts += "重点补：${weak.subject.label}（还差 ${weak.delta} 分）。"
    }
    val strong = a.strongSubjects.firstOrNull()
    if (strong != null) {
        parts += "${strong.subject.label} 已经超出目标 ${-(strong.delta ?: 0)} 分，是加分项。"
    }
    return parts.joinToString(" ")
}
