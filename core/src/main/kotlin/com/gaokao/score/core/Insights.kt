package com.gaokao.score.core

import kotlin.math.abs

/**
 * 首页洞察：把“这次为什么变”和“长期哪里弱”分开。
 *
 * 全部只使用六科完整记录，避免把周测和模考混在一起；单科详情自己包含小测。
 */
public object Insights {

    /** 一次明显波动：当前分 - 上次分。 */
    public data class Mover(
        public val subject: Subject,
        public val delta: Int,
        public val from: Int,
        public val to: Int,
    )

    /** 近三次基本没动、且离目标仍有明显差距的科目。 */
    public data class Plateau(
        public val subject: Subject,
        public val values: List<Int>,
        public val range: Int,
        public val gap: Int,
    )

    public data class Insight(
        /** 最近一次完整考试相对上一次的总分变化；不足两次为 null。 */
        public val totalDelta: Int?,
        /** 本次明显波动科目，按 |delta| 从大到小，最多两科。 */
        public val movers: List<Mover>,
        /** 当前差距最大的科目（完整考试、当前目标线）。 */
        public val weak: SubjectComparison?,
        /** 近三次完整考试基本没动、且差距仍大的科目。 */
        public val plateau: List<Plateau>,
    )

    /** 明显波动阈值：差值占该科满分的 5%。 */
    public const val MOVER_PERCENT: Int = 5

    /** 停滞判定：近三次极差不超过满分的 3%。 */
    public const val PLATEAU_RANGE_PERCENT: Int = 3

    /** 停滞判定：差距仍不低于满分的 8%。 */
    public const val PLATEAU_GAP_PERCENT: Int = 8

    public fun build(
        sheets: List<ScoreSheet>,
        lines: List<ScoreLine>,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): Insight {
        val complete = SheetOrder.sorted(sheets.filter { it.isComplete })
        val latest = complete.lastOrNull()
            ?: return Insight(null, emptyList(), null, emptyList())
        val assessment = ScoreEngine.assess(latest, lines, basis)

        val totalDelta = if (complete.size >= 2) {
            latest.total(basis) - complete[complete.size - 2].total(basis)
        } else {
            null
        }

        val movers = if (complete.size >= 2) {
            val previous = complete[complete.size - 2]
            Subject.ORDER.mapNotNull { subject ->
                val from = previous.scoreOf(subject)?.value(basis) ?: return@mapNotNull null
                val to = latest.scoreOf(subject)?.value(basis) ?: return@mapNotNull null
                val delta = to - from
                if (abs(delta) * 100 >= MOVER_PERCENT * subject.fullScore) {
                    Mover(subject = subject, delta = delta, from = from, to = to)
                } else {
                    null
                }
            }.sortedByDescending { abs(it.delta) }.take(2)
        } else {
            emptyList()
        }

        val weak = assessment.subjects
            .filter { it.hasTarget && it.direction == Direction.GAP }
            .maxByOrNull { it.delta ?: 0 }

        val plateau = if (complete.size >= 3) {
            val lastThree = complete.takeLast(3)
            Subject.ORDER.mapNotNull { subject ->
                val values = lastThree.map { sheet ->
                    sheet.scoreOf(subject)?.valueOrNull(basis) ?: return@mapNotNull null
                }
                val target = assessment.targetLine?.targetOf(subject, basis)
                    ?: return@mapNotNull null
                val range = values.max() - values.min()
                val gap = target - values.last()
                if (range * 100 <= PLATEAU_RANGE_PERCENT * subject.fullScore &&
                    gap * 100 >= PLATEAU_GAP_PERCENT * subject.fullScore
                ) {
                    Plateau(subject = subject, values = values, range = range, gap = gap)
                } else {
                    null
                }
            }
        } else {
            emptyList()
        }

        return Insight(
            totalDelta = totalDelta,
            movers = movers,
            weak = weak,
            plateau = plateau,
        )
    }
}
