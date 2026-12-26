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
import androidx.compose.material.icons.automirrored.filled.List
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
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.defaultData
import com.gaokao.score.app.ui.entry.EntryDraftState
import com.gaokao.score.app.ui.entry.EntryRuntime
import com.gaokao.score.app.ui.entry.EntryScreen
import com.gaokao.score.app.ui.history.AllRecordsScreen
import com.gaokao.score.app.ui.history.HistoryScreen
import com.gaokao.score.app.ui.home.HomeScreen
import com.gaokao.score.app.ui.settings.SettingsScreen
import com.gaokao.score.app.widget.WidgetUpdater
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Tab(val label: String) {
    Home("首页"),
    Trend("趋势"),
    Records("记录"),
    Entry("录入"),
    Settings("设置"),
}

/** 小组件的防抖窗口：它要画 Bitmap，比写 DataStore 贵得多。 */
private const val WidgetDebounceMs = 1200L

/** 启动后多久把录入页预先组装进树里（见 ADR-10）。 */
private const val EntryPrewarmDelayMs = 350L

/**
 * 应用根组件：底部四个页签 + 数据订阅 + 录入草稿。
 *
 * 与重构前的根本区别：
 * - 写入与草稿生命周期交给进程级 [EntryRuntime] 里的 `DraftCoordinator`，
 *   这里不再维护 `writeMutex` / `deletedIds` 墓碑 / 取消重来的 `collectLatest` 防抖；
 * - 所有切稿动作都是 `suspend` 且会等落库完成后再换稿，从根上消除“刚改完就切日期导致旧值覆盖新值”。
 */
@Composable
public fun AppRoot() {
    val context = LocalContext.current
    val runtime = remember { EntryRuntime.get(context) }
    val coordinator = runtime.coordinator
    val repository = runtime.repository
    val scope = rememberCoroutineScope()
    val today = rememberToday()
    val snackbarHostState = remember { SnackbarHostState() }

    var tab by rememberSaveable { mutableIntStateOf(Tab.Home.ordinal) }
    var selectedScope by rememberSaveable { mutableIntStateOf(0) }

    // 组合恢复出的草稿（旋屏 / 进程死亡恢复），同步绑定给进程级协调器
    val draftSaver = remember(runtime, today) {
        androidx.compose.runtime.saveable.Saver<EntryDraftState, String>(
            save = { EntryDraftState.toSavedJson(it) },
            restore = { savedJson -> runtime.obtainDraft(today = today, savedJson = savedJson) },
        )
    }
    val draft = rememberSaveable(saver = draftSaver) {
        runtime.obtainDraft(today)
    }

    var revealToken by remember { mutableIntStateOf(0) }
    var revealSubject by remember { mutableStateOf<Subject?>(null) }
    var entryReady by rememberSaveable { mutableStateOf(false) }

    val dataState by repository.state.collectAsStateWithLifecycle(initialValue = AppDataState.Loading)
    val readyData: AppData? = (dataState as? AppDataState.Ready)?.data

    // ScoreService 派生快照缓存：数据或“今天”没变就不重算
    val snapshot = remember(readyData, today) {
        readyData?.let { ScoreService.build(it, today) }
    }

    // 数据/日期对齐：首次播种 + 跨零点空稿自动跟随今天
    LaunchedEffect(readyData, today, draft) {
        val data = readyData ?: return@LaunchedEffect
        coordinator.onDayChanged(today)
        coordinator.syncWithRepository(data, today)
    }

    // 预热录入页（ADR-10）
    LaunchedEffect(readyData != null, entryReady) {
        if (readyData == null || entryReady) return@LaunchedEffect
        withFrameNanos { }
        delay(EntryPrewarmDelayMs)
        entryReady = true
    }

    // 小组件刷新：监听协调器的落库通知 tick（初始加载也刷一次），带防抖合并密集写入
    LaunchedEffect(Unit) {
        runtime.widgetRefreshFlow.collect { _ ->
            delay(WidgetDebounceMs)
            try {
                WidgetUpdater.refreshAll(context)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 小组件是附加展示，刷新失败不影响主流程
            }
        }
    }

    // 协调器发出的用户提示（保存失败 / 删除失败等）统一用 Snackbar 展示
    LaunchedEffect(coordinator) {
        coordinator.messages.collect { text ->
            snackbarHostState.showSnackbar(text)
        }
    }

    // 读取失败：进入恢复页，拒绝任何写入；未加载完显示同色空白
    val failedState = dataState as? AppDataState.Failed
    if (failedState != null) {
        DataRecoveryScreen(
            message = failedState.message,
            onImport = { next -> coordinator.importData(next, today) },
            onReset = { coordinator.importData(defaultData(), today) },
            onReload = { repository.reload() },
        )
        return
    }

    val screenStates = rememberSaveableStateHolder()
    val haptics = LocalHapticFeedback.current
    val switchTab: (Int) -> Unit = { target ->
        if (target == Tab.Entry.ordinal) entryReady = true
        if (target != tab) haptics.tap()
        tab = target
    }
    val openRecord: (ScoreSheet, Subject?) -> Unit = { sheet, subject ->
        scope.launch {
            if (coordinator.openRecord(sheet.id, today)) {
                revealSubject = subject
                if (subject != null || !sheet.isComplete) revealToken++
                entryReady = true
                tab = Tab.Entry.ordinal
            }
        }
    }
    val deleteRecords: (Set<String>) -> Unit = { ids ->
        scope.launch { coordinator.deleteRecords(ids, today) }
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
                                    Tab.Records -> Icons.AutoMirrored.Filled.List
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

        val current = snapshot
        if (current == null) {
            Box(modifier = contentModifier)
            return@Scaffold
        }

        val fadeInSpec = effects<Float>(MotionTier.Default)
        val fadeOutSpec = effects<Float>(MotionTier.Fast)
        val scaleSpec = spatial<Float>(MotionTier.Default)
        Box(modifier = contentModifier) {
            if (entryReady || tab == Tab.Entry.ordinal) {
                EntryHost(active = tab == Tab.Entry.ordinal) {
                    screenStates.SaveableStateProvider(Tab.Entry.name) {
                        EntryScreen(
                            snapshot = current,
                            draft = draft,
                            revealToken = revealToken,
                            revealSubject = revealSubject,
                            onNewRecord = { scope.launch { coordinator.startNewRecord() } },
                            onDateChange = { iso ->
                                scope.launch { coordinator.changeDate(iso, today) }
                            },
                            onLinkedChange = { subject, value ->
                                scope.launch { coordinator.changeLinked(subject, value) }
                            },
                            onReuseLast = {
                                scope.launch {
                                    val session = coordinator.reuseLast() ?: return@launch
                                    val result = snackbarHostState.showSnackbar(
                                        message = "已沿用上次六科并新建记录",
                                        actionLabel = "撤销",
                                        duration = SnackbarDuration.Short,
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        coordinator.undoReuse(session, today)
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = Tab.entries[tab.coerceIn(0, Tab.entries.lastIndex)],
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    (fadeIn(fadeInSpec) + scaleIn(scaleSpec, initialScale = 0.92f))
                        .togetherWith(fadeOut(fadeOutSpec))
                },
                label = "tab",
            ) { currentTab ->
                if (currentTab == Tab.Entry) {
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
                            Tab.Records -> AllRecordsScreen(
                                snapshot = current,
                                onOpenRecord = openRecord,
                                onDeleteRecords = deleteRecords,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Tab.Settings -> SettingsScreen(
                                snapshot = current,
                                onUpdateSettings = { transform ->
                                    coordinator.updateSettings(transform)
                                },
                                onUpdateLines = { transform ->
                                    coordinator.updateLines(transform)
                                },
                                onLoadLatestForExport = { coordinator.currentDataForExport() },
                                onImport = { next -> coordinator.importData(next, today) },
                                modifier = Modifier.fillMaxSize(),
                            )
                            Tab.Entry -> Unit
                        }
                    }
                }
            }
        }
    }
}

/** 常驻的录入页容器：只改 alpha 与缩放、不销毁重建，与其他页签过渡参数保持一致。 */
@Composable
private fun EntryHost(
    active: Boolean,
    content: @Composable () -> Unit,
) {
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
            .drawWithContent { if (alpha.value > 0.001f) drawContent() }
            .swallowPointerEvents(swallow = !active),
    ) {
        content()
    }
}

private fun Modifier.swallowPointerEvents(swallow: Boolean): Modifier =
    pointerInput(swallow) {
        if (!swallow) return@pointerInput
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }
