package com.gaokao.score.app.ui.entry

import com.gaokao.score.app.data.AppData
import com.gaokao.score.app.data.LineDto
import com.gaokao.score.app.data.SettingsDto
import com.gaokao.score.app.data.SheetDto
import com.gaokao.score.app.data.toDto
import com.gaokao.score.app.data.toDomain
import com.gaokao.score.app.data.toLinked
import com.gaokao.score.app.data.toLinkedDto
import com.gaokao.score.core.SheetOrder
import com.gaokao.score.core.Subject
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeoutOrNull

/** 草稿协调器对底层持久化的最小依赖（生产由 AppRepository 适配器实现，测试用内存假仓库）。 */
internal interface DraftRepository {
    suspend fun current(): AppData
    suspend fun upsertSheet(sheet: SheetDto): AppData
    suspend fun removeSheets(ids: Set<String>): AppData
    /** 通用读-改-写事务（设置 / 分数线等局部更新，不影响草稿 epoch）。 */
    suspend fun updateData(transform: (AppData) -> AppData): AppData
    /** 整份替换（导入 / 重置），推进数据代际。 */
    suspend fun replaceAll(data: AppData): AppData

    suspend fun updateSettings(transform: (SettingsDto) -> SettingsDto): AppData =
        updateData { it.copy(settings = transform(it.settings)) }
}

/**
 * 录入草稿的唯一编排者（单写入 actor）。
 *
 * 修掉的旧结构缺陷：
 * 1. 旧版 `closeDraft()` 是 `scope.launch` 发出去就返回，切日期 / 打开历史记录立刻从内存里的旧 `snapshot.sheets`
 *    把未落库前的旧分数载回来并标为干净 —— 用户刚改的分数在界面里被旧值覆盖。
 *    现在所有切稿动作都是 `suspend`：在同一把 [mutex] 里先 **挂起等待 flush 完成**，再从仓库读最新数据载入。
 * 2. 自动保存写在组合级 `rememberCoroutineScope` 里，旋屏即取消在途写入。现在协程挂在传入的进程级 [scope] 上。
 * 3. 自动保存用 `collectLatest` 取消防抖中的任务：一旦改 id 或 revision 归零，旧保存取消、新保存不发。
 *    现在用 **CONFLATED Channel + withTimeoutOrNull 计时**：计时器重置发生在收信号时，而正在执行的 IO 写库
 *    放在 NonCancellable 里完整跑完并更新 `savedRevision`，从不半途取消事务。
 * 4. 删除先改内存后写库、失败导致草稿凭空消失；或删库后草稿又自动保存把记录“复活”。
 *    现在删除是：先落库删除 → 成功后才清理内存草稿，且后续 autosave 只写 `draft` 当前的新 id。
 */
internal class DraftCoordinator(
    private val draftProvider: () -> EntryDraftState,
    private val repo: DraftRepository,
    private val scope: CoroutineScope,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onDataChanged: () -> Unit = {},
) {
    companion object {
        const val DEFAULT_DEBOUNCE_MS: Long = 600L
    }

    val draft: EntryDraftState
        get() = draftProvider()

    private val mutex = Mutex()
    private var wakeups = Channel<Unit>(Channel.CONFLATED)
    private var autoSaveJob: Job? = null
    private var revisionWatchJob: Job? = null

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages

    private var supervisor: Job = SupervisorJob(scope.coroutineContext[Job])
    private val autoScope: CoroutineScope = CoroutineScope(scope.coroutineContext + supervisor)

    /** 启动自动保存后台循环（幂等）。 */
    fun start() {
        if (autoSaveJob != null) return
        val ch = wakeups
        revisionWatchJob = autoScope.launch {
            draftProvider().saveSignal.collect { ch.trySend(Unit) }
        }
        autoSaveJob = autoScope.launch {
            while (isActive) {
                if (!draft.dirty) {
                    // 不脏时安静挂起，直到下一次修改信号到达（CONFLATED 不积压内存）
                    ch.receive()
                    continue
                }
                // 脏了就进入防抖计时：每次收到新的保存信号重置 600ms 计时；变干净立即退出本轮
                if (!awaitQuietPeriod(ch)) continue
                if (!draft.dirty) continue
                val ok = mutex.withLock { persistCurrentLocked() }
                if (!ok) {
                    _messages.tryEmit("自动保存失败，3 秒后自动重试…")
                    withTimeoutOrNull(3_000L) { ch.receive() }
                }
            }
        }
    }

    /**
     * 防抖等待：有保存信号就重新计时；连续 [debounceMs] 无新信号则返回 true。
     * 只读草稿真实 dirty 状态做判据，**不依赖“信号条数与编辑次数一一对应”**，因此积压信号被 CONFLATED 合并、
     * 或被 `flush()` / 切稿清脏后都不会出现“把最后一条信号吞掉后永久睡死”的问题。
     */
    private suspend fun awaitQuietPeriod(ch: Channel<Unit>): Boolean {
        while (true) {
            val signal = withTimeoutOrNull(debounceMs) { ch.receive() }
            if (signal == null) {
                return draft.dirty
            }
            if (!draft.dirty) return false
        }
    }

    fun stop() {
        autoSaveJob?.cancel()
        revisionWatchJob?.cancel()
        autoSaveJob = null
        revisionWatchJob = null
        supervisor.cancel()
    }

    private suspend fun notify(message: String) {
        _messages.tryEmit(message)
    }

    private fun persistError(prefix: String, e: Throwable): String =
        "$prefix：${e.message ?: "未知错误"}"

    /** 在持有 [mutex] 时执行：把当前草稿落库（有值则 upsert，无值但 persisted 则 delete）。返回是否完成同步。 */
    private suspend fun persistCurrentLocked(): Boolean {
        if (!draft.dirty) return true
        val sheet = draft.toSheet(clock)
        val revisionAtSave = draft.revision
        return try {
            if (sheet != null) {
                val id = sheet.id
                val dateIso = sheet.date.toString()
                // 提交阶段不允许被取消，保证数据落盘后一定更新 savedRevision
                withContext(NonCancellable) {
                    repo.upsertSheet(sheet.toDto())
                }
                draft.markPersisted(id, revisionAtSave)
                onDataChanged()
            } else if (draft.persisted) {
                val id = draft.id
                withContext(NonCancellable) {
                    repo.removeSheets(setOf(id))
                }
                draft.markCleared(id)
                onDataChanged()
            } else {
                return true
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notify(persistError("保存失败", e))
            false
        }
    }

    /** 立即把当前草稿落库（跳过防抖），供导出前 / 离开录入前调用。返回 true 表示落库完成后已无未保存修改。 */
    suspend fun flush(): Boolean = mutex.withLock {
        val ok = persistCurrentLocked()
        ok && !draft.dirty
    }

    /** 数据首次到达或日期跨零点时的对齐。只补一次播种，避免覆盖用户在途输入。 */
    suspend fun syncWithRepository(data: AppData, today: LocalDate) {
        mutex.withLock {
            val sheets = data.sheets.mapNotNull { it.toDomain() }
            if (!draft.seeded) {
                val linked = data.settings.linked.toLinked()
                draft.applyLinkedDefaults(linked)
                draft.seed(today, sheets.filter { it.date == today }.maxWithOrNull(SheetOrder.comparator))
            } else {
                draft.followTodayIfAutoEmpty(today)
            }
        }
    }

    suspend fun onDayChanged(today: LocalDate) {
        mutex.withLock { draft.followTodayIfAutoEmpty(today) }
    }

    /** 换日期：先收尾当前稿（挂起等待落库），再换日期，再从仓库读取该日期最新一条记录载入。 */
    suspend fun changeDate(iso: String, today: LocalDate) {
        mutex.withLock {
            if (draft.dateIso == iso) return@withLock
            val saved = persistCurrentLocked()
            if (!saved && draft.dirty) {
                // 旧稿没存上绝不切走：留在原稿并提示，避免把用户输入留在内存里无人管
                notify("当前修改尚未保存成功，请先重试后再切换日期")
                return@withLock
            }
            draft.switchDate(iso, explicit = true, today = today)
            runCatching { repo.current() }.getOrNull()?.let { fresh ->
                val sheets = fresh.sheets.mapNotNull { it.toDomain() }
                sheets.filter { it.date.toString() == iso }.maxWithOrNull(SheetOrder.comparator)?.let {
                    draft.loadSheet(it)
                }
            }
        }
    }

    /** 「+」新建：先收尾当前稿，再在当前选中的日期开一条新稿。返回是否成功切换。 */
    suspend fun startNewRecord(): Boolean = mutex.withLock {
        if (!persistCurrentLocked() && draft.dirty) {
            notify("当前修改尚未保存成功，未新建记录")
            return false
        }
        val date = draft.dateIso
        val today = draft.localDate() ?: LocalDate.now()
        draft.startNew(date, today)
        true
    }

    /** 从历史打开记录：先收尾当前稿，再**从仓库重新读取该 id 的最新内容**载入（绝不传 UI 旧快照）。 */
    suspend fun openRecord(sheetId: String, today: LocalDate): Boolean = mutex.withLock {
        if (!persistCurrentLocked() && draft.dirty) {
            notify("当前修改尚未保存成功，暂时无法打开其他记录")
            return false
        }
        val fresh = try {
            repo.current()
        } catch (e: Exception) {
            notify(persistError("读取记录失败", e))
            return false
        }
        val target = fresh.sheets.mapNotNull { it.toDomain() }.firstOrNull { it.id == sheetId }
        if (target == null) {
            notify("这条记录已不存在")
            return false
        }
        draft.loadSheet(target)
        true
    }

    /** 批量删除：落库成功后才清理内存里对应的草稿（删失败不丢内存草稿）。 */
    suspend fun deleteRecords(ids: Set<String>, today: LocalDate): Boolean {
        if (ids.isEmpty()) return true
        return mutex.withLock {
            // 若当前草稿不在删除列表里且有未保存修改，先顺手落库，避免用户其它编辑丢在内存里
            if (draft.id !in ids && draft.dirty) {
                persistCurrentLocked()
            }
            try {
                withContext(NonCancellable) { repo.removeSheets(ids) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(persistError("删除失败", e))
                return false
            }
            if (draft.id in ids) draft.detachFromDeleted(today)
            onDataChanged()
            true
        }
    }

    /**
     * 导入 / 重置：整份替换。不 flush 旧草稿（否则会把导入前的东西写进刚导入的数据），
     * 而是在同一把锁里：先写库替换 → 成功后重置草稿并播种今天已有记录。代际由仓库 `replaceAll` 保证。
     */
    suspend fun importData(next: AppData, today: LocalDate): Result<Unit> = mutex.withLock {
        runCatching {
            withContext(NonCancellable) { repo.replaceAll(next) }
        }.fold(
            onSuccess = { stored ->
                draft.applyLinkedDefaults(stored.settings.linked.toLinked())
                draft.startNew(today.toString(), today)
                val imported = stored.sheets.mapNotNull { it.toDomain() }
                    .filter { it.date == today }
                    .maxWithOrNull(SheetOrder.comparator)
                if (imported != null) draft.loadSheet(imported)
                onDataChanged()
                Result.success(Unit)
            },
            onFailure = { e ->
                if (e is CancellationException) throw e
                Result.failure(e)
            },
        )
    }

    /** 修改联动开关（用户偏好）：立即改草稿 UI 并写设置；失败时仅当用户没再改开关才回滚。 */
    suspend fun changeLinked(subject: Subject, value: Boolean): Boolean {
        draft.setLinked(subject, value)
        return try {
            repo.updateSettings { settings ->
                val merged = settings.linked.toLinked() + (subject to value)
                settings.copy(linked = merged.toLinkedDto())
            }
            onDataChanged()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (draft.isLinked(subject) == value) draft.setLinked(subject, !value)
            notify(persistError("保存联动设置失败", e))
            false
        }
    }

    suspend fun updateSettings(transform: (SettingsDto) -> SettingsDto): Boolean = try {
        repo.updateSettings(transform)
        onDataChanged()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        notify(persistError("保存设置失败", e))
        false
    }

    suspend fun updateLines(transform: (List<LineDto>) -> List<LineDto>): Boolean {
        return try {
            repo.updateData { current -> current.copy(lines = transform(current.lines)) }
            onDataChanged()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notify(persistError("保存分数线失败", e))
            false
        }
    }

    /** 沿用上次完整考试的六科：立即复制并落库，返回撤销凭证（不可撤销时为 null）。 */
    suspend fun reuseLast(): ReuseSession? = mutex.withLock {
        if (draft.persisted || draft.hasAnyValue()) return null
        val latest = repo.current().sheets.mapNotNull { it.toDomain() }
            .filter { it.isComplete }
            .maxWithOrNull(SheetOrder.comparator)
            ?: return null
        if (!draft.reuseFrom(latest, clock)) return null
        val ok = persistCurrentLocked()
        if (!ok) return null
        ReuseSession(id = draft.id, revision = draft.revision, dateIso = draft.dateIso)
    }

    data class ReuseSession(val id: String, val revision: Long, val dateIso: String)

    /** 撤销“沿用上次”：只在用户之后没改过草稿时生效；删库成功后才重置草稿。 */
    suspend fun undoReuse(session: ReuseSession, today: LocalDate): Boolean = mutex.withLock {
        if (draft.id != session.id || draft.revision != session.revision) return false
        if (draft.persisted) {
            try {
                withContext(NonCancellable) { repo.removeSheets(setOf(session.id)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(persistError("撤销失败", e))
                return false
            }
        }
        draft.startNew(session.dateIso, today)
        onDataChanged()
        true
    }

    /** 导出前取得最新数据：先把草稿 flush 落库，再读仓库。 */
    suspend fun currentDataForExport(): AppData? = mutex.withLock {
        persistCurrentLocked()
        try {
            repo.current()
        } catch (e: Exception) {
            notify(persistError("读取最新数据失败", e))
            null
        }
    }
}
