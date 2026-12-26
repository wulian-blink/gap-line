package com.gaokao.score.app.ui.entry

import com.gaokao.score.core.AssignScore

/**
 * 滚轮的一个档位。value 为 null 表示"未填"，固定排在第一位（最上方）。
 *
 * 本文件刻意不带任何 Compose 依赖：档位表是纯数据，tools/check.py --only entry 直接跑它。
 */
internal data class WheelSlot(val value: Int?, val label: String)

/** 卷面分档位：未填 + 0..满分。 */
internal fun rawSlots(fullScore: Int): List<WheelSlot> = buildList {
    add(WheelSlot(null, "—"))
    for (v in 0..fullScore) add(WheelSlot(v, v.toString()))
}

/** 常规赋分档位：未填 + 官方 30..100（受该科满分约束）。 */
internal fun assignedSlots(fullScore: Int): List<WheelSlot> = buildList {
    add(WheelSlot(null, "—"))
    val top = minOf(fullScore, AssignScore.MAX_ASSIGNED)
    if (top >= AssignScore.MIN_ASSIGNED) {
        for (v in AssignScore.MIN_ASSIGNED..top) add(WheelSlot(v, v.toString()))
    }
}

/**
 * 给当前选中的赋分值构造档位表：常规 30..100 之外的历史值（例如旧数据里的赋分 15）按数值顺序插入，
 * 保证滚轮永远能找到 `selected` 对应的那一档，不会出现"总分算了 15 分，滚轮却停在未填 —"的脱节。
 */
internal fun assignedSlotsWithCurrent(fullScore: Int, selected: Int?): List<WheelSlot> {
    val base = assignedSlots(fullScore)
    if (selected == null || base.any { it.value == selected }) return base
    if (selected !in 0..fullScore) return base
    return (listOfNotNull<WheelSlot>(base.first()) +
        (base.drop(1).map { it.value!! } + selected).distinct().sorted().map { WheelSlot(it, it.toString()) })
}
