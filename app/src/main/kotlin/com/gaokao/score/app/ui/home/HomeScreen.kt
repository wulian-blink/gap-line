package com.gaokao.score.app.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.MotionTier
import com.gaokao.score.app.ui.components.SubjectGapRow
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.spatial
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.app.ui.theme.gapColor
import com.gaokao.score.core.Assessment
import com.gaokao.score.core.Direction
import com.gaokao.score.core.Level
import com.gaokao.score.core.ScoreBasis

/** 卡片内部的层间距：比 Spacing.CardInner 细，用来分开"标题 / 数字 / 说明"这三层。 */
private val InnerGap = 8.dp

/** 标题与它的副标题之间：这两行是一组，别用 InnerGap 拉开。 */
private val TightGap = 4.dp

/** 总分进度条高度。8dp 是 M3 里"能看清比例、又不至于像加载条"的那一档。 */
private val ProgressHeight = 8.dp

/** 状态胶囊的内边距：横向比卡片内边距小一号，胶囊才不会显得空。 */
private val PillPaddingH = 12.dp
private val PillPaddingV = 6.dp

/** 主视图：只盯一个目标线 + 分科差距。 */
@Composable
public fun HomeScreen(
    snapshot: ScoreService.Snapshot,
    onAddRecord: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val assessment = snapshot.assessment
    val latest = snapshot.latest

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(Spacing.Page),
        verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
    ) {
        HomeHeader(daysLeft = snapshot.daysLeft, streak = snapshot.streak)

        // 一条完整记录都没有时，整页只剩"请你记一次"这一件事。
        if (assessment == null || latest == null) {
            EmptyCard(onAddRecord = onAddRecord)
            return@Column
        }

        TargetCard(assessment = assessment, snapshot = snapshot)
        SubjectGapCard(assessment = assessment)
        EncouragementBlock(snapshot = snapshot)

        if (snapshot.basis == ScoreBasis.RAW) {
            Text(
                text = "当前按原始分口径展示：化/地没有原始分目标，只显示分数。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 顶栏：左边是倒计时，右边是连续记录。
 *
 * 以前这两件事都是 titleMedium / bodyMedium 的小字，挤在一行里谁也读不出来。
 * "还有多少天"是这个 App 最该被看见的数字，所以给它大字号 + 主色；
 * "连续记录"是状态，做成胶囊放在右边，扫一眼就有，不抢位置。
 */
@Composable
private fun HomeHeader(daysLeft: Long, streak: Int) {
    val countdown = countdownText(daysLeft)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(TightGap)) {
            Text(
                text = countdown.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 数字和"天"按基线对齐：数字是 24sp、单位只有 14sp，
            // 底对齐会让"天"掉到基线以下，看起来像下标。
            Row {
                // 数字走 headlineSmall（tnum 已在 Typography 里开），
                // 换天时宽度不跳，整块顶栏就不会跟着左右抖。
                Text(
                    text = countdown.value,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.alignByBaseline(),
                )
                if (countdown.unit != null) {
                    Text(
                        text = countdown.unit,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shape = CircleShape,
        ) {
            Text(
                text = if (streak > 0) "连续记录 $streak 天" else "今天还没记录",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = PillPaddingH, vertical = PillPaddingV),
            )
        }
    }
}

/** 倒计时的三段：还有 / 就是今天 / 已经过了。文案分开是因为大数字只该放数字。 */
private data class CountdownText(
    val label: String,
    val value: String,
    val unit: String?,
)

private fun countdownText(daysLeft: Long): CountdownText = when {
    daysLeft > 0L -> CountdownText("距高考", daysLeft.toString(), "天")
    daysLeft == 0L -> CountdownText("高考", "今天", null)
    else -> CountdownText("高考已过", (-daysLeft).toString(), "天")
}

/**
 * 这一页的卡片外壳。
 *
 * M3 Expressive 用色阶分层，不用阴影：卡片底 surfaceContainerLow 比页面背景（surface）深一档，
 * 层级就出来了；elevation 恒为 0，深色模式下也不会浮出一层灰雾。
 */
@Composable
private fun HomeCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Box(modifier = Modifier.padding(Spacing.CardInner)) {
            content()
        }
    }
}

/** 空状态：还没有任何成绩时的唯一动作。 */
@Composable
private fun EmptyCard(onAddRecord: () -> Unit) {
    HomeCard {
        Column(verticalArrangement = Arrangement.spacedBy(InnerGap)) {
            Text("还没有成绩记录", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "记下第一次模考成绩，就能看到离目标线还差多少分。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = onAddRecord) { Text("记录一次成绩") }
        }
    }
}

/** 目标卡：总分差是这一页的主角，其余信息都给它当注解。 */
@Composable
private fun TargetCard(assessment: Assessment, snapshot: ScoreService.Snapshot) {
    val target = assessment.targetLine
    val delta = assessment.totalDelta
    val headline = when {
        assessment.isCapped -> "已达最高档 🎉"
        delta == null -> "—"
        else -> deltaText(delta)
    }
    val headlineColorTarget = if (assessment.isCapped) {
        gapColor(Direction.EXCEED, Level.MEDIUM)
    } else {
        gapColor(assessment.totalDirection, assessment.totalLevel)
    }
    // 颜色跟着分数缓过去，比"红一下绿一下"的硬切更容易读。
    // 颜色属于状态变化，用 effects（短 tween）；过冲的弹簧只留给位移和缩放。
    val headlineColor by animateColorAsState(
        targetValue = headlineColorTarget,
        animationSpec = effects<Color>(MotionTier.Fast),
        label = "headlineColor",
    )
    // transitionSpec 不是 @Composable 上下文，动画规范必须先在组合里取好再传进去。
    val enterSpec = effects<Float>(MotionTier.Default)
    val exitSpec = effects<Float>(MotionTier.Fast)
    val scaleSpec = spatial<Float>(MotionTier.Default)

    HomeCard {
        Column(verticalArrangement = Arrangement.spacedBy(InnerGap)) {
            Text(
                text = if (target != null) {
                    "目标：${target.total} 分 · ${target.label}"
                } else {
                    "已封顶：你已跨过最高档"
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // 数字换了要"交代一声"：旧的快速淡出，新的淡入 + 从 88% 放大到 100%。
            // 用缩放而不是位移——这一行只有数字自己在变，整块位移会显得卡片在跳。
            AnimatedContent(
                targetState = headline,
                transitionSpec = {
                    (
                        fadeIn(enterSpec) + scaleIn(scaleSpec, initialScale = 0.88f)
                        ).togetherWith(fadeOut(exitSpec))
                },
                label = "totalDelta",
            ) { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = headlineColor,
                )
            }

            Text(
                text = "当前总分 ${assessment.actualTotal} / 750（${snapshot.basis.label}口径）",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val progressTarget = remember(assessment.actualTotal, target?.total) {
                if (target != null && target.total > 0) {
                    (assessment.actualTotal.toFloat() / target.total.toFloat()).coerceIn(0f, 1f)
                } else {
                    1f
                }
            }
            val progress by animateFloatAsState(
                targetValue = progressTarget,
                animationSpec = spatial<Float>(MotionTier.Slow),
                label = "progress",
            )
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ProgressHeight),
                color = headlineColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round,
                // 默认会在轨道末端留一道缝、再点一个停止圆点；这里要的是一条干净的圆头条，
                // 所以把缝收成 0、不画停止点（圆角由 strokeCap 负责）。
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        }
    }
}

/** 分科差距：六行比例条，一眼看出哪一科欠得最多。 */
@Composable
private fun SubjectGapCard(assessment: Assessment) {
    val target = assessment.targetLine
    HomeCard {
        Column(verticalArrangement = Arrangement.spacedBy(TightGap)) {
            Text(
                text = "分科差距",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (target != null) {
                Text(
                    text = "目标线分科：${target.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            assessment.subjects.forEachIndexed { index, item ->
                SubjectGapRow(item = item)
                // 分隔线用 outlineVariant：它是 M3 专门给"细分隔"的那一档，
                // surfaceVariant 现在承担的是容器色，画线会太实。
                if (index != assessment.subjects.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

/**
 * 一句鼓励/提醒的话。
 *
 * 这块是"提示"不是"可操作卡片"，所以用 Surface 而不是 Card：
 * 这样全页的 Card 都统一走 surfaceContainerLow 的色阶分层，
 * 只有这句话用 primaryContainer 做唯一的强调色块。
 */
@Composable
private fun EncouragementBlock(snapshot: ScoreService.Snapshot) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            text = encouragement(snapshot),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(Spacing.CardInner),
        )
    }
}

/** 总分差文案：三档都要覆盖，0 是"正好压线"而不是"还差 0 分"。 */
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
