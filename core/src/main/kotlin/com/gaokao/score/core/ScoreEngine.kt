package com.gaokao.score.core

/**
 * 核心规则：目标线选择 + 分科差距 + 色阶。
 *
 * 规则来源（见 docs/requirements.md 决定 #3/#4/#10）：
 * - 目标线 = 严格高于当前总分的最低一档（按当前口径的门槛分 [ScoreLine.basisTotal] 比较）；
 *   已达到或超过最高档时封顶。
 * - 色阶按"差距占该科满分"的百分比：<=3% 浅，<=8% 中，>8% 深；0 分为持平。
 * - 差值 `delta` 统一约定为 **目标 − 实际**：正数 = 还差（GAP，红），负数 = 超出（EXCEED，绿）。
 */
public object ScoreEngine {

    /** 浅色边界（百分比，含）。 */
    public const val LIGHT_PERCENT: Int = 3

    /** 中/深边界（百分比，含）。 */
    public const val DEEP_PERCENT: Int = 8

    /** 选目标线：指定口径下 [ScoreLine.basisTotal] 严格大于 [total] 的最低一档。 */
    public fun pickTargetLine(
        lines: List<ScoreLine>,
        total: Int,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): ScoreLine? = lines
        .filter { it.basisTotal(basis) > total }
        .minByOrNull { it.basisTotal(basis) }

    /** 已达到或跨过的最高一档（[ScoreLine.basisTotal] <= [total] 的最高者）。 */
    public fun highestAchievedLine(
        lines: List<ScoreLine>,
        total: Int,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): ScoreLine? = lines
        .filter { it.basisTotal(basis) <= total }
        .maxByOrNull { it.basisTotal(basis) }

    /** 目标阶梯：已跨过的最高档、当前目标档、再下一档。 */
    public data class TargetLadder(
        public val achieved: ScoreLine?,
        public val target: ScoreLine?,
        public val next: ScoreLine?,
    )

    public fun ladder(
        lines: List<ScoreLine>,
        total: Int,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): TargetLadder {
        val achieved = highestAchievedLine(lines, total, basis)
        val target = pickTargetLine(lines, total, basis)
        val next = target?.let { current ->
            lines.filter { it.basisTotal(basis) > current.basisTotal(basis) }
                .minByOrNull { it.basisTotal(basis) }
        }
        return TargetLadder(achieved = achieved, target = target, next = next)
    }

    /** 由差值（目标 − 实际）算色阶深浅。用整数比较，避免浮点误差。 */
    public fun levelOf(delta: Int, fullScore: Int): Level {
        require(fullScore > 0) { "fullScore 必须为正" }
        val abs = kotlin.math.abs(delta)
        return when {
            abs == 0 -> Level.NONE
            abs * 100 <= LIGHT_PERCENT * fullScore -> Level.LIGHT
            abs * 100 <= DEEP_PERCENT * fullScore -> Level.MEDIUM
            else -> Level.DEEP
        }
    }

    /** 由差值（目标 − 实际）算方向。 */
    public fun directionOf(delta: Int): Direction = when {
        delta > 0 -> Direction.GAP
        delta < 0 -> Direction.EXCEED
        else -> Direction.EVEN
    }

    /**
     * 单科对比。[line] 为 null 或该口径下无目标分时 [SubjectComparison.target] 为 null、
     * [SubjectComparison.hasTarget] 为 false（调用方不应把无目标当成差距 0 展示）。
     */
    public fun compareSubject(
        subject: Subject,
        actual: Int,
        line: ScoreLine?,
        basis: ScoreBasis,
    ): SubjectComparison {
        val target = line?.targetOf(subject, basis)
        if (target == null) {
            return SubjectComparison(
                subject = subject,
                actual = actual,
                target = null,
                delta = null,
                direction = Direction.EVEN,
                level = Level.NONE,
                hasTarget = false,
            )
        }
        val delta = target - actual
        return SubjectComparison(
            subject = subject,
            actual = actual,
            target = target,
            delta = delta,
            direction = directionOf(delta),
            level = levelOf(delta, subject.fullScore),
            hasTarget = true,
        )
    }

    /** 整体评估。只接受六科完整的记录（未完整记录没有合法总分）。 */
    public fun assess(
        sheet: ScoreSheet,
        lines: List<ScoreLine>,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): Assessment {
        require(sheet.isComplete) { "未完整记录不能做总分评估" }
        val actualTotal = sheet.total(basis)
        val target = pickTargetLine(lines, actualTotal, basis)
        val achieved = highestAchievedLine(lines, actualTotal, basis)
        val targetTotal = target?.basisTotal(basis)
        val totalDelta = targetTotal?.let { it - actualTotal }
        val subjects = Subject.ORDER.map { subject ->
            compareSubject(
                subject = subject,
                actual = sheet.scoreOf(subject)?.value(basis) ?: 0,
                line = target,
                basis = basis,
            )
        }
        return Assessment(
            basis = basis,
            actualTotal = actualTotal,
            targetLine = target,
            achievedLine = achieved,
            targetTotal = targetTotal,
            achievedTotal = achieved?.basisTotal(basis),
            totalDelta = totalDelta,
            totalDirection = totalDelta?.let { directionOf(it) } ?: Direction.EXCEED,
            totalLevel = totalDelta?.let { levelOf(it, Subject.TOTAL_FULL_SCORE) } ?: Level.NONE,
            isCapped = target == null,
            subjects = subjects,
        )
    }
}

/** 一次完整评估。 */
public data class Assessment(
    public val basis: ScoreBasis,
    public val actualTotal: Int,
    /** 下一个要跨的门槛；封顶时为 null。 */
    public val targetLine: ScoreLine?,
    /** 当前已跨过的最高一档。 */
    public val achievedLine: ScoreLine?,
    /** 目标线在当前口径下的门槛总分（展示用它，不要直接拿 targetLine.total）。 */
    public val targetTotal: Int?,
    /** 已跨过最高档在当前口径下的门槛总分。 */
    public val achievedTotal: Int?,
    /** 总分差 = targetTotal − actualTotal（>0 还差，<0 超出）。 */
    public val totalDelta: Int?,
    public val totalDirection: Direction,
    public val totalLevel: Level,
    public val isCapped: Boolean,
    public val subjects: List<SubjectComparison>,
) {
    /** 需要重点提升的科目（差距最大且为深红）。 */
    public val weakSubjects: List<SubjectComparison>
        get() = subjects.filter { it.hasTarget && it.direction == Direction.GAP && it.level == Level.DEEP }

    /** 加分项（超出目标最多的科目，超出越多越靠前）。 */
    public val strongSubjects: List<SubjectComparison>
        get() = subjects.filter { it.hasTarget && it.direction == Direction.EXCEED }
            .sortedBy { it.delta ?: 0 }
}
