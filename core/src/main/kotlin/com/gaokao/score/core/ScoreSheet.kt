package com.gaokao.score.core

import java.time.LocalDate

/**
 * 单科成绩。化/地两套分数都保存：[raw] 为卷面分，[assigned] 为赋分（可空）。
 * 其余科目 [assigned] 恒为 null。
 */
public data class SubjectScore(
    public val subject: Subject,
    public val raw: Int,
    public val assigned: Int? = null,
) {
    init {
        require(raw in 0..subject.fullScore) {
            "${subject.label} 原始分 ${raw} 超出 0..${subject.fullScore}"
        }
        if (assigned != null) {
            require(subject.hasAssigned) { "${subject.label} 不支持赋分" }
            require(assigned in 0..subject.fullScore) {
                "${subject.label} 赋分 ${assigned} 超出 0..${subject.fullScore}"
            }
        }
    }

    /** 按口径取值：赋分口径下若无赋分则回退原始分。 */
    public fun value(basis: ScoreBasis): Int = when (basis) {
        ScoreBasis.RAW -> raw
        ScoreBasis.ASSIGNED -> assigned ?: raw
    }

    /** 该口径下是否真的有这一项分数（赋分视角下，物理/语数英没有独立的赋分）。 */
    public fun hasValue(basis: ScoreBasis): Boolean = when (basis) {
        ScoreBasis.RAW -> true
        ScoreBasis.ASSIGNED -> if (subject.hasAssigned) assigned != null else true
    }
}

/**
 * 一次考试（一条历史记录）。
 */
public data class ScoreSheet(
    public val id: String,
    public val date: LocalDate,
    public val scores: Map<Subject, SubjectScore>,
    public val note: String = "",
) {
    /** 按口径合成总分。缺失科目按 0 计，保证结果确定。 */
    public fun total(basis: ScoreBasis): Int =
        Subject.ORDER.sumOf { subject -> scores[subject]?.value(basis) ?: 0 }

    public fun scoreOf(subject: Subject): SubjectScore? = scores[subject]

    /** 化/地赋分与原始分的差（赋分虚高量），无赋分返回 null。 */
    public fun assignedInflation(subject: Subject): Int? {
        val s = scores[subject] ?: return null
        val a = s.assigned ?: return null
        return a - s.raw
    }

    public companion object {
        /** 用 [subject] 到分数的映射便捷构造。 */
        public fun of(
            id: String,
            date: LocalDate,
            raws: Map<Subject, Int>,
            assigned: Map<Subject, Int> = emptyMap(),
            note: String = "",
        ): ScoreSheet = ScoreSheet(
            id = id,
            date = date,
            scores = raws.mapValues { (subject, raw) ->
                SubjectScore(subject = subject, raw = raw, assigned = assigned[subject])
            },
            note = note,
        )
    }
}
