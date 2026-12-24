package com.gaokao.score.app.data

import com.gaokao.score.core.Assessment
import com.gaokao.score.core.ExamCalendar
import com.gaokao.score.core.Insights
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreEngine
import com.gaokao.score.core.ScoreLine
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.SheetOrder
import com.gaokao.score.core.Stats
import com.gaokao.score.core.Subject
import java.time.LocalDate

/** 把持久化数据转成界面/小组件直接可用的视图模型。 */
public object ScoreService {

    /** 一组界面所需的派生数据。 */
    public data class Snapshot(
        val data: AppData,
        val lines: List<ScoreLine>,
        val basis: ScoreBasis,
        /**
         * 全部记录，按日期升序；同一天保持录入顺序（先记的在前）。
         * 需要"新→旧"时用 [asReversed]，不要再 sortedByDescending——那样同一天的两条会颠倒。
         */
        val sheets: List<ScoreSheet>,
        /** 六科都填了的完整记录，升序。 */
        val complete: List<ScoreSheet>,
        /** 没填满的单科/小测记录，新→旧。 */
        val partial: List<ScoreSheet>,
        /** 最后一条完整记录。半条不参与目标线/差距，否则会显示一个假的"总分"。 */
        val latest: ScoreSheet?,
        /** 每科联动开关（用户偏好，不是记录数据）。 */
        val linked: Map<Subject, Boolean>,
        val assessment: Assessment?,
        val trend: List<Stats.TrendPoint>,
        /** 六科单科统计（默认含小测）。 */
        val subjectStats: Map<Subject, Stats.SubjectSummary>,
        /** 六科单科统计（只完整考试）。 */
        val subjectStatsComplete: Map<Subject, Stats.SubjectSummary>,
        /** 首页洞察：本次变化 / 长期短板。 */
        val insight: Insights.Insight,
        /** 目标阶梯：已过 / 目标 / 下一档。 */
        val ladder: ScoreEngine.TargetLadder?,
        val streak: Int,
        val examDate: LocalDate,
        val daysLeft: Long,
        val improvement: Int?,
    )

    public fun build(data: AppData, today: LocalDate = LocalDate.now()): Snapshot {
        val lines = data.lines.toLines()
        val basis = basisFromKey(data.settings.basis)
        // 日期 + createdAt 的唯一顺序；同一天的多条记录按创建时间，不再依赖列表顺序。
        val sheets = SheetOrder.sorted(data.sheets.mapNotNull { it.toDomain() })
        val complete = sheets.filter { it.isComplete }
        val partial = sheets.filterNot { it.isComplete }.asReversed()
        val latest = complete.lastOrNull()
        val assessment = latest?.let { ScoreEngine.assess(it, lines, basis) }
        // examDate 为空 = 自动取下一个 6 月 7 日；存了无效字符串也退回自动。
        val examDate = data.settings.examDate
            ?.let { raw -> runCatching { LocalDate.parse(raw) }.getOrNull() }
            ?: ExamCalendar.nextExamDate(today)
        return Snapshot(
            data = data,
            lines = lines,
            basis = basis,
            sheets = sheets,
            complete = complete,
            partial = partial,
            latest = latest,
            linked = data.settings.linked.toLinked(),
            assessment = assessment,
            trend = Stats.trend(sheets, lines, basis),
            subjectStats = Subject.ORDER.associateWith { subject ->
                Stats.subjectSummary(sheets, subject, basis)
            },
            subjectStatsComplete = Subject.ORDER.associateWith { subject ->
                Stats.subjectSummary(sheets, subject, basis, completeOnly = true)
            },
            insight = Insights.build(sheets, lines, basis),
            ladder = latest?.let { ScoreEngine.ladder(lines, it.total(basis)) },
            streak = Stats.streakDays(sheets, today),
            examDate = examDate,
            daysLeft = Stats.daysUntil(today, examDate),
            improvement = Stats.recentImprovement(sheets, basis),
        )
    }
}
