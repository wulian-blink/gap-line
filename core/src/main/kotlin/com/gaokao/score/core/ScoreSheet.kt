package com.gaokao.score.core

import java.time.LocalDate

/**
 * 单科成绩。化/地两套分数都保存：[raw] 为卷面分，[assigned] 为赋分（可空）。
 * 其余科目 [assigned] 恒为 null。
 *
 * 两个字段都允许为空，但**不能同时为空**：联动关掉时用户可以只拨赋分那一侧，
 * 这时就是"卷面没填"。用 null 而不是 0 表示"没填"，因为 0 分是真实成绩。
 * 这类科目会让整条记录变成"半条"（[ScoreSheet.isComplete] 为 false），
 * 半条不参与总分/趋势/目标线比较。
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
            require(it in 0..subject.fullScore) {
                "${subject.label} 原始分 $it 超出 0..${subject.fullScore}"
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

    /** 按口径取值：赋分口径下若无赋分则回退原始分；两者都没有按 0 计（半条不参与比较）。 */
    public fun value(basis: ScoreBasis): Int = when (basis) {
        ScoreBasis.RAW -> raw ?: 0
        ScoreBasis.ASSIGNED -> assigned ?: raw ?: 0
    }

    /** 该口径下是否真的有这一项分数（赋分视角下，物理/语数英没有独立的赋分）。 */
    public fun hasValue(basis: ScoreBasis): Boolean = when (basis) {
        ScoreBasis.RAW -> raw != null
        // 赋分口径与 [value] 保持同一套回退规则：再选科目没填赋分时按卷面分算。
        // 否则“总分按卷面分算”但单科趋势/统计又把这条记录丢掉，两个页面的结论会互相打架。
        ScoreBasis.ASSIGNED -> if (subject.hasAssigned) (assigned ?: raw) != null else raw != null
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
    /** 总分排名（1 起）。只在六科完整时展示，未完整时保留但不参与分析。 */
    public val totalRank: Int? = null,
    /**
     * 创建时间（毫秒，0 表示旧数据没有记录）。
     *
     * 同一天可以记多次（「+」），所以“同一天里哪条更晚”不能靠列表顺序猜：
     * 列表顺序会被导入、编辑、删除改变。排序统一用 [SheetOrder]（日期优先、创建时间其次），
     * 两者都相同才退回稳定排序保留输入顺序。
     */
    public val createdAt: Long = 0L,
) {
    init {
        totalRank?.let { require(it >= 1) { "总分排名必须从 1 开始" } }
        require(createdAt >= 0L) { "创建时间不能为负" }
        scores.forEach { (subject, score) ->
            require(subject == score.subject) {
                "成绩表的键（${subject.label}）与 SubjectScore.subject（${score.subject.label}）不一致"
            }
        }
    }
    /**
     * 六科卷面分都填了才算一条完整记录。
     *
     * 半条（录到一半就换日期、或者只填了赋分没填卷面）会照常落库——不然用户切走
     * 就等于丢分数——但它不参与总分、趋势、涨跌、连续天数和目标线比较，
     * 在趋势页单独归到"待补全"。
     */
    public val isComplete: Boolean
        get() = Subject.ORDER.all { scores[it]?.raw != null }

    /** 已填了几科卷面分（半条记录用来显示"已填 3/6 科"）。 */
    public val filledCount: Int
        get() = Subject.ORDER.count { scores[it]?.raw != null }

    /** 至少填了一科的科目数（只填赋分也算）。用于“已保存 N/6 科”的文案。 */
    public val enteredCount: Int
        get() = scores.size

    /** 是否是一条有内容的记录（任意一科有分）。 */
    public val hasAnyScore: Boolean
        get() = scores.isNotEmpty()

    /** 按口径合成总分。缺失科目按 0 计，保证结果确定。 */
    public fun total(basis: ScoreBasis): Int =
        Subject.ORDER.sumOf { subject -> scores[subject]?.value(basis) ?: 0 }

    /** 只有六科完整时才有总分；未完整记录返回 null，避免把半条当成 0 分算。 */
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
        /** 用 [subject] 到分数的映射便捷构造。 */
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
            scores = (raws.keys + assigned.keys).associateWith { subject ->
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
