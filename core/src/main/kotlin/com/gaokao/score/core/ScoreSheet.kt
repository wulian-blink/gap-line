package com.gaokao.score.core

import java.time.LocalDate

/**
 * 单科成绩。化/地两套分数都保存：[raw] 为卷面分，[assigned] 为赋分（可空）。
 * 其余科目 [assigned] 恒为 null。
 *
 * 两个字段都允许为空，但**不能同时为空**：联动关掉时用户可以只填赋分不填卷面。
 * 用 null 而不是 0 表示"没填"，因为 0 分是真实成绩。只填一侧的科目不会进入该科的
 * 卷面统计（卷面为 null），但赋分口径下单科趋势会按 `assigned ?: raw` 取值。
 *
 * 新录入的赋分由录入层（滚轮/键盘）限定在广东官方 30..100 区间（[Subject.assignedRange]）；
 * 域对象本身兼容 `0..fullScore`，以便旧备份中的历史数值都能无损读出（滚轮会对越出常规档位的旧值动态补档显示）。
 */
public data class SubjectScore(
    public val subject: Subject,
    public val raw: Int? = null,
    public val assigned: Int? = null,
    /** 单科排名（1 起）。没有总人数，所以只存名次本身。 */
    public val rank: Int? = null,
) {
    init {
        raw?.let {
            require(it in subject.rawRange) {
                "${subject.label} 原始分 $it 超出 ${subject.rawRange}"
            }
        }
        assigned?.let {
            require(subject.hasAssigned) { "${subject.label} 不支持赋分" }
            require(it in 0..subject.fullScore) {
                "${subject.label} 赋分 $it 超出 0..${subject.fullScore}"
            }
        }
        require(raw != null || assigned != null) {
            "${subject.label} 卷面分与赋分不能都为空"
        }
        rank?.let { require(it >= 1) { "${subject.label} 排名必须从 1 开始" } }
    }

    /** 按口径取值：赋分口径下若无赋分则回退原始分（决定 #8）；没填则返回 null。 */
    public fun valueOrNull(basis: ScoreBasis): Int? = when (basis) {
        ScoreBasis.RAW -> raw
        ScoreBasis.ASSIGNED -> assigned ?: raw
    }

    /** 按口径取值，缺失时按 0 计（仅用于六科齐全时合成总分）。 */
    public fun value(basis: ScoreBasis): Int = valueOrNull(basis) ?: 0

    /** 该口径下是否有可展示的分数，与 [valueOrNull] 严格同义。 */
    public fun hasValue(basis: ScoreBasis): Boolean = valueOrNull(basis) != null
}

/**
 * 一次考试（一条历史记录）。
 *
 * 记录只要填了至少一科就是合法记录；六科卷面齐全才是 [isComplete] 的完整考试。
 */
public data class ScoreSheet(
    public val id: String,
    public val date: LocalDate,
    public val scores: Map<Subject, SubjectScore>,
    public val note: String = "",
    /** 总分排名（1 起）。只在六科完整时展示，未完整时保留但不参与分析。 */
    public val totalRank: Int? = null,
    /**
     * 创建时间（毫秒，0 表示旧数据没有记录）。
     * 同一天可以记多次（「+」），"同一天里哪条更晚"统一由 [SheetOrder] 判定。
     */
    public val createdAt: Long = 0L,
) {
    init {
        require(id.isNotBlank()) { "记录 id 不能为空" }
        totalRank?.let { require(it >= 1) { "总分排名必须从 1 开始" } }
        require(createdAt >= 0L) { "创建时间不能为负" }
        scores.forEach { (subject, score) ->
            require(subject == score.subject) {
                "成绩表的键（${subject.label}）与 SubjectScore.subject（${score.subject.label}）不一致"
            }
        }
    }

    /**
     * 六科卷面分都填了才算完整考试（决定 #10：判断标准是卷面，因为独立模式下卷面未填就是缺考这科）。
     * 完整考试才参与总分、目标线、总分趋势、总分涨跌和桌面小组件；
     * 未完整（单科/小测）记录参与单科分析与连续记录天数。
     */
    public val isComplete: Boolean
        get() = Subject.ORDER.all { scores[it]?.raw != null }

    /** 已填卷面分的科数（0..6）。 */
    public val filledCount: Int
        get() = Subject.ORDER.count { scores[it]?.raw != null }

    /** 至少填了一侧的科目数（只填赋分也算），用于"已填 N/6 科"文案。 */
    public val enteredCount: Int
        get() = scores.size

    /** 是否是一条有内容的记录（任意一科有分）。 */
    public val hasAnyScore: Boolean
        get() = scores.isNotEmpty()

    /** 按口径合成总分（缺失科目按 0 计）；展示总分请优先用 [totalOrNull]。 */
    public fun total(basis: ScoreBasis): Int =
        Subject.ORDER.sumOf { subject -> scores[subject]?.value(basis) ?: 0 }

    /** 只有六科完整时才有总分；未完整记录返回 null。 */
    public fun totalOrNull(basis: ScoreBasis): Int? =
        if (isComplete) total(basis) else null

    public fun scoreOf(subject: Subject): SubjectScore? = scores[subject]

    /** 化/地赋分与原始分的差（赋分虚高量），任一缺失返回 null。 */
    public fun assignedInflation(subject: Subject): Int? {
        val s = scores[subject] ?: return null
        val a = s.assigned ?: return null
        val r = s.raw ?: return null
        return a - r
    }

    public companion object {
        /** 用分数映射便捷构造；传了单科排名的科目如果两边都没分，会抛 IllegalArgumentException。 */
        public fun of(
            id: String,
            date: LocalDate,
            raws: Map<Subject, Int>,
            assigned: Map<Subject, Int> = emptyMap(),
            note: String = "",
            ranks: Map<Subject, Int> = emptyMap(),
            totalRank: Int? = null,
            createdAt: Long = 0L,
        ): ScoreSheet = ScoreSheet(
            id = id,
            date = date,
            scores = (raws.keys + assigned.keys + ranks.keys).distinct().associateWith { subject ->
                SubjectScore(
                    subject = subject,
                    raw = raws[subject],
                    assigned = assigned[subject],
                    rank = ranks[subject],
                )
            },
            note = note,
            totalRank = totalRank,
            createdAt = createdAt,
        )
    }
}
