package com.gaokao.score.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** 趋势与督促用的统计。 */
public object Stats {

    /** 趋势图上的一个点（只有六科完整的记录才产生）。 */
    public data class TrendPoint(
        /** 对应的记录 id，便于点击数据点定位记录。 */
        public val sheetId: String,
        public val date: LocalDate,
        public val total: Int,
        /** 当时这条总分对应的目标线门槛分（封顶时为 null），用于画随时间推进的目标参考线。 */
        public val targetTotal: Int?,
        /** 当时目标线 label（封顶时为 null）。 */
        public val targetLabel: String?,
        /** 当时总分差（targetTotal − total，封顶为 null）。 */
        public val gapToTarget: Int?,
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
     * 任意一条有分数的已保存记录都算（决定 #10）。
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

    /** 按时间升序生成总分趋势序列；只含六科完整记录。 */
    public fun trend(
        sheets: List<ScoreSheet>,
        lines: List<ScoreLine>,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): List<TrendPoint> = SheetOrder.sorted(sheets.filter { it.isComplete }).map { sheet ->
        val total = sheet.total(basis)
        val target = ScoreEngine.pickTargetLine(lines, total, basis)
        val targetTotal = target?.basisTotal(basis)
        TrendPoint(
            sheetId = sheet.id,
            date = sheet.date,
            total = total,
            targetTotal = targetTotal,
            targetLabel = target?.label,
            gapToTarget = targetTotal?.let { it - total },
        )
    }

    /** 最近一次成绩与上一次相比的总分变化（无更早记录时为 null）。只比完整记录。 */
    public fun recentImprovement(
        sheets: List<ScoreSheet>,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): Int? {
        val sorted = SheetOrder.sorted(sheets.filter { it.isComplete })
        if (sorted.size < 2) return null
        val last = sorted[sorted.size - 1].total(basis)
        val prev = sorted[sorted.size - 2].total(basis)
        return last - prev
    }

    /**
     * 单科趋势。默认包含小测（未完整记录）；[completeOnly] 为 true 时只看完整考试。
     */
    public fun subjectTrend(
        sheets: List<ScoreSheet>,
        subject: Subject,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
        completeOnly: Boolean = false,
    ): List<SubjectPoint> = sheets.asSequence()
        .filter { !completeOnly || it.isComplete }
        .sortedWith(SheetOrder.comparator)
        .mapNotNull { sheet ->
            val score = sheet.scoreOf(subject) ?: return@mapNotNull null
            val value = score.valueOrNull(basis) ?: return@mapNotNull null
            SubjectPoint(
                sheetId = sheet.id,
                date = sheet.date,
                value = value,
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
