package com.gaokao.score.app.ui.entry

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.confirm
import com.gaokao.score.app.ui.motionSpring
import com.gaokao.score.app.ui.tap
import com.gaokao.score.app.ui.tick
import com.gaokao.score.core.Subject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/** 点与点之间的槽宽：定死的，点变大时不会把邻居挤开（挤开会让整栏抖）。 */
private val SlotWidth = 26.dp

/** 点栏高度：它不参与布局变化，展开动画全在这一块里面发生，卡片不会被推动。 */
private val BarHeight = 56.dp

private const val RestShrinkDelay = 130L

/**
 * 科目点栏（第二版需求里的"点和长按滑动栏"）。
 *
 * 三种操作，共用一个 pointerInput：
 * 1. 轻点某个点 -> 立刻跳到那一页（[onJump]）；
 * 2. 长按这一栏 -> 整栏展开（点变大、上方浮出科目名），此时横向滑动逐点吸附（[onPreview]）；
 * 3. 松手 -> 落到最终那个点上（也是 [onJump]），展开态延迟 130ms 再收缩，
 *    让换页动画先走完，不然会感觉"两件事挤在一起"。
 */
@Composable
internal fun SubjectDots(
    subjects: List<Subject>,
    current: Int,
    filled: List<Boolean>,
    onJump: (Int) -> Unit,
    onPreview: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    var expanded by remember { mutableStateOf(false) }
    var scrubIndex by remember { mutableIntStateOf(current) }
    val expand by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = motionSpring(Motion.ScrubExpand),
        label = "scrub-expand",
    )
    val slotPx = with(density) { SlotWidth.toPx() }

    fun indexAt(x: Float, width: Float): Int {
        val raw = (x - width / 2f) / slotPx + (subjects.size - 1) / 2f
        return raw.roundToInt().coerceIn(0, subjects.size - 1)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(BarHeight)
            .pointerInput(subjects.size, slotPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val width = size.width.toFloat()
                    val longPress = awaitLongPressOrCancellation(down.id)
                    if (longPress == null) {
                        // 轻点：直接跳（震一下，否则整栏没有任何"按到了"的反馈）
                        haptics.tap()
                        onJump(indexAt(down.position.x, width))
                        return@awaitEachGesture
                    }
                    // 长按：展开并开始逐点吸附
                    haptics.confirm()
                    expanded = true
                    scrubIndex = indexAt(longPress.position.x, width)
                    onPreview(scrubIndex)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val next = indexAt(change.position.x, width)
                        if (next != scrubIndex) {
                            // 逐点吸附时每换一格给一次 tick：手感是"咔、咔、咔"而不是一片静默
                            haptics.tick()
                            scrubIndex = next
                            onPreview(next)
                        }
                        change.consume()
                    }
                    onJump(scrubIndex)
                    scope.launch {
                        delay(RestShrinkDelay)
                        expanded = false
                    }
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            subjects.forEachIndexed { index, _ ->
                val filledHere = filled.getOrNull(index) == true
                val isScrubTarget = expanded && index == scrubIndex
                val targetDp = when {
                    isScrubTarget -> 16f
                    expanded -> 9f
                    index == current -> 8f
                    else -> if (filledHere) 6f else 5f
                }
                // 用浮点驱动直径：Dp 没有 Float 弹簧，转成 dp 再给 size。
                val diameter by animateFloatAsState(
                    targetValue = targetDp,
                    animationSpec = motionSpring(Motion.DotPop),
                    label = "dot-$index",
                )
                // 展开时离手指越远越淡：让"当前选中的那个"跳出来
                val distance = if (expanded) abs(index - scrubIndex).toFloat() else 0f
                val alpha = (1f - distance * 0.22f).coerceIn(0.35f, 1f)
                Box(
                    modifier = Modifier.width(SlotWidth).height(BarHeight),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Box(
                        modifier = Modifier
                            .size(diameter.dp)
                            .clip(CircleShape)
                            .background(dotColor(filledHere, index == current, isScrubTarget))
                            .graphicsLayer {
                                this.alpha = alpha
                                // 展开时整体上移一点，给上方的科目名让位
                                translationY = -expand * with(density) { 6.dp.toPx() }
                            },
                    )
                }
            }
        }

        // 手指下的科目名：跟着 scrubIndex 横向走，纵向在展开时浮起来
        if (expand > 0.01f) {
            val centerOffset = SlotWidth * (scrubIndex.toFloat() - (subjects.size - 1) / 2f)
            Text(
                text = subjects[scrubIndex].label,
                // 手指下的科目名用 labelSmall（12sp）：它是一闪而过的提示，
                // 不能和卡片标题抢字号。
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(x = centerOffset, y = (-18 * expand).dp)
                    .graphicsLayer { this.alpha = expand },
            )
        }
    }
}

@Composable
private fun dotColor(filled: Boolean, current: Boolean, scrubTarget: Boolean): Color = when {
    scrubTarget -> MaterialTheme.colorScheme.primary
    !filled -> MaterialTheme.colorScheme.error.copy(alpha = 0.75f)
    current -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
}
