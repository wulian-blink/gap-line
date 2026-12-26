package com.gaokao.score.core

import kotlin.math.floor

/**
 * 分数线目标分配工具（纯规则）。
 *
 * 新建档位 / 改总分需要联动缩放各科目标时，用**最大余数法 + 逐科上下界约束**把目标总分精确分摊到六科，
 * 保证「各科赋分目标之和 == 赋分总分」，替代旧版逐科独立 `roundToInt().coerceIn(0, fullScore)`
 * 导致撞到满分上界后六科之和与总分对不上的 bug。
 *
 * 注意：如果用户只是**手动单独修改某一科的目标分**，不要调本函数去改别的科——尊重用户逐科手改的结果。
 */
public object TargetAllocator {

    /**
     * 以 [template]（可为 null，表示按满分比例均衡分配）为形状，把 [targetTotal] 分摊到六科，
     * 返回可直接写进 `LineDto.targets` 的 `SubjectTarget` 映射。
     * 赋分口径下保证 `sum(assigned ?: raw) == targetTotal.coerceIn(1, 750)`。
     */
    public fun allocateForTotal(template: ScoreLine?, targetTotal: Int): Map<Subject, SubjectTarget> {
        val total = targetTotal.coerceIn(1, Subject.TOTAL_FULL_SCORE)
        val weights = Subject.ORDER.associateWith { subject ->
            val t = template?.targets?.get(subject)
            val v = t?.assigned ?: t?.raw ?: (subject.fullScore.toDouble() / Subject.TOTAL_FULL_SCORE * total).toInt()
            v.toDouble().coerceAtLeast(0.01)
        }
        val sumWeights = weights.values.sum()
        val values = Subject.ORDER.associateWith { subject ->
            floor(weights[subject]!! / sumWeights * total).toInt().coerceIn(0, subject.fullScore)
        }.toMutableMap()
        var diff = total - values.values.sum()
        while (diff != 0) {
            val direction = if (diff > 0) 1 else -1
            val candidates = Subject.ORDER.filter { subject ->
                val v = values[subject]!!
                if (direction > 0) v < subject.fullScore else v > 0
            }
            if (candidates.isEmpty()) break
            val chosen = candidates.maxByOrNull { subject ->
                val ideal = weights[subject]!! / sumWeights * total
                val v = values[subject]!!.toDouble()
                if (direction > 0) (ideal - v) else (v - ideal)
            }!!
            values[chosen] = values[chosen]!! + direction
            diff -= direction
        }
        return Subject.ORDER.associateWith { subject ->
            val existing = template?.targets?.get(subject)
            val value = values[subject]!!
            if (subject.hasAssigned) {
                SubjectTarget(raw = existing?.raw, assigned = value)
            } else {
                SubjectTarget(raw = value)
            }
        }
    }
}
