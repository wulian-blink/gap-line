package com.gaokao.score.app.ui.entry

import com.gaokao.score.core.AssignScore
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import java.time.LocalDate

/**
 * 录入状态机的离线校验：不需要 Android，直接用 JDK 跑。
 * 覆盖三件最容易回归的事：联动推导、完成判定、按 id 原地更新。
 */
private val failures = mutableListOf<String>()

private fun expect(name: String, condition: Boolean, detail: () -> String = { "" }) {
    if (!condition) failures += name + " " + detail()
}

private fun expectEq(name: String, expected: Any?, actual: Any?) {
    expect(name, expected == actual) { "expected=<" + expected + "> actual=<" + actual + ">" }
}

private fun rawKey(s: Subject) = FieldKey(s, FieldKind.RAW)
private fun assignedKey(s: Subject) = FieldKey(s, FieldKind.ASSIGNED)

fun main() {
    val today = LocalDate.of(2026, 12, 6)
    val draft = EntryDraftState.empty(today)

    // 1. 空白态
    expectEq("空稿-未完成", false, draft.isComplete())
    expectEq("空稿-无值", false, draft.hasAnyValue())
    expectEq("空稿-缺 6 科", 6, draft.missingCount())
    expectEq("空稿-首缺是语文", 0, draft.firstMissingIndex())
    expectEq("空稿-不落库", null, draft.toSheet())

    // 2. 联动：拖卷面，赋分自动跟上
    draft.setValue(rawKey(Subject.CHEMISTRY), 70)
    expectEq("联动-赋分跟卷面", AssignScore.assign(70), draft.assignedOf(Subject.CHEMISTRY))
    expectEq("联动-知识点", 80, draft.assignedOf(Subject.CHEMISTRY))

    // 3. 联动：反过来拖赋分，卷面也跟
    draft.activate(Subject.CHEMISTRY, FieldKind.ASSIGNED)
    expectEq("主动方切换", FieldKind.ASSIGNED, draft.activeKind(Subject.CHEMISTRY))
    draft.setValue(assignedKey(Subject.CHEMISTRY), 90)
    expectEq("联动-卷面反推", AssignScore.rawFor(90), draft.rawOf(Subject.CHEMISTRY))
    expectEq("联动-反推精确", true, AssignScore.assign(draft.rawOf(Subject.CHEMISTRY) ?: 0) == 90)

    // 4. 关掉联动：两边互不影响
    draft.setLinked(false)
    val rawBefore = draft.rawOf(Subject.CHEMISTRY)
    draft.setValue(assignedKey(Subject.CHEMISTRY), 95)
    expectEq("独立-卷面不动", rawBefore, draft.rawOf(Subject.CHEMISTRY))
    draft.setValue(rawKey(Subject.CHEMISTRY), 60)
    expectEq("独立-赋分不动", 95, draft.assignedOf(Subject.CHEMISTRY))

    // 5. 重新打开联动：立刻以"主动轮"为准对齐（这里主动的是赋分轮，所以卷面被反推）
    draft.setLinked(true)
    expectEq("重开联动-卷面对齐", AssignScore.rawFor(95), draft.rawOf(Subject.CHEMISTRY))
    expectEq("重开联动-赋分保持", 95, draft.assignedOf(Subject.CHEMISTRY))

    // 6. 未填档位（null）会把联动另一边也清空，且不算完成
    draft.setValue(assignedKey(Subject.CHEMISTRY), null)
    expectEq("清空-卷面跟着空", null, draft.rawOf(Subject.CHEMISTRY))
    expectEq("清空-缺 6 科", 6, draft.missingCount())

    // 7. 填满六科 -> 完成、可落库、id 不变
    val id = draft.id
    Subject.ORDER.forEach { draft.setValue(rawKey(it), 100) }
    expectEq("填满-完成", true, draft.isComplete())
    expectEq("填满-缺 0 科", 0, draft.missingCount())
    val sheet: ScoreSheet? = draft.toSheet()
    expectEq("填满-可落库", true, sheet != null)
    expectEq("填满-id 稳定", id, sheet?.id)
    expectEq("填满-日期", today, sheet?.date)
    expectEq("填满-六科", 6, sheet?.scores?.size)

    // 8. 再改一次：还是同一条记录（自动保存按 id 就地更新）
    draft.setValue(rawKey(Subject.MATH), 120)
    expectEq("改分-id 不变", id, draft.toSheet()?.id)

    // 9. 右上角"+"：新 id、清空、日期回今天
    draft.startNew(today)
    expect("新记录-换 id", draft.id != id) { "" }
    expectEq("新记录-清空", false, draft.hasAnyValue())
    expectEq("新记录-未完成", false, draft.isComplete())

    // 10. 播种：今天已有的记录会续写
    val existing = ScoreSheet.of(
        id = "seed-1",
        date = today,
        raws = Subject.ORDER.associateWith { 90 },
        assigned = mapOf(Subject.CHEMISTRY to 85, Subject.GEOGRAPHY to 84),
    )
    val seeded = EntryDraftState.empty(today)
    seeded.seed(today, existing)
    expectEq("播种-沿用 id", "seed-1", seeded.id)
    expectEq("播种-完成", true, seeded.isComplete())
    expectEq("播种-化学赋分", 85, seeded.assignedOf(Subject.CHEMISTRY))

    // 11. 已有输入的稿子不会被播种覆盖
    val dirty = EntryDraftState.empty(today)
    dirty.setValue(rawKey(Subject.CHINESE), 12)
    dirty.seed(today, existing)
    expectEq("播种-不覆盖用户输入", 12, dirty.rawOf(Subject.CHINESE))

    // 12. 赋分下限/上限落在滚轮档位内
    expectEq("赋分下限", AssignScore.MIN_ASSIGNED, assignedSlots(100).first { it.value != null }.value)
    expectEq("赋分上限", 100, assignedSlots(100).last().value)
    expectEq("赋分档数", 1 + (100 - AssignScore.MIN_ASSIGNED + 1), assignedSlots(100).size)
    expectEq("卷面档数", 152, rawSlots(150).size)
    expectEq("未填在最上", null, rawSlots(150).first().value)

    if (failures.isEmpty()) {
        println("ALL ENTRY CHECKS PASSED")
    } else {
        println("FAILED (" + failures.size + "):")
        failures.forEach { println("  - " + it) }
        kotlin.system.exitProcess(1)
    }
}
