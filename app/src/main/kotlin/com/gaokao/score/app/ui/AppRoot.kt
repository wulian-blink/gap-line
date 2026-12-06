package com.gaokao.score.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.toDto
import com.gaokao.score.app.ui.entry.EntryDraftState
import com.gaokao.score.app.ui.entry.EntryScreen
import com.gaokao.score.app.ui.history.HistoryScreen
import com.gaokao.score.app.ui.home.HomeScreen
import com.gaokao.score.app.ui.settings.SettingsScreen
import com.gaokao.score.app.widget.WidgetUpdater
import com.gaokao.score.core.ScoreSheet
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private enum class Tab(val label: String) {
    Home("目标"),
    Trend("趋势"),
    Entry("录入"),
    Settings("设置"),
}

/** 自动保存的防抖窗口：滚轮停下 600ms 才落库，中途继续滑就只算最后一次。 */
private const val SaveDebounceMs = 600L

/** 小组件的防抖窗口：它要画 Bitmap，比写 DataStore 贵得多。 */
private const val WidgetDebounceMs = 1500L

/**
 * 应用根组件：底部四个页签 + 数据订阅 + 录入草稿 + 自动保存。
 *
 * 录入草稿放在这一层而不是 EntryScreen 内部，原因有两个：
 * 1. 底部导航要拦"还没填完就切页"——它必须先能看见草稿；
 * 2. 换页签时草稿不能丢——rememberSaveable 挂在根上，切走切回、旋屏、进程被回收都还在。
 */
@Composable
public fun AppRoot() {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val data by repository.data.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableIntStateOf(Tab.Home.ordinal) }
    val draft = rememberSaveable(saver = EntryDraftState.Saver) { EntryDraftState.empty(LocalDate.now()) }

    // 点了别的页签但录入没填完：先把用户送回缺的那张卡，再记住他想去哪个页签
    var pendingTab by remember { mutableIntStateOf(-1) }
    var focusMissingToken by remember { mutableIntStateOf(0) }
    var widgetJob by remember { mutableStateOf<Job?>(null) }

    val snapshot = remember(data) { data?.let { ScoreService.build(it) } }
    val current = snapshot

    // 首次拿到数据时播种：今天已经有记录就续写它，否则留空。
    LaunchedEffect(current) {
        val loaded = current ?: return@LaunchedEffect
        if (draft.seeded) return@LaunchedEffect
        val today = LocalDate.now()
        draft.seed(today, loaded.sheets.lastOrNull { it.date == today })
    }

    // 落库 + 小组件刷新的唯一路径：自动保存和"+"的收尾都走这里，避免两套写入口。
    val persist: suspend (ScoreSheet) -> Unit = { sheet ->
        val dto = sheet.toDto()
        repository.update { existing ->
            val found = existing.sheets.any { it.id == dto.id }
            existing.copy(
                sheets = if (found) {
                    existing.sheets.map { if (it.id == dto.id) dto else it }
                } else {
                    existing.sheets + dto
                },
            )
        }
        widgetJob?.cancel()
        widgetJob = scope.launch {
            delay(WidgetDebounceMs)
            runCatching { WidgetUpdater.refreshAll(context) }
        }
    }

    // 自动保存：不读 draft.revision 参与组合（否则每滚一格就整页重组），用 snapshotFlow 旁听。
    // 注意 revision 必须是快照状态，否则这里只会收到一次初值、被 drop(1) 丢掉，保存体一次都不跑。
    LaunchedEffect(repository) {
        snapshotFlow { draft.revision }
            .drop(1)
            .collectLatest {
                delay(SaveDebounceMs)
                val sheet = draft.toSheet() ?: return@collectLatest
                persist(sheet)
            }
    }

    // 每个页签自己的 rememberSaveable 状态（滚动位置等）都留在这里，切走再切回来不会丢。
    val screenStates = rememberSaveableStateHolder()
    val motionScale = rememberSystemMotionScale()

    // 页签切换的唯一入口：录入没填完时，第一次点只是"提醒"，同一个按钮点第二次才真的切。
    val switchTab: (Int) -> Unit = { target ->
        if (target != tab) {
            val blocked = draft.hasAnyValue() && !draft.isComplete()
            when {
                !blocked -> {
                    pendingTab = -1
                    tab = target
                }
                pendingTab == target -> {
                    pendingTab = -1
                    tab = target
                }
                else -> {
                    pendingTab = target
                    tab = Tab.Entry.ordinal
                    focusMissingToken++
                }
            }
        }
    }

    CompositionLocalProvider(LocalMotionScale provides motionScale) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item.ordinal,
                            onClick = { switchTab(item.ordinal) },
                            icon = {
                                Icon(
                                    imageVector = when (item) {
                                        Tab.Home -> Icons.Filled.Flag
                                        Tab.Trend -> Icons.AutoMirrored.Filled.ShowChart
                                        Tab.Entry -> Icons.Filled.Edit
                                        Tab.Settings -> Icons.Filled.Settings
                                    },
                                    contentDescription = item.label,
                                )
                            },
                            label = { Text(item.label) },
                        )
                    }
                }
            },
        ) { padding ->
            val contentModifier = Modifier
                .fillMaxSize()
                .padding(padding)

            if (current == null) {
                // DataStore 首帧读取通常只有几毫秒：铺一块同色空白，比先转一个圈再消失干净。
                Box(modifier = contentModifier)
                return@Scaffold
            }

            // transitionSpec 不是 @Composable 上下文，时长要在外面取好
            val normalMs = motionDuration(Motion.Normal)
            val fastMs = motionDuration(Motion.Fast)
            AnimatedContent(
                targetState = Tab.entries[tab],
                modifier = contentModifier,
                transitionSpec = {
                    // 往右的页签从右边进，往左的从左边进；位移只有屏宽的 6%，
                    // 足以交代"换页了"，又不会让人等它滑完。
                    val forward = targetState.ordinal > initialState.ordinal
                    val enterOffset = { width: Int -> (width * 0.06f).toInt() * if (forward) 1 else -1 }
                    val exitOffset = { width: Int -> (width * 0.04f).toInt() * if (forward) -1 else 1 }
                    (
                        fadeIn(tween(normalMs, easing = Motion.Standard)) +
                            slideInHorizontally(
                                animationSpec = tween(normalMs, easing = Motion.Standard),
                                initialOffsetX = enterOffset,
                            )
                        ).togetherWith(
                        fadeOut(tween(fastMs)) +
                            slideOutHorizontally(
                                animationSpec = tween(normalMs, easing = Motion.Standard),
                                targetOffsetX = exitOffset,
                            ),
                    ).using(SizeTransform(clip = false))
                },
                label = "tab",
            ) { currentTab ->
                screenStates.SaveableStateProvider(currentTab.name) {
                    when (currentTab) {
                        Tab.Home -> HomeScreen(
                            snapshot = current,
                            onAddRecord = { switchTab(Tab.Entry.ordinal) },
                            modifier = Modifier.fillMaxSize(),
                        )
                        Tab.Trend -> HistoryScreen(snapshot = current, modifier = Modifier.fillMaxSize())
                        Tab.Entry -> EntryScreen(
                            snapshot = current,
                            draft = draft,
                            focusMissingToken = focusMissingToken,
                            onNewRecord = {
                                // 先收尾再清空：startNew 会把 revision 归零，
                                // 在途的防抖保存会被 collectLatest 取消，不清就丢记录。
                                val finished = draft.toSheet()
                                draft.startNew(LocalDate.now())
                                if (finished != null) scope.launch { persist(finished) }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        Tab.Settings -> SettingsScreen(snapshot = current, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
