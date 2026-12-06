package com.gaokao.score.app.ui.entry

import com.gaokao.score.core.AssignScore

/**
 * 滚轮的一个档位。value 为 null 表示"未填"，固定排在第一位（最上方）。
 *
 * 为什么需要一格"未填"：改版前 OutlinedTextField 用空串表达"这门还没填"，
 * 而 0 分是真实成绩，两者不能混。滚轮没法表达空值，只能给它一格。
 *
 * 这个文件刻意不带任何 Compose 依赖：档位表是纯数据，tools/entrycheck 要在
 * 没有 Android 的机器上直接跑它。
 */
internal data class WheelSlot(val value: Int?, val label: String)

/** 卷面分档位：未填 + 0..满分。 */
internal fun rawSlots(fullScore: Int): List<WheelSlot> = buildList {
    add(WheelSlot(null, "—"))
    for (v in 0..fullScore) add(WheelSlot(v, v.toString()))
}

/** 赋分档位：未填 + 30..100（官方赋分下限是 30，不是 0）。 */
internal fun assignedSlots(fullScore: Int): List<WheelSlot> = buildList {
    add(WheelSlot(null, "—"))
    val top = minOf(fullScore, AssignScore.MAX_ASSIGNED)
    for (v in AssignScore.MIN_ASSIGNED..top) add(WheelSlot(v, v.toString()))
}
