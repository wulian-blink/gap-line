package com.gaokao.score.app.ui.entry

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.components.PageDots
import com.gaokao.score.app.ui.components.formatDelta
import com.gaokao.score.app.ui.motionDuration
import com.gaokao.score.app.ui.tap
import com.gaokao.score.app.ui.tick
import com.gaokao.score.app.ui.theme.gapColor
import com.gaokao.score.core.AssignScore
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreEngine
import com.gaokao.score.core.ScoreLine
import com.gaokao.score.core.Subject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 一天的毫秒数：DatePicker 用"UTC 零点的毫秒"表示某一天。 */
private const val MillisPerDay = 86_400_000L

/** 相邻卡露边的宽度：让用户知道"还能往左滑"。 */
private val PagePeek = 26.dp

/** 卡间距。 */
private val PageGap = 12.dp

/**
 * 成绩录入：一科一张卡，左右滑；卡内滚轮上下滑选数字。
 *
 * 这个页面没有"保存"按钮：值一变就由 AppRoot 防抖落库（[EntryDraftState.revision]），
 * 半条（没填满）也会存，所以切页签/换日期都不会丢分数。
 *
 * 两件事必须交给 AppRoot 做，因为这个页面不碰仓库：
 * - 换日期：要先拿旧 id 把当前稿落库，再换新记录（[onDateChange]）；
 * - 联动开关：要写进设置里（用户偏好，[onLinkedChange]）。
 */
// M3 的 DatePicker 到 material3 1.5 仍是实验 API，但它是唯一能跟主题走的日期选择器；
// 系统那套 DatePickerDialog 不跟主题色，也没有 M3 的进场动画。
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EntryScreen(
    snapshot: ScoreService.Snapshot,
    draft: EntryDraftState,
    revealToken: Int,
    revealSubject: Subject?,
    onNewRecord: () -> Unit,
    onDateChange: (String) -> Unit,
    onLinkedChange: (Subject, Boolean) -> Unit,
    onReuseLast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    // 这些值由草稿派生，但只关心“是否完成/有没有值/点栏填没填/当前目标线”。
    // 如果直接在父级读 draft.isComplete()/hasAnyValue()，每滚一格都会让整个录入页重组
    // （包括 pager 和所有可见卡片）；derivedStateOf 只在派生结果真的变化时才通知。
    val complete by remember { derivedStateOf { draft.isComplete() } }
    val hasAnyValue by remember { derivedStateOf { draft.hasAnyValue() } }
    val enteredCount by remember { derivedStateOf { draft.enteredCount() } }
    val dotFilled by remember {
        derivedStateOf {
            Subject.ORDER.map { subject ->
                draft.rawOf(subject) != null || draft.assignedOf(subject) != null
            } + if (complete) listOf(true) else emptyList()
        }
    }
    // 录入页的目标线要跟着“正在编辑的这份草稿”走，而不是最近一次已保存的完整记录。
    // 例如上次 500 分（目标 520），这次录到 560 分时目标应自动进阶到 580。
    // 草稿还没填满六科时没有合法总分，退回最近一次完整记录的目标线。
    val draftTargetLine by remember(snapshot.lines, snapshot.basis, snapshot.assessment) {
        derivedStateOf {
            val sheet = draft.toSheet()
            if (sheet != null && sheet.isComplete) {
                ScoreEngine.pickTargetLine(snapshot.lines, sheet.total(snapshot.basis))
            } else {
                snapshot.assessment?.targetLine
            }
        }
    }
    val pagerState = rememberPagerState(
        pageCount = { if (complete) Subject.ORDER.size + 1 else Subject.ORDER.size },
    )
    var showDatePicker by remember { mutableStateOf(false) }
    var keypadTarget by remember { mutableStateOf<FieldKey?>(null) }
    var rankTarget by remember { mutableStateOf<RankTarget?>(null) }
    var shakeSubject by remember { mutableStateOf<Subject?>(null) }
    var shakeToken by remember { mutableIntStateOf(0) }
    var previewJob by remember { mutableStateOf<Job?>(null) }

    // 从历史打开一条"待补全"的记录：AppRoot 把 token +1，这里滚到第一张缺的卡、抖一下。
    LaunchedEffect(revealToken) {
        if (revealToken <= 0) return@LaunchedEffect
        val subjectIndex = revealSubject?.let { Subject.ORDER.indexOf(it) }
            ?.takeIf { it >= 0 }
        if (subjectIndex != null) {
            pagerState.animateScrollToPage(subjectIndex)
            return@LaunchedEffect
        }
        val target = draft.firstMissingIndex()
        if (target < 0) return@LaunchedEffect
        pagerState.animateScrollToPage(target)
        shakeSubject = Subject.ORDER[target]
        shakeToken++
    }

    val date = remember(draft.dateIso) {
        runCatching { LocalDate.parse(draft.dateIso) }.getOrNull() ?: LocalDate.now()
    }
    val labels = remember(complete) {
        Subject.ORDER.map { it.label } + if (complete) listOf("总分排名") else emptyList()
    }
    val currentPage = pagerState.currentPage.coerceIn(0, labels.lastIndex)
    val canReuse = !draft.persisted && !hasAnyValue && snapshot.latest != null

    // 清空任一科后第 7 页会收起：别让 pager 停在一个已经不存在的页上。
    LaunchedEffect(complete) {
        if (!complete && pagerState.currentPage >= Subject.ORDER.size) {
            pagerState.scrollToPage(Subject.ORDER.size - 1)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ---------- 标题 + 右上角"+" ----------
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "记录一次成绩",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                // 半条也会自动落库，所以这里分两档：填满=已自动记录，没填满=已保存 N/6 科
                val status = when {
                    complete -> "已自动记录"
                    hasAnyValue -> "已保存 $enteredCount/6 科"
                    else -> null
                }
                if (status != null) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                // 用 IconButton 而不是自己接 pointerInput：自带涟漪、无障碍点击语义
                // 和最小 48dp 的触摸区，TalkBack 也能"点"到它。
                IconButton(onClick = onNewRecord) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = "新增一条记录",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ---------- 日期 + 第几科 ----------
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                ) {
                    Text("考试日期：${draft.dateIso}", style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (currentPage < Subject.ORDER.size) {
                        "第 ${currentPage + 1}/${Subject.ORDER.size} 科"
                    } else {
                        "总分排名"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 未保存的新稿且库里已有完整考试时，给一个显式的“沿用上次六科”。
            // 只复制分数；点完 AppRoot 会立刻新建记录并给几秒撤销。
            if (canReuse) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    AssistChip(
                        onClick = onReuseLast,
                        label = { Text("沿用上次六科") },
                    )
                }
            }

            // ---------- 科目点栏 ----------
            PageDots(
                labels = labels,
                current = currentPage,
                filled = dotFilled,
                onJump = { index ->
                    scope.launch { pagerState.animateScrollToPage(index.coerceIn(0, labels.lastIndex)) }
                },
                onPreview = { index ->
                    // 长按拖动时卡片实时跟手：每次都开一个 scrollToPage，旧的取消掉
                    previewJob?.cancel()
                    previewJob = scope.launch {
                        pagerState.scrollToPage(index.coerceIn(0, labels.lastIndex))
                    }
                },
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            // ---------- 卡片 ----------
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = PagePeek, vertical = 6.dp),
                pageSpacing = PageGap,
            ) { index ->
                if (index < Subject.ORDER.size) {
                    SubjectCard(
                        subject = Subject.ORDER[index],
                        pageIndex = index,
                        pagerState = pagerState,
                        // 只让停稳后的当前页滚轮做自动滚动：邻页也在组合里，
                        // 如果它们一起从 0 滚到目标分，沿用/撤销时会同时跑 6 个长动画，
                        // 手机直接掉帧。等用户真的滑到那一页，再让它自己滚过去。
                        active = index == pagerState.settledPage,
                        draft = draft,
                        snapshot = snapshot,
                        targetLine = draftTargetLine,
                        shakeSubject = shakeSubject,
                        shakeToken = shakeToken,
                        onOpenKeypad = { key ->
                            rankTarget = null
                            keypadTarget = key
                        },
                        onLinkedChange = onLinkedChange,
                        onOpenRank = { subject ->
                            keypadTarget = null
                            rankTarget = RankTarget(subject)
                        },
                    )
                } else {
                    TotalRankPage(
                        draft = draft,
                        snapshot = snapshot,
                        targetLine = draftTargetLine,
                        onOpenRank = {
                            keypadTarget = null
                            rankTarget = RankTarget(null)
                        },
                    )
                }
            }

            Text(
                text = "上下滑滚轮填分，停稳即自动保存；化/地赋分按估算自动带出，可手改",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 6.dp),
            )
        }

        // ---------- 日期选择（M3） ----------
        if (showDatePicker) {
            val pickerState = rememberDatePickerState(
                // 换算按 UTC：DatePicker 内部就是 UTC 零点毫秒，用本地时区会差一天。
                initialSelectedDateMillis = date.toEpochDay() * MillisPerDay,
            )
            DatePickerDialog(
                onDismissRequest = { showDatePicker = false },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pickerState.selectedDateMillis?.let { millis ->
                                val picked = Instant.ofEpochMilli(millis)
                                    .atZone(ZoneOffset.UTC)
                                    .toLocalDate()
                                // 不直接改 dateIso：先让 AppRoot 把当前稿存到旧日期，再换新记录
                                onDateChange(picked.toString())
                            }
                            showDatePicker = false
                        },
                    ) { Text("确定") }
                },
                dismissButton = {
                    TextButton(onClick = { showDatePicker = false }) { Text("取消") }
                },
            ) {
                DatePicker(state = pickerState)
            }
        }

        // ---------- 自绘数字键盘 ----------
        val target = keypadTarget
        AnimatedVisibility(
            visible = target != null,
            enter = slideInVertically(animationSpec = tween(motionDuration(Motion.Normal))) { it } +
                fadeIn(animationSpec = tween(motionDuration(Motion.Fast))),
            exit = slideOutVertically(animationSpec = tween(motionDuration(Motion.Normal))) { it } +
                fadeOut(animationSpec = tween(motionDuration(Motion.Fast))),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            if (target != null) {
                val range = if (target.kind == FieldKind.RAW) {
                    0..target.subject.fullScore
                } else {
                    AssignScore.MIN_ASSIGNED..target.subject.fullScore
                }
                NumberPad(
                    title = target.subject.label + " · " +
                        if (target.kind == FieldKind.RAW) "卷面分" else "赋分",
                    subtitle = "可填 ${range.first}–${range.last}，留空表示不填",
                    range = range,
                    initial = draft.values[target],
                    onConfirm = { value ->
                        draft.activate(target.subject, target.kind)
                        draft.setValue(target, value)
                        keypadTarget = null
                    },
                    onDismiss = { keypadTarget = null },
                )
            }
        }

        // ---------- 排名数字键盘 ----------
        val rank = rankTarget
        AnimatedVisibility(
            visible = rank != null,
            enter = slideInVertically(animationSpec = tween(motionDuration(Motion.Normal))) { it } +
                fadeIn(animationSpec = tween(motionDuration(Motion.Fast))),
            exit = slideOutVertically(animationSpec = tween(motionDuration(Motion.Normal))) { it } +
                fadeOut(animationSpec = tween(motionDuration(Motion.Fast))),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            if (rank != null) {
                val subject = rank.subject
                NumberPad(
                    title = if (subject == null) "总分排名" else "${subject.label} · 排名",
                    subtitle = "填 1–99999，留空表示不填；不记总人数",
                    range = 1..99999,
                    initial = if (subject == null) draft.totalRank else draft.rankOf(subject),
                    onConfirm = { value ->
                        if (subject == null) draft.updateTotalRank(value) else draft.setRank(subject, value)
                        rankTarget = null
                    },
                    onDismiss = { rankTarget = null },
                )
            }
        }
    }
}

/** 排名弹窗的目标：subject 为 null 表示总分排名。 */
private data class RankTarget(val subject: Subject?)

@Composable
private fun SubjectCard(
    subject: Subject,
    pageIndex: Int,
    pagerState: PagerState,
    active: Boolean,
    draft: EntryDraftState,
    snapshot: ScoreService.Snapshot,
    targetLine: ScoreLine?,
    shakeSubject: Subject?,
    shakeToken: Int,
    onOpenKeypad: (FieldKey) -> Unit,
    onLinkedChange: (Subject, Boolean) -> Unit,
    onOpenRank: (Subject) -> Unit,
) {
    val density = LocalDensity.current
    val cardColor = MaterialTheme.colorScheme.surfaceContainerLow
    // 档位表是纯数据但很长（卷面 0..150 + 赋分 30..100），没必要每次重组都重建一遍
    val rawSlotList = remember(subject.fullScore) { rawSlots(subject.fullScore) }
    val assignedSlotList = remember(subject.fullScore) { assignedSlots(subject.fullScore) }
    // 联动是**按科**的：这一科关掉不影响别的科目
    val linked = draft.isLinked(subject) && subject.hasAssigned
    val activeKind = draft.activeKind(subject)
    val raw = draft.rawOf(subject)
    val assigned = draft.assignedOf(subject)
    val amplitude = with(density) { Motion.ShakeAmplitude.dp.toPx() }

    // 缺卡提醒的左右抖：Animatable 0..1 当进度，位移在 offset 里现算（不参与重组）
    val shake = remember { Animatable(1f) }
    LaunchedEffect(shakeToken) {
        if (shakeToken > 0 && shakeSubject == subject) {
            shake.snapTo(0f)
            shake.animateTo(1f, tween(Motion.ShakeStep * 6))
        }
    }

    Card(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                // 相邻卡缩小一点点。只动缩放，**不要动 alpha**：
                // 一旦 alpha != 1，系统会把这一层渲染到离屏图层，硬件阴影
                // （RenderNode 的 shadowElevation）在离屏图层里就不画了，
                // 表现就是"一滑动，卡片的阴影就没了"。变暗交给卡内的遮罩层做。
                val offset = pageIndex - (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                val distance = abs(offset).coerceAtMost(1f)
                scaleX = 1f - distance * 0.06f
                scaleY = scaleX
            }
            .offset {
                if (shake.value >= 1f) {
                    IntOffset.Zero
                } else {
                    IntOffset((sin(shake.value * PI.toFloat() * 6f) * amplitude).roundToInt(), 0)
                }
            },
        // 圆角与底色都走主题：extraLarge = 28dp，卡片底色是比页面亮一档的 surfaceContainerLow。
        // 不给阴影：M3 Expressive 用色阶分层，阴影在浅色下会把卡片边缘糊掉。
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                // ---------- 卡头 ----------
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(subject.label, style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "满分 ${subject.fullScore}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    if (subject.hasAssigned) {
                        val on = draft.isLinked(subject)
                        LinkChip(linked = on, onClick = { onLinkedChange(subject, !on) })
                    }
                }

                // ---------- 滚轮 ----------
                if (subject.hasAssigned) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        WheelWithTap(
                            slots = rawSlotList,
                            selected = raw,
                            passive = linked && activeKind == FieldKind.ASSIGNED,
                            active = active,
                            fadeColor = cardColor,
                            semanticsLabel = subject.label + " 卷面分",
                            onSelect = { draft.setValue(FieldKey(subject, FieldKind.RAW), it) },
                            onTouch = { draft.activate(subject, FieldKind.RAW) },
                            onOpenKeypad = { onOpenKeypad(FieldKey(subject, FieldKind.RAW)) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight(0.35f)
                                .align(Alignment.CenterVertically)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        )
                        WheelWithTap(
                            slots = assignedSlotList,
                            selected = assigned,
                            passive = linked && activeKind == FieldKind.RAW,
                            active = active,
                            fadeColor = cardColor,
                            semanticsLabel = subject.label + " 赋分",
                            onSelect = { draft.setValue(FieldKey(subject, FieldKind.ASSIGNED), it) },
                            onTouch = { draft.activate(subject, FieldKind.ASSIGNED) },
                            onOpenKeypad = { onOpenKeypad(FieldKey(subject, FieldKind.ASSIGNED)) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "卷面",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (linked) "赋分（估算）" else "赋分",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    WheelWithTap(
                        slots = rawSlotList,
                        selected = raw,
                        passive = false,
                        active = active,
                        fadeColor = cardColor,
                        semanticsLabel = subject.label + " 卷面分",
                        onSelect = { draft.setValue(FieldKey(subject, FieldKind.RAW), it) },
                        onTouch = { draft.activate(subject, FieldKind.RAW) },
                        onOpenKeypad = { onOpenKeypad(FieldKey(subject, FieldKind.RAW)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }

                // ---------- 底部：目标线差距 ----------
                Spacer(Modifier.height(6.dp))
                GapFooter(
                    subject = subject,
                    draft = draft,
                    snapshot = snapshot,
                    targetLine = targetLine,
                    onOpenRank = { onOpenRank(subject) },
                )
            }

            // 邻卡变淡：和卡片同色的半透明遮罩，覆盖在内容之上。
            // 为什么不用层 alpha：见上面 graphicsLayer 的注释（会让阴影消失）。
            // 这里在绘制阶段读 pager 位置，滑动时不会触发重组。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        val offset = pageIndex -
                            (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                        val dim = abs(offset).coerceAtMost(1f) * 0.45f
                        if (dim > 0.001f) drawRect(color = cardColor, alpha = dim)
                    },
            )
        }
    }
}

/** 滚轮 + "点中间数字弹键盘"。点判定挂在父级，滚动仍然是子级 LazyColumn 的，互不抢。 */
@Composable
private fun WheelWithTap(
    slots: List<WheelSlot>,
    selected: Int?,
    passive: Boolean,
    active: Boolean,
    fadeColor: Color,
    semanticsLabel: String,
    onSelect: (Int?) -> Unit,
    onTouch: () -> Unit,
    onOpenKeypad: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier = modifier
            // 点一下滚轮弹数字键盘：这个动作没有可见控件，必须显式给无障碍语义，
            // 否则 TalkBack 只会读"数学 卷面分"而点不动。
            .semantics {
                role = Role.Button
                onClick(label = "用键盘输入") { onOpenKeypad(); true }
            }
            .pointerInput(semanticsLabel) {
                detectTapGestures {
                    haptics.tap()
                    onOpenKeypad()
                }
            },
    ) {
        ValueWheel(
            slots = slots,
            selected = selected,
            passive = passive,
            active = active,
            fadeColor = fadeColor,
            semanticsLabel = semanticsLabel,
            onSelect = onSelect,
            onTouch = onTouch,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun GapFooter(
    subject: Subject,
    draft: EntryDraftState,
    snapshot: ScoreService.Snapshot,
    targetLine: ScoreLine?,
    onOpenRank: () -> Unit,
) {
    val basis = snapshot.basis
    val actual = when {
        basis == ScoreBasis.RAW -> draft.rawOf(subject)
        subject.hasAssigned -> draft.assignedOf(subject) ?: draft.rawOf(subject)
        else -> draft.rawOf(subject)
    }
    val comparison = actual?.let { ScoreEngine.compareSubject(subject, it, targetLine, basis) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "目标",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = comparison?.target?.toString() ?: "—",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = comparison?.let { formatDelta(it.delta) } ?: "—",
                style = MaterialTheme.typography.labelLarge,
                color = if (comparison == null) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    gapColor(comparison.direction, comparison.level)
                },
            )
            Spacer(Modifier.weight(1f))
            RankChip(
                label = draft.rankOf(subject)?.let { "排名 $it" } ?: "排名 —",
                onClick = onOpenRank,
                enabled = draft.rawOf(subject) != null || draft.assignedOf(subject) != null,
            )
        }
        if (subject.hasAssigned) {
            val raw = draft.rawOf(subject)
            val assigned = draft.assignedOf(subject)
            val warn = raw != null && assigned != null && assigned < raw
            Text(
                text = when {
                    raw == null || assigned == null -> "赋分按估算自动带出，可手改"
                    warn -> "赋分比卷面低 ${raw - assigned} 分，确认吗"
                    else -> "赋分 − 卷面 = +${assigned - raw}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (warn) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

/** 录入页第 7 页：六科齐全后的总结 + 总分排名入口。 */
@Composable
private fun TotalRankPage(
    draft: EntryDraftState,
    snapshot: ScoreService.Snapshot,
    targetLine: ScoreLine?,
    onOpenRank: () -> Unit,
) {
    val sheet = draft.toSheet()
    val total = sheet?.total(snapshot.basis) ?: 0
    val target = targetLine
    val delta = target?.let { it.total - total }
    Card(
        modifier = Modifier.fillMaxSize(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("六科已填完", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                text = "总分 $total / 750（${snapshot.basis.label}口径）",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            )
            if (target != null) {
                Text(
                    text = "目标：${target.total} 分 · ${target.label}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = formatDelta(delta),
                    style = MaterialTheme.typography.titleMedium,
                    color = gapColor(
                        direction = ScoreEngine.directionOf(delta ?: 0),
                        level = ScoreEngine.levelOf(delta ?: 0, Subject.TOTAL_FULL_SCORE),
                    ),
                )
            } else {
                Text(
                    text = "已跨过最高档",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "总分排名",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                RankChip(
                    label = draft.totalRank?.let { "排名 $it" } ?: "排名 —",
                    onClick = onOpenRank,
                )
            }
            Text(
                text = "排名只记名次，不记总人数。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RankChip(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    AssistChip(
        onClick = onClick,
        enabled = enabled,
        label = { Text(label) },
    )
}

@Composable
private fun LinkChip(linked: Boolean, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    // Surface(onClick) 而不是自己接 pointerInput：带涟漪、带 Role.Button 语义、
    // 自动有最小触摸区，TalkBack 也能激活。
    Surface(
        onClick = {
            haptics.tap()
            onClick()
        },
        shape = CircleShape,
        color = if (linked) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        modifier = Modifier
            .height(30.dp)
            .semantics {
                contentDescription = if (linked) "关闭卷面与赋分联动" else "开启卷面与赋分联动"
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 10.dp),
        ) {
            Icon(
                imageVector = if (linked) Icons.Filled.Link else Icons.Filled.LinkOff,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = if (linked) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = if (linked) "联动" else "独立",
                style = MaterialTheme.typography.labelSmall,
                color = if (linked) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
