package com.gaokao.score.app.ui.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import com.gaokao.score.core.AssignScore
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * 滚轮的一个档位。value 为 null 表示"未填"，固定排在第一位（最上方）。
 *
 * 为什么需要一格"未填"：改版前 OutlinedTextField 用空串表达"这门还没填"，
 * 而 0 分是真实成绩，两者不能混。滚轮没法表达空值，只能给它一格。
 */
internal data class WheelSlot(val value: Int?, val label: String)

/** 卷面分档位：未填 + 0..满分。 */
internal fun rawSlots(fullScore: Int): List<WheelSlot> = buildList {
    add(WheelSlot(null, "—"))
    for (v in 0..fullScore) add(WheelSlot(v, v.toString()))
}

/** 赋分档位：未填 + 30..100（官方赋分下限是 30，不是 0）。 */
internal fun assignedSlots(fullScore: Int): List<WheelSlot> = buildList {
    add(WheelSlot(null, "—"))
    val top = minOf(fullScore, AssignScore.MAX_ASSIGNED)
    for (v in AssignScore.MIN_ASSIGNED..top) add(WheelSlot(v, v.toString()))
}

private const val VisibleRows = 5
private val MaxRowHeight = 62.dp
private const val HapticIntervalMs = 40L

/**
 * 数字滚轮。
 *
 * 四条实现约定，每条都有原因：
 * 1. LazyColumn + [rememberSnapFlingBehavior] 负责"甩动惯性 + 磁吸停稳"，不手写物理。
 * 2. 上下各留 (高 - 行高) / 2 的 padding，让第 0 档停在正中；"现在停在第几档"由
 *    [centeredPosition] 从 layoutInfo 现算——带 contentPadding 时 firstVisibleItemIndex
 *    的偏移语义会差一格，不能用。
 * 3. 外部改值（联动带动、键盘输入）按"像素"滚：只依赖"滚一行 = 换一档"这一条，
 *    不依赖 scrollToItem 的 offset 语义，避免不同版本上的居中偏差。
 * 4. 程序自己滚的时候不许回调 onSelect，否则 联动 -> 跟随 -> 再上报 -> 死循环。
 */
@Composable
internal fun ValueWheel(
    slots: List<WheelSlot>,
    selected: Int?,
    passive: Boolean,
    fadeColor: Color,
    semanticsLabel: String,
    onSelect: (Int?) -> Unit,
    onTouch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val selectedIndex = remember(slots, selected) {
        slots.indexOfFirst { it.value == selected }.coerceAtLeast(0)
    }
    val state = rememberLazyListState()
    val position = remember(state) { derivedStateOf { centeredPosition(state) } }

    // programmatic：程序正在替用户滚（初始定位 / 外部改值），这段时间的滚动不算用户操作
    val programmatic = remember { mutableStateOf(false) }
    // lastReported：我们自己刚上报出去的值，回到这里时不该再触发滚动动画
    val lastReported = remember { mutableStateOf<Int?>(null) }
    var ready by remember { mutableStateOf(false) }
    var lastHapticAt by remember { mutableStateOf(0L) }

    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentSlots by rememberUpdatedState(slots)
    val chaseSpec = motionSpring(Motion.WheelChase)

    BoxWithConstraints(
        modifier = modifier
            .semantics { contentDescription = semanticsLabel }
            .pointerInput(Unit) {
                // 手指一落下就把这个轮子切成"主动"，同一张卡的另一个轮子随即变灰。
                // 只观察不消费：LazyColumn 自己的滑动照常工作。
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    onTouch()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val rowHeight = minOf(maxHeight / VisibleRows.toFloat(), MaxRowHeight)
        val rowHeightPx = with(density) { rowHeight.toPx() }

        // 初始定位：先回到最开头（第 0 档必在正中），再按行数滚过去。
        // 用行高做 key：第一次组合时 maxHeight 可能是 0，量到真实高度后要重来一次。
        // withFrameNanos 是必须的：LaunchedEffect 在布局之前就跑，这时候 scrollBy 会被
        // 当成"列表还没量、位移 0"，位置就永远停在第一档。
        LaunchedEffect(rowHeightPx) {
            if (ready || rowHeightPx <= 0f) return@LaunchedEffect
            withFrameNanos { }
            programmatic.value = true
            if (selectedIndex > 0) {
                state.scrollToItem(0)
                state.scrollBy(selectedIndex * rowHeightPx)
            }
            programmatic.value = false
            ready = true
        }

        // 用户滚动 -> 上报（每跨一档一次触感，40ms 节流：飞滚时连震会变成嗡嗡声）
        LaunchedEffect(state) {
            snapshotFlow { position.value.roundToInt() }
                .distinctUntilChanged()
                .map { index -> index to currentSlots.getOrNull(index)?.value }
                .collect { (_, value) ->
                    if (!ready || programmatic.value) return@collect
                    lastReported.value = value
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastHapticAt >= HapticIntervalMs) {
                        lastHapticAt = now
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    currentOnSelect(value)
                }
        }

        // 外部改值 -> 滚过去。用户正在自己滚的时候不抢（否则会抢手势）。
        LaunchedEffect(selectedIndex, selected, rowHeightPx) {
            if (!ready) return@LaunchedEffect
            if (lastReported.value == selected) return@LaunchedEffect
            if (state.isScrollInProgress) return@LaunchedEffect
            val delta = selectedIndex - position.value
            if (abs(delta) < 0.01f) return@LaunchedEffect
            programmatic.value = true
            try {
                state.animateScrollBy(delta * rowHeightPx, chaseSpec)
            } finally {
                programmatic.value = false
                lastReported.value = selected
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
                    index = index,
                    rowHeight = rowHeight,
                    position = { position.value },
                    passive = passive,
                )
            }
        }

        // 上下渐隐遮罩：滚出可视区的行淡掉，不做硬裁切。卡片底色是已知的，
        // 用底色渐变盖上去比 BlendMode.DstIn 稳（后者在部分机型上和硬件层打架）。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(listOf(fadeColor, fadeColor.copy(alpha = 0f))),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(listOf(fadeColor.copy(alpha = 0f), fadeColor)),
                ),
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
    // 只有"是不是正中间"这一位需要参与组合；其余几何变换在 graphicsLayer 里按绘制帧现算，
    // 所以滚轮滚动时这里不会每帧重组。
    val centered by remember(index) { derivedStateOf { abs(index - position()) < 0.5f } }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .graphicsLayer {
                val delta = (index - position()).coerceIn(-2.4f, 2.4f)
                val scale = lerp(1f, 0.6f, abs(delta).coerceAtMost(1f))
                scaleX = scale
                scaleY = scale
                alpha = lerp(1f, 0.1f, (abs(delta) / 2.2f).coerceAtMost(1f))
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

/** 当前正中间是第几档（可为小数：3.4 表示停在 3 和 4 之间）。 */
private fun centeredPosition(state: LazyListState): Float {
    val info = state.layoutInfo
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return 0f
    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    var best = items[0]
    var bestDistance = Float.MAX_VALUE
    for (item in items) {
        val distance = abs(item.offset + item.size / 2f - center)
        if (distance < bestDistance) {
            bestDistance = distance
            best = item
        }
    }
    val itemCenter = best.offset + best.size / 2f
    return best.index - (itemCenter - center) / best.size
}
