package com.gaokao.score.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gaokao.score.app.data.AppData
import com.gaokao.score.app.data.AppDataState
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.defaultData
import com.gaokao.score.app.data.toDomain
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
import com.gaokao.score.core.SheetOrder
import com.gaokao.score.core.Subject
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private enum class Tab(val label: String) {
    Home("首页"),
    Trend("趋势"),
    Entry("录入"),
    Settings("设置"),
}

/** 自动保存的防抖窗口：滚轮停下 600ms 才落库，中途继续滑就只算最后一次。 */
private const val SaveDebounceMs = 600L

/** 小组件的防抖窗口：它要画 Bitmap，比写 DataStore 贵得多。 */
private const val WidgetDebounceMs = 1500L

/**
 * 启动后多久把录入页预先组装进树里。
 *
 * 录入页一次组装（pager + 每卡两个滚轮，每个滚轮里还有 LazyColumn）比其它三页贵一个量级，
 * 放在首帧之后、用户还在看「首页」的时候做，第一次点「录入」才不卡。
 */
private const val EntryPrewarmDelayMs = 350L

/**
 * 应用根组件：底部四个页签 + 数据订阅 + 录入草稿 + 自动保存。
 *
 * 录入草稿放在这一层而不是 EntryScreen 内部，原因有两个：
 * 1. 自动保存、换日期、删除记录都要碰仓库，只有一个写入入口才不会互相打架；
 * 2. 换页签时草稿不能丢——rememberSaveable 挂在根上，切走切回、旋屏、进程被回收都还在。
 *
 * 所有写入都经过 [writeMutex] 串行化，并用 [dataGeneration] 标记“当前这份数据是哪一代”：
 * 导入备份会把整份数据换掉，旧草稿在途的保存如果晚到，看到代数变了就直接丢弃，
 * 不会把旧记录写回刚导入的数据里。
 */
@Composable
public fun AppRoot() {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val dataState by repository.state.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val today = rememberToday()
    val writeMutex = remember { Mutex() }
    val dataGeneration = remember { AtomicInteger(0) }
    // 删除过的 id。收尾保存在草稿换 id 之后才到，不能把刚删的记录写回来。
    val deletedIds = remember { mutableSetOf<String>() }
    // 导入后 +1，让自动保存的 LaunchedEffect 重启，取消还在防抖等待里的旧保存。
    var dataEpoch by remember { mutableIntStateOf(0) }

    var tab by rememberSaveable { mutableIntStateOf(Tab.Home.ordinal) }
    // 首页/趋势共用的二级页 scope：0 = 总分，1..6 = 六科。切一级页不丢科目。
    var selectedScope by rememberSaveable { mutableIntStateOf(0) }
    val draft = rememberSaveable(saver = EntryDraftState.Saver) {
        EntryDraftState.empty(today)
    }

    // 从历史打开一条"待补全"的记录时 +1：录入页据此滚到第一张缺的卡。
    var revealToken by remember { mutableIntStateOf(0) }
    // 从趋势单科记录打开时带上科目：录入页据此直接跳到那一科。
    var revealSubject by remember { mutableStateOf<Subject?>(null) }
    // 录入页是否已经常驻进树里（见下面的 EntryHost）。
    var entryReady by rememberSaveable { mutableStateOf(false) }
    var widgetJob by remember { mutableStateOf<Job?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    val readyData: AppData? = (dataState as? AppDataState.Ready)?.data
    val snapshot = remember(readyData, today) { readyData?.let { ScoreService.build(it, today) } }
    val current = snapshot

    fun showMessage(text: String) {
        scope.launch { snackbarHostState.showSnackbar(text) }
    }

    // 首次拿到数据时播种：今天已经有记录（包括没填完的半条）就续写它，否则留空。
    // 联动开关是用户偏好，只在这次播种前从设置灌进去；从 Bundle 恢复的草稿自带开关，不覆盖。
    LaunchedEffect(current, today) {
        val loaded = current ?: return@LaunchedEffect
        if (draft.seeded) return@LaunchedEffect
        draft.applyLinkedDefaults(loaded.linked)
        draft.seed(today, loaded.sheets.lastOrNull { it.date == today })
    }

    // 页面一直开着跨过零点：如果草稿还是“昨天、空、未落库”的初始状态，
    // 日期跟着今天走；用户自己选过的日期、已经填了值的稿都不动。
    var previousToday by remember { mutableStateOf(today) }
    LaunchedEffect(today) {
        if (today != previousToday) {
            if (!draft.hasAnyValue() && !draft.persisted && draft.dateIso == previousToday.toString()) {
                draft.switchDate(today.toString())
            }
            previousToday = today
        }
    }

    // 首帧画完之后再把录入页组装好（那时它还不可见）。
    // 不这么做的话，第一次点「录入」仍然要现场组装，照样卡一下。
    LaunchedEffect(current, entryReady) {
        if (current == null || entryReady) return@LaunchedEffect
        withFrameNanos { }
        delay(EntryPrewarmDelayMs)
        entryReady = true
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
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // 忽略：小组件刷新是尽力而为
            }
        }
    }

    /**
     * 落库的唯一路径：自动保存、换日期收尾、打开历史前收尾、「+」收尾都走这里。
     *
     * [revisionAtSave] 是构造 [sheet] 时的草稿 revision；保存期间用户又改了，
     * markPersisted 只推进到这一版，剩余修改继续由自动保存处理。
     * [generation] 是构造时的数据代际；导入备份后旧代际的写入直接丢弃。
     * [requireSameDraft] 自动保存为 true：草稿已经切到别的记录/被删掉时丢弃这次写入；
     * 收尾保存为 false，因为换 id 之后仍要把旧记录存下来。
     */
    val persist: suspend (ScoreSheet, Int, Int, Boolean) -> Boolean =
        { sheet, revisionAtSave, generation, requireSameDraft ->
            val dto = sheet.toDto()
            var wrote = false
            val result = runCatchingCancellable {
                writeMutex.withLock {
                    if (generation != dataGeneration.get()) return@withLock
                    if (dto.id in deletedIds) return@withLock
                    // 自动保存必须确认草稿还代表这一条：如果用户刚把它删掉/切到别的记录，
                    // 这个在途的旧写入不能把它“复活”。收尾保存（closeDraft）故意用 false，
                    // 因为它就是要在草稿换 id 之后把旧记录存下来。
                    if (requireSameDraft &&
                        (draft.id != sheet.id || draft.dateIso != sheet.date.toString())
                    ) {
                        if (draft.dirty) draft.requestSave()
                        return@withLock
                    }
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
                    wrote = true
                }
            }
            if (result.isSuccess && wrote) {
                if (generation == dataGeneration.get()) {
                    draft.markPersisted(sheet.id, sheet.date.toString(), revisionAtSave)
                    refreshWidget()
                }
            } else if (result.isFailure) {
                showMessage("保存失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
            }
            wrote
        }

    /** 删除记录。返回 false 表示数据代际已经变了（例如刚导入备份），这次删除不该生效。 */
    val deleteSheets: suspend (Set<String>, Int) -> Boolean = { ids, generation ->
        if (ids.isEmpty()) {
            true
        } else {
            val result = runCatchingCancellable {
                writeMutex.withLock {
                    if (generation != dataGeneration.get()) return@withLock
                    repository.update { existing ->
                        existing.copy(sheets = existing.sheets.filterNot { it.id in ids })
                    }
                    deletedIds += ids
                }
            }
            if (result.isSuccess) {
                if (generation == dataGeneration.get()) {
                    refreshWidget()
                    true
                } else {
                    false
                }
            } else {
                showMessage("删除失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
                false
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
        val sheet = draft.toSheet()
        val revision = draft.revision
        val generation = dataGeneration.get()
        val sheetId = draft.id
        if (sheet != null) {
            scope.launch { persist(sheet, revision, generation, false).let { } }
        } else if (draft.persisted) {
            scope.launch {
                if (deleteSheets(setOf(sheetId), generation)) {
                    draft.markCleared(sheetId, revision)
                }
            }
        }
    }

    // 换日期：先把当前稿（可能是半条）存到旧日期，再换一条新记录；
    // 目标日期已经有记录就直接载入它继续编辑（同一天多次考试用右上角"+"）。
    val changeDate: (String) -> Unit = { iso ->
        if (iso != draft.dateIso) {
            closeDraft()
            draft.switchDate(iso)
            val existing = current?.sheets?.lastOrNull { it.date.toString() == iso }
            if (existing != null) {
                deletedIds -= existing.id
                draft.loadSheet(existing)
            }
        }
    }

    // 联动开关按科写进设置（用户偏好，不随记录走）
    val changeLinked: (Subject, Boolean) -> Unit = { subject, value ->
        draft.setLinked(subject, value)
        scope.launch {
            val result = runCatchingCancellable {
                writeMutex.withLock {
                    repository.update { existing ->
                        val merged = existing.settings.linked.toLinked() + (subject to value)
                        existing.copy(settings = existing.settings.copy(linked = merged.toLinkedDto()))
                    }
                }
            }
            if (result.isFailure) {
                if (draft.isLinked(subject) == value) draft.setLinked(subject, !value)
                showMessage("保存联动设置失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
            }
        }
    }

    // 历史页点一条记录：先收尾当前稿，再把它载入草稿并切到录入页。
    val openRecord: (ScoreSheet, Subject?) -> Unit = { sheet, subject ->
        if (sheet.id != draft.id) {
            closeDraft()
            // 用户明确点开这条记录：即使它刚被删过（列表还没刷新），也允许重新编辑保存。
            deletedIds -= sheet.id
            draft.loadSheet(sheet)
        }
        revealSubject = subject
        // 单科记录直接跳那一科；待补全记录让录入页滚到第一张缺的卡。
        if (subject != null || !sheet.isComplete) revealToken++
        // 这条路径不经过 switchTab，得自己标记：否则之后切走会把常驻的录入页丢掉
        entryReady = true
        tab = Tab.Entry.ordinal
    }

    // 历史页批量删除；如果删掉的正是当前在编辑的那条，草稿要重置，否则下次自动保存会把它"复活"。
    val deleteRecords: (Set<String>) -> Unit = { ids ->
        if (ids.isNotEmpty()) {
            val generation = dataGeneration.get()
            if (draft.id in ids) draft.startNew(today.toString())
            scope.launch { deleteSheets(ids, generation).let { } }
        }
    }

    /**
     * 导入/重置：整份数据替换。
     *
     * 顺序很重要——先写库、再推进代际，最后重置草稿。旧代际的在途写入要么在锁里排在前面
     * （写完再被导入覆盖），要么排在后面（看到代际变了直接丢弃），不会污染新数据。
     */
    val importData: suspend (AppData) -> Result<Unit> = { next ->
        val result = runCatchingCancellable {
            writeMutex.withLock {
                repository.replaceAll(next)
                dataGeneration.incrementAndGet()
                dataEpoch++
                deletedIds.clear()
                draft.applyLinkedDefaults(next.settings.linked.toLinked())
                draft.startNew(today.toString())
                val imported = SheetOrder.sorted(next.sheets.mapNotNull { it.toDomain() })
                imported.lastOrNull { it.date == today }?.let { draft.loadSheet(it) }
                revealSubject = null
                revealToken = 0
                Unit
            }
        }
        if (result.isSuccess) {
            refreshWidget()
        }
        result
    }

    // 沿用上次六科：只复制分数，立刻按自动保存新建一条记录；底部给几秒撤销。
    // 撤销只在“还是同一条、且用户没改过任何值”时生效，避免把改过的记录删掉。
    val reuseLast: () -> Unit = {
        val last = current?.latest
        if (last != null && !draft.persisted && !draft.hasAnyValue()) {
            draft.reuseFrom(last)
            val newId = draft.id
            val startRevision = draft.revision
            val generation = dataGeneration.get()
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = "已沿用上次六科并新建记录",
                    actionLabel = "撤销",
                    duration = SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed &&
                    draft.id == newId &&
                    draft.revision == startRevision &&
                    generation == dataGeneration.get()
                ) {
                    if (deleteSheets(setOf(newId), generation)) {
                        if (draft.id == newId && draft.revision == startRevision) {
                            draft.startNew(draft.dateIso)
                        }
                    }
                }
            }
        }
    }

    // 自动保存：不读 draft.revision 参与组合（否则每滚一格就整页重组），用 snapshotFlow 旁听。
    // 注意 revision 必须是快照状态，否则这里只会收到一次初值、之后不再发射，保存体一次都不跑。
    // 这里**不 drop 初值**：从 Bundle 恢复出来的未保存草稿（revision > savedRevision）
    // 需要在重启后自动补一次保存，否则那格分数会一直留在内存里，直到用户再改一次。
    LaunchedEffect(repository, dataEpoch, current != null) {
        if (current == null) return@LaunchedEffect
        snapshotFlow { draft.revision }.collectLatest { revision ->
            if (!draft.dirty) return@collectLatest
            delay(SaveDebounceMs)
            if (!draft.dirty) return@collectLatest
            val sheet = draft.toSheet()
            if (sheet != null) {
                persist(sheet, revision, dataGeneration.get(), true).let { }
            } else if (draft.persisted) {
                val sheetId = draft.id
                if (deleteSheets(setOf(sheetId), dataGeneration.get())) {
                    draft.markCleared(sheetId, revision)
                }
            }
        }
    }

    // 读取失败：不渲染主界面，也不允许任何自动保存写入；给导入/重置的恢复入口。
    val failedState = dataState as? AppDataState.Failed
    if (failedState != null) {
        DataRecoveryScreen(
            message = failedState.message,
            onImport = importData,
            onReset = { importData(defaultData()) },
        )
        return
    }

    // 每个页签自己的 rememberSaveable 状态（滚动位置等）都留在这里，切走再切回来不会丢。
    val screenStates = rememberSaveableStateHolder()

    // 页签切换：半条现在会自动落库，不再拦着用户，直接切。
    // 点到「录入」时顺手标记它已经进树（预热的兜底：用户启动后立刻点也不会白等）。
    val haptics = LocalHapticFeedback.current
    val switchTab: (Int) -> Unit = { target ->
        if (target == Tab.Entry.ordinal) entryReady = true
        // 切页签给一次轻触：底部导航没有"按下"的视觉反馈（指示器是移过去的），
        // 少了这一下会感觉点了没反应。重复点同一个页签不震。
        if (target != tab) haptics.tap()
        tab = target
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item.ordinal,
                        onClick = { switchTab(item.ordinal) },
                        icon = {
                            Icon(
                                imageVector = when (item) {
                                    Tab.Home -> Icons.Filled.Home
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

        // transitionSpec 不是 @Composable 上下文，动画规范要在外面取好
        val fadeInSpec = effects<Float>(MotionTier.Default)
        val fadeOutSpec = effects<Float>(MotionTier.Fast)
        val scaleSpec = spatial<Float>(MotionTier.Default)
        Box(modifier = contentModifier) {
            // 常驻的录入页放在最下面，两条理由：
            // 1) 触摸：点击先落到最上层命中的节点。三页的根都是铺满的可滚动容器，
            //    落点会被它们接住，只有卡缝那种"没人处理"的位置才会漏下来，
            //    漏下来的由 EntryHost 里的 swallowPointerEvents 兜住；
            // 2) 绘制：隐藏时 drawWithContent 直接不画，不需要靠上面盖一层来遮。
            // 切到录入时 AnimatedContent 里只剩一个空占位，不会挡住它。
            if (entryReady || tab == Tab.Entry.ordinal) {
                EntryHost(
                    active = tab == Tab.Entry.ordinal,
                ) {
                    screenStates.SaveableStateProvider(Tab.Entry.name) {
                        EntryScreen(
                            snapshot = current,
                            draft = draft,
                            revealToken = revealToken,
                            revealSubject = revealSubject,
                            onNewRecord = {
                                // 先收尾再清空：startNew 会把 revision 归零，
                                // 在途的防抖保存会被 collectLatest 取消，不清就丢记录。
                                // 同一天考了两次就按两次"+"，日期沿用当前选中的那天。
                                closeDraft()
                                draft.startNew(draft.dateIso)
                            },
                            onDateChange = changeDate,
                            onLinkedChange = changeLinked,
                            onReuseLast = reuseLast,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = Tab.entries[tab.coerceIn(0, Tab.entries.lastIndex)],
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    // M3 的 fade-through：退出的页先快速淡出（effects/fast），
                    // 新页淡入 + 从 92% 放大到 100%（spatial 弹簧，允许一点点过冲）。
                    //
                    // 为什么不用横向位移：底部页签是**平级**关系，位移会暗示层级（"往右更深"），
                    // 而且整屏横向位移每帧都要重绘一整层，代价比缩放高。
                    // 缩放 + 淡入在视觉上一样交代了"换页了"，还更便宜。
                    (
                        fadeIn(fadeInSpec) + scaleIn(scaleSpec, initialScale = 0.92f)
                        ).togetherWith(
                        fadeOut(fadeOutSpec),
                    )
                },
                label = "tab",
            ) { currentTab ->
                if (currentTab == Tab.Entry) {
                    // 录入页常驻在下面的 EntryHost 里，这里只留一个铺满的空占位。
                    // 必须是铺满的：0x0 的内容会让 AnimatedContent 的测量在过渡中抖动。
                    Box(Modifier.fillMaxSize())
                } else {
                    screenStates.SaveableStateProvider(currentTab.name) {
                        when (currentTab) {
                            Tab.Home -> HomeScreen(
                                snapshot = current,
                                scope = selectedScope,
                                onScopeChange = { selectedScope = it },
                                onAddRecord = { switchTab(Tab.Entry.ordinal) },
                                onOpenTrend = { subject ->
                                    // 直接指定要看的科目，不依赖 pager 当前停在哪一页。
                                    selectedScope = Subject.ORDER.indexOf(subject) + 1
                                    switchTab(Tab.Trend.ordinal)
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                            Tab.Trend -> HistoryScreen(
                                snapshot = current,
                                scope = selectedScope,
                                onScopeChange = { selectedScope = it },
                                onOpenRecord = openRecord,
                                onDeleteRecords = deleteRecords,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Tab.Settings -> SettingsScreen(
                                snapshot = current,
                                onDataChanged = { refreshWidget() },
                                onImport = importData,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Tab.Entry -> Unit // 上面已经拦掉
                        }
                    }
                }
            }
        }
    }
}

/**
 * 常驻页签的容器：只改 alpha 与缩放，**不重建内容**，动效与其它页签的 AnimatedContent 一致。
 *
 * 为什么不用 AnimatedContent：它会把切走的页签销毁，切回来再组装一次。
 * 录入页一次组装（pager + 每卡两个滚轮，每个滚轮里还嵌着 LazyColumn）比其它三页
 * 贵一个量级，装配时间超过页签过渡的 200ms —— 等它装配完，动画早就播完了，
 * 用户看到的就是"卡一下，然后页面直接出现"。这里内容一直在树上，
 * 切回来只有绘制变化（alpha/位移在 graphicsLayer 里按帧现算，不触发重组或重排）。
 *
 * 它被放在 AnimatedContent **下面**：这样隐藏时不需要靠"吃掉触摸"来隔离，
 * 上面那一页本来就挡住了它。
 */
@Composable
private fun EntryHost(
    active: Boolean,
    content: @Composable () -> Unit,
) {
    // 与其它页签的 transitionSpec 用同一套规范：
    // 进入 fadeIn(effects/Default) + scaleIn(spatial/Default, 0.92)，退出 fadeOut(effects/Fast)。
    // 这里不能复用 AnimatedContent（会销毁重建录入页），只能手动复刻它的两段效果。
    val fadeInSpec = effects<Float>(MotionTier.Default)
    val fadeOutSpec = effects<Float>(MotionTier.Fast)
    val scaleSpec = spatial<Float>(MotionTier.Default)
    val alpha = animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = if (active) fadeInSpec else fadeOutSpec,
        label = "entryAlpha",
    )
    val scale = remember { Animatable(1f) }
    LaunchedEffect(active) {
        if (active) {
            // 和 scaleIn 一样从 92% 放大到 100%；退出不缩小（其它页签退出也只淡出），
            // 下次进入前再复位，省得退出过程中画面突然缩一下。
            scale.snapTo(0.92f)
            scale.animateTo(1f, scaleSpec)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                this.alpha = alpha.value
                scaleX = scale.value
                scaleY = scale.value
            }
            // 藏起来的时候整页不画：否则每帧都要合成一张全屏图层
            .drawWithContent { if (alpha.value > 0.001f) drawContent() }
            .swallowPointerEvents(swallow = !active),
    ) {
        content()
    }
}

/**
 * 藏起来的时候吃掉落在这一层上的所有触摸。
 *
 * 常驻的录入页虽然在下面，但上面那一页总有"没有处理器"的空白（比如卡片之间的缝），
 * 那种位置的按下会一路落到它藏起来的滚轮上。这里在 Initial 阶段消费，
 * 子级（滚轮、按钮、可滚动容器）看到的都是"已被消费"，不会响应。
 *
 * 注意修饰符**始终挂着**、只靠 key 切换行为：切页签时增删 pointerInput 会让
 * 常驻页重新走一遍测量，那正是我们要避免的开销。
 */
private fun Modifier.swallowPointerEvents(swallow: Boolean): Modifier =
    pointerInput(swallow) {
        if (!swallow) return@pointerInput
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }
