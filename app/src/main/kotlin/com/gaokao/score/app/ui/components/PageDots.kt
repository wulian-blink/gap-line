package com.gaokao.score.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.MotionTier
import com.gaokao.score.app.ui.confirm
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.motionSpring
import com.gaokao.score.app.ui.tap
import com.gaokao.score.app.ui.tick
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val SlotWidth = 26.dp
private val BarHeight = 28.dp
private const val RestShrinkDelay = 130L

/**
 * 通用点状二级页切换。
 *
 * 手势判定（修掉旧版把“滑页蹭到点栏”当成跳页的两个 bug）：
 * 1. 轻点：只有手指抬起时位移仍在 touchSlop 内、且事件未被消费的干净点击才触发 `onJump`；
 *    手指横滑离开（超过 touchSlop）松手时**不跳页**，让外层 pager / 列表正常处理滑动。
 * 2. 长按拖动：长按触发展开；拖动过程中调用 `onPreview` 预览目标页，`expanded` 一旦因手势取消 / 组件销毁中断
 *    也会在 `finally` 里复位，绝不出现 `labels.size` 变化（录入页 6↔7 个点）后卡在展开态的情况。
 * 3. 延迟收缩任务用 `shrinkJob` 记录，只在下一次长按真正进入拖动时取消它。
 *    注意不能把取消放在 `awaitEachGesture` 每轮开头：手势块返回后，`awaitEachGesture` 的
 *    `awaitAllPointersUp()` 发现当前事件（就是刚松手的那次 UP）已经没有按下的指针，会立刻开始下一轮，
 *    把刚排上的收缩任务原地取消 —— 展开态就永远收不回去。
 */
@Composable
public fun PageDots(
    labels: List<String>,
    current: Int,
    onJump: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onPreview: (Int) -> Unit = {},
    filled: List<Boolean>? = null,
) {
    if (labels.isEmpty()) return
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    var expanded by remember { mutableStateOf(false) }
    var scrubIndex by remember { mutableIntStateOf(current.coerceIn(0, labels.lastIndex)) }
    var shrinkJob by remember { mutableStateOf<Job?>(null) }
    val slotPx = with(density) { SlotWidth.toPx() }
    val touchSlop = with(density) { 16.dp.toPx() }
    val safeCurrent = current.coerceIn(0, labels.lastIndex)

    val currentLabels by rememberUpdatedState(labels)
    val currentOnJump by rememberUpdatedState(onJump)
    val currentOnPreview by rememberUpdatedState(onPreview)

    fun indexAt(x: Float, width: Float): Int {
        val list = currentLabels
        val raw = (x - width / 2f) / slotPx + (list.size - 1) / 2f
        return raw.roundToInt().coerceIn(0, list.lastIndex)
    }

    // labels.size 变化（6 <-> 7 个点）时收掉进行中的展开态，保持状态干净
    LaunchedEffect(labels.size) {
        expanded = false
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = BarHeight)
            .pointerInput(labels.size, slotPx, touchSlop) {
                val longPressTimeout = viewConfiguration.longPressTimeoutMillis
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val width = size.width.toFloat()

                    // 阶段一：在长按超时内监听手指 —— 抬起=干净轻点、移动超 slop=滑动取消、超时=进入长按拖动。
                    // 绝不先调 awaitLongPressOrCancellation 再补等 UP：它返回 null 时 UP 已经被消费掉，再等就死锁。
                    val cancelledBySlop = awaitPressEndOrTimeout(down, longPressTimeout, touchSlop)
                    if (cancelledBySlop == PressResult.TAP) {
                        haptics.tap()
                        currentOnJump(indexAt(down.position.x, width))
                        return@awaitEachGesture
                    }
                    if (cancelledBySlop == PressResult.CANCELLED) {
                        // 让外层（HorizontalPager / 可滚动容器）正常接管这次滑动
                        return@awaitEachGesture
                    }

                    // 阶段二：已进入长按拖动（scrub）
                    haptics.confirm()
                    shrinkJob?.cancel()
                    expanded = true
                    scrubIndex = indexAt(down.position.x, width)
                    currentOnPreview(scrubIndex)
                    var completed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                completed = true
                                break
                            }
                            val next = indexAt(change.position.x, width)
                            if (next != scrubIndex) {
                                haptics.tick()
                                scrubIndex = next
                                currentOnPreview(next)
                            }
                            change.consume()
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } finally {
                        if (completed) {
                            currentOnJump(scrubIndex.coerceIn(0, currentLabels.lastIndex))
                        }
                        shrinkJob?.cancel()
                        shrinkJob = scope.launch {
                            delay(RestShrinkDelay)
                            expanded = false
                        }
                        if (!completed) expanded = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.height(24.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            labels.forEachIndexed { index, label ->
                val filledHere = filled?.getOrNull(index) ?: true
                val hasFilled = filled != null
                val isScrubTarget = expanded && index == scrubIndex
                val targetDp = when {
                    isScrubTarget -> 16f
                    expanded -> 9f
                    index == safeCurrent -> 8f
                    else -> if (hasFilled && !filledHere) 5f else 6f
                }
                val diameter by animateFloatAsState(
                    targetValue = targetDp,
                    animationSpec = motionSpring(Motion.DotPop),
                    label = "dot-$index",
                )
                val distance = if (expanded) abs(index - scrubIndex).toFloat() else 0f
                val alpha = (1f - distance * 0.22f).coerceIn(0.35f, 1f)
                val targetColor = dotColor(filledHere, hasFilled, index == safeCurrent, isScrubTarget)
                val color by animateColorAsState(
                    targetValue = targetColor,
                    animationSpec = effects<Color>(MotionTier.Fast),
                    label = "dotColor-$index",
                )

                val appear = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    appear.animateTo(1f)
                }

                Box(
                    modifier = Modifier
                        .width(SlotWidth)
                        .height(24.dp)
                        .semantics {
                            role = Role.Button
                            contentDescription = label
                            if (index == safeCurrent) stateDescription = "当前页"
                            onClick {
                                onJump(index)
                                true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size((diameter * appear.value).dp)
                            .alpha(alpha * appear.value)
                            .clip(CircleShape)
                            .background(color),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(effects<Float>(MotionTier.Fast)),
            exit = fadeOut(effects<Float>(MotionTier.Fast)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-16).dp),
        ) {
            Text(
                text = labels[scrubIndex.coerceIn(0, labels.lastIndex)],
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

private enum class PressResult { TAP, LONG_PRESS, CANCELLED }

/**
 * 阶段一手势追踪：从按下开始，返回 [PressResult]：
 * - 超时前抬起：消费抬起事件并返回 [PressResult.TAP]；
 * - 位移 > slop 或指针丢失/取消：返回 [PressResult.CANCELLED]（不消费移动事件，交给外层 pager）；
 * - 按住超过 [timeoutMillis] 未抬起：返回 [PressResult.LONG_PRESS]（`withTimeoutOrNull` 会正确取消挂起中的 awaitPointerEvent）。
 */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.awaitPressEndOrTimeout(
    down: PointerInputChange,
    timeoutMillis: Long,
    slopPx: Float,
): PressResult = withTimeoutOrNull(timeoutMillis) {
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull PressResult.CANCELLED
        if (!change.pressed) {
            change.consume()
            return@withTimeoutOrNull PressResult.TAP
        }
        val dx = change.position.x - down.position.x
        val dy = change.position.y - down.position.y
        if (hypot(dx.toDouble(), dy.toDouble()) > slopPx) {
            return@withTimeoutOrNull PressResult.CANCELLED
        }
    }
    @Suppress("UNREACHABLE_CODE")
    PressResult.CANCELLED
} ?: PressResult.LONG_PRESS

@Composable
private fun dotColor(filled: Boolean, hasFilled: Boolean, current: Boolean, scrubTarget: Boolean): Color = when {
    scrubTarget -> MaterialTheme.colorScheme.primary
    hasFilled && !filled -> MaterialTheme.colorScheme.error.copy(alpha = 0.75f)
    current -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
}
