package com.gaokao.score.app.ui.entry

import androidx.compose.runtime.snapshots.Snapshot
import com.gaokao.score.core.AssignScore
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import java.time.LocalDate

/**
 * 录入状态机的离线校验：联动推导、完成判定、按 id 原地更新、播种规则。
 *
 * 和 core 的 CoreSpec 同一套写法：纯 Kotlin + 自己收集失败，JUnit 包装见 EntryStateTest，
 * 本机（没有 Gradle / Android SDK）走 tools/entrycheck/check.sh 直接跑。
 */
public object EntryStateSpec {

    private val failures = mutableListOf<String>()

    private fun expect(name: String, condition: Boolean, detail: () -> String = { "" }) {
        if (!condition) failures += name + " " + detail()
    }

    private fun expectEq(name: String, expected: Any?, actual: Any?) {
        expect(name, expected == actual) { "expected=<" + expected + "> actual=<" + actual + ">" }
    }

    private fun rawKey(s: Subject) = FieldKey(s, FieldKind.RAW)
    private fun assignedKey(s: Subject) = FieldKey(s, FieldKind.ASSIGNED)

    public fun runAll(): List<String> {
        failures.clear()
        emptyState()
        linkage()
        independent()
        completion()
        newRecord()
        seed()
        observability()
        slots()
        return failures.toList()
    }

    private fun emptyState() {
        val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))
        expectEq("空稿-未完成", false, draft.isComplete())
        expectEq("空稿-无值", false, draft.hasAnyValue())
        expectEq("空稿-缺 6 科", 6, draft.missingCount())
        expectEq("空稿-首缺是语文", 0, draft.firstMissingIndex())
        expectEq("空稿-不落库", null, draft.toSheet())
        expectEq("空稿-默认联动", true, draft.linked)
    }

    private fun linkage() {
        val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))
        draft.setValue(rawKey(Subject.CHEMISTRY), 70)
        expectEq("联动-赋分跟卷面", AssignScore.assign(70), draft.assignedOf(Subject.CHEMISTRY))
        expectEq("联动-卷面 70 对应赋分 80", 80, draft.assignedOf(Subject.CHEMISTRY))

        draft.activate(Subject.CHEMISTRY, FieldKind.ASSIGNED)
        expectEq("主动方切换", FieldKind.ASSIGNED, draft.activeKind(Subject.CHEMISTRY))
        draft.setValue(assignedKey(Subject.CHEMISTRY), 90)
        expectEq("联动-卷面反推", AssignScore.rawFor(90), draft.rawOf(Subject.CHEMISTRY))
        expectEq(
            "联动-反推精确",
            true,
            AssignScore.assign(draft.rawOf(Subject.CHEMISTRY) ?: 0) == 90,
        )

        // 清空赋分这一档会把联动另一边也清掉（未填 -> 未填）
        draft.setValue(assignedKey(Subject.CHEMISTRY), null)
        expectEq("清空-卷面跟着空", null, draft.rawOf(Subject.CHEMISTRY))
        expectEq("清空-缺 6 科", 6, draft.missingCount())
    }

    private fun independent() {
        val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))
        draft.setValue(rawKey(Subject.CHEMISTRY), 70)
        draft.setLinked(false)
        val rawBefore = draft.rawOf(Subject.CHEMISTRY)
        draft.setValue(assignedKey(Subject.CHEMISTRY), 95)
        expectEq("独立-卷面不动", rawBefore, draft.rawOf(Subject.CHEMISTRY))
        draft.setValue(rawKey(Subject.CHEMISTRY), 60)
        expectEq("独立-赋分不动", 95, draft.assignedOf(Subject.CHEMISTRY))

        // 重新打开联动：以"主动轮"为准对齐。这个稿子从没碰过主动标记，
        // 默认就是卷面主动，所以是"卷面 60 说了算，赋分被拉回来"。
        draft.setLinked(true)
        expectEq("重开联动-卷面为准", 60, draft.rawOf(Subject.CHEMISTRY))
        expectEq("重开联动-赋分对齐", AssignScore.assign(60), draft.assignedOf(Subject.CHEMISTRY))

        // 反过来：把赋分切成主动轮之后再开联动，就该卷面被反推
        draft.setLinked(false)
        draft.activate(Subject.CHEMISTRY, FieldKind.ASSIGNED)
        draft.setValue(assignedKey(Subject.CHEMISTRY), 91)
        draft.setLinked(true)
        expectEq("重开联动-赋分为准", 91, draft.assignedOf(Subject.CHEMISTRY))
        expectEq("重开联动-反推卷面", AssignScore.rawFor(91), draft.rawOf(Subject.CHEMISTRY))
    }

    private fun completion() {
        val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))
        val id = draft.id
        Subject.ORDER.forEach { draft.setValue(rawKey(it), 100) }
        expectEq("填满-完成", true, draft.isComplete())
        expectEq("填满-缺 0 科", 0, draft.missingCount())
        val sheet: ScoreSheet? = draft.toSheet()
        expectEq("填满-可落库", true, sheet != null)
        expectEq("填满-id 稳定", id, sheet?.id)
        expectEq("填满-日期", LocalDate.of(2026, 12, 6), sheet?.date)
        expectEq("填满-六科", 6, sheet?.scores?.size)

        // 改分之后还是同一条记录：自动保存按 id 就地更新，不会多出一条
        draft.setValue(rawKey(Subject.MATH), 120)
        expectEq("改分-id 不变", id, draft.toSheet()?.id)

        // 日期改了也还是同一条
        draft.setDate("2026-12-07")
        expectEq("改日期-id 不变", id, draft.toSheet()?.id)
        expectEq("改日期-生效", LocalDate.of(2026, 12, 7), draft.toSheet()?.date)
    }

    private fun newRecord() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        val oldId = draft.id
        Subject.ORDER.forEach { draft.setValue(rawKey(it), 88) }
        draft.startNew(today)
        expect("新记录-换 id", draft.id != oldId) { draft.id }
        expectEq("新记录-清空", false, draft.hasAnyValue())
        expectEq("新记录-未完成", false, draft.isComplete())
        expectEq("新记录-日期回今天", today, LocalDate.parse(draft.dateIso))
        expectEq("新记录-联动保留", true, draft.linked)
    }

    private fun seed() {
        val today = LocalDate.of(2026, 12, 6)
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
        expectEq("播种-标记已播种", true, seeded.seeded)

        // 今天没有记录：保持空白
        val blank = EntryDraftState.empty(today)
        blank.seed(today, null)
        expectEq("播种-无记录仍空白", false, blank.hasAnyValue())

        // 稿子里已经有输入：不能被播种覆盖
        val dirty = EntryDraftState.empty(today)
        dirty.setValue(rawKey(Subject.CHINESE), 12)
        dirty.seed(today, existing)
        expectEq("播种-不覆盖用户输入", 12, dirty.rawOf(Subject.CHINESE))
    }

    /**
     * 回归断言：草稿里"界面看得见"的字段必须是快照状态（mutableStateOf），不能是普通 var。
     *
     * 踩过的坑：dateIso / linked / revision 曾经是普通 var，于是
     * - setDate() 只改了内存，录入页左上角"考试日期"不重组，用户看到的还是旧日期；
     * - AppRoot 里 snapshotFlow { draft.revision } 一次都不再发射，自动保存彻底不跑。
     * 普通 var 的写入不会产生快照变更，所以"把写入放进可变快照、apply 之后数一数
     * 观察者收到了几个改动对象"就能把这类错误钉死（纯 JVM，不需要 Compose 运行时环境）。
     */
    private fun observability() {
        val changed = mutableSetOf<Any>()
        val handle = Snapshot.registerApplyObserver { objects, _ -> changed.addAll(objects) }
        // 写入放进一个可变快照再 apply：普通 var 不会留下任何"改动对象"，
        // 快照状态一定会被记下来，所以这个计数就是"它到底是不是状态"的判据。
        fun write(block: () -> Unit): Int {
            changed.clear()
            Snapshot.withMutableSnapshot(block)
            return changed.size
        }
        try {
            val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))
            // 空稿的 values 是 SnapshotStateMap：先确认判据本身是有效的
            expect("可观察-判据有效", write { draft.setValue(rawKey(Subject.CHINESE), 90) } > 0)

            // 改日期：dateIso 自己 + revision（防抖信号）两个都要进快照，所以计数应该是 2
            val dateChanges = write { draft.setDate("2026-12-07") }
            expectEq("可观察-改日期生效", "2026-12-07", draft.dateIso)
            expect("可观察-改日期进快照", dateChanges > 0) { "changed=<$dateChanges>" }
            expect("可观察-改日期带 revision", dateChanges >= 2) { "changed=<$dateChanges>" }

            val linkChanges = write { draft.setLinked(false) }
            expectEq("可观察-切联动生效", false, draft.linked)
            expect("可观察-切联动进快照", linkChanges > 0) { "changed=<$linkChanges>" }
            expect("可观察-切联动带 revision", linkChanges >= 2) { "changed=<$linkChanges>" }

            val before = draft.revision
            write { draft.setValue(rawKey(Subject.CHINESE), 80) }
            expectEq("可观察-revision 递增", before + 1, draft.revision)

            // 新记录：id 换掉、日期回今天（id 也必须是状态，否则将来任何读 id 的地方都会拿到旧值）
            val oldId = draft.id
            val newChanges = write { draft.startNew(LocalDate.of(2026, 12, 8)) }
            expect("可观察-新记录换 id", draft.id != oldId)
            expectEq("可观察-新记录日期回今天", LocalDate.of(2026, 12, 8), LocalDate.parse(draft.dateIso))
            expect("可观察-新记录带 revision", newChanges >= 2) { "changed=<$newChanges>" }
        } finally {
            handle.dispose()
        }
    }

    private fun slots() {
        expectEq("赋分下限", AssignScore.MIN_ASSIGNED, assignedSlots(100)[1].value)
        expectEq("赋分上限", 100, assignedSlots(100).last().value)
        expectEq("赋分档数", 1 + (100 - AssignScore.MIN_ASSIGNED + 1), assignedSlots(100).size)
        expectEq("卷面档数", 152, rawSlots(150).size)
        expectEq("未填在最上", null, rawSlots(150).first().value)
        expectEq("卷面 0 分可选中", 0, rawSlots(150)[1].value)
    }
}
