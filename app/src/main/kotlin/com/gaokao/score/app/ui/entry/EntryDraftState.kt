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
 * - 持有日期：右上角"+"可以强行开一条新记录，此时同一天允许并存两条；
 * - 用 [revision] 当自动保存的防抖信号：任何值/日期变化都 +1，UI 不关心谁改的。
 *
 * 所有读值动作都必须发生在最内层 Composables 里（卡片/轮子），父级只传引用不读值，
 * 这样转一个滚轮的重组范围就锁在一张卡上——这是上一版录入页用 SnapshotStateMap 换来的教训。
 */
internal class EntryDraftState private constructor(
    initialId: String,
    initialDateIso: String,
    val values: SnapshotStateMap<FieldKey, Int?>,
    initialLinked: Boolean,
    val active: SnapshotStateMap<Subject, FieldKind>,
) {
    /**
     * 下面这几个字段必须是**快照状态**（mutableStateOf / mutableIntStateOf），不能写成普通 var。
     *
     * 它们不是"只在内部用的数据"：id 被 Saver 读、dateIso 被录入页左上角的日期按钮直读、
     * linked 被卡片头部的联动芯片读、revision 被 AppRoot 的 snapshotFlow 旁听。
     * 写成普通 var 时写入不会产生快照变更，表现是：
     * - 选完日期，左上角「考试日期」纹丝不动（就是这次报的 bug）；
     * - 联动开关点了没反应，两个滚轮一直灰着；
     * - snapshotFlow { draft.revision } 只发射一次初值，自动保存彻底不跑。
     * 回归断言见 EntryStateSpec.observability()。
     */
    var id: String by mutableStateOf(initialId)
        private set

    var dateIso: String by mutableStateOf(initialDateIso)
        private set

    /**
     * 联动开关：关掉之后两张轮子互不影响（灰态也随之消失）。
     * 这里写成「状态 + 只读属性」而不是 `var linked by mutableStateOf(...)`：
     * 委托属性的私有 setter 会生成 setLinked(Z)，和下面的 setLinked(Boolean) 撞 JVM 签名。
     */
    val linked: Boolean get() = linkedState.value

    private val linkedState = mutableStateOf(initialLinked)

    /** 任何变化都 +1，自动保存按它做 600ms 防抖。 */
    var revision: Int by mutableIntStateOf(0)
        private set

    /** 是否已经用持久化数据做过初值播种（从 Bundle 恢复时不能再播种一次，否则覆盖用户输入）。 */
    internal var seeded: Boolean = false

    // ---------- 读 ----------

    fun rawOf(subject: Subject): Int? = values[FieldKey(subject, FieldKind.RAW)]

    fun assignedOf(subject: Subject): Int? =
        if (subject.hasAssigned) values[FieldKey(subject, FieldKind.ASSIGNED)] else null

    fun activeKind(subject: Subject): FieldKind = active[subject] ?: FieldKind.RAW

    fun isComplete(): Boolean = Subject.ORDER.all { rawOf(it) != null }

    fun hasAnyValue(): Boolean = values.values.any { it != null }

    fun missingCount(): Int = Subject.ORDER.count { rawOf(it) == null }

    /** 第一张缺卷面分的卡片下标（和 [Subject.ORDER] 对齐，卡片顺序就是这个顺序）。 */
    fun firstMissingIndex(): Int = Subject.ORDER.indexOfFirst { rawOf(it) == null }

    /** 六科齐全才是一条合法记录；不齐返回 null（自动保存据此"不落库"）。 */
    fun toSheet(): ScoreSheet? {
        if (!isComplete()) return null
        val date = runCatching { LocalDate.parse(dateIso) }.getOrElse { LocalDate.now() }
        val scores = Subject.ORDER.associateWith { subject ->
            SubjectScore(
                subject = subject,
                raw = rawOf(subject) ?: 0,
                assigned = assignedOf(subject),
            )
        }
        return ScoreSheet(id = id, date = date, scores = scores, note = "")
    }

    // ---------- 写 ----------

    /**
     * 用户把某个轮子停到了某个值（滚动停稳或键盘输入）。
     * 联动开着且这是再选科目时，同一张卡另一个轮子立刻被推到换算值——它会自己滚动过去。
     * 注意只改"另一边"，不改自己：自己就是用户刚拨到的位置。
     */
    fun setValue(key: FieldKey, value: Int?) {
        if (values[key] == value) return
        values[key] = value
        if (linked && key.subject.hasAssigned) {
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

    /** 联动开关。打开的一瞬间以当前主动轮为准把另一边对齐，避免"开了但两个数对不上"。 */
    fun setLinked(value: Boolean) {
        if (linked == value) return
        linkedState.value = value
        if (value) {
            Subject.ORDER.filter { it.hasAssigned }.forEach { subject ->
                val from = activeKind(subject)
                val other = FieldKey(
                    subject,
                    if (from == FieldKind.RAW) FieldKind.ASSIGNED else FieldKind.RAW,
                )
                val next = derive(subject, from)
                if (values[other] != next) values[other] = next
            }
        }
        revision++
    }

    fun setDate(iso: String) {
        if (dateIso == iso) return
        dateIso = iso
        revision++
    }

    /** 稿子为空时用持久化数据播种：今天已经有记录就续写它，否则留空。 */
    fun seed(today: LocalDate, sheet: ScoreSheet?) {
        seeded = true
        if (sheet == null || hasAnyValue()) return
        id = sheet.id
        dateIso = sheet.date.toString()
        Subject.ORDER.forEach { subject ->
            val score = sheet.scoreOf(subject)
            values[FieldKey(subject, FieldKind.RAW)] = score?.raw
            if (subject.hasAssigned) {
                values[FieldKey(subject, FieldKind.ASSIGNED)] = score?.assigned
            }
            active[subject] = FieldKind.RAW
        }
        revision = 0
    }

    /** 右上角"+"：强行开一条新记录（同一天也允许并存两条）。联动开关保留。 */
    fun startNew(today: LocalDate) {
        id = UUID.randomUUID().toString()
        dateIso = today.toString()
        values.keys.forEach { key -> values[key] = null }
        active.keys.forEach { subject -> active[subject] = FieldKind.RAW }
        revision = 0
        seeded = true
    }

    private fun derive(subject: Subject, from: FieldKind): Int? = when (from) {
        FieldKind.RAW -> rawOf(subject)?.let { AssignScore.assign(it) }
        FieldKind.ASSIGNED -> assignedOf(subject)?.let { AssignScore.rawFor(it) }
    }

    companion object {
        fun empty(today: LocalDate): EntryDraftState {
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
                initialLinked = true,
                active = active,
            )
        }

        /**
         * Bundle 里只存字符串（一定可序列化）：
         * id, 日期, 联动, 已播种, 6 个卷面分, 2 个赋分, 6 个主动方。
         * 顺序由 [Subject.ORDER] / [Subject.hasAssigned] 唯一决定，还原一定对得上。
         */
        val Saver: Saver<EntryDraftState, Any> = listSaver(
            save = { draft ->
                buildList {
                    add(draft.id)
                    add(draft.dateIso)
                    add(if (draft.linked) "1" else "0")
                    add(if (draft.seeded) "1" else "0")
                    Subject.ORDER.forEach { add(draft.rawOf(it)?.toString().orEmpty()) }
                    Subject.ORDER.filter { it.hasAssigned }
                        .forEach { add(draft.assignedOf(it)?.toString().orEmpty()) }
                    Subject.ORDER.forEach { add(draft.activeKind(it).name) }
                }
            },
            restore = { saved ->
                val values = mutableStateMapOf<FieldKey, Int?>()
                val active = mutableStateMapOf<Subject, FieldKind>()
                val rawCount = Subject.ORDER.size
                fun at(index: Int): String = saved.getOrNull(index) as? String ?: ""
                fun intAt(index: Int): Int? = at(index).takeIf { it.isNotBlank() }?.toIntOrNull()
                Subject.ORDER.forEachIndexed { index, subject ->
                    values[FieldKey(subject, FieldKind.RAW)] = intAt(4 + index)
                }
                Subject.ORDER.filter { it.hasAssigned }.forEachIndexed { index, subject ->
                    values[FieldKey(subject, FieldKind.ASSIGNED)] = intAt(4 + rawCount + index)
                }
                Subject.ORDER.forEachIndexed { index, subject ->
                    val name = at(4 + rawCount + 2 + index)
                    active[subject] = FieldKind.entries.firstOrNull { it.name == name } ?: FieldKind.RAW
                }
                EntryDraftState(
                    initialId = saved[0],
                    initialDateIso = saved[1],
                    values = values,
                    initialLinked = saved[2] == "1",
                    active = active,
                ).also { it.seeded = saved[3] == "1" }
            },
        )
    }
}
