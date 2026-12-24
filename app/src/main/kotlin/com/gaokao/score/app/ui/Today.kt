package com.gaokao.score.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.delay

/**
 * “今天”的单一来源。
 *
 * 倒计时和连续记录都依赖当天日期。以前 `ScoreService.build` 只在数据变化时跑，
 * 页面一直开着跨过零点，倒计时和连续天数就不会更新。这里在每个午夜重新取日期，
 * 并在回到前台时再校正一次（进程被冻结/时区变化时也能恢复）。
 */
@Composable
internal fun rememberToday(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        today = LocalDate.now()
    }

    LaunchedEffect(Unit) {
        while (true) {
            val now = LocalDateTime.now()
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay()
            val waitMs = Duration.between(now, nextMidnight).toMillis().coerceAtLeast(1_000L)
            delay(waitMs)
            today = LocalDate.now()
        }
    }

    return today
}
