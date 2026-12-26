package com.gaokao.score.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.core.Subject
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

/** 首页/趋势共用的 7 个二级页：0 = 总分，1..6 = 六科。 */
internal val ScopeLabels: List<String> = listOf("总分") + Subject.ORDER.map { it.label }

/**
 * 首页/趋势共用的 scope ↔ pager 双向同步（单一驱动源，无握手标志位）。
 *
 * 不变量：
 * - 外部改 `scope`（点圆点、点卡片科目、从首页“看完整趋势”跳入）→ 由下面的 `LaunchedEffect(safeScope)`
 *   统一驱动 pager 到位。调用方**不要**再另起协程 `pager.animateScrollToPage(...)`（两个协程会抢滚动互斥锁互相取消）。
 * - 用户手指左右滑 pager 停稳后（`!isScrollInProgress`）→ 回写 `onScopeChange(page)`；
 *   随后 `safeScope` 变化触发的对齐 effect 发现 pager 已经在 `safeScope` 上会直接跳过，不会形成回环。
 * - 回写 `onScopeChange` 前用 `rememberUpdatedState` 的最新 `scope` 比较，避免用到过期闭包值。
 */
@Composable
internal fun rememberScopePager(
    scope: Int,
    onScopeChange: (Int) -> Unit,
    onPageLeft: suspend (Int) -> Unit,
): PagerState {
    val safeScope = scope.coerceIn(0, ScopeLabels.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeScope, pageCount = { ScopeLabels.size })
    val currentOnScopeChange by rememberUpdatedState(onScopeChange)
    val currentOnPageLeft by rememberUpdatedState(onPageLeft)
    val currentScope by rememberUpdatedState(safeScope)

    // 外部 scope 指令 -> 对齐 pager（LaunchedEffect 自带取消合并：快速连点只执行最后一次）
    LaunchedEffect(safeScope, pagerState) {
        val misaligned = pagerState.settledPage != safeScope ||
            abs(pagerState.currentPageOffsetFraction) > 0.01f
        if (misaligned) {
            val diff = abs(pagerState.currentPage - safeScope)
            if (diff > 1) {
                pagerState.scrollToPage(safeScope)
            } else {
                pagerState.animateScrollToPage(safeScope)
            }
        }
    }

    // 用户滑页停稳 -> 回写 scope 并清理刚离开的页（让它下次进入从头看）
    LaunchedEffect(pagerState) {
        var lastSettled = pagerState.settledPage
        snapshotFlow { if (pagerState.isScrollInProgress) null else pagerState.settledPage }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { page ->
                val changed = page != lastSettled
                val prev = lastSettled
                lastSettled = page
                if (changed) {
                    currentOnPageLeft(prev)
                }
                if (page != currentScope) {
                    currentOnScopeChange(page)
                }
            }
    }

    return pagerState
}

@Composable
internal fun ScopePagerScaffold(
    pagerState: PagerState,
    collapsed: Boolean,
    header: @Composable () -> Unit,
    onScopeChange: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
    content: @Composable (index: Int, pagerState: PagerState) -> Unit,
) {
    val currentOnScopeChange = rememberUpdatedState(onScopeChange)
    val currentLabels = ScopeLabels

    Column(modifier = modifier.fillMaxSize()) {
        CollapsibleTopBar(
            collapsed = collapsed,
            header = header,
            dots = {
                PageDots(
                    labels = currentLabels,
                    current = pagerState.currentPage.coerceIn(0, currentLabels.lastIndex),
                    onJump = { index ->
                        // 只改 scope，由 rememberScopePager 统一驱动 pager，保证单一滚动驱动源
                        currentOnScopeChange.value(index.coerceIn(0, currentLabels.lastIndex))
                    },
                    modifier = Modifier.padding(horizontal = Spacing.Page),
                )
            },
        )
        HorizontalPager(
            state = pagerState,
            key = { it },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            beyondViewportPageCount = 0,
        ) { index ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val offset = index - (pagerState.currentPage + pagerState.currentPageOffsetFraction)
                        alpha = 1f - 0.22f * abs(offset).coerceAtMost(1f)
                    },
            ) {
                content(index, pagerState)
            }
        }
    }
}
