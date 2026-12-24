package com.gaokao.score.core

/**
 * 某条分数线上，某科的目标分。两种口径分别存值，便于切换口径时不丢信息。
 * 语数英物只会有 [raw]；化/地默认只有 [assigned]（内置数据即如此）。
 */
public data class SubjectTarget(
    public val raw: Int? = null,
    public val assigned: Int? = null,
) {
    public fun value(basis: ScoreBasis): Int? = when (basis) {
        ScoreBasis.RAW -> raw
        ScoreBasis.ASSIGNED -> assigned ?: raw
    }

    public val isEmpty: Boolean get() = raw == null && assigned == null
}

/**
 * 一条分数线（一个"档位"）。内置 15 档为默认数据，用户可改可增可删。
 */
public data class ScoreLine(
    public val id: String,
    public val label: String,
    public val total: Int,
    public val targets: Map<Subject, SubjectTarget> = emptyMap(),
) {
    init {
        require(total in 0..Subject.TOTAL_FULL_SCORE) { "分数线 ${total} 超出 0..750" }
        require(label.isNotBlank()) { "分数线名称不能为空" }
        targets.forEach { (subject, target) ->
            target.raw?.let { value ->
                require(value in 0..subject.fullScore) {
                    "${subject.label} 原始分目标 $value 超出 0..${subject.fullScore}"
                }
            }
            target.assigned?.let { value ->
                require(subject.hasAssigned) { "${subject.label} 不支持赋分目标" }
                require(value in 0..subject.fullScore) {
                    "${subject.label} 赋分目标 $value 超出 0..${subject.fullScore}"
                }
            }
        }
    }

    public fun targetOf(subject: Subject, basis: ScoreBasis): Int? =
        targets[subject]?.value(basis)

    /** 各科目标分之和（用于提示用户"分科目标加起来不等于总分"）。 */
    public fun targetSum(basis: ScoreBasis): Int =
        Subject.ORDER.sumOf { targetOf(it, basis) ?: 0 }
}
