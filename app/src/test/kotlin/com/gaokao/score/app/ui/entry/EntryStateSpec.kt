package com.gaokao.score.app.ui.entry

import androidx.compose.runtime.snapshots.Snapshot
import com.gaokao.score.core.AssignScore
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import java.time.LocalDate

/**
 * 录入状态机的离线校验：按科联动、半条记录、换日期、载入记录、播种规则。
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
        linkageDerive()
        linkagePerSubject()
        completion()
        dateSwitch()
        loadSaved()
        newRecord()
        ranksAndReuse()
        seed()
        persistence()
        observability()
        slots()
        return failures.toList()
    }

    private fun emptyState() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        expectEq("空稿-未完成", false, draft.isComplete())
        expectEq("空稿-无值", false, draft.hasAnyValue())
        expectEq("空稿-缺 6 科", 6, draft.missingCount())
        expectEq("空稿-首缺是语文", 0, draft.firstMissingIndex())
        expectEq("空稿-不落库", null, draft.toSheet())
        expectEq("空稿-默认联动", true, draft.isLinked(Subject.CHEMISTRY))
        expectEq("空稿-默认联动地理", true, draft.isLinked(Subject.GEOGRAPHY))
        expectEq("空稿-未落库", false, draft.persisted)

        // 联动是用户偏好：打开 App 时从设置播种，按科生效
        val pref = EntryDraftState.empty(today, mapOf(Subject.CHEMISTRY to false))
        expectEq("空稿-按科播种联动", false, pref.isLinked(Subject.CHEMISTRY))
        expectEq("空稿-其它科仍联动", true, pref.isLinked(Subject.GEOGRAPHY))
    }

    /** 联动开着时两个轮子互相推导（原来的行为，不能改坏）。 */
    private fun linkageDerive() {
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

    /**
     * 回归：联动按科独立。
     *
     * 用户报的 bug 是"化学关掉联动手改赋分 → 去地理录卷面 → 化学的赋分被冲掉"。
     * 根因是联动曾经是全局开关，且打开任意一科的联动都会把所有再选科目按主动侧重算一遍。
     */
    private fun linkagePerSubject() {
        val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))

        // 化学：关联动，手改赋分
        draft.setLinked(Subject.CHEMISTRY, false)
        draft.setValue(rawKey(Subject.CHEMISTRY), 70)
        expectEq("化学独立-赋分不跟卷面", null, draft.assignedOf(Subject.CHEMISTRY))
        draft.setValue(assignedKey(Subject.CHEMISTRY), 95)
        expectEq("化学独立-手改赋分", 95, draft.assignedOf(Subject.CHEMISTRY))
        expectEq("化学独立-卷面不动", 70, draft.rawOf(Subject.CHEMISTRY))

        // 地理仍联动：录卷面自动带出赋分
        expectEq("地理仍联动", true, draft.isLinked(Subject.GEOGRAPHY))
        draft.setValue(rawKey(Subject.GEOGRAPHY), 60)
        expectEq("地理联动-赋分自动", AssignScore.assign(60), draft.assignedOf(Subject.GEOGRAPHY))

        // 关键回归：在另一个科目录完，化学手改的赋分必须原样保留
        expectEq("切科后化学赋分保留", 95, draft.assignedOf(Subject.CHEMISTRY))
        expectEq("切科后化学卷面保留", 70, draft.rawOf(Subject.CHEMISTRY))
        expectEq("切科后化学仍独立", false, draft.isLinked(Subject.CHEMISTRY))

        // 重新打开化学联动：保留手改值，不立刻重算（用户确认的行为）
        draft.setLinked(Subject.CHEMISTRY, true)
        expectEq("重开联动-保留手改", 95, draft.assignedOf(Subject.CHEMISTRY))
        // 下一次拨化学卷面，才按估算重算另一侧
        draft.setValue(rawKey(Subject.CHEMISTRY), 80)
        expectEq("重开联动-滚动后重算", AssignScore.assign(80), draft.assignedOf(Subject.CHEMISTRY))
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
        expectEq("填满-记录完整", true, sheet?.isComplete)

        // 改分之后还是同一条记录：自动保存按 id 就地更新，不会多出一条
        draft.setValue(rawKey(Subject.MATH), 120)
        expectEq("改分-id 不变", id, draft.toSheet()?.id)
    }

    /**
     * 回归：换日期 = 先收尾旧记录 + 换新记录。
     *
     * 改版前只改 dateIso，自动保存按 id 覆盖，整条记录被"搬到"新日期，
     * 用户没法把今天录的分存到之前的日期上。
     */
    private fun dateSwitch() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        val oldId = draft.id

        // 只填了三科（半条）也要能落库：换日期不能把已填的扔掉
        draft.setValue(rawKey(Subject.CHINESE), 100)
        draft.setValue(rawKey(Subject.MATH), 120)
        draft.setValue(rawKey(Subject.ENGLISH), 110)
        draft.setRank(Subject.CHINESE, 12)
        draft.updateTotalRank(120)
        val partial = draft.toSheet()
        expectEq("半条-可落库", true, partial != null)
        expectEq("半条-未完成", false, draft.isComplete())
        expectEq("半条-只有三科", 3, partial?.scores?.size)
        expectEq("半条-日期是旧日期", today, partial?.date)
        expectEq("半条-id 是旧 id", oldId, partial?.id)

        draft.switchDate("2026-11-10")
        expect("换日期-换新 id", draft.id != oldId) { draft.id }
        expectEq("换日期-新日期", "2026-11-10", draft.dateIso)
        expectEq("换日期-清空值", false, draft.hasAnyValue())
        expectEq("换日期-清空单科排名", null, draft.rankOf(Subject.CHINESE))
        expectEq("换日期-清空总分排名", null, draft.totalRank)
        expectEq("换日期-未落库", false, draft.persisted)
        // 旧稿（已经交给 AppRoot 落库）的日期没被改
        expectEq("换日期-旧稿日期不变", today, partial?.date)

        // 空稿换日期：库里本来没有它，不换 id
        val blank = EntryDraftState.empty(today)
        val blankId = blank.id
        blank.switchDate("2026-11-09")
        expectEq("空稿换日期-id 不变", blankId, blank.id)
        expectEq("空稿换日期-生效", "2026-11-09", blank.dateIso)
        // 同一个日期：什么都不做
        val before = blank.revision
        blank.switchDate("2026-11-09")
        expectEq("同日期-不触发保存", before, blank.revision)
    }

    /** 载入一条已保存的记录继续编辑（历史页点击 / 换到已有记录的日期）。 */
    private fun loadSaved() {
        val today = LocalDate.of(2026, 12, 6)
        val sheet = ScoreSheet(
            id = "saved-1",
            date = LocalDate.of(2026, 11, 10),
            scores = mapOf(
                Subject.CHINESE to SubjectScore(Subject.CHINESE, 103, rank = 12),
                Subject.MATH to SubjectScore(Subject.MATH, 62),
                // 只填了赋分没填卷面的科目（联动关掉时可能出现）
                Subject.CHEMISTRY to SubjectScore(Subject.CHEMISTRY, null, 87),
            ),
            totalRank = 120,
        )
        val draft = EntryDraftState.empty(today)
        draft.loadSheet(sheet)
        expectEq("载入-id", "saved-1", draft.id)
        expectEq("载入-日期", "2026-11-10", draft.dateIso)
        expectEq("载入-卷面", 103, draft.rawOf(Subject.CHINESE))
        expectEq("载入-只有赋分的科目", 87, draft.assignedOf(Subject.CHEMISTRY))
        expectEq("载入-主动方给赋分", FieldKind.ASSIGNED, draft.activeKind(Subject.CHEMISTRY))
        expectEq("载入-未完成", false, draft.isComplete())
        expectEq("载入-已落库", true, draft.persisted)
        // 联动是偏好，不随记录走
        expectEq("载入-联动不变", true, draft.isLinked(Subject.GEOGRAPHY))
        expectEq("载入-单科排名", 12, draft.rankOf(Subject.CHINESE))
        expectEq("载入-总分排名", 120, draft.totalRank)

        // 载入后原样存回去：不能把"只填了赋分"的科目丢掉
        val back = draft.toSheet()
        expectEq("载入-回写赋分", 87, back?.scores?.get(Subject.CHEMISTRY)?.assigned)
        expectEq("载入-回写卷面为空", null, back?.scores?.get(Subject.CHEMISTRY)?.raw)
        expectEq("载入-回写未完成", false, back?.isComplete)
        expectEq("载入-回写单科排名", 12, back?.scoreOf(Subject.CHINESE)?.rank)
        expectEq("载入-回写总分排名", 120, back?.totalRank)
    }

    private fun newRecord() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        val oldId = draft.id
        Subject.ORDER.forEach { draft.setValue(rawKey(it), 88) }
        draft.setRank(Subject.CHINESE, 12)
        draft.updateTotalRank(120)
        draft.setLinked(Subject.CHEMISTRY, false)
        draft.startNew(today.toString())
        expect("新记录-换 id", draft.id != oldId) { draft.id }
        expectEq("新记录-清空", false, draft.hasAnyValue())
        expectEq("新记录-清空单科排名", null, draft.rankOf(Subject.CHINESE))
        expectEq("新记录-清空总分排名", null, draft.totalRank)
        expectEq("新记录-未完成", false, draft.isComplete())
        expectEq("新记录-沿用传入日期", today, LocalDate.parse(draft.dateIso))
        expectEq("新记录-联动保留", false, draft.isLinked(Subject.CHEMISTRY))
        expectEq("新记录-未落库", false, draft.persisted)
        expectEq("新记录-不落库", null, draft.toSheet())

        // "+" 用在同一天考了两次：传当前日期，不能强制回今天
        val older = EntryDraftState.empty(LocalDate.of(2026, 11, 10))
        older.startNew("2026-11-10")
        expectEq("新记录-补旧日期", LocalDate.of(2026, 11, 10), LocalDate.parse(older.dateIso))
    }

    /** 排名与“沿用上次六科”：只复制分数，不复制日期/排名/备注。 */
    private fun ranksAndReuse() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        draft.setValue(rawKey(Subject.CHINESE), 100)
        draft.setRank(Subject.CHINESE, 12)
        draft.setRank(Subject.MATH, 0)
        draft.updateTotalRank(120)
        val sheet = draft.toSheet()
        expectEq("排名-单科写入", 12, sheet?.scoreOf(Subject.CHINESE)?.rank)
        expectEq("排名-0 被忽略", null, draft.rankOf(Subject.MATH))
        expectEq("排名-总分写入", 120, sheet?.totalRank)

        val last = ScoreSheet.of(
            id = "last-complete",
            date = LocalDate.of(2026, 11, 26),
            raws = Subject.ORDER.associateWith { 90 },
            assigned = mapOf(Subject.CHEMISTRY to 91, Subject.GEOGRAPHY to 92),
            note = "上次备注",
            ranks = mapOf(Subject.CHINESE to 12),
            totalRank = 120,
        )
        val fresh = EntryDraftState.empty(today)
        val before = fresh.revision
        fresh.reuseFrom(last)
        expectEq("沿用-完成", true, fresh.isComplete())
        expectEq("沿用-六科卷面", 90, fresh.rawOf(Subject.CHINESE))
        expectEq("沿用-化地赋分", 91, fresh.assignedOf(Subject.CHEMISTRY))
        expectEq("沿用-不复制单科排名", null, fresh.rankOf(Subject.CHINESE))
        expectEq("沿用-不复制总分排名", null, fresh.totalRank)
        expectEq("沿用-不复制日期", today.toString(), fresh.dateIso)
        expectEq("沿用-不复制备注", "", fresh.toSheet()?.note)
        expect("沿用-触发自动保存", fresh.revision > before)
        expectEq("沿用-未落库", false, fresh.persisted)

        // 已有内容时不能覆盖
        val dirty = EntryDraftState.empty(today)
        dirty.setValue(rawKey(Subject.CHINESE), 50)
        dirty.reuseFrom(last)
        expectEq("沿用-不覆盖已有输入", 50, dirty.rawOf(Subject.CHINESE))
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
        expectEq("播种-已落库", true, seeded.persisted)

        // 今天没有记录：保持空白
        val blank = EntryDraftState.empty(today)
        blank.seed(today, null)
        expectEq("播种-无记录仍空白", false, blank.hasAnyValue())
        expectEq("播种-无记录未落库", false, blank.persisted)

        // 稿子里已经有输入：不能被播种覆盖
        val dirty = EntryDraftState.empty(today)
        dirty.setValue(rawKey(Subject.CHINESE), 12)
        dirty.seed(today, existing)
        expectEq("播种-不覆盖用户输入", 12, dirty.rawOf(Subject.CHINESE))

        // 今天只有半条：照样续写它（用户上次没填完）
        val half = ScoreSheet(
            id = "half-1",
            date = today,
            scores = mapOf(Subject.CHINESE to SubjectScore(Subject.CHINESE, 100)),
        )
        val resumed = EntryDraftState.empty(today)
        resumed.seed(today, half)
        expectEq("播种-续写半条", "half-1", resumed.id)
        expectEq("播种-半条未完成", false, resumed.isComplete())
    }

    /**
     * 自动保存的进度必须按 revision 记，而不是一个“存过/没存过”的布尔：
     * 保存期间用户又改了一格时，旧实现会把整条记录标成已保存，最后一格就再也不落库。
     */
    private fun persistence() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        expectEq("持久化-初始不脏", false, draft.dirty)

        draft.setValue(rawKey(Subject.CHINESE), 100)
        expectEq("持久化-改动后脏", true, draft.dirty)
        val rev1 = draft.revision
        draft.markPersisted(draft.id, draft.dateIso, rev1)
        expectEq("持久化-保存后干净", false, draft.dirty)

        // 保存期间又改了一格：保存完成时只能推进到旧 revision，剩余修改仍是脏的
        draft.setValue(rawKey(Subject.CHINESE), 101)
        val rev2 = draft.revision
        draft.markPersisted(draft.id, draft.dateIso, rev2 - 1)
        expectEq("持久化-保存期间再改仍脏", true, draft.dirty)
        draft.markPersisted(draft.id, draft.dateIso, rev2)
        expectEq("持久化-再保存后干净", false, draft.dirty)

        // 清空已落库记录后，删除成功才算干净；id 对不上不能影响当前稿
        draft.setValue(rawKey(Subject.CHINESE), null)
        val rev3 = draft.revision
        draft.markCleared("someone-else", rev3)
        expectEq("持久化-别的 id 不影响本稿", true, draft.dirty)
        val clearedId = draft.id
        draft.markCleared(draft.id, rev3)
        expectEq("持久化-清空后干净", false, draft.dirty)
        expectEq("持久化-清空后未落库", false, draft.persisted)
        expect("持久化-清空后换新 id", draft.id != clearedId)

        // 清空 = 删除整条记录：排名/备注/创建时间不能留给下一条新记录
        val cleared = EntryDraftState.empty(today)
        cleared.setValue(rawKey(Subject.CHINESE), 100)
        cleared.setRank(Subject.CHINESE, 12)
        cleared.updateTotalRank(120)
        val clearedOldId = cleared.id
        cleared.setValue(rawKey(Subject.CHINESE), null)
        cleared.markCleared(clearedOldId, cleared.revision)
        expectEq("持久化-清空单科排名", null, cleared.rankOf(Subject.CHINESE))
        expectEq("持久化-清空总分排名", null, cleared.totalRank)
        expectEq("持久化-清空创建时间", 0L, cleared.createdAt)

        // 创建时间：空稿为 0，第一个值写入后固定，载入旧记录时原样保留
        val fresh = EntryDraftState.empty(today)
        expectEq("创建时间-空稿", 0L, fresh.createdAt)
        fresh.setValue(rawKey(Subject.CHINESE), 90)
        expect("创建时间-首次填分后非 0", fresh.createdAt > 0L)
        val sheet = fresh.toSheet()
        expectEq("创建时间-写入记录", fresh.createdAt, sheet?.createdAt)
        val loaded = EntryDraftState.empty(today)
        loaded.loadSheet(
            ScoreSheet.of(
                id = "old",
                date = today,
                raws = Subject.ORDER.associateWith { 90 },
                createdAt = 123L,
            ),
        )
        expectEq("创建时间-载入保留", 123L, loaded.createdAt)
        expectEq("创建时间-载入后不脏", false, loaded.dirty)

        val beforeRequest = fresh.revision
        fresh.requestSave()
        expectEq("请求保存-递增 revision", beforeRequest + 1, fresh.revision)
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

            // 换日期：id + dateIso + revision 都要进快照
            val dateChanges = write { draft.switchDate("2026-12-07") }
            expectEq("可观察-换日期生效", "2026-12-07", draft.dateIso)
            expect("可观察-换日期进快照", dateChanges > 0) { "changed=<$dateChanges>" }
            expect("可观察-换日期带 revision", dateChanges >= 2) { "changed=<$dateChanges>" }

            // 联动：按科开关 + revision
            val beforeLink = draft.revision
            val linkChanges = write { draft.setLinked(Subject.CHEMISTRY, false) }
            expectEq("可观察-切联动生效", false, draft.isLinked(Subject.CHEMISTRY))
            expect("可观察-切联动进快照", linkChanges > 0) { "changed=<$linkChanges>" }
            // 联动是用户偏好（AppRoot 写设置），不是当前记录的内容变化，不该触发自动保存
            expectEq("可观察-切联动不触发记录保存", beforeLink, draft.revision)

            val before = draft.revision
            write { draft.setValue(rawKey(Subject.CHINESE), 80) }
            expectEq("可观察-revision 递增", before + 1, draft.revision)

            // 新记录：id 换掉、日期跟着传入值（id 也必须是状态，否则将来任何读 id 的地方都会拿到旧值）
            val oldId = draft.id
            val newChanges = write { draft.startNew("2026-12-08") }
            expect("可观察-新记录换 id", draft.id != oldId)
            expectEq("可观察-新记录日期", LocalDate.of(2026, 12, 8), LocalDate.parse(draft.dateIso))
            expect("可观察-新记录带 revision", newChanges >= 2) { "changed=<$newChanges>" }

            // 载入记录：id/日期/值都要进快照
            val loadChanges = write {
                draft.loadSheet(
                    ScoreSheet.of("loaded", LocalDate.of(2026, 11, 1), Subject.ORDER.associateWith { 77 }),
                )
            }
            expectEq("可观察-载入 id", "loaded", draft.id)
            expectEq("可观察-载入日期", "2026-11-01", draft.dateIso)
            expect("可观察-载入进快照", loadChanges > 0) { "changed=<$loadChanges>" }
            expectEq("可观察-载入已落库", true, draft.persisted)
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
