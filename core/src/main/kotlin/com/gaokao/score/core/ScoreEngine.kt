package com.gaokao.score.core

/**
 * 核心规则：目标线选择 + 分科差距 + 色阶。
 *
 * 规则来源（见 docs/requirements.md）：
 * - 目标线 = 严格高于当前总分的最低一档；已超过最高档时封顶。
 * - 色阶按"差距占该科满分"的百分比：<=3% 浅，3%~8% 中，>8% 深。
 * - 低于目标为差距，高于目标为超出。
 */
public object ScoreEngine {

    /** 浅色边界（百分比，含）。 */
    public const val LIGHT_PERCENT: Int = 3

    /** 中/深边界（百分比，含）。 */
    public const val DEEP_PERCENT: Int = 8

    /**
     * 选目标线：严格高于 [total] 的最低一档。
     * @return 目标线；若 [total] 已达到或超过最高档，返回 null（封顶）。
     */
    public fun pickTargetLine(lines: List<ScoreLine>, total: Int): ScoreLine? =
        lines.filter { it.total > total }.minByOrNull { it.total }

    /** 超出目标、需要提示"已封顶"的线（等于当前所跨过的最高一档）。 */
    public fun highestAchievedLine(lines: List<ScoreLine>, total: Int): ScoreLine? =
        lines.filter { it.total <= total }.maxByOrNull { it.total }

    /** 目标阶梯：已跨过的最高档、当前目标档、再下一档。 */
    public data class TargetLadder(
        public val achieved: ScoreLine?,
        public val target: ScoreLine?,
        public val next: ScoreLine?,
    )

    public fun ladder(lines: List<ScoreLine>, total: Int): TargetLadder {
        val achieved = highestAchievedLine(lines, total)
        val target = pickTargetLine(lines, total)
        val next = target?.let { current ->
            lines.filter { it.total > current.total }.minByOrNull { it.total }
        }
        return TargetLadder(achieved = achieved, target = target, next = next)
    }

    /**
     * 由差值（目标 - 实际）算色阶深浅。用整数比较，避免浮点误差。
     */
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

    /** 由差值算方向。 */
    public fun directionOf(delta: Int): Direction = when {
        delta > 0 -> Direction.GAP
        delta < 0 -> Direction.EXCEED
        else -> Direction.EVEN
    }

    /** 单科对比。该口径下无目标分时 [SubjectComparison.target] 为 null。 */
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

    /** 整体评估结果。 */
    public fun assess(
        sheet: ScoreSheet,
        lines: List<ScoreLine>,
        basis: ScoreBasis = ScoreBasis.ASSIGNED,
    ): Assessment {
        // 未完整记录没有总分（见 ScoreSheet.totalOrNull）。这里直接拒绝，
        // 避免调用方把半条记录按 0 分补齐后算出一个假的目标线和总分差。
        require(sheet.isComplete) { "未完整记录不能做总分评估" }
        val actualTotal = sheet.total(basis)
        val target = pickTargetLine(lines, actualTotal)
        val achieved = highestAchievedLine(lines, actualTotal)
        val totalDelta = target?.let { it.total - actualTotal }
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
