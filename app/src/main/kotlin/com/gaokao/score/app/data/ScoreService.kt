package com.gaokao.score.app.data

import com.gaokao.score.core.Assessment
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreEngine
import com.gaokao.score.core.ScoreLine
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Stats
import java.time.LocalDate

/** 把持久化数据转成界面/小组件直接可用的视图模型。 */
public object ScoreService {

    /** 一组界面所需的派生数据。 */
    public data class Snapshot(
        val data: AppData,
        val lines: List<ScoreLine>,
        val basis: ScoreBasis,
        val sheets: List<ScoreSheet>,
        val latest: ScoreSheet?,
        val assessment: Assessment?,
        val trend: List<Stats.TrendPoint>,
        val streak: Int,
        val examDate: LocalDate,
        val daysLeft: Long,
        val improvement: Int?,
    ) {
        public val achievedCount: Int get() = lines.count { it.total <= (latest?.total(basis) ?: -1) }
    }

    public fun build(data: AppData, today: LocalDate = LocalDate.now()): Snapshot {
        val lines = data.lines.toLines()
        val basis = basisFromKey(data.settings.basis)
        val sheets = data.sheets.mapNotNull { it.toDomain() }.sortedBy { it.date }
        val latest = sheets.lastOrNull()
        val examDate = runCatching { LocalDate.parse(data.settings.examDate) }
            .getOrDefault(LocalDate.of(today.year + 1, 6, 7))
        return Snapshot(
            data = data,
            lines = lines,
            basis = basis,
            sheets = sheets,
            latest = latest,
            assessment = latest?.let { ScoreEngine.assess(it, lines, basis) },
            trend = Stats.trend(sheets, lines, basis),
            streak = Stats.streakDays(sheets, today),
            examDate = examDate,
            daysLeft = Stats.daysUntil(today, examDate),
            improvement = Stats.recentImprovement(sheets, basis),
        )
    }
}
