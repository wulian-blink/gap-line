package com.gaokao.score.app.ui.entry

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import com.gaokao.score.core.AssignScore
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 一张卡片里的一个可编辑项：卷面分 / 赋分。 */
internal enum class FieldKind { RAW, ASSIGNED }

/** 字段的唯一键。用它当 map 的 key，读写都发生在最内层，避免整页订阅。 */
internal data class FieldKey(val subject: Subject, val kind: FieldKind)

/**
 * 录入页的草稿（纯状态持有者，不直接碰仓库；所有读写编排由 [DraftCoordinator] 统一完成）。
 *
 * 关键不变量（重构后不再靠调用方小心维护）：
 * - [revision] **单调递增，永不归零**（`startNew` / `loadSheet` / `switchDate` 都只是递增它），
 *   因此 `snapshotFlow` 每次都有新值可发，迟到的旧保存也永远不可能把 `savedRevision` 推得比新版本还高。
 * - [dirty] 的判定见属性注释：空且从未落库的新稿永远不算脏（“填了又清空”不会卡死成永久脏）。
 * - [explicitDate] 标记日期是不是用户显式选的：只有非显式日期的空稿才会在跨零点 / 隔天恢复时自动跟随今天。
 * - [dateIso] 永远是合法 ISO 日期（构造与 restore 都会校验，非法输入回退到给定的 today）。
 * - [Saver] 用带版本号的 JSON 字符串存 Bundle，restore 全量校验字段范围，任何坏 Bundle 都只回退为空稿、绝不闪退。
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
    initialRevision: Long = 1L,
    initialSavedRevision: Long = 1L,
    initialSeeded: Boolean = false,
    initialExplicitDate: Boolean = false,
) {
    var id: String by mutableStateOf(initialId)
        private set

    var dateIso: String by mutableStateOf(initialDateIso)
        private set

    /** 日期是否由用户通过日期选择器明确指定（影响跨零点自动跟随今天）。 */
    var explicitDate: Boolean by mutableStateOf(initialExplicitDate)
        private set

    private val linkedState: SnapshotStateMap<Subject, Boolean> =
        mutableStateMapOf<Subject, Boolean>().apply {
            Subject.ORDER.forEach { put(it, initialLinked[it] ?: true) }
        }

    var revision: Long by mutableLongStateOf(initialRevision)
        private set

    // 显式的“有修改、请安排保存”信号：不依赖主线程帧循环里的 Snapshot.sendApplyNotifications，
    // 这样 App 在后台/息屏不画帧时，进程内 DraftCoordinator 也能立刻收到自动保存信号。
    private val revisionSignals = MutableSharedFlow<Long>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val saveSignal: SharedFlow<Long> = revisionSignals.asSharedFlow()

    private fun bumpRevision() {
        revision += 1L
        revisionSignals.tryEmit(revision)
    }

    var savedRevision: Long by mutableLongStateOf(initialSavedRevision)
        private set

    /**
     * 是否有需要同步到仓库的变化：
     * - 有分数时：`revision != savedRevision`；
     * - 没有分数时：只有 `persisted == true`（库里还有这条、需要删除）才脏。
     */
    val dirty: Boolean
        get() = if (hasAnyValue()) revision != savedRevision else persisted

    /** 是否已做过首次播种（Bundle 恢复过来的草稿不会重复播种覆盖用户输入）。 */
    var seeded: Boolean by mutableStateOf(initialSeeded)
        private set

    var persisted: Boolean by mutableStateOf(initialPersisted)
        private set

    private var note: String by mutableStateOf(initialNote)

    var createdAt: Long by mutableLongStateOf(initialCreatedAt)
        private set

    private val ranks: SnapshotStateMap<Subject, Int?> =
        mutableStateMapOf<Subject, Int?>().apply {
            Subject.ORDER.forEach { put(it, initialRanks[it]) }
        }

    var totalRank: Int? by mutableStateOf(initialTotalRank)
        private set

    // ---------- 读 ----------

    fun rawOf(subject: Subject): Int? = values[FieldKey(subject, FieldKind.RAW)]

    fun assignedOf(subject: Subject): Int? =
        if (subject.hasAssigned) values[FieldKey(subject, FieldKind.ASSIGNED)] else null

    fun rankOf(subject: Subject): Int? = ranks[subject]

    fun activeKind(subject: Subject): FieldKind = active[subject] ?: FieldKind.RAW

    fun isLinked(subject: Subject): Boolean = linkedState[subject] ?: true

    fun linkedSnapshot(): Map<Subject, Boolean> = Subject.ORDER.associateWith { isLinked(it) }

    fun isComplete(): Boolean = Subject.ORDER.all { rawOf(it) != null }

    fun hasAnyValue(): Boolean = Subject.ORDER.any {
        rawOf(it) != null || assignedOf(it) != null
    }

    /** 至少填了一侧的科目数（0..6）。 */
    fun enteredCount(): Int = Subject.ORDER.count {
        rawOf(it) != null || assignedOf(it) != null
    }

    fun missingCount(): Int = Subject.ORDER.count { rawOf(it) == null }

    fun firstMissingIndex(): Int = Subject.ORDER.indexOfFirst { rawOf(it) == null }

    /** 当前草稿日期（dateIso 在边界已保证合法；此处防御性解析失败返回 null 而非悄悄用今天）。 */
    fun localDate(): LocalDate? = runCatching { LocalDate.parse(dateIso) }.getOrNull()

    private val stateLock = Any()

    /**
     * 原子快照读：草稿写入在主线程、自动保存循环在协调器线程读，加同一把 [stateLock]
     * 防止读到「loadSheet 写到一半」的拼接状态（单科值属于新稿、日期还是旧稿）。
     */
    fun toSheet(clock: () -> Long = System::currentTimeMillis): ScoreSheet? = synchronized(stateLock) {
        if (!hasAnyValue()) return null
        val date = localDate() ?: return null
        val scores = Subject.ORDER.mapNotNull { subject ->
            val raw = rawOf(subject)
            val assigned = if (subject.hasAssigned) assignedOf(subject) else null
            if (raw == null && assigned == null) return@mapNotNull null
            SubjectScore(
                subject = subject,
                raw = raw,
                assigned = assigned,
                rank = ranks[subject]?.takeIf { it >= 1 },
            )
        }.associateBy { it.subject }
        return ScoreSheet(
            id = id.ifBlank { UUID.randomUUID().toString() },
            date = date,
            scores = scores,
            note = note,
            totalRank = totalRank?.takeIf { it >= 1 },
            createdAt = createdAt.takeIf { it > 0L } ?: clock(),
        )
    }

    // ---------- 写（内容修改） ----------

    /** 用户把某个滚轮停到某值或用键盘输入。联动开启时同步推导同科另一侧。 */
    fun setValue(key: FieldKey, value: Int?, clock: () -> Long = System::currentTimeMillis) { synchronized(stateLock) {
            val safeValue = sanitizeValue(key, value)
            if (values[key] == safeValue) return
            touchCreatedAt(clock)
            values[key] = safeValue
            if (isLinked(key.subject) && key.subject.hasAssigned) {
                val other = FieldKey(
                    key.subject,
                    if (key.kind == FieldKind.RAW) FieldKind.ASSIGNED else FieldKind.RAW,
                )
                values[other] = derive(key.subject, key.kind)
            }
            clearOrphanRank(key.subject)
            bumpRevision()
        }
}

    fun activate(subject: Subject, kind: FieldKind) {
        if (active[subject] == kind) return
        active[subject] = kind
    }

    /** 联动开关是设置偏好，不触发记录自动保存（revision 不变）。 */
    fun setLinked(subject: Subject, value: Boolean) {
        if (isLinked(subject) == value) return
        linkedState[subject] = value
    }

    fun applyLinkedDefaults(linked: Map<Subject, Boolean>) {
        Subject.ORDER.forEach { subject ->
            linkedState[subject] = linked[subject] ?: true
        }
    }

    /** 单科排名（>=1）；没填分数的科目不接受排名，清除分数时也会一并清掉该科排名。 */
    fun setRank(subject: Subject, value: Int?, clock: () -> Long = System::currentTimeMillis) { synchronized(stateLock) {
            val next = value?.takeIf { it >= 1 }
            if (next != null && rawOf(subject) == null && assignedOf(subject) == null) return
            if (ranks[subject] == next) return
            touchCreatedAt(clock)
            ranks[subject] = next
            bumpRevision()
        }
}

    fun updateTotalRank(value: Int?, clock: () -> Long = System::currentTimeMillis) { synchronized(stateLock) {
            val next = value?.takeIf { it >= 1 }
            if (totalRank == next) return
            touchCreatedAt(clock)
            totalRank = next
            bumpRevision()
        }
}

    // ---------- 写（结构性切换，由 DraftCoordinator 在收尾落库后调用） ----------

    /**
     * 切换日期：给当前稿换一条新 id、清空数值（旧稿由 coordinator 在调用前已经落库）。
     * @param explicit 是否为通过日期选择器手动选择。
     */
    fun switchDate(iso: String, explicit: Boolean, today: LocalDate) { synchronized(stateLock) {
            val validIso = validIsoOrNull(iso) ?: today.toString()
            if (dateIso == validIso && explicitDate == explicit) return
            val needsFresh = hasAnyValue() || persisted
            if (needsFresh) {
                resetFieldsToEmpty(newId = UUID.randomUUID().toString())
            }
            dateIso = validIso
            explicitDate = explicit
            bumpRevision()
            savedRevision = revision
        }
}

    /** 「+」同一天再记一次：换新 id、清空数值，沿用当前日期与 explicitDate。 */
    fun startNew(iso: String, today: LocalDate) { synchronized(stateLock) {
            val validIso = validIsoOrNull(iso) ?: today.toString()
            resetFieldsToEmpty(newId = UUID.randomUUID().toString())
            dateIso = validIso
            persisted = false
            bumpRevision()
            savedRevision = revision
            seeded = true
        }
}

    /** 跨零点 / 隔天恢复时对空稿日期对齐：只有非用户显式日期、且完全无值的稿才跟随。 */
    fun followTodayIfAutoEmpty(today: LocalDate): Boolean { synchronized(stateLock) {
            if (explicitDate || hasAnyValue()) return false
            val iso = today.toString()
            if (dateIso == iso) return false
            dateIso = iso
            bumpRevision()
            savedRevision = revision
            return true
        }
}

    /** 载入一条已确认在仓库里的最新记录。 */
    fun loadSheet(sheet: ScoreSheet) { synchronized(stateLock) {
            id = sheet.id
            dateIso = sheet.date.toString()
            note = sheet.note
            createdAt = sheet.createdAt
            Subject.ORDER.forEach { subject ->
                val score = sheet.scoreOf(subject)
                values[FieldKey(subject, FieldKind.RAW)] = score?.raw?.takeIf { it in 0..subject.fullScore }
                if (subject.hasAssigned) {
                    values[FieldKey(subject, FieldKind.ASSIGNED)] =
                        score?.assigned?.takeIf { it in 0..subject.fullScore }
                } else {
                    values[FieldKey(subject, FieldKind.ASSIGNED)] = null
                }
                active[subject] = if (score?.raw == null && score?.assigned != null) {
                    FieldKind.ASSIGNED
                } else {
                    FieldKind.RAW
                }
                val loadedScore = sheet.scoreOf(subject)
                ranks[subject] = if (loadedScore != null && (loadedScore.raw != null || loadedScore.assigned != null)) {
                    score?.rank?.takeIf { it >= 1 }
                } else {
                    null
                }
            }
            totalRank = sheet.totalRank?.takeIf { it >= 1 }
            persisted = true
            bumpRevision()
            savedRevision = revision
            seeded = true
        }
}

    /** 首次播种：标记已播种；若给了今天的记录且当前为空则载入它，且不标脏。 */
    fun seed(today: LocalDate, sheet: ScoreSheet?) {
        seeded = true
        if (sheet != null && !hasAnyValue()) {
            loadSheet(sheet)
            explicitDate = false
        }
    }

    /** 落库成功回执：只在 id 仍是当前稿时推进保存进度（revision 单调，旧回执不会推高新版本）。 */
    fun markPersisted(sheetId: String, revisionAtSave: Long) { synchronized(stateLock) {
            if (id != sheetId) return
            persisted = true
            if (revisionAtSave > savedRevision) savedRevision = revisionAtSave
        }
}

    /**
     * 删除成功回执（用户把已落库记录清空后删除）：
     * - 若期间用户没有重新输入（仍无值）：清掉排名/备注/创建时间，换成干净的新草稿状态；
     * - 若期间用户又填了新分数：保留这些新分数，标成未落库的新记录（下一轮自动保存会重新写入），
     *   绝不把用户刚输入的分清掉。
     */
    fun markCleared(deletedId: String) { synchronized(stateLock) {
            if (id != deletedId) return
            persisted = false
            if (!hasAnyValue()) {
                resetFieldsToEmpty(newId = UUID.randomUUID().toString())
                bumpRevision()
                savedRevision = revision
            } else {
                id = UUID.randomUUID().toString()
                if (createdAt == 0L) createdAt = System.currentTimeMillis()
                // 确保 dirty 仍为 true，下一轮自动保存把刚输入的新分数写到新 id 下。
                bumpRevision()
            }
        }
}

    /** 外部删除包含当前稿 id 的记录成功后，由 coordinator 调用以脱离已删 id（不写回已删记录）。 */
    fun detachFromDeleted(today: LocalDate) { synchronized(stateLock) {
            resetFieldsToEmpty(newId = UUID.randomUUID().toString())
            dateIso = today.toString()
            explicitDate = false
            persisted = false
            bumpRevision()
            savedRevision = revision
            seeded = true
        }
}

    /** 沿用上次六科：只复制分数，不复制日期/排名/备注/创建时间。 */
    fun reuseFrom(sheet: ScoreSheet, clock: () -> Long = System::currentTimeMillis): Boolean {
        if (!sheet.isComplete || hasAnyValue() || persisted) return false
        createdAt = clock()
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
        bumpRevision()
        return true
    }

    // ---------- 内部工具 ----------

    private fun resetFieldsToEmpty(newId: String) {
        id = newId
        values.keys.forEach { values[it] = null }
        active.keys.forEach { active[it] = FieldKind.RAW }
        ranks.keys.forEach { ranks[it] = null }
        totalRank = null
        note = ""
        createdAt = 0L
        persisted = false
    }

    private fun touchCreatedAt(clock: () -> Long) {
        if (createdAt == 0L) createdAt = clock()
    }

    private fun clearOrphanRank(subject: Subject) {
        if (rawOf(subject) == null && assignedOf(subject) == null) {
            ranks[subject] = null
        }
    }

    private fun sanitizeValue(key: FieldKey, value: Int?): Int? {
        if (value == null) return null
        return when (key.kind) {
            FieldKind.RAW -> value.takeIf { it in 0..key.subject.fullScore }
            FieldKind.ASSIGNED -> if (!key.subject.hasAssigned) null else value.takeIf { it in 0..key.subject.fullScore }
        }
    }

    private fun derive(subject: Subject, from: FieldKind): Int? = when (from) {
        FieldKind.RAW -> rawOf(subject)?.let { AssignScore.assign(it) }
        FieldKind.ASSIGNED -> assignedOf(subject)?.let { AssignScore.rawFor(it) }
    }

    companion object {
        private const val SAVER_VERSION = 5

        private val saverJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        @Serializable
        private data class SavedDraft(
            val v: Int,
            val id: String,
            val dateIso: String,
            val explicitDate: Boolean,
            val persisted: Boolean,
            val seeded: Boolean,
            val raws: Map<String, Int>,
            val assigned: Map<String, Int>,
            val active: Map<String, String>,
            val linked: Map<String, Boolean>,
            val note: String,
            val ranks: Map<String, Int>,
            val totalRank: Int?,
            val createdAt: Long,
            val revision: Long,
            val savedRevision: Long,
        )

        private fun validIsoOrNull(iso: String): String? {
            val parsed = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return null
            return if (parsed.year in 1900..2100) parsed.toString() else null
        }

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
            )
        }

        val Saver: Saver<EntryDraftState, String> = Saver(
            save = { draft -> toSavedJson(draft) },
            restore = { encoded -> fromSavedJson(encoded, LocalDate.now()) ?: empty(LocalDate.now()) },
        )

        internal fun toSavedJson(draft: EntryDraftState): String {
            return runCatching {
                val raws = buildMap {
                    Subject.ORDER.forEach { s -> draft.rawOf(s)?.let { put(s.name, it) } }
                }
                val assigned = buildMap {
                    Subject.ORDER.filter { it.hasAssigned }.forEach { s ->
                        draft.assignedOf(s)?.let { put(s.name, it) }
                    }
                }
                val ranks = buildMap {
                    Subject.ORDER.forEach { s -> draft.rankOf(s)?.let { put(s.name, it) } }
                }
                val saved = SavedDraft(
                    v = SAVER_VERSION,
                    id = draft.id,
                    dateIso = draft.dateIso,
                    explicitDate = draft.explicitDate,
                    persisted = draft.persisted,
                    seeded = draft.seeded,
                    raws = raws,
                    assigned = assigned,
                    active = Subject.ORDER.associate { it.name to draft.activeKind(it).name },
                    linked = draft.linkedSnapshot().entries.associate { (k, v) -> k.name to v },
                    note = draft.note,
                    ranks = ranks,
                    totalRank = draft.totalRank,
                    createdAt = draft.createdAt,
                    revision = draft.revision,
                    savedRevision = draft.savedRevision,
                )
                saverJson.encodeToString(SavedDraft.serializer(), saved)
            }.getOrDefault("{}")
        }

        /** 测试与 Saver 共用的恢复入口（可注入 today 以便测试跨天恢复）。 */
        internal fun fromSavedJson(encoded: String?, today: LocalDate): EntryDraftState? {
            if (encoded.isNullOrBlank()) return null
            val s = runCatching { saverJson.decodeFromString(SavedDraft.serializer(), encoded) }.getOrNull()
                ?: return null
            if (s.v != SAVER_VERSION) return null
            val iso = validIsoOrNull(s.dateIso) ?: today.toString()
            val values = mutableStateMapOf<FieldKey, Int?>()
            val active = mutableStateMapOf<Subject, FieldKind>()
            Subject.ORDER.forEach { subject ->
                val raw = s.raws[subject.name]?.takeIf { it in 0..subject.fullScore }
                val assigned = if (subject.hasAssigned) {
                    s.assigned[subject.name]?.takeIf { it in 0..subject.fullScore }
                } else {
                    null
                }
                values[FieldKey(subject, FieldKind.RAW)] = raw
                if (subject.hasAssigned) values[FieldKey(subject, FieldKind.ASSIGNED)] = assigned
                active[subject] = if (subject.hasAssigned && raw == null && assigned != null) {
                    FieldKind.ASSIGNED
                } else {
                    FieldKind.entries.firstOrNull { it.name == s.active[subject.name] } ?: FieldKind.RAW
                }
            }
            val ranks = Subject.ORDER.associateWith { subject ->
                val hasScore = values[FieldKey(subject, FieldKind.RAW)] != null ||
                    values[FieldKey(subject, FieldKind.ASSIGNED)] != null
                if (hasScore) s.ranks[subject.name]?.takeIf { it >= 1 } else null
            }
            val maxRev = (s.revision.coerceAtLeast(1L)).coerceAtLeast(s.savedRevision)
            val rev = if (maxRev >= 1L) maxRev else 1L
            val savedRev = s.savedRevision.coerceIn(0L, rev)
            val hasAny = Subject.ORDER.any {
                values[FieldKey(it, FieldKind.RAW)] != null || values[FieldKey(it, FieldKind.ASSIGNED)] != null
            }
            val createdAt = if (hasAny) s.createdAt.coerceAtLeast(0L) else 0L
            return EntryDraftState(
                initialId = s.id.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                initialDateIso = iso,
                values = values,
                initialLinked = Subject.ORDER.associateWith { s.linked[it.name] ?: true },
                active = active,
                initialPersisted = s.persisted && hasAny,
                initialNote = s.note,
                initialRanks = ranks,
                initialTotalRank = s.totalRank?.takeIf { it >= 1 },
                initialCreatedAt = createdAt,
                initialRevision = rev,
                initialSavedRevision = savedRev,
                initialSeeded = s.seeded,
                initialExplicitDate = s.explicitDate && validIsoOrNull(s.dateIso) != null,
            )
        }
    }
}
