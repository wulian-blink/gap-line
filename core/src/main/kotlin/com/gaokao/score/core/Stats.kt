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

    /** 单科趋势上的一个点。未完整记录也可以有单科点。 */
    public data class SubjectPoint(
        /** 对应的记录 id，用来从快照里找回原始记录。 */
        public val sheetId: String,
        public val date: LocalDate,
        public val value: Int,
        public val rank: Int?,
        /** 这条记录是否六科完整。 */
        public val complete: Boolean,
    )

    /** 单科统计，全部从 [points] 派生。 */
    public data class SubjectSummary(
        public val subject: Subject,
        public val points: List<SubjectPoint>,
    ) {
        public val latest: SubjectPoint? get() = points.lastOrNull()
        public val average: Double?
            get() = if (points.isEmpty()) null else points.sumOf { it.value }.toDouble() / points.size
        public val max: Int? get() = points.maxOfOrNull { it.value }
        public val min: Int? get() = points.minOfOrNull { it.value }
        public val range: Int? get() = if (points.isEmpty()) null else max!! - min!!
        public val latestDelta: Int?
            get() = if (points.size < 2) null else points.last().value - points[points.size - 2].value
        public val latestRank: Int? get() = latest?.rank
    }

    /** 距高考还有多少天（负数表示已过）。 */
    public fun daysUntil(today: LocalDate, examDate: LocalDate): Long =
        ChronoUnit.DAYS.between(today, examDate)

    /**
     * 连续记录天数：从今天（或昨天，若今天还没记）往前数连续的记录日。
     *
     * 任意一条有分数的记录都算：未完整记录现在是主动记的单科/小测，空草稿不会落库，
     * 所以不会再出现“点进去看一眼就退出也续上”的问题。
     */
    public fun streakDays(sheets: List<ScoreSheet>, today: LocalDate): Int {
        val days = sheets.filter { it.hasAnyScore }.map { it.date }.toSortedSet()
        if (days.isEmpty()) return 0
        var cursor = if (days.contains(today)) today else today.minusDays(1)
        if (!days.contains(cursor)) return 0
        var count = 0
        while (days.contains(cursor)) {
            count++
            cursor = cursor.minusDays(1)
        }
        return count
    }

    /** 按时间升序生成趋势序列。半条记录不进趋势（分数不全，画上去是假数据）。 */
    public fun trend(
        sheets: List<ScoreSheet>,
        lines: List<ScoreLine>,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): List<TrendPoint> = sheets.filter { it.isComplete }.sortedBy { it.date }.map { sheet ->
        val total = sheet.total(basis)
        val target = ScoreEngine.pickTargetLine(lines, total)
        TrendPoint(
            date = sheet.date,
            total = total,
            gapToTarget = target?.let { it.total - total },
            targetLabel = target?.label,
        )
    }

    /** 最近一次成绩与上一次相比的总分变化（无更早记录时为 null）。只比完整记录。 */
    public fun recentImprovement(
        sheets: List<ScoreSheet>,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): Int? {
        val sorted = sheets.filter { it.isComplete }.sortedBy { it.date }
        if (sorted.size < 2) return null
        val last = sorted[sorted.size - 1].total(basis)
        val prev = sorted[sorted.size - 2].total(basis)
        return last - prev
    }

    /**
     * 单科趋势。默认包含小测（未完整记录）；[completeOnly] 为 true 时只看完整考试。
     * 完整记录即使该口径下没有独立赋分，也按 [SubjectScore.value] 的既有回退规则取分。
     */
    public fun subjectTrend(
        sheets: List<ScoreSheet>,
        subject: Subject,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
        completeOnly: Boolean = false,
    ): List<SubjectPoint> = sheets.asSequence()
        .filter { !completeOnly || it.isComplete }
        .sortedBy { it.date }
        .mapNotNull { sheet ->
            val score = sheet.scoreOf(subject) ?: return@mapNotNull null
            if (!sheet.isComplete && !score.hasValue(basis)) return@mapNotNull null
            SubjectPoint(
                sheetId = sheet.id,
                date = sheet.date,
                value = score.value(basis),
                rank = score.rank,
                complete = sheet.isComplete,
            )
        }
        .toList()

    public fun subjectSummary(
        sheets: List<ScoreSheet>,
        subject: Subject,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
        completeOnly: Boolean = false,
    ): SubjectSummary = SubjectSummary(
        subject = subject,
        points = subjectTrend(sheets, subject, basis, completeOnly),
    )
}
