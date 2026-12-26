package com.gaokao.score.app.ui.history

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import com.gaokao.score.app.ui.MotionTier
import com.gaokao.score.app.ui.effects
import com.gaokao.score.app.ui.spatial
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreSheet

/**
 * 记录多选态。
 *
 * 趋势总分页、趋势单科页和“记录”一级页各有一套完全相同的选择态
 * （选择/取消/删除确认/对比弹窗）。抽成一个状态对象 + 一个宿主 Composable，
 * 三页只负责把当前列表按显示顺序传进来。
 */
internal class RecordSelectionState {
    var selecting: Boolean by mutableStateOf(false)
    var selectedIds: Set<String> by mutableStateOf(emptySet())
    var confirmDelete: Boolean by mutableStateOf(false)
    var compareOpen: Boolean by mutableStateOf(false)

    fun start(id: String) {
        // 已经在多选态里再长按另一条：是加选，不是把原来的选择清掉。
        selectedIds = if (selecting) selectedIds + id else setOf(id)
        selecting = true
    }

    fun toggle(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun exit() {
        selecting = false
        selectedIds = emptySet()
        confirmDelete = false
        compareOpen = false
    }

    /** 列表被筛选/删除后，丢掉已经不在当前列表里的选中项。 */
    fun retain(availableIds: Set<String>) {
        if (selectedIds.any { it !in availableIds }) {
            selectedIds = selectedIds.intersect(availableIds)
            // 筛选后一条都不剩就退出多选，不留下“已选 0 条”的空操作条。
            if (selecting && selectedIds.isEmpty()) selecting = false
        }
    }
}

@Composable
internal fun rememberRecordSelectionState(): RecordSelectionState =
    remember { RecordSelectionState() }

/**
 * 多选操作条 + 删除确认 + 对比弹窗。
 *
 * [allSheets] 用来按 [RecordSelectionState.selectedIds] 找回完整记录（顺序沿用列表顺序）；
 * [onDelete] 在用户确认后收到被选中的 id 集合。
 */
@Composable
internal fun RecordSelectionHost(
    state: RecordSelectionState,
    allSheets: List<ScoreSheet>,
    basis: ScoreBasis,
    onDelete: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val selectedSheets = remember(state.selectedIds, allSheets) {
        allSheets.filter { it.id in state.selectedIds }
    }
    val availableIds = remember(allSheets) { allSheets.map { it.id }.toSet() }
    LaunchedEffect(availableIds) { state.retain(availableIds) }

    // 用高度展开/收起而不是 slide：slide 只挪摆放偏移、不改占位高度，横条淡出后布局仍占着高度，
    // 等弹簧尾巴走完才一次性把位置让出来，下方内容就会「先干等、再慢半拍回落」。
    val barSizeSpec = spatial<IntSize>(MotionTier.Default)
    val barFadeInSpec = effects<Float>(MotionTier.Default)
    val barFadeOutSpec = effects<Float>(MotionTier.Fast)

    AnimatedVisibility(
        visible = state.selecting,
        enter = expandVertically(barSizeSpec, expandFrom = Alignment.Top) + fadeIn(barFadeInSpec),
        exit = shrinkVertically(barSizeSpec, shrinkTowards = Alignment.Top) + fadeOut(barFadeOutSpec),
        modifier = modifier,
    ) {
        SelectionBar(
            count = state.selectedIds.size,
            actions = HistoryAction.entries.filter { state.selectedIds.size >= it.minSelection },
            onAction = { action ->
                when (action) {
                    HistoryAction.DELETE -> state.confirmDelete = true
                    HistoryAction.COMPARE -> state.compareOpen = true
                    HistoryAction.EXPORT -> exportSelection(context, selectedSheets, basis)
                }
            },
            onCancel = { state.exit() },
        )
    }

    if (state.confirmDelete) {
        AlertDialog(
            onDismissRequest = { state.confirmDelete = false },
            title = { Text("删除记录") },
            text = { Text("要删除选中的 ${state.selectedIds.size} 条记录吗？删除后无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(state.selectedIds)
                        state.confirmDelete = false
                        state.exit()
                    },
                ) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { state.confirmDelete = false }) { Text("取消") }
            },
        )
    }

    if (state.compareOpen && selectedSheets.size >= 2) {
        CompareDialog(
            sheets = selectedSheets,
            basis = basis,
            onDismiss = { state.compareOpen = false },
        )
    }
}
