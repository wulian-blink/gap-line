package com.gaokao.score.app.ui.entry

import androidx.compose.runtime.snapshots.Snapshot
import com.gaokao.score.app.data.AppData
import com.gaokao.score.app.data.LineDto
import com.gaokao.score.app.data.SheetDto
import com.gaokao.score.app.data.SettingsDto
import com.gaokao.score.app.data.toDto
import com.gaokao.score.app.data.toDomain
import com.gaokao.score.core.DefaultScoreLines
import com.gaokao.score.core.AssignScore
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 录入状态机 + 协调器（DraftCoordinator）的离线校验。
 *
 * 纯 JVM 可跑（Compose Snapshot 和 kotlinx.coroutines 都是 JVM 可用实现）：
 * JUnit 包装见 EntryStateTest，本机走 `tools/check.py --only entry`。
 */
public object EntryStateSpec {

    private val failures = mutableListOf<String>()

    private fun expect(name: String, condition: Boolean, detail: () -> String = { "" }) {
        if (!condition) failures += name + " " + detail()
    }

    private fun expectEq(name: String, expected: Any?, actual: Any?) {
        expect(name, expected == actual) { "expected=<$expected> actual=<$actual>" }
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
        saverRoundTripAndHostileBundle()
        crossMidnightFollow()
        observability()
        slots()
        coordinatorFlows()
        coordinatorConcurrency()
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
        expectEq("空稿-不脏", false, draft.dirty)
        expectEq("空稿-默认联动", true, draft.isLinked(Subject.CHEMISTRY))
        expectEq("空稿-未落库", false, draft.persisted)

        val pref = EntryDraftState.empty(today, mapOf(Subject.CHEMISTRY to false))
        expectEq("空稿-按科播种联动", false, pref.isLinked(Subject.CHEMISTRY))
        expectEq("空稿-其它科仍联动", true, pref.isLinked(Subject.GEOGRAPHY))
    }

    private fun linkageDerive() {
        val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))
        draft.setValue(rawKey(Subject.CHEMISTRY), 70)
        expectEq("联动-赋分跟卷面", 80, draft.assignedOf(Subject.CHEMISTRY))
        draft.activate(Subject.CHEMISTRY, FieldKind.ASSIGNED)
        draft.setValue(assignedKey(Subject.CHEMISTRY), 90)
        expectEq("联动-卷面反推", AssignScore.rawFor(90), draft.rawOf(Subject.CHEMISTRY))
        expectEq("联动-反查回环", true, AssignScore.assign(draft.rawOf(Subject.CHEMISTRY) ?: 0) == 90)
        draft.setValue(assignedKey(Subject.CHEMISTRY), null)
        expectEq("清空-卷面跟着空", null, draft.rawOf(Subject.CHEMISTRY))
    }

    private fun linkagePerSubject() {
        val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))
        draft.setLinked(Subject.CHEMISTRY, false)
        draft.setValue(rawKey(Subject.CHEMISTRY), 70)
        expectEq("化学独立-赋分不跟卷面", null, draft.assignedOf(Subject.CHEMISTRY))
        draft.setValue(assignedKey(Subject.CHEMISTRY), 95)
        expectEq("化学独立-手改赋分", 95, draft.assignedOf(Subject.CHEMISTRY))
        expectEq("化学独立-卷面不动", 70, draft.rawOf(Subject.CHEMISTRY))

        draft.setValue(rawKey(Subject.GEOGRAPHY), 60)
        expectEq("地理联动-赋分自动", AssignScore.assign(60), draft.assignedOf(Subject.GEOGRAPHY))
        expectEq("切科后化学赋分保留", 95, draft.assignedOf(Subject.CHEMISTRY))
        val revBefore = draft.revision
        draft.setLinked(Subject.CHEMISTRY, true)
        expectEq("重开联动-不触发记录revision", revBefore, draft.revision)
        expectEq("重开联动-保留手改", 95, draft.assignedOf(Subject.CHEMISTRY))
        draft.setValue(rawKey(Subject.CHEMISTRY), 80)
        expectEq("重开联动-滚动后重算", AssignScore.assign(80), draft.assignedOf(Subject.CHEMISTRY))
    }

    private fun completion() {
        val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))
        val id = draft.id
        Subject.ORDER.forEach { draft.setValue(rawKey(it), 100) }
        expectEq("填满-完成", true, draft.isComplete())
        expectEq("填满-可落库", true, draft.toSheet() != null)
        draft.setValue(rawKey(Subject.MATH), 120)
        expectEq("改分-id 不变", id, draft.toSheet()?.id)
    }

    private fun dateSwitch() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        val oldId = draft.id
        draft.setValue(rawKey(Subject.CHINESE), 100)
        draft.setValue(rawKey(Subject.MATH), 120)
        draft.setValue(rawKey(Subject.ENGLISH), 110)
        draft.setRank(Subject.CHINESE, 12)
        draft.updateTotalRank(120)
        val partial = draft.toSheet()
        expectEq("半条-只有三科", 3, partial?.scores?.size)
        expectEq("半条-日期是旧日期", today, partial?.date)

        draft.switchDate("2026-11-10", explicit = true, today = today)
        expect("换日期-换新 id", draft.id != oldId)
        expectEq("换日期-新日期", "2026-11-10", draft.dateIso)
        expectEq("换日期-显式日期标记", true, draft.explicitDate)
        expectEq("换日期-清空值", false, draft.hasAnyValue())
        expectEq("换日期-清空单科排名", null, draft.rankOf(Subject.CHINESE))
        expectEq("换日期-清空总分排名", null, draft.totalRank)
        expectEq("换日期-未落库", false, draft.persisted)
        expectEq("换日期-不脏", false, draft.dirty)
        expectEq("半条-旧稿日期不变", today, partial?.date)
    }

    private fun loadSaved() {
        val today = LocalDate.of(2026, 12, 6)
        val sheet = ScoreSheet(
            id = "saved-1",
            date = LocalDate.of(2026, 11, 10),
            scores = mapOf(
                Subject.CHINESE to SubjectScore(Subject.CHINESE, 103, rank = 12),
                Subject.MATH to SubjectScore(Subject.MATH, 62),
                Subject.CHEMISTRY to SubjectScore(Subject.CHEMISTRY, null, 87),
            ),
            totalRank = 120,
            createdAt = 77L,
        )
        val draft = EntryDraftState.empty(today)
        draft.loadSheet(sheet)
        expectEq("载入-id", "saved-1", draft.id)
        expectEq("载入-只有赋分的科目", 87, draft.assignedOf(Subject.CHEMISTRY))
        expectEq("载入-主动方给赋分", FieldKind.ASSIGNED, draft.activeKind(Subject.CHEMISTRY))
        expectEq("载入-未完成", false, draft.isComplete())
        expectEq("载入-已落库", true, draft.persisted)
        expectEq("载入-不脏", false, draft.dirty)
        expectEq("载入-回写单科排名", 12, draft.toSheet()?.scoreOf(Subject.CHINESE)?.rank)
        expectEq("载入-回写创建时间", 77L, draft.toSheet()?.createdAt)
    }

    private fun newRecord() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        val oldId = draft.id
        val oldRev = draft.revision
        Subject.ORDER.forEach { draft.setValue(rawKey(it), 88) }
        draft.setLinked(Subject.CHEMISTRY, false)
        draft.startNew(today.toString(), today)
        expect("新记录-换 id", draft.id != oldId)
        expect("新记录-revision 单调递增不归零", draft.revision > oldRev)
        expectEq("新记录-清空", false, draft.hasAnyValue())
        expectEq("新记录-联动保留", false, draft.isLinked(Subject.CHEMISTRY))
        expectEq("新记录-不脏", false, draft.dirty)
    }

    private fun ranksAndReuse() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        draft.setValue(rawKey(Subject.CHINESE), 100)
        draft.setRank(Subject.CHINESE, 12)
        draft.setRank(Subject.MATH, 12) // 数学没分：不接受排名
        expectEq("排名-没分的科不能单独存排名", null, draft.rankOf(Subject.MATH))
        // 清空语文分数后，语文排名也清掉，不残留孤儿排名
        draft.setValue(rawKey(Subject.CHINESE), null)
        expectEq("排名-清掉分数时同步清排名", null, draft.rankOf(Subject.CHINESE))

        val last = ScoreSheet.of("last", LocalDate.of(2026, 11, 26), Subject.ORDER.associateWith { 90 },
            mapOf(Subject.CHEMISTRY to 91, Subject.GEOGRAPHY to 92),
            note = "上次备注", ranks = mapOf(Subject.CHINESE to 12), totalRank = 120)
        val fresh = EntryDraftState.empty(today)
        expectEq("沿用-成功", true, fresh.reuseFrom(last))
        expectEq("沿用-六科卷面", 90, fresh.rawOf(Subject.CHINESE))
        expectEq("沿用-不复制单科排名", null, fresh.rankOf(Subject.CHINESE))
        expectEq("沿用-不复制备注", "", fresh.toSheet()?.note)
        val dirty = EntryDraftState.empty(today)
        dirty.setValue(rawKey(Subject.CHINESE), 50)
        expectEq("沿用-不覆盖已有输入", false, dirty.reuseFrom(last))
    }

    private fun seed() {
        val today = LocalDate.of(2026, 12, 6)
        val existing = ScoreSheet.of("seed-1", today, Subject.ORDER.associateWith { 90 },
            mapOf(Subject.CHEMISTRY to 85, Subject.GEOGRAPHY to 84))
        val seeded = EntryDraftState.empty(today)
        seeded.seed(today, existing)
        expectEq("播种-沿用 id", "seed-1", seeded.id)
        expectEq("播种-已播种", true, seeded.seeded)
        expectEq("播种-已落库不脏", false, seeded.dirty)

        val dirty = EntryDraftState.empty(today)
        dirty.setValue(rawKey(Subject.CHINESE), 12)
        dirty.seed(today, existing)
        expectEq("播种-不覆盖用户输入", 12, dirty.rawOf(Subject.CHINESE))
    }

    private fun persistence() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        draft.setValue(rawKey(Subject.CHINESE), 100)
        val rev1 = draft.revision
        draft.markPersisted(draft.id, rev1)
        expectEq("持久化-保存后干净", false, draft.dirty)

        draft.setValue(rawKey(Subject.CHINESE), 101)
        draft.markPersisted(draft.id, rev1) // 迟到旧回执不会把新保存的进度推乱
        expectEq("持久化-迟到旧回执不影响新版本dirty", true, draft.dirty)
        draft.markPersisted(draft.id, draft.revision)
        expectEq("持久化-新回执后干净", false, draft.dirty)

        // 未落库稿填了又清空：dirty 必须为 false，绝不卡住
        val blank = EntryDraftState.empty(today)
        blank.setValue(rawKey(Subject.CHINESE), 80)
        blank.setValue(rawKey(Subject.CHINESE), null)
        expectEq("空未落库稿-清空后dirty为false", false, blank.dirty)

        // 清空已落库稿，在删除在途期间又输入新值：markCleared 不得丢掉新值且仍保持 dirty
        val race = EntryDraftState.empty(today)
        race.setValue(rawKey(Subject.CHINESE), 90)
        val clearedTargetId = race.id
        race.markPersisted(clearedTargetId, race.revision)
        race.setValue(rawKey(Subject.CHINESE), null) // 触发删除
        val revBeforeClear = race.revision
        race.setValue(rawKey(Subject.CHINESE), 120) // 删除在途时用户又输了 120
        race.markCleared(clearedTargetId)
        expectEq("删除在途又输入-markCleared保留新分", 120, race.rawOf(Subject.CHINESE))
        expect("删除在途又输入-仍dirty待保存", race.dirty)
        expect("删除在途又输入-revision 继续单调", race.revision > revBeforeClear)
    }

    private fun saverRoundTripAndHostileBundle() {
        val today = LocalDate.of(2026, 12, 6)
        val draft = EntryDraftState.empty(today)
        draft.setValue(rawKey(Subject.CHEMISTRY), 70)
        draft.setValue(rawKey(Subject.CHINESE), 123)
        draft.setRank(Subject.CHINESE, 5)
        draft.setLinked(Subject.CHEMISTRY, false)
        draft.updateTotalRank(88)
        val saved: String? = EntryDraftState.toSavedJson(draft)
        expect("Saver-产出非空字符串", !saved.isNullOrBlank())
        val restored = saved?.let { EntryDraftState.fromSavedJson(it, today) }
        expectEq("Saver-往返卷面", 123, restored?.rawOf(Subject.CHINESE))
        expectEq("Saver-往返赋分", AssignScore.assign(70), restored?.assignedOf(Subject.CHEMISTRY))
        expectEq("Saver-往返单科排名", 5, restored?.rankOf(Subject.CHINESE))
        expectEq("Saver-往返总分排名", 88, restored?.totalRank)
        expectEq("Saver-往返联动", false, restored?.isLinked(Subject.CHEMISTRY))
        expectEq("Saver-往返脏状态保留", draft.dirty, restored?.dirty)

        // 恶意/损坏 Bundle：全都不能产生非法状态，也不能抛异常
        val hostile = listOf(
            "not json",
            "[]",
            "{}",
            """{"v":4,"id":"a","dateIso":"2026-12-06"}""", // 旧版本布局：放弃回退空稿
            """{"v":5,"id":"","dateIso":"bad-date","explicitDate":true,"persisted":true,"seeded":true,"raws":{"CHINESE":999,"MATH":-1},"assigned":{"CHEMISTRY":-5},"active":{},"linked":{},"note":"","ranks":{"CHINESE":-3},"totalRank":-1,"createdAt":-10,"revision":-4,"savedRevision":9999}""",
        )
        hostile.forEachIndexed { idx, raw ->
            val r = runCatching { EntryDraftState.fromSavedJson(raw, today) }
            expect("坏Bundle#$idx 不抛异常", r.isSuccess)
            val d = r.getOrNull()
            if (d != null) {
                expect("坏Bundle#$idx 不产出空id", d.id.isNotBlank())
                expect("坏Bundle#$idx toSheet 不崩", runCatching { d.toSheet() }.isSuccess, { "id=$d" })
                expect("坏Bundle#$idx 越界值被过滤", (d.rawOf(Subject.CHINESE) ?: 0) in 0..150)
                expect("坏Bundle#$idx 赋分合法", (d.assignedOf(Subject.CHEMISTRY) ?: 30) in 0..100)
                expect("坏Bundle#$idx 日期合法", d.localDate() != null)
            }
        }

        // 手搓越界单字段逐个验证不会漏过
        val base = saved!!
        val corruptedRaw = base.replace("\"CHINESE\":123", "\"CHINESE\":8888")
        if (corruptedRaw != base) {
            val r = EntryDraftState.fromSavedJson(corruptedRaw, today)
            expectEq("Saver 越界单科分被丢弃", null, r?.rawOf(Subject.CHINESE))
        }
    }

    private fun crossMidnightFollow() {
        val yesterday = LocalDate.of(2026, 12, 25)
        val today = LocalDate.of(2026, 12, 26)
        // 昨日已初始化过的空稿（seeded=true, dateIso=昨天, explicitDate=false）隔天恢复
        val draft = EntryDraftState.empty(yesterday)
        draft.seed(yesterday, null)
        expectEq("跨天前-空稿不脏", false, draft.dirty)
        expectEq("跨天-自动跟随今天", true, draft.followTodayIfAutoEmpty(today))
        expectEq("跨天后-日期为今天", today.toString(), draft.dateIso)
        draft.setValue(rawKey(Subject.CHINESE), 100)
        expectEq("跨天后-录入落今天", today, draft.toSheet()?.date)

        // 用户手动选过日期的空稿不跟随
        val manual = EntryDraftState.empty(yesterday)
        manual.switchDate("2026-12-20", explicit = true, today = yesterday)
        expectEq("手动选日期-跨天不跟随", false, manual.followTodayIfAutoEmpty(today))
        expectEq("手动选日期-保持所选", "2026-12-20", manual.dateIso)

        // 有值未落库稿跨天不跟随（避免把写了一半的稿挪日期）
        val valued = EntryDraftState.empty(yesterday)
        valued.setValue(rawKey(Subject.CHINESE), 50)
        expectEq("有值稿-跨天不跟随", false, valued.followTodayIfAutoEmpty(today))
    }

    private fun observability() {
        val changed = mutableSetOf<Any>()
        val handle = Snapshot.registerApplyObserver { objects, _ -> changed.addAll(objects) }
        fun write(block: () -> Unit): Int {
            changed.clear()
            Snapshot.withMutableSnapshot(block)
            return changed.size
        }
        try {
            val draft = EntryDraftState.empty(LocalDate.of(2026, 12, 6))
            expect("可观察-改分数进快照", write { draft.setValue(rawKey(Subject.CHINESE), 90) } > 0)
            expect("可观察-换日期进快照", write { draft.switchDate("2026-12-07", true, LocalDate.of(2026, 12, 6)) } >= 2)
            expect("可观察-新记录进快照", write { draft.startNew("2026-12-08", LocalDate.of(2026, 12, 6)) } >= 2)
        } finally {
            handle.dispose()
        }
    }

    private fun slots() {
        expectEq("赋分下限", AssignScore.MIN_ASSIGNED, assignedSlots(100)[1].value)
        expectEq("赋分上限", 100, assignedSlots(100).last().value)
        expectEq("卷面档数", 152, rawSlots(150).size)
        expectEq("未填在最上", null, rawSlots(150).first().value)
        // 越出常规 30..100 的历史值动态补档（不丢旧数据也不在滚轮里显示成 —）
        val extra = assignedSlotsWithCurrent(100, 15)
        expect("旧赋分15动态补档", extra.any { it.value == 15 }, { extra.size.toString() })
        expect("常规赋分列表不加无关节档", assignedSlotsWithCurrent(100, 80).size == assignedSlots(100).size)
    }

    // ---------------- DraftCoordinator 集成测试（内存假仓库 + 真实协程/防抖） ----------------

    private class FakeRepo(initial: AppData) : DraftRepository {
        val mutex = Mutex()
        var state: AppData = initial
        /** 用于精确控制某次写入什么时候放行。 */
        var gateNextWrite: CompletableDeferred<Unit>? = null
        var failNextUpsert: Boolean = false
        var failNextRemove: Boolean = false

        override suspend fun current(): AppData = mutex.withLock { state }

        override suspend fun upsertSheet(sheet: SheetDto): AppData {
            gateNextWrite?.also { gateNextWrite = null }?.await()
            if (failNextUpsert) {
                failNextUpsert = false
                throw IllegalStateException("模拟写入磁盘失败")
            }
            return mutex.withLock {
                val exists = state.sheets.any { it.id == sheet.id }
                state = state.copy(
                    sheets = if (exists) state.sheets.map { if (it.id == sheet.id) sheet else it } else state.sheets + sheet,
                )
                state
            }
        }

        override suspend fun removeSheets(ids: Set<String>): AppData {
            if (failNextRemove) {
                failNextRemove = false
                throw IllegalStateException("模拟删除失败")
            }
            return mutex.withLock {
                state = state.copy(sheets = state.sheets.filterNot { it.id in ids })
                state
            }
        }

        override suspend fun updateData(transform: (AppData) -> AppData): AppData = mutex.withLock {
            state = transform(state)
            state
        }

        override suspend fun replaceAll(data: AppData): AppData = mutex.withLock {
            state = data
            state
        }
    }

    private fun coordFlowsRun() = runBlocking {
        val today = LocalDate.of(2026, 12, 6)
        val yIso = today.minusDays(1).toString()
        val tIso = today.toString()
        val initial = AppData(lines = DefaultScoreLines.ALL.map { it.toDto() })

        // 场景 1：昨天改过语文未等 600ms 防抖 -> 立刻切日期 -> 立刻切回昨天 -> 语文最新值不能丢
        run {
            val repo = FakeRepo(initial)
            val draft = EntryDraftState.empty(today)
            val coordinator = DraftCoordinator({ draft }, repo, this, debounceMs = 120L)
            coordinator.start()
            draft.setValue(rawKey(Subject.CHINESE), 100)
            delay(40)
            // 在防抖未完成时连续切日期：第一次切走落库，第二次切回读到刚落库的 100
            coordinator.changeDate(yIso, today)
            coordinator.changeDate(tIso, today)
            coordinator.flush()
            val stored = repo.current().sheets.firstOrNull { it.date == tIso }?.toDomain()
            expectEq("协调器-切走再切回语文不丢", 100, stored?.scoreOf(Subject.CHINESE)?.raw)
            expectEq("协调器-切回后草稿载入最新值", 100, draft.rawOf(Subject.CHINESE))
            coordinator.stop()
        }

        // 场景 2：旋屏不打断进程级写入（模拟 coordinator scope 与草稿 UI scope 解耦）
        run {
            val repo = FakeRepo(initial)
            val appScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
            val draft = EntryDraftState.empty(today)
            val coordinator = DraftCoordinator({ draft }, repo, appScope, debounceMs = 100L)
            coordinator.start()
            draft.setValue(rawKey(Subject.MATH), 135)
            // 只取消“UI 侧 scope”（这里 coordinator 用的是 appScope，不受影响），验证写入完成
            delay(350)
            expectEq("协调器-自动保存落库", 135, repo.current().sheets.firstOrNull()?.toDomain()?.scoreOf(Subject.MATH)?.raw)
            coordinator.stop()
        }

        // 场景 3：删除失败不丢当前内存草稿；删除成功不“复活”已删记录
        run {
            val repo = FakeRepo(initial)
            val draft = EntryDraftState.empty(today)
            val coordinator = DraftCoordinator({ draft }, repo, this, debounceMs = 50L)
            coordinator.start()
            draft.setValue(rawKey(Subject.ENGLISH), 111)
            coordinator.flush()
            val savedId = draft.id
            repo.failNextRemove = true
            expectEq("协调器-删除失败返回false", false, coordinator.deleteRecords(setOf(savedId), today))
            expect("协调器-删除失败草稿未被清空", draft.hasAnyValue())
            expectEq("协调器-删除成功后返回true", true, coordinator.deleteRecords(setOf(savedId), today))
            expectEq("协调器-删除成功后草稿脱离旧id", false, draft.persisted)
            delay(150)
            expectEq("协调器-已删记录不被自动保存复活", true, repo.current().sheets.none { it.id == savedId })
            coordinator.stop()
        }

        // 场景 4：「+」新建后立即沿用上次六科并撤销；用户中途改过就不撤销
        run {
            val past = ScoreSheet.of("past", today.minusDays(3), Subject.ORDER.associateWith { 95 },
                mapOf(Subject.CHEMISTRY to 90, Subject.GEOGRAPHY to 90)).toDto()
            val repo = FakeRepo(initial.copy(sheets = listOf(past)))
            val draft = EntryDraftState.empty(today)
            val coordinator = DraftCoordinator({ draft }, repo, this, debounceMs = 30L)
            coordinator.start()
            val session = coordinator.reuseLast()
            expect("沿用上次-已返回撤销凭证", session != null)
            expectEq("沿用上次-已立即落库(不等防抖)", 1, repo.current().sheets.count { it.date == today.toString() })
            val undone = session != null && coordinator.undoReuse(session, today)
            expectEq("撤销-成功", true, undone)
            expectEq("撤销-新记录已删", 1, repo.current().sheets.size)
            coordinator.stop()
        }

        // 场景 5：导出前 flush 未落库草稿，导出数据里含刚输入的分数
        run {
            val repo = FakeRepo(initial)
            val draft = EntryDraftState.empty(today)
            val coordinator = DraftCoordinator({ draft }, repo, this, debounceMs = 10_000L) // 故意设很长防抖
            coordinator.start()
            draft.setValue(rawKey(Subject.PHYSICS), 88)
            val exported = coordinator.currentDataForExport()
            val physics = exported?.sheets?.firstOrNull()?.toDomain()?.scoreOf(Subject.PHYSICS)?.raw
            expectEq("导出前flush-刚输入的分已包含", 88, physics)
            coordinator.stop()
        }

        // 场景 5b：autosave 写库失败一次后自动重试能落库；手动 flush 清脏后循环不空转不死锁
        run {
            val repo = FakeRepo(initial)
            val draft = EntryDraftState.empty(today)
            val coordinator = DraftCoordinator({ draft }, repo, this, debounceMs = 40L)
            coordinator.start()
            repo.failNextUpsert = true
            draft.setValue(rawKey(Subject.MATH), 77)
            delay(150)
            // 第一次防抖到点后 upsert 抛异常；触发下一次信号立即再防抖保存
            draft.setValue(rawKey(Subject.MATH), 78)
            val okFlush = coordinator.flush()
            expectEq("写库重试-flush成功", true, okFlush)
            expectEq("写库重试-78已落库", 78, repo.current().sheets.firstOrNull()?.toDomain()?.scoreOf(Subject.MATH)?.raw)
            // 已落库记录再改回空 -> 触发删除同步，库里的空壳被删掉，删完后 dirty 归零干净休眠
            draft.setValue(rawKey(Subject.MATH), null)
            expectEq("已落库记录清空后-需删除同步(dirty=true)", true, draft.dirty)
            expectEq("清空同步成功", true, coordinator.flush())
            expectEq("清空后库中记录已删除", 0, repo.current().sheets.size)
            expectEq("删除完成后-dirty为false", false, draft.dirty)
            coordinator.stop()
        }

        // 场景 6：导入覆盖后，旧草稿不会把旧分数写回导入结果
        run {
            val repo = FakeRepo(initial)
            val draft = EntryDraftState.empty(today)
            val coordinator = DraftCoordinator({ draft }, repo, this, debounceMs = 60L)
            coordinator.start()
            draft.setValue(rawKey(Subject.CHINESE), 55)
            val importedSheet = SheetDto(id = "imported-1", date = tIso,
                scores = listOf(com.gaokao.score.app.data.SubjectScoreDto("CHINESE", raw = 142)), createdAt = 999L)
            val imported = initial.copy(sheets = listOf(importedSheet))
            val ok = coordinator.importData(imported, today)
            expect("导入-返回成功", ok.isSuccess)
            delay(200)
            expectEq("导入-旧草稿不回写覆盖新数据", 142, repo.current().sheets.firstOrNull { it.id == "imported-1" }?.toDomain()?.scoreOf(Subject.CHINESE)?.raw)
            expectEq("导入-草稿切换到导入的今天记录", "imported-1", draft.id)
            coordinator.stop()
        }
    }

    private fun coordinatorFlows() {
        val result = runCatching { coordFlowsRun() }
        expect("协调器-顺序场景不抛异常", result.isSuccess, { result.exceptionOrNull()?.stackTraceToString().orEmpty() })
    }

    private fun coordinatorConcurrencyRun() = runBlocking {
        val today = LocalDate.of(2026, 12, 6)
        val repo = FakeRepo(AppData(lines = DefaultScoreLines.ALL.map { it.toDto() }))
        val draft = EntryDraftState.empty(today)
        // 先放一条今天的旧记录，然后测试“保存被卡住时用户立刻切日期再切回并改别的科”
        val seeded = ScoreSheet.of("sY", today, mapOf(Subject.CHINESE to 100, Subject.MATH to 80),
            mapOf(Subject.CHEMISTRY to 85, Subject.GEOGRAPHY to 85))
        repo.state = AppData(sheets = listOf(seeded.toDto()), lines = DefaultScoreLines.ALL.map { it.toDto() })
        draft.loadSheet(seeded)
        val coordinator = DraftCoordinator({ draft }, repo, this, debounceMs = 20L)
        coordinator.start()

        // 改语文为 130，把这次落库卡在 gate 上
        val gate = CompletableDeferred<Unit>()
        repo.gateNextWrite = gate
        draft.setValue(rawKey(Subject.CHINESE), 130)
        delay(80) // 让 autosave 进入 upsert 并卡在 gate 上
        // 此时发起切日期（suspend，会等当前在途写库完成）
        val switchJob = launch {
            coordinator.changeDate(today.minusDays(1).toString(), today)
            coordinator.changeDate(today.toString(), today)
        }
        delay(40)
        gate.complete(Unit)
        switchJob.join()
        // 用户继续改数学（只改数学一科，全量回写也必须保留语文 130）
        draft.setValue(rawKey(Subject.MATH), 140)
        coordinator.flush()
        val stored = repo.current().sheets.firstOrNull { it.date == today.toString() }?.toDomain()
        expectEq("并发回归-切走切回再改其它科不覆盖刚存的语文", 130, stored?.scoreOf(Subject.CHINESE)?.raw)
        expectEq("并发回归-数学也是最新", 140, stored?.scoreOf(Subject.MATH)?.raw)
        expectEq("并发回归-昨天空稿不落库也没有幽灵记录", 1, repo.current().sheets.size)
        coordinator.stop()
    }

    private fun coordinatorConcurrency() {
        val result = runCatching { coordinatorConcurrencyRun() }
        expect("协调器-并发竞争仿真不抛异常", result.isSuccess, { result.exceptionOrNull()?.stackTraceToString().orEmpty() })
    }
}
