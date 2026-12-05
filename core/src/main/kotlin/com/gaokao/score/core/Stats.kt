package com.gaokao.score.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** 趋势与督促用的统计。 */
public object Stats {

    /** 趋势图上的一个点。 */
    public data class TrendPoint(
        public val date: LocalDate,
        public val total: Int,
        public val gapToTarget: Int?,
        public val targetLabel: String?,
    )

    /** 距高考还有多少天（负数表示已过）。 */
    public fun daysUntil(today: LocalDate, examDate: LocalDate): Long =
        ChronoUnit.DAYS.between(today, examDate)

    /**
     * 连续记录天数：从今天（或昨天，若今天还没记）往前数连续的记录日。
     */
    public fun streakDays(sheets: List<ScoreSheet>, today: LocalDate): Int {
        if (sheets.isEmpty()) return 0
        val days = sheets.map { it.date }.toSortedSet()
        var cursor = if (days.contains(today)) today else today.minusDays(1)
        if (!days.contains(cursor)) return 0
        var count = 0
        while (days.contains(cursor)) {
            count++
            cursor = cursor.minusDays(1)
        }
        return count
    }

    /** 按时间升序生成趋势序列。 */
    public fun trend(
        sheets: List<ScoreSheet>,
        lines: List<ScoreLine>,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): List<TrendPoint> = sheets.sortedBy { it.date }.map { sheet ->
        val total = sheet.total(basis)
        val target = ScoreEngine.pickTargetLine(lines, total)
        TrendPoint(
            date = sheet.date,
            total = total,
            gapToTarget = target?.let { it.total - total },
            targetLabel = target?.label,
        )
    }

    /** 最近一次成绩与上一次相比的总分变化（无更早记录时为 null）。 */
    public fun recentImprovement(
        sheets: List<ScoreSheet>,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): Int? {
        val sorted = sheets.sortedBy { it.date }
        if (sorted.size < 2) return null
        val last = sorted[sorted.size - 1].total(basis)
        val prev = sorted[sorted.size - 2].total(basis)
        return last - prev
    }
}
