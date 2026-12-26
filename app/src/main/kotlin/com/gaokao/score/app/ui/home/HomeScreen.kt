package com.gaokao.score.app.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.TextButton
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
import com.gaokao.score.app.ui.components.ScopeLabels
import com.gaokao.score.app.ui.components.ScopePagerScaffold
import com.gaokao.score.app.ui.components.rememberTopBarCollapsed
import com.gaokao.score.app.ui.components.rememberScopePager
import com.gaokao.score.app.ui.components.Sparkline
import com.gaokao.score.app.ui.components.SubjectGapRow
import com.gaokao.score.app.ui.components.formatSigned
import com.gaokao.score.app.ui.components.gapScalePercent
import com.gaokao.score.app.ui.components.scoreChangeColor
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.spatial
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.app.ui.theme.gapColor
import com.gaokao.score.core.Assessment
import com.gaokao.score.core.Direction
import com.gaokao.score.core.Level
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreEngine
import com.gaokao.score.core.Subject

/** 卡片内部的层间距。 */
private val InnerGap = 8.dp

/** 标题与副标题之间。 */
private val TightGap = 4.dp

/** 总分进度条高度。 */
private val ProgressHeight = 8.dp

/** 状态胶囊的内边距。 */
private val PillPaddingH = 12.dp
private val PillPaddingV = 6.dp

/** 首页：总分 + 6 科的“现在”视图，点状二级页左右切换。 */
@Composable
public fun HomeScreen(
    snapshot: ScoreService.Snapshot,
    scope: Int,
    onScopeChange: (Int) -> Unit,
    onAddRecord: () -> Unit,
    onOpenTrend: (Subject) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 每个二级页各自一份纵向滚动状态：不让页与页共用同一个滚动偏移，
    // 切页时新页也从顶部开始（之前的 bug：切过去会停在上一页滚到的位置）。
    val scrollStates = remember { List(ScopeLabels.size) { ScrollState(0) } }
    val pagerState = rememberScopePager(
        scope = scope,
        onScopeChange = onScopeChange,
        onPageLeft = { index -> scrollStates[index].scrollTo(0) },
    )

    // 按“用户当前正在看的页”判断收起：用 currentPage 而不是 settledPage（否则滑到新页后顶栏延迟弹出/跳动），
    // 横向滑动中仍冻结状态避免抖动；同时把当前页 index 传给 Scaffold 便于圆点即时高亮。
    val topBarCollapsed = rememberTopBarCollapsed {
        if (pagerState.isScrollInProgress) {
            null
        } else {
            scrollStates[pagerState.currentPage.coerceIn(0, scrollStates.lastIndex)].value
        }
    }

    ScopePagerScaffold(
        pagerState = pagerState,
        collapsed = topBarCollapsed,
        onScopeChange = onScopeChange,
        modifier = modifier,
        header = {
            HomeHeader(
                daysLeft = snapshot.daysLeft,
                streak = snapshot.streak,
                modifier = Modifier.padding(
                    start = Spacing.Page,
                    end = Spacing.Page,
                    top = Spacing.Page,
                    bottom = 4.dp,
                ),
            )
        },
    ) { index, pager ->
        if (index == 0) {
            HomeTotalPage(
                snapshot = snapshot,
                scrollState = scrollStates[0],
                onAddRecord = onAddRecord,
                onOpenSubject = { subject ->
                    val target = Subject.ORDER.indexOf(subject) + 1
                    if (target > 0) onScopeChange(target)
                },
            )
        } else {
            HomeSubjectPage(
                snapshot = snapshot,
                subject = Subject.ORDER[index - 1],
                scrollState = scrollStates[index],
                onOpenTrend = onOpenTrend,
            )
        }
    }
}

@Composable
private fun HomeTotalPage(
    snapshot: ScoreService.Snapshot,
    scrollState: ScrollState,
    onAddRecord: () -> Unit,
    onOpenSubject: (Subject) -> Unit,
) {
    val assessment = snapshot.assessment
    val latest = snapshot.latest
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(Spacing.Page),
        verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
    ) {
        if (assessment == null || latest == null) {
            EmptyCard(onAddRecord = onAddRecord, partialCount = snapshot.partial.size)
            return@Column
        }

        TargetCard(assessment = assessment, snapshot = snapshot)
        InsightBlock(snapshot = snapshot)
        SubjectGapCard(assessment = assessment, snapshot = snapshot, onOpenSubject = onOpenSubject)

        if (snapshot.basis == ScoreBasis.RAW) {
            Text(
                text = "当前按原始分口径展示：化/地没有原始分目标，只显示分数。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HomeSubjectPage(
    snapshot: ScoreService.Snapshot,
    subject: Subject,
    scrollState: ScrollState,
    onOpenTrend: (Subject) -> Unit,
) {
    val summary = snapshot.subjectStats[subject]
    val latest = summary?.latest
    val assessment = snapshot.assessment
    val targetLine = assessment?.targetLine
    val target = targetLine?.targetOf(subject, snapshot.basis)
    val comparison = latest?.let {
        ScoreEngine.compareSubject(subject, it.value, targetLine, snapshot.basis)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(Spacing.Page),
        verticalArrangement = Arrangement.spacedBy(Spacing.BetweenCards),
    ) {
        HomeCard {
            Column(verticalArrangement = Arrangement.spacedBy(InnerGap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = subject.label,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "满分 ${subject.fullScore}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    if (latest != null && !latest.complete) {
                        Tag("小测")
                    }
                }

                if (latest == null) {
                    Text(
                        text = "这一科还没有记录。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val scoreColor = if (comparison != null && comparison.hasTarget) {
                        gapColor(comparison.direction, comparison.level)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = latest.value.toString(),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                            color = scoreColor,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(TightGap)) {
                            Text(
                                text = latest.date.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            summary.latestDelta?.let { delta ->
                                Text(
                                    text = "较上次 ${formatSigned(delta)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = scoreChangeColor(delta),
                                )
                            }
                        }
                    }

                    if (comparison != null && comparison.hasTarget) {
                        SubjectGapRow(
                            item = comparison,
                            showLabel = false,
                            scalePercent = null,
                        )
                        if (targetLine != null && targetLine.isEstimatedTarget(subject, snapshot.basis)) {
                            Text(
                                text = "目标分由赋分目标按估算反推；最新单科成绩来自小测时不代表完整考试水平。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Text(
                            text = when {
                                assessment == null -> "还没有六科完整成绩，暂时没有目标线。"
                                assessment.isCapped -> "已跨过最高档，当前没有下一档目标。"
                                else -> "当前口径下这一科没有目标分。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    summary.latestRank?.let { rank ->
                        Text(
                            text = "排名 $rank",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        val points = summary?.points.orEmpty()
        if (points.isNotEmpty()) {
            HomeCard {
                Column(verticalArrangement = Arrangement.spacedBy(InnerGap)) {
                    Text(
                        text = "最近 3 次",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val recent = points.takeLast(3)
                    Sparkline(
                        values = recent.map { it.value },
                        target = target,
                        description = "最近 ${recent.size} 次 ${recent.joinToString("、") { it.value.toString() }} 分",
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        recent.forEach { point ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = point.value.toString(),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = point.date.toString().takeLast(5),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = { onOpenTrend(subject) }) { Text("看完整趋势") }
        }
    }
}

@Composable
private fun HomeHeader(daysLeft: Long, streak: Int, modifier: Modifier = Modifier) {
    val countdown = countdownText(daysLeft)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(TightGap)) {
            Text(
                text = countdown.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row {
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

@Composable
private fun EmptyCard(onAddRecord: () -> Unit, partialCount: Int) {
    HomeCard {
        Column(verticalArrangement = Arrangement.spacedBy(InnerGap)) {
            Text("还没有六科完整成绩", style = MaterialTheme.typography.titleMedium)
            Text(
                text = if (partialCount > 0) {
                    "已有 $partialCount 条单科记录，左右滑动看单科；也可以先记一次完整考试。"
                } else {
                    "记下第一次完整模考成绩，就能看到离目标线还差多少。"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = onAddRecord) { Text("记录一次成绩") }
        }
    }
}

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
    val headlineColor by animateColorAsState(
        targetValue = headlineColorTarget,
        animationSpec = effects<Color>(MotionTier.Fast),
        label = "headlineColor",
    )
    val enterSpec = effects<Float>(MotionTier.Default)
    val exitSpec = effects<Float>(MotionTier.Fast)
    val scaleSpec = spatial<Float>(MotionTier.Default)

    val ladderText = buildList {
        snapshot.ladder?.achieved?.let { add("已过 ${it.total}") }
        snapshot.ladder?.target?.let { add("目标 ${it.total}") }
        snapshot.ladder?.next?.let { add("下一档 ${it.total}") }
    }.joinToString(" · ")

    HomeCard {
        Column(verticalArrangement = Arrangement.spacedBy(InnerGap)) {
            Text(
                text = if (target != null) {
                    "目标：${target.basisTotal(snapshot.basis)} 分 · ${target.label}"
                } else {
                    "已封顶：你已跨过最高档"
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (ladderText.isNotBlank()) {
                Text(
                    text = ladderText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedContent(
                targetState = headline,
                transitionSpec = {
                    (fadeIn(enterSpec) + scaleIn(scaleSpec, initialScale = 0.88f))
                        .togetherWith(fadeOut(exitSpec))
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
                text = "当前总分 ${assessment.actualTotal} / ${Subject.TOTAL_FULL_SCORE}（${snapshot.basis.label}口径）",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            snapshot.latest?.totalRank?.let { rank ->
                Text(
                    text = "总分排名 $rank",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val targetTotal = assessment.targetTotal
            val progressTarget = remember(assessment.actualTotal, targetTotal) {
                if (targetTotal != null && targetTotal > 0) {
                    (assessment.actualTotal.toFloat() / targetTotal.toFloat()).coerceIn(0f, 1f)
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
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        }
    }
}

@Composable
private fun InsightBlock(snapshot: ScoreService.Snapshot) {
    val assessment = snapshot.assessment ?: return
    val insight = snapshot.insight
    val lines = mutableListOf<String>()
    val improvement = snapshot.improvement
    lines += when {
        improvement == null -> "这是第一条完整记录，起点已经记下了。"
        improvement > 0 -> "比上次涨了 $improvement 分，保持这个势头。"
        improvement < 0 -> "这次比上次低 ${-improvement} 分，别慌，先看波动科目。"
        else -> "和上次持平，稳住就是进步。"
    }
    if (insight.movers.isNotEmpty()) {
        lines += "本次变化：" + insight.movers.joinToString("、") {
            "${it.subject.label} ${formatSigned(it.delta)}"
        }
    }
    val weak = insight.weak
    if (weak != null) {
        val plateau = insight.plateau.firstOrNull { it.subject == weak.subject }
        val suffix = if (plateau != null) {
            "；近三次 ${plateau.values.joinToString("→")}，基本没动"
        } else {
            ""
        }
        lines += "长期短板：${weak.subject.label} ${weak.actual}/${weak.target ?: "—"}，" +
            "还差 ${weak.delta ?: 0} 分$suffix"
    }
    assessment.strongSubjects.firstOrNull()?.let { strong ->
        lines += "加分项：${strong.subject.label} 已超出目标 ${-(strong.delta ?: 0)} 分"
    }
    if (snapshot.streak >= 2) {
        lines += "已连续记录 ${snapshot.streak} 天"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(Spacing.CardInner),
            verticalArrangement = Arrangement.spacedBy(TightGap),
        ) {
            lines.forEach { line ->
                Text(text = line, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SubjectGapCard(
    assessment: Assessment,
    snapshot: ScoreService.Snapshot,
    onOpenSubject: (Subject) -> Unit,
) {
    val target = assessment.targetLine
    val scale = gapScalePercent(assessment.subjects)
    HomeCard {
        Column(verticalArrangement = Arrangement.spacedBy(TightGap)) {
            Text(
                text = "分科差距",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "基于最近一次六科完整记录" + (target?.let { " · 目标线：${it.label}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            assessment.subjects.forEachIndexed { index, item ->
                val latestSubject = snapshot.subjectStats[item.subject]?.latest
                val latestCompleteDate = snapshot.latest?.date
                val newerQuiz = latestSubject != null && !latestSubject.complete &&
                    (latestCompleteDate == null || latestSubject.date >= latestCompleteDate)
                SubjectGapRow(
                    item = item,
                    scalePercent = scale,
                    newerQuiz = newerQuiz,
                    onClick = { onOpenSubject(item.subject) },
                )
                if (index != assessment.subjects.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun Tag(text: String) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private fun deltaText(delta: Int): String = when {
    delta > 0 -> "还差 $delta 分"
    delta < 0 -> "超出 ${-delta} 分"
    else -> "正好压线"
}
