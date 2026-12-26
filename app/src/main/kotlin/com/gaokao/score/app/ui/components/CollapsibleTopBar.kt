package com.gaokao.score.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.motionTween
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

/** 内容向上滑过这么多就收起顶部；回到顶部才展开。 */
private val CollapseThreshold = 24.dp

/**
 * 顶部整块（标题 / 距高考 + 点栏）随页面纵向滚动收起。
 *
 * 收起：点栏先收，头部稍后（两段有少量重叠）；展开反过来，头部先展开，点栏后出现。
 * 收起后内容区直接顶到状态栏下方，把空间让给内容。
 */
@Composable
public fun CollapsibleTopBar(
    collapsed: Boolean,
    header: @Composable () -> Unit,
    dots: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stagger = Motion.CollapseStagger

    // 统一走 ui/Motion.kt 的 motionTween（自带 LocalMotionScale 归零），不在组件里裸写 tween。
    val dotsExit = motionTween<IntSize>(Motion.Fast, easing = Motion.Standard)
    val dotsEnter = motionTween<IntSize>(Motion.Fast, easing = Motion.Standard, delayMs = stagger)
    val headerExit = motionTween<IntSize>(Motion.Normal, easing = Motion.Standard, delayMs = stagger)
    val headerEnter = motionTween<IntSize>(Motion.Normal, easing = Motion.Standard)
    val fadeFast = motionTween<Float>(Motion.Fast)
    val fadeFastDelayed = motionTween<Float>(Motion.Fast, delayMs = stagger)
    val fadeNormal = motionTween<Float>(Motion.Normal)
    val fadeNormalDelayed = motionTween<Float>(Motion.Normal, delayMs = stagger)

    Column(modifier = modifier) {
        AnimatedVisibility(
            visible = !collapsed,
            enter = expandVertically(headerEnter) + fadeIn(fadeNormal),
            exit = shrinkVertically(headerExit) + fadeOut(fadeNormalDelayed),
        ) { header() }
        AnimatedVisibility(
            visible = !collapsed,
            enter = expandVertically(dotsEnter) + fadeIn(fadeFastDelayed),
            exit = shrinkVertically(dotsExit) + fadeOut(fadeFast),
        ) { dots() }
    }
}

/**
 * 记住顶部是否收起：当前页纵向滚动超过阈值就收起，回到顶部（偏移 0）才展开。
 * [offsetPx] 返回 null 表示这一帧不参与判断（横向滑页进行中不改变布局，避免滑到一半抖一下）。
 */
@Composable
public fun rememberTopBarCollapsed(offsetPx: () -> Int?): Boolean {
    val density = LocalDensity.current
    val threshold = with(density) { CollapseThreshold.roundToPx() }
    val currentOffsetPx by rememberUpdatedState(offsetPx)
    var collapsed by remember { mutableStateOf(false) }
    LaunchedEffect(threshold) {
        snapshotFlow { currentOffsetPx() }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { offset ->
                if (offset > threshold) collapsed = true
                else if (offset <= 0) collapsed = false
            }
    }
    return collapsed
}
