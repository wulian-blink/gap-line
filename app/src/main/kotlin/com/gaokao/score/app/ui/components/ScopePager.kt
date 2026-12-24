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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.gaokao.score.app.ui.theme.Spacing
import com.gaokao.score.core.Subject
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** 首页/趋势共用的 7 个二级页：0 = 总分，1..6 = 六科。 */
internal val ScopeLabels: List<String> = listOf("总分") + Subject.ORDER.map { it.label }

/**
 * 首页/趋势共用的“当前 scope ↔ pager 停稳页”同步。
 *
 * 两个页面原来各抄了一份完全相同的逻辑（还有各自的两个 LaunchedEffect、scopeFromPager、
 * firstScopePass）。抽到这里以后，任何一处修滑动回写/外部跳页的竞态，两边一起生效。
 *
 * @param onPageLeft 离开某页时调用（通常是把它自己的滚动位置归零），在挂起上下文里执行。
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
    var scopeFromPager by remember { mutableStateOf<Int?>(null) }
    var firstScopePass by remember { mutableStateOf(true) }

    LaunchedEffect(pagerState) {
        var previous = pagerState.settledPage
        snapshotFlow {
            // 拖动/滑行途中 settledPage 会跟着 currentPage 或动画目标页变；
            // 这时回写 scope 会让父层重组，进而打断正在进行的滑动。
            if (pagerState.isScrollInProgress) null else pagerState.settledPage
        }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { page ->
                if (page != previous) {
                    currentOnPageLeft(previous)
                    previous = page
                    // 只有用户真的换了页才回写 scope。首次进入时 pager 可能还停在旧页，
                    // 那一帧不能把上层共享的 scope 覆盖成旧页。
                    scopeFromPager = page
                    currentOnScopeChange(page)
                }
            }
    }

    LaunchedEffect(safeScope) {
        // pager 自己停稳后回写的 scope 不用再对齐：它已经在整页上，
        // 此时再 scrollToPage 会把用户紧接着开始的下一次滑动取消掉。
        val fromPager = scopeFromPager == safeScope
        scopeFromPager = null
        if (fromPager) {
            firstScopePass = false
            return@LaunchedEffect
        }
        // 首次组合（含从其它页签切回后恢复的 PagerState）可能停在旧页或半截偏移；
        // 之后只有外部入口改了 scope 才需要对齐。
        if (pagerState.currentPage != safeScope ||
            pagerState.settledPage != safeScope ||
            (firstScopePass && pagerState.currentPageOffsetFraction != 0f)
        ) {
            pagerState.scrollToPage(safeScope)
        }
        firstScopePass = false
    }

    return pagerState
}

/**
 * 二级页骨架：可折叠顶栏（头部 + 点栏）+ 带淡出效果的 HorizontalPager。
 *
 * 页面只提供头部和每页内容；点栏长按拖动、外部跳页、滑动时的透明度变化都在这里。
 */
@Composable
internal fun ScopePagerScaffold(
    pagerState: PagerState,
    collapsed: Boolean,
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (index: Int, pagerState: PagerState) -> Unit,
) {
    val coroutine = rememberCoroutineScope()
    var previewJob by remember { mutableStateOf<Job?>(null) }

    Column(modifier = modifier.fillMaxSize()) {
        CollapsibleTopBar(
            collapsed = collapsed,
            header = header,
            dots = {
                PageDots(
                    labels = ScopeLabels,
                    current = pagerState.currentPage.coerceIn(0, ScopeLabels.lastIndex),
                    onJump = { index -> coroutine.launch { pagerState.animateScrollToPage(index) } },
                    onPreview = { index ->
                        previewJob?.cancel()
                        previewJob = coroutine.launch { pagerState.scrollToPage(index) }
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
            // 滑动时页面轻微淡出，停稳回到 1；和横向位移一起构成“换页了”的反馈。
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
