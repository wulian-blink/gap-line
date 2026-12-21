package com.gaokao.score.app.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.gaokao.score.app.ui.motionDuration
import com.gaokao.score.app.ui.motionSpring
import com.gaokao.score.app.ui.tap
import com.gaokao.score.app.ui.tick
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 点与点之间的槽宽：定死的，点变大时不会把邻居挤开（挤开会让整栏抖）。 */
private val SlotWidth = 26.dp

/** 点栏最小高度：上面一行当前页名称，下面一排点；整栏都是点击/长按热区。 */
private val BarHeight = 48.dp

private const val RestShrinkDelay = 130L

/**
 * 通用点状二级页切换：首页 / 趋势的 7 个 scope、录入页的科目页共用。
 *
 * 三种操作，共用一个 pointerInput：
 * 1. 轻点某个点 -> 立刻跳到那一页；
 * 2. 长按这一栏 -> 整栏展开（点变大），横向滑动逐点吸附；
 * 3. 松手 -> 落到最终那个点，展开态延迟收缩。
 *
 * 当前页名称常显在点上方。每个点额外挂了 Role.Button + onClick 语义，
 * 所以 TalkBack 也能逐个点选，不是只能整栏读。
 */
@Composable
public fun PageDots(
    labels: List<String>,
    current: Int,
    onJump: (Int) -> Unit,
    onPreview: (Int) -> Unit,
    modifier: Modifier = Modifier,
    filled: List<Boolean>? = null,
) {
    if (labels.isEmpty()) return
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
    val safeCurrent = current.coerceIn(0, labels.lastIndex)

    fun indexAt(x: Float, width: Float): Int {
        val raw = (x - width / 2f) / slotPx + (labels.size - 1) / 2f
        return raw.roundToInt().coerceIn(0, labels.size - 1)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = BarHeight)
            .pointerInput(labels.size, slotPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val width = size.width.toFloat()
                    val longPress = awaitLongPressOrCancellation(down.id)
                    if (longPress == null) {
                        haptics.tap()
                        onJump(indexAt(down.position.x, width))
                        return@awaitEachGesture
                    }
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
        contentAlignment = Alignment.Center,
    ) {
        // 当前页名称常显。长按滑动时跟着 scrubIndex 走；切换时淡入淡出，
        // 不让文字硬切（界面切换的“交代一声”）。
        val label = labels[(if (expanded) scrubIndex else safeCurrent).coerceIn(0, labels.lastIndex)]
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Crossfade(
                targetState = label,
                animationSpec = effects<Float>(MotionTier.Fast),
                label = "pageLabel",
            ) { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(4.dp))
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

                    // 新出现的点（录入页第 7 个“总分排名”）淡入 + 轻微放大；
                    // 其余点首帧也走同一段，但时间很短，不抢戏。
                    val appear = remember { Animatable(0f) }
                    val appearDuration = motionDuration(Motion.Normal)
                    LaunchedEffect(Unit) {
                        appear.animateTo(1f, tween(appearDuration, easing = Motion.Decelerate))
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
        }
    }
}

@Composable
private fun dotColor(filled: Boolean, hasFilled: Boolean, current: Boolean, scrubTarget: Boolean): Color = when {
    scrubTarget -> MaterialTheme.colorScheme.primary
    hasFilled && !filled -> MaterialTheme.colorScheme.error.copy(alpha = 0.75f)
    current -> MaterialTheme.colorScheme.primary
    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
}
