package com.gaokao.score.core

/**
 * 某条分数线上，某科的目标分。两种口径分别存值：
 * - 语数英物只会有 [raw]；
 * - 化/地通常存 [assigned]（内置数据如此）。用户在分数线管理里也可以给化/地显式填 [raw] 目标；
 *   没填 [raw] 时，原始分口径通过 [ScoreLine.targetOf] 用 [AssignScore.rawFor] 反推一个估算卷面目标。
 */
public data class SubjectTarget(
    public val raw: Int? = null,
    public val assigned: Int? = null,
) {
    public val isEmpty: Boolean get() = raw == null && assigned == null
}

/**
 * 一条分数线（一个"档位"）。内置 15 档为默认数据，用户可改可增可删。
 *
 * - [total] 是这条档的**赋分口径总分**（与 docs/score-lines.md 的档位表一致）。
 * - 原始分口径下用 [basisTotal]（各科原始分目标之和）做这条档的门槛分，
 *   保证"总分目标差 = 各科目标差之和"，不会出现把赋分总分拿去跟卷面总比分的现象。
 */
public data class ScoreLine(
    public val id: String,
    public val label: String,
    public val total: Int,
    public val targets: Map<Subject, SubjectTarget> = emptyMap(),
) {
    init {
        require(total in 0..Subject.TOTAL_FULL_SCORE) { "分数线 ${total} 超出 0..${Subject.TOTAL_FULL_SCORE}" }
        require(label.isNotBlank()) { "分数线名称不能为空" }
        targets.forEach { (subject, target) ->
            target.raw?.let { value ->
                require(value in subject.rawRange) {
                    "${subject.label} 原始分目标 $value 超出 ${subject.rawRange}"
                }
            }
            target.assigned?.let { value ->
                require(subject.hasAssigned) { "${subject.label} 不支持赋分目标" }
                // 目标分允许 0..满分：旧版按总分等比缩放目标时可能把赋分目标压到 30 以下，
                // 这里保持兼容（目标分不是学生真实成绩，也不会进滚轮）。
                require(value in 0..subject.fullScore) {
                    "${subject.label} 赋分目标 $value 超出 0..${subject.fullScore}"
                }
            }
        }
    }

    /**
     * 指定口径下用于差距计算的目标分：
     * - ASSIGNED：赋分（化/地没填赋分则回退卷面目标）；
     * - RAW：原始分目标；化/地没显式填原始分目标时，按赋分目标经 [AssignScore.rawFor] 反推估算。
     */
    public fun targetOf(subject: Subject, basis: ScoreBasis): Int? {
        val target = targets[subject] ?: return null
        return when (basis) {
            ScoreBasis.RAW ->
                if (!subject.hasAssigned) target.raw else target.raw ?: target.assigned?.let { AssignScore.rawFor(it) }
            ScoreBasis.ASSIGNED -> target.assigned ?: target.raw
        }
    }

    /** 该口径的目标是不是估算出来的（目前只有化/地原始分目标反推这一种）。 */
    public fun isEstimatedTarget(subject: Subject, basis: ScoreBasis): Boolean =
        basis == ScoreBasis.RAW && subject.hasAssigned && targets[subject]?.let {
            it.raw == null && it.assigned != null
        } == true

    /** 各科目标分之和（含原始分口径的反推估算值）。 */
    public fun targetSum(basis: ScoreBasis): Int =
        Subject.ORDER.sumOf { targetOf(it, basis) ?: 0 }

    /** 六科是否在该口径下都有目标分。 */
    public fun hasAllTargets(basis: ScoreBasis): Boolean =
        Subject.ORDER.all { targetOf(it, basis) != null }

    /**
     * 这条档位在该口径下的门槛总分：六科目标齐全时用 `targetSum(basis)`（保证合计=目标差），
     * 否则退回赋分口径的 [total]（自定义线可以只填总分不填分科目标）。
     */
    public fun basisTotal(basis: ScoreBasis): Int =
        if (hasAllTargets(basis)) targetSum(basis) else total
}
