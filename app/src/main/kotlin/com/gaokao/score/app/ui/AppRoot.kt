package com.gaokao.score.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    var tab by remember { mutableIntStateOf(Tab.Home.ordinal) }

    val snapshot = remember(data) { data?.let { ScoreService.build(it) } }
    val current = snapshot

    if (current == null || data == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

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
        when (Tab.entries[tab]) {
            Tab.Home -> HomeScreen(
                snapshot = current,
                onAddRecord = { tab = Tab.Entry.ordinal },
                modifier = contentModifier,
            )
            Tab.Trend -> HistoryScreen(snapshot = current, modifier = contentModifier)
            Tab.Entry -> EntryScreen(
                snapshot = current,
                onSaved = { tab = Tab.Home.ordinal },
                modifier = contentModifier,
            )
            Tab.Settings -> SettingsScreen(snapshot = current, modifier = contentModifier)
        }
    }
}
