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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.ui.entry.EntryScreen
import com.gaokao.score.app.ui.history.HistoryScreen
import com.gaokao.score.app.ui.home.HomeScreen
import com.gaokao.score.app.ui.settings.SettingsScreen

private enum class Tab(val label: String) {
    Home("目标"),
    Trend("趋势"),
    Entry("录入"),
    Settings("设置"),
}

/** 应用根组件：底部四个页签 + 数据订阅。 */
@Composable
public fun AppRoot() {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val data by repository.data.collectAsStateWithLifecycle(initialValue = null)
    var tab by rememberSaveable { mutableIntStateOf(Tab.Home.ordinal) }

    val snapshot = remember(data) { data?.let { ScoreService.build(it) } }
    val current = snapshot

    // 每个页签自己的 rememberSaveable 状态（滚动位置、录入草稿）都留在这里，
    // 切走再切回来不会丢，用户感觉是"页面还在"，而不是每次都重建。
    val screenStates = rememberSaveableStateHolder()
    val motionScale = rememberSystemMotionScale()

    CompositionLocalProvider(LocalMotionScale provides motionScale) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item.ordinal,
                            onClick = { tab = item.ordinal },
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
                            onAddRecord = { tab = Tab.Entry.ordinal },
                            modifier = Modifier.fillMaxSize(),
                        )
                        Tab.Trend -> HistoryScreen(snapshot = current, modifier = Modifier.fillMaxSize())
                        Tab.Entry -> EntryScreen(
                            snapshot = current,
                            onSaved = { tab = Tab.Home.ordinal },
                            modifier = Modifier.fillMaxSize(),
                        )
                        Tab.Settings -> SettingsScreen(snapshot = current, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}
