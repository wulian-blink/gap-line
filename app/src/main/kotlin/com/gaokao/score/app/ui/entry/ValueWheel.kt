package com.gaokao.score.app.ui.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.motionSpring
import com.gaokao.score.app.ui.tick
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first

private const val VisibleRows = 5
private val MaxRowHeight = 62.dp
private const val HapticIntervalMs = 40L

/**
 * 数字滚轮。
 *
 * 四条实现约定（重构后把竞态全部收敛掉）：
 * 1. LazyColumn + [rememberSnapFlingBehavior] 负责惯性 + 磁吸停稳。
 * 2. 上下 contentPadding = (高 - 行高) / 2，让第 0 档也能停在正中；正中间档位由 [centeredPosition]
 *    按 `viewportStartOffset..viewportEndOffset` 的中点计算（已对照 Compose 1.13.1 源码核实：
 *    `viewportStartOffset = -beforeContentPadding`、`viewportEndOffset = maxHeight - beforeContentPadding`，
 *    两者均值恰等于屏幕视觉中心，不偏移 contentPadding）。
 * 3. **外部改值追赶永不丢帧**：取消 `LaunchedEffect` 的旧 key（selectedIndex 变化）本身就会取消上一次追赶并
 *    从当前实际像素位置重新奔向新目标，不再出现“上一次追赶还在滚 -> isScrollInProgress 拦截 -> 新目标被丢弃”。
 *    用户手指按住或手动甩动未停时，追赶循环挂起等待，不跟用户抢手势。
 * 4. **用户拨动的结果绝不丢弃**：只要不是程序在滚（`!programmatic`）且已完成首次测量，位置跨档变化就上报
 *    `onSelect`；即使用户拨完滚轮马上横滑切走卡片（`active` 变 false），这次用户滚动也会正常结算到草稿里，
 *    不会出现“轮子停在新分、草稿还是旧分、下次回来又被拉回旧分”。
 */
@Composable
internal fun ValueWheel(
    slots: List<WheelSlot>,
    selected: Int?,
    passive: Boolean,
    active: Boolean,
    fadeColor: Color,
    semanticsLabel: String,
    onSelect: (Int?) -> Unit,
    onTouch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val selectedIndex = remember(slots, selected) {
        slots.indexOfFirst { it.value == selected }.takeIf { it >= 0 } ?: 0
    }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
    val position = remember(state) { derivedStateOf { centeredPosition(state) } }

    val programmatic = remember { mutableStateOf(false) }
    val userTouching = remember { mutableStateOf(false) }
    val ready = remember { mutableStateOf(false) }
    var lastHapticAt by remember { mutableLongStateOf(0L) }

    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentSlots by rememberUpdatedState(slots)
    val currentActive by rememberUpdatedState(active)
    val chaseSpec = motionSpring(Motion.WheelChase)

    BoxWithConstraints(
        modifier = modifier
            .semantics { contentDescription = semanticsLabel }
            .pointerInput(Unit) {
                // 手指按下标记主动方 + userTouching，松手解除 userTouching（fling 由 !programmatic 继续跟踪）
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    userTouching.value = true
                    onTouch()
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        userTouching.value = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val rowHeight = minOf(maxHeight / VisibleRows.toFloat(), MaxRowHeight)
        val rowHeightPx = with(density) { rowHeight.toPx() }

        // 等列表真正完成测量且可见项就位后再开上报，防止空 layoutInfo 返回 0 把初值冲成第 0 档
        LaunchedEffect(state) {
            snapshotFlow { state.layoutInfo.visibleItemsInfo.isNotEmpty() }
                .filter { it }
                .first()
            withFrameNanos { }
            ready.value = true
        }

        // 用户滚动 -> 上报（40ms 节流震感；用户拨轮时即使卡片切到非 active 也继续结算到停稳）
        LaunchedEffect(state) {
            snapshotFlow { position.value.roundToInt() }
                .distinctUntilChanged()
                .collect { index ->
                    if (!ready.value || programmatic.value) return@collect
                    // 没在滚动且没碰手指时的静态位置变化只可能来自非当前页外部状态同步，不在这里上报：
                    // 外部改值会走下面的 chase 分支并带 programmatic 标记；非 active 页从不被用户拨动。
                    if (!userTouching.value && !state.isScrollInProgress && !active) return@collect
                    val value = currentSlots.getOrNull(index)?.value
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastHapticAt >= HapticIntervalMs && state.isScrollInProgress) {
                        lastHapticAt = now
                        haptics.tick()
                    }
                    currentOnSelect(value)
                }
        }

        // 外部改值（或联动带动）-> 追到目标档位。
        // 用户手指按着（userTouching）或正在手动甩动/吸附（state.isScrollInProgress && !programmatic）时挂起等待；
        // 上一个外部追赶还在进行时（programmatic=true），LaunchedEffect 因 selectedIndex 改变自动取消旧追赶并立即开新追赶。
        LaunchedEffect(selectedIndex, rowHeightPx, active) {
            if (!ready.value) return@LaunchedEffect
            while (active &&
                (userTouching.value || (state.isScrollInProgress && !programmatic.value))
            ) {
                delay(24L)
            }
            if (!active) return@LaunchedEffect
            val delta = selectedIndex - position.value
            if (kotlin.math.abs(delta) < 0.02f) return@LaunchedEffect
            programmatic.value = true
            try {
                state.animateScrollBy(delta * rowHeightPx, chaseSpec)
            } catch (c: CancellationException) {
                throw c
            } finally {
                programmatic.value = false
            }
        }

        LazyColumn(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Center),
            contentPadding = PaddingValues(vertical = (maxHeight - rowHeight) / 2f),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(count = slots.size) { index ->
                WheelRow(
                    label = slots[index].label,
                    rowHeight = rowHeight,
                    position = { position.value },
                    index = index,
                    passive = passive,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight)
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(fadeColor, fadeColor.copy(alpha = 0f)))),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(fadeColor.copy(alpha = 0f), fadeColor))),
        )
    }
}

@Composable
private fun WheelRow(
    label: String,
    index: Int,
    rowHeight: Dp,
    position: () -> Float,
    passive: Boolean,
) {
    val density = LocalDensity.current.density
    val centered by remember(index) { derivedStateOf { kotlin.math.abs(index - position()) < 0.5f } }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .graphicsLayer {
                val delta = (index - position()).coerceIn(-2.4f, 2.4f)
                val scale = lerp(1f, 0.6f, kotlin.math.abs(delta).coerceAtMost(1f))
                scaleX = scale
                scaleY = scale
                alpha = lerp(1f, 0.1f, (kotlin.math.abs(delta) / 2.2f).coerceAtMost(1f))
                rotationX = (delta * 18f).coerceIn(-28f, 28f)
                cameraDistance = 20f * density
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 38.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            color = when {
                passive -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                centered -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

/** 当前正中间是第几档（可为小数：3.4 表示停在第 3 和 4 之间）。 */
private fun centeredPosition(state: LazyListState): Float {
    val info = state.layoutInfo
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return 0f
    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    var best = items[0]
    var bestDistance = Float.MAX_VALUE
    for (item in items) {
        val distance = kotlin.math.abs(item.offset + item.size / 2f - center)
        if (distance < bestDistance) {
            bestDistance = distance
            best = item
        }
    }
    if (best.size <= 0) return best.index.toFloat()
    val itemCenter = best.offset + best.size / 2f
    return best.index - (itemCenter - center) / best.size
}
