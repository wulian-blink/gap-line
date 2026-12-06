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
import com.gaokao.score.app.data.toLinked
import com.gaokao.score.app.data.toLinkedDto
import com.gaokao.score.app.ui.entry.EntryDraftState
import com.gaokao.score.app.ui.entry.EntryScreen
import com.gaokao.score.app.ui.history.HistoryScreen
import com.gaokao.score.app.ui.home.HomeScreen
import com.gaokao.score.app.ui.settings.SettingsScreen
import com.gaokao.score.app.widget.WidgetUpdater
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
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
 * 1. 自动保存、换日期、删除记录都要碰仓库，只有一个写入入口才不会互相打架；
 * 2. 换页签时草稿不能丢——rememberSaveable 挂在根上，切走切回、旋屏、进程被回收都还在。
 */
@Composable
public fun AppRoot() {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val data by repository.data.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableIntStateOf(Tab.Home.ordinal) }
    val draft = rememberSaveable(saver = EntryDraftState.Saver) {
        EntryDraftState.empty(LocalDate.now())
    }

    // 从历史打开一条"待补全"的记录时 +1：录入页据此滚到第一张缺的卡。
    var revealToken by remember { mutableIntStateOf(0) }
    var widgetJob by remember { mutableStateOf<Job?>(null) }

    val snapshot = remember(data) { data?.let { ScoreService.build(it) } }
    val current = snapshot

    // 首次拿到数据时播种：今天已经有记录（包括没填完的半条）就续写它，否则留空。
    // 联动开关是用户偏好，只在这次播种前从设置灌进去；从 Bundle 恢复的草稿自带开关，不覆盖。
    LaunchedEffect(current) {
        val loaded = current ?: return@LaunchedEffect
        if (draft.seeded) return@LaunchedEffect
        val today = LocalDate.now()
        draft.applyLinkedDefaults(loaded.linked)
        draft.seed(today, loaded.sheets.lastOrNull { it.date == today })
    }

    // 小组件刷新：所有写入都走这里，避免"改完分数小组件还是旧的"。
    val refreshWidget: () -> Unit = {
        widgetJob?.cancel()
        widgetJob = scope.launch {
            delay(WidgetDebounceMs)
            // 小组件只是附加展示：桌面没放组件、RemoteViews 组装失败都不该影响主流程，
            // 所以这里显式吞掉异常（用 try 而不是 runCatching：后者会把 Result 当返回值丢掉）
            try {
                WidgetUpdater.refreshAll(context)
            } catch (error: Throwable) {
                // 忽略：小组件刷新是尽力而为
            }
        }
    }

    // 落库的唯一路径：自动保存、换日期收尾、打开历史前收尾、「+」收尾都走这里。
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
        // 只有"草稿现在代表的就是刚存的那条"才算已落库；换日期收尾存的是旧 id，不算。
        if (draft.id == sheet.id && draft.dateIso == sheet.date.toString()) {
            draft.markPersisted()
        }
        refreshWidget()
    }

    val deleteSheets: suspend (Set<String>) -> Unit = { ids ->
        if (ids.isNotEmpty()) {
            repository.update { existing ->
                existing.copy(sheets = existing.sheets.filterNot { it.id in ids })
            }
            refreshWidget()
        }
    }

    // 自动保存：不读 draft.revision 参与组合（否则每滚一格就整页重组），用 snapshotFlow 旁听。
    // 注意 revision 必须是快照状态，否则这里只会收到一次初值、被 drop(1) 丢掉，保存体一次都不跑。
    LaunchedEffect(repository) {
        snapshotFlow { draft.revision }
            .drop(1)
            .collectLatest {
                delay(SaveDebounceMs)
                val sheet = draft.toSheet()
                if (sheet != null) {
                    persist(sheet)
                } else if (draft.persisted) {
                    // 用户把一条已落库的记录全清空了：库里那条空壳也删掉，
                    // 否则历史里会留一条"待补全 0/6"的空记录。
                    deleteSheets(setOf(draft.id))
                    draft.markCleared()
                }
            }
    }

    /**
     * 收尾当前稿：有值就存（半条也存），被用户清空过（persisted 但没值）就把库里那条空壳删掉。
     *
     * 为什么必须有这一步：换日期 / 开新记录 / 打开历史记录都会让草稿换 id，
     * 而自动保存是靠 revision 防抖的——换 id 会把在途的保存取消掉，
     * 不在这里显式收尾就会丢数据（改版前「+」就是这么处理的，现在扩展到三处）。
     */
    val closeDraft: () -> Unit = {
        val finished = draft.toSheet()
        if (finished != null) {
            scope.launch { persist(finished) }
        } else if (draft.persisted) {
            val staleId = draft.id
            scope.launch { deleteSheets(setOf(staleId)) }
            draft.markCleared()
        }
    }

    // 换日期：先把当前稿（可能是半条）存到旧日期，再换一条新记录；
    // 目标日期已经有记录就直接载入它继续编辑（同一天多次考试用右上角"+"）。
    val changeDate: (String) -> Unit = { iso ->
        if (iso != draft.dateIso) {
            closeDraft()
            draft.switchDate(iso)
            val existing = current?.sheets?.lastOrNull { it.date.toString() == iso }
            if (existing != null) draft.loadSheet(existing)
        }
    }

    // 联动开关按科写进设置（用户偏好，不随记录走）
    val changeLinked: (Subject, Boolean) -> Unit = { subject, value ->
        draft.setLinked(subject, value)
        scope.launch {
            repository.update { existing ->
                val merged = existing.settings.linked.toLinked() + (subject to value)
                existing.copy(settings = existing.settings.copy(linked = merged.toLinkedDto()))
            }
        }
    }

    // 历史页点一条记录：先收尾当前稿，再把它载入草稿并切到录入页。
    val openRecord: (ScoreSheet) -> Unit = { sheet ->
        if (sheet.id != draft.id) {
            closeDraft()
            draft.loadSheet(sheet)
        }
        // 待补全的记录：让录入页滚到第一张缺的卡
        if (!sheet.isComplete) revealToken++
        tab = Tab.Entry.ordinal
    }

    // 历史页批量删除；如果删掉的正是当前在编辑的那条，草稿要重置，否则下次自动保存会把它"复活"。
    val deleteRecords: (Set<String>) -> Unit = { ids ->
        if (ids.isNotEmpty()) {
            scope.launch {
                deleteSheets(ids)
                if (draft.id in ids) draft.startNew(LocalDate.now().toString())
            }
        }
    }

    // 每个页签自己的 rememberSaveable 状态（滚动位置等）都留在这里，切走再切回来不会丢。
    val screenStates = rememberSaveableStateHolder()
    val motionScale = rememberSystemMotionScale()

    // 页签切换：半条现在会自动落库，不再拦着用户，直接切。
    val switchTab: (Int) -> Unit = { target -> tab = target }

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
                        Tab.Trend -> HistoryScreen(
                            snapshot = current,
                            onOpenRecord = openRecord,
                            onDeleteRecords = deleteRecords,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Tab.Entry -> EntryScreen(
                            snapshot = current,
                            draft = draft,
                            revealToken = revealToken,
                            onNewRecord = {
                                // 先收尾再清空：startNew 会把 revision 归零，
                                // 在途的防抖保存会被 collectLatest 取消，不清就丢记录。
                                // 同一天考了两次就按两次"+"，日期沿用当前选中的那天。
                                closeDraft()
                                draft.startNew(draft.dateIso)
                            },
                            onDateChange = changeDate,
                            onLinkedChange = changeLinked,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Tab.Settings -> SettingsScreen(snapshot = current, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
