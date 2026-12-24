package com.gaokao.score.app.ui.entry

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import com.gaokao.score.core.AssignScore
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import java.time.LocalDate
import java.util.UUID

/** 一张卡片里的一个可编辑项：卷面分 / 赋分。 */
internal enum class FieldKind { RAW, ASSIGNED }

/** 字段的唯一键。用它当 map 的 key，读写都发生在最内层，避免整页订阅。 */
internal data class FieldKey(val subject: Subject, val kind: FieldKind)

/**
 * 录入页的草稿。
 *
 * 为什么它是一等公民而不是一堆散状态：取消"保存"按钮之后，草稿本身就承担了
 * "这条记录写没写过、写的是哪一条、还差什么"的全部判断。它：
 * - 持有记录 id：自动保存按 id 就地更新，改分数不会变成多条记录；
 * - 持有日期：换日期时先换 id，旧 id 留给旧日期，新 id 配新日期；
 * - 用 [revision] 当自动保存的防抖信号：任何值/日期变化都 +1，UI 不关心谁改的。
 *
 * 所有读值动作都必须发生在最内层 Composables 里（卡片/轮子），父级只传引用不读值，
 * 这样转一个滚轮的重组范围就锁在一张卡上——这是上一版录入页用 SnapshotStateMap 换来的教训。
 */
internal class EntryDraftState private constructor(
    initialId: String,
    initialDateIso: String,
    val values: SnapshotStateMap<FieldKey, Int?>,
    initialLinked: Map<Subject, Boolean>,
    val active: SnapshotStateMap<Subject, FieldKind>,
    initialPersisted: Boolean,
    initialNote: String,
    initialRanks: Map<Subject, Int?> = emptyMap(),
    initialTotalRank: Int? = null,
    initialCreatedAt: Long = 0L,
    initialRevision: Int = 0,
    initialSavedRevision: Int = 0,
) {
    /**
     * 下面这几个字段必须是**快照状态**（mutableStateOf / mutableIntStateOf），不能写成普通 var。
     *
     * 它们不是"只在内部用的数据"：id 被 Saver 读、dateIso 被录入页左上角的日期按钮直读、
     * revision 被 AppRoot 的 snapshotFlow 旁听、persisted 决定"清空后要不要删库里的空壳"。
     * 写成普通 var 时写入不会产生快照变更，表现是：
     * - 选完日期，左上角「考试日期」纹丝不动（就是那次报的 bug）；
     * - snapshotFlow { draft.revision } 只发射一次初值，自动保存彻底不跑。
     * 回归断言见 EntryStateSpec.observability()。
     */
    var id: String by mutableStateOf(initialId)
        private set

    var dateIso: String by mutableStateOf(initialDateIso)
        private set

    /**
     * 联动开关是**按科**的：[Subject] -> 是否联动。
     *
     * 用 SnapshotStateMap 而不是普通 Map，是因为每张卡头部都有一个联动芯片，
     * 某科切换时只该重组那一张卡。缺省（键不存在）视为联动。
     */
    private val linkedState: SnapshotStateMap<Subject, Boolean> =
        mutableStateMapOf<Subject, Boolean>().apply {
            Subject.ORDER.forEach { put(it, initialLinked[it] ?: true) }
        }

    /** 任何变化都 +1，自动保存按它做 600ms 防抖。 */
    var revision: Int by mutableIntStateOf(initialRevision)
        private set

    /**
     * 上一次成功落库时的 revision。
     *
     * [revision] 只能说明“变过”，不能说明“存过”：一次保存进行中用户又改了一格时，
     * 旧实现的 markPersisted() 会把整条记录标成已保存，最后那格就永远不落库。
     * 用保存时捕获的 revision 记进度，[dirty] 才是真的“还有没存的变化”。
     */
    var savedRevision: Int by mutableIntStateOf(initialSavedRevision)
        private set

    /** 当前草稿是否有尚未成功落库的修改（含从 Bundle 恢复出来的未保存修改）。 */
    val dirty: Boolean get() = revision != savedRevision

    /** 是否已经用持久化数据做过初值播种（从 Bundle 恢复时不能再播种一次，否则覆盖用户输入）。 */
    internal var seeded: Boolean = false

    /**
     * 当前草稿对应的那条记录是否已经在库里。
     *
     * 只在两个地方用得上：seed / loadSheet 之后是 true，startNew 之后是 false；
     * 用户把一条已落库的记录清空时，AppRoot 据此把库里那条空壳删掉，
     * 不然历史里会留一条"待补全 0/6"的空记录。
     */
    var persisted: Boolean by mutableStateOf(initialPersisted)
        private set

    /** 记录备注。App 里没有编辑入口，但导入的备份可能带，载入再保存不能把它抹掉。 */
    private var note: String by mutableStateOf(initialNote)

    /**
     * 这条记录的创建时间（毫秒）。0 表示旧数据没有记录，或新稿还没填第一个值。
     * 同一天多次记录靠它排序；编辑旧记录时不能改成“现在”，否则会把旧记录顶到当天最后。
     */
    var createdAt: Long by mutableStateOf(initialCreatedAt)
        private set

    /** 单科排名（1 起）。没填分数时不会被写进记录。 */
    private val ranks: SnapshotStateMap<Subject, Int?> =
        mutableStateMapOf<Subject, Int?>().apply {
            Subject.ORDER.forEach { put(it, initialRanks[it]) }
        }

    /** 总分排名（1 起）。六科齐全时才展示；未完整时保留在草稿里。 */
    var totalRank: Int? by mutableStateOf(initialTotalRank)
        private set

    // ---------- 读 ----------

    fun rawOf(subject: Subject): Int? = values[FieldKey(subject, FieldKind.RAW)]

    fun assignedOf(subject: Subject): Int? =
        if (subject.hasAssigned) values[FieldKey(subject, FieldKind.ASSIGNED)] else null

    fun rankOf(subject: Subject): Int? = ranks[subject]

    fun activeKind(subject: Subject): FieldKind = active[subject] ?: FieldKind.RAW

    /** 该科是否联动。关掉之后这一科的两个轮子互不影响（灰态也随之消失）。 */
    fun isLinked(subject: Subject): Boolean = linkedState[subject] ?: true

    fun isComplete(): Boolean = Subject.ORDER.all { rawOf(it) != null }

    fun hasAnyValue(): Boolean = values.values.any { it != null }

    /** 至少填了一科的科目数（只填赋分也算）。 */
    fun enteredCount(): Int = Subject.ORDER.count {
        rawOf(it) != null || assignedOf(it) != null
    }

    fun missingCount(): Int = Subject.ORDER.count { rawOf(it) == null }

    /** 第一张缺卷面分的卡片下标（和 [Subject.ORDER] 对齐，卡片顺序就是这个顺序）。 */
    fun firstMissingIndex(): Int = Subject.ORDER.indexOfFirst { rawOf(it) == null }

    /**
     * 有任意值就出一条记录（**半条也存**）。
     *
     * 改版前这里要求六科齐全才返回，于是"填了三科就换日期"等于把三科扔了。
     * 现在半条会照常落库、进历史的"待补全"，但 [ScoreSheet.isComplete] 为 false，
     * 不参与总分/趋势/目标线比较（过滤在 core 的 Stats 和 ScoreService 里）。
     */
    fun toSheet(): ScoreSheet? {
        if (!hasAnyValue()) return null
        val date = runCatching { LocalDate.parse(dateIso) }.getOrElse { LocalDate.now() }
        val scores = Subject.ORDER.mapNotNull { subject ->
            val raw = rawOf(subject)
            val assigned = assignedOf(subject)
            if (raw == null && assigned == null) return@mapNotNull null
            SubjectScore(subject = subject, raw = raw, assigned = assigned, rank = ranks[subject])
        }.associateBy { it.subject }
        return ScoreSheet(
            id = id,
            date = date,
            scores = scores,
            note = note,
            totalRank = totalRank,
            createdAt = createdAt,
        )
    }

    // ---------- 写 ----------

    /**
     * 用户把某个轮子停到了某个值（滚动停稳或键盘输入）。
     * 这一科联动开着且是再选科目时，同一张卡另一个轮子立刻被推到换算值——它会自己滚动过去。
     * 注意只改"另一边"，不改自己：自己就是用户刚拨到的位置。
     *
     * 联动是按科判断的：别的科目开没开联动，和这一科无关，所以永远不会出现
     * "改 A 科把 B 科手改的赋分冲掉"。
     */
    fun setValue(key: FieldKey, value: Int?) {
        if (values[key] == value) return
        if (createdAt == 0L && !persisted) createdAt = System.currentTimeMillis()
        values[key] = value
        if (isLinked(key.subject) && key.subject.hasAssigned) {
            val other = FieldKey(
                key.subject,
                if (key.kind == FieldKind.RAW) FieldKind.ASSIGNED else FieldKind.RAW,
            )
            values[other] = derive(key.subject, key.kind)
        }
        revision++
    }

    /** 手指按下某个轮子：它变成主动方，另一个变灰（只是标记，不动数字）。 */
    fun activate(subject: Subject, kind: FieldKind) {
        if (active[subject] == kind) return
        active[subject] = kind
    }

    /**
     * 联动开关（按科）。开和关都**不动任何数值**。
     *
     * 这是用户明确要求的行为：独立模式下手工改过的赋分，重新打开联动时必须原样保留，
     * 只有他下一次拨某一侧的滚轮时才按估算重算另一侧。改版前是"一开联动就把所有
     * 再选科目按主动侧重算一遍"，那正是"切到另一个科目录分，上个科目手改的赋分被覆盖"的根因。
     */
    fun setLinked(subject: Subject, value: Boolean) {
        if (isLinked(subject) == value) return
        linkedState[subject] = value
        // 联动开关是用户偏好，由 AppRoot 写进设置；它不改变当前这条记录，
        // 所以不触发记录自动保存（否则每切一次开关都会白写一遍 DataStore）。
    }

    /** 单科排名。只接受 >=1 的值；null 表示清除。 */
    fun setRank(subject: Subject, value: Int?) {
        val next = value?.takeIf { it >= 1 }
        if (ranks[subject] == next) return
        ranks[subject] = next
        revision++
    }

    /** 总分排名。只接受 >=1 的值；null 表示清除。 */
    fun updateTotalRank(value: Int?) {
        val next = value?.takeIf { it >= 1 }
        if (totalRank == next) return
        totalRank = next
        revision++
    }

    /** 首次播种前用设置里的联动偏好打底（不触发 revision，避免刚启动就写库）。 */
    fun applyLinkedDefaults(linked: Map<Subject, Boolean>) {
        Subject.ORDER.forEach { subject ->
            linkedState[subject] = linked[subject] ?: true
        }
    }

    /**
     * 换日期。
     *
     * 稿子里已经有值（不管填没填满）就换一条**新记录**：旧 id 留给旧日期，新 id 配新日期。
     * 这是"日期选择器"那个 bug 的正解——改版前只改 dateIso，而自动保存按 id 覆盖，
     * 于是整条记录被搬到新日期上，旧日期什么都没留下。
     * 落库由 AppRoot 负责（它先拿 [toSheet] 存旧 id，再调这里）。
     *
     * 空稿直接改日期：库里本来就没有它，不需要换 id。
     */
    fun switchDate(iso: String) {
        if (dateIso == iso) return
        // 已落库的空记录也要换 id：closeDraft 会把它删掉，新日期上的输入必须是新记录。
        if (hasAnyValue() || persisted) {
            id = UUID.randomUUID().toString()
            values.keys.forEach { key -> values[key] = null }
            active.keys.forEach { subject -> active[subject] = FieldKind.RAW }
            ranks.keys.forEach { subject -> ranks[subject] = null }
            totalRank = null
            persisted = false
            note = ""
            createdAt = 0L
        }
        dateIso = iso
        revision++
        savedRevision = revision
    }

    /**
     * 载入一条已保存的记录继续编辑（历史页点进来、或者换到已有记录的日期）。
     * 联动开关不动：它是用户偏好，不随记录走。
     */
    fun loadSheet(sheet: ScoreSheet) {
        id = sheet.id
        dateIso = sheet.date.toString()
        note = sheet.note
        createdAt = sheet.createdAt
        Subject.ORDER.forEach { subject ->
            val score = sheet.scoreOf(subject)
            values[FieldKey(subject, FieldKind.RAW)] = score?.raw
            if (subject.hasAssigned) {
                values[FieldKey(subject, FieldKind.ASSIGNED)] = score?.assigned
            }
            // 只有赋分没有卷面的科目，主动方给赋分那一侧，免得灰态指错方向
            active[subject] = if (score?.raw == null && score?.assigned != null) {
                FieldKind.ASSIGNED
            } else {
                FieldKind.RAW
            }
            ranks[subject] = score?.rank
        }
        totalRank = sheet.totalRank
        persisted = true
        revision++
        savedRevision = revision
    }

    /** 稿子为空时用持久化数据播种：今天已经有记录就续写它（包括半条），否则留空。 */
    fun seed(today: LocalDate, sheet: ScoreSheet?) {
        seeded = true
        if (sheet == null || hasAnyValue()) return
        loadSheet(sheet)
        revision = 0
        savedRevision = 0
    }

    /**
     * 右上角"+"：同一天再记一次（沿用当前选中的日期，不强制回今天——用户可能正在补
     * 前几天的考试）。联动设置保留，它是偏好不是记录数据。
     */
    fun startNew(iso: String) {
        id = UUID.randomUUID().toString()
        dateIso = iso
        values.keys.forEach { key -> values[key] = null }
        active.keys.forEach { subject -> active[subject] = FieldKind.RAW }
        ranks.keys.forEach { subject -> ranks[subject] = null }
        totalRank = null
        persisted = false
        note = ""
        createdAt = System.currentTimeMillis()
        revision = 0
        savedRevision = 0
        seeded = true
    }

    /**
     * 落库成功后由 AppRoot 调用。
     *
     * 只更新“这次保存对应的 revision”；如果保存期间用户又改了，[dirty] 仍为 true，
     * 自动保存会继续处理更新的那一版。
     */
    fun markPersisted(sheetId: String, sheetDateIso: String, revisionAtSave: Int) {
        if (id != sheetId || dateIso != sheetDateIso) return
        persisted = true
        if (revisionAtSave > savedRevision) savedRevision = revisionAtSave
    }

    /** 记录被删掉（或清空）后由 AppRoot 调用。 */
    fun markCleared(sheetId: String, revisionAtClear: Int) {
        if (id != sheetId) return
        // 旧 id 已经删了，换一个新 id：之后用户再填分数就是一条新记录，
        // 不会用旧 id 把刚删掉的那条“复活”，也避免 AppRoot 的删除墓碑挡住新稿保存。
        id = UUID.randomUUID().toString()
        // 清空的是整条记录，排名/备注/创建时间不能留给下一条新记录。
        ranks.keys.forEach { subject -> ranks[subject] = null }
        totalRank = null
        note = ""
        active.keys.forEach { subject -> active[subject] = FieldKind.RAW }
        createdAt = if (hasAnyValue()) System.currentTimeMillis() else 0L
        persisted = false
        if (revisionAtClear > savedRevision) savedRevision = revisionAtClear
    }

    /**
     * 让自动保存再跑一次。
     *
     * 保存期间草稿如果换了 id（清空后重新填、或删除后重建），在途的那次保存会按
     * requireSameDraft 丢弃；此时新稿若还有未保存修改，需要主动制造一次 revision 变化，
     * 否则 snapshotFlow 不会再次发射，新填的分数就留在内存里了。
     */
    fun requestSave() {
        revision++
    }

    /**
     * 沿用上次六科成绩：只复制分数，不复制日期、备注、排名。
     * 只在空的新稿上调用；复制后 revision 会触发自动保存（AppRoot 负责撤销）。
     */
    fun reuseFrom(sheet: ScoreSheet) {
        if (!sheet.isComplete || hasAnyValue() || persisted) return
        if (createdAt == 0L) createdAt = System.currentTimeMillis()
        Subject.ORDER.forEach { subject ->
            val score = sheet.scoreOf(subject)
            values[FieldKey(subject, FieldKind.RAW)] = score?.raw
            if (subject.hasAssigned) {
                values[FieldKey(subject, FieldKind.ASSIGNED)] = score?.assigned
            }
            ranks[subject] = null
            active[subject] = FieldKind.RAW
        }
        totalRank = null
        note = ""
        revision++
    }

    private fun derive(subject: Subject, from: FieldKind): Int? = when (from) {
        FieldKind.RAW -> rawOf(subject)?.let { AssignScore.assign(it) }
        FieldKind.ASSIGNED -> assignedOf(subject)?.let { AssignScore.rawFor(it) }
    }

    companion object {
        /** Bundle 里的布局版本。改了布局就 +1，旧布局直接放弃（宁可空草稿也不还原错数据）。 */
        private const val SAVER_VERSION = "v4"

        fun empty(today: LocalDate, linked: Map<Subject, Boolean> = emptyMap()): EntryDraftState {
            val values = mutableStateMapOf<FieldKey, Int?>()
            val active = mutableStateMapOf<Subject, FieldKind>()
            Subject.ORDER.forEach { subject ->
                values[FieldKey(subject, FieldKind.RAW)] = null
                if (subject.hasAssigned) values[FieldKey(subject, FieldKind.ASSIGNED)] = null
                active[subject] = FieldKind.RAW
            }
            return EntryDraftState(
                initialId = UUID.randomUUID().toString(),
                initialDateIso = today.toString(),
                values = values,
                initialLinked = linked,
                active = active,
                initialPersisted = false,
                initialNote = "",
                initialRanks = emptyMap(),
                initialTotalRank = null,
            )
        }

        /**
         * Bundle 里只存字符串（一定可序列化），顺序：
         * 版本, id, 日期, 已落库, 已播种, 6 个卷面分, 2 个赋分, 6 个主动方, 6 个联动, 备注,
         * 6 个单科排名, 总分排名, 创建时间, revision, savedRevision。
         * 顺序由 [Subject.ORDER] / [Subject.hasAssigned] 唯一决定，还原一定对得上。
         */
        val Saver: Saver<EntryDraftState, Any> = listSaver(
            save = { draft ->
                buildList {
                    add(SAVER_VERSION)
                    add(draft.id)
                    add(draft.dateIso)
                    add(if (draft.persisted) "1" else "0")
                    add(if (draft.seeded) "1" else "0")
                    Subject.ORDER.forEach { add(draft.rawOf(it)?.toString().orEmpty()) }
                    Subject.ORDER.filter { it.hasAssigned }
                        .forEach { add(draft.assignedOf(it)?.toString().orEmpty()) }
                    Subject.ORDER.forEach { add(draft.activeKind(it).name) }
                    Subject.ORDER.forEach { add(if (draft.isLinked(it)) "1" else "0") }
                    add(draft.note)
                    Subject.ORDER.forEach { add(draft.rankOf(it)?.toString().orEmpty()) }
                    add(draft.totalRank?.toString().orEmpty())
                    add(draft.createdAt.toString())
                    add(draft.revision.toString())
                    add(draft.savedRevision.toString())
                }
            },
            restore = { saved ->
                val values = mutableStateMapOf<FieldKey, Int?>()
                val active = mutableStateMapOf<Subject, FieldKind>()
                val rawCount = Subject.ORDER.size
                val assignedCount = Subject.ORDER.count { it.hasAssigned }
                val base = 5
                val activeBase = base + rawCount + assignedCount
                val linkedBase = activeBase + rawCount
                val noteIndex = linkedBase + rawCount
                val rankBase = noteIndex + 1
                val totalRankIndex = rankBase + rawCount
                val createdAtIndex = totalRankIndex + 1
                val revisionIndex = createdAtIndex + 1
                val savedRevisionIndex = revisionIndex + 1
                fun at(index: Int): String = saved.getOrNull(index) ?: ""
                fun intAt(index: Int): Int? = at(index).takeIf { it.isNotBlank() }?.toIntOrNull()
                fun longAt(index: Int): Long? = at(index).takeIf { it.isNotBlank() }?.toLongOrNull()

                // 版本对不上（例如升级后系统恢复了旧版本留下的 Bundle）：给一份空草稿，
                // 不要按新布局去读旧数据，否则日期/分数会错位。
                if (at(0) != SAVER_VERSION) {
                    return@listSaver empty(LocalDate.now())
                }

                Subject.ORDER.forEachIndexed { index, subject ->
                    values[FieldKey(subject, FieldKind.RAW)] = intAt(base + index)
                }
                Subject.ORDER.filter { it.hasAssigned }.forEachIndexed { index, subject ->
                    values[FieldKey(subject, FieldKind.ASSIGNED)] =
                        intAt(base + rawCount + index)
                }
                Subject.ORDER.forEachIndexed { index, subject ->
                    val name = at(activeBase + index)
                    active[subject] = FieldKind.entries.firstOrNull { it.name == name } ?: FieldKind.RAW
                }
                val linked = Subject.ORDER.associateWith { subject ->
                    at(linkedBase + Subject.ORDER.indexOf(subject)) != "0"
                }
                val ranks = Subject.ORDER.associateWith { subject ->
                    intAt(rankBase + Subject.ORDER.indexOf(subject))
                }
                EntryDraftState(
                    initialId = at(1),
                    initialDateIso = at(2),
                    values = values,
                    initialLinked = linked,
                    active = active,
                    initialPersisted = at(3) == "1",
                    initialNote = at(noteIndex),
                    initialRanks = ranks,
                    initialTotalRank = intAt(totalRankIndex),
                    initialCreatedAt = longAt(createdAtIndex) ?: 0L,
                    initialRevision = intAt(revisionIndex) ?: 0,
                    initialSavedRevision = intAt(savedRevisionIndex) ?: 0,
                ).also { it.seeded = at(4) == "1" }
            },
        )
    }
}
