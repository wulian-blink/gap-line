package com.gaokao.score.app.ui.entry

import android.content.Context
import com.gaokao.score.app.data.AppData
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.SheetDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 进程级录入运行时（与 Activity 组合生命周期解耦）。
 *
 * 为什么需要它：自动保存防抖和切稿收尾都是异步 IO。如果它们挂在 Compose 的 `rememberCoroutineScope`
 * 上，用户刚改完分换日期/旋屏的那一两百毫秒 Activity 一销毁，协程连同在途 DataStore 写入一起被取消，
 * 修改就永久丢了。放在进程级 `SupervisorJob` 上，切页、旋屏、后台都不会打断正在执行的落库。
 */
internal class EntryRuntime private constructor(
    private val appContext: Context,
) {
    val repository: AppRepository = AppRepository.get(appContext)
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val repoAdapter = object : DraftRepository {
        override suspend fun current(): AppData = repository.current()
        override suspend fun upsertSheet(sheet: SheetDto): AppData = repository.update { current ->
            val existing = current.sheets.any { it.id == sheet.id }
            current.copy(
                sheets = if (existing) {
                    current.sheets.map { if (it.id == sheet.id) sheet else it }
                } else {
                    current.sheets + sheet
                },
            )
        }
        override suspend fun removeSheets(ids: Set<String>): AppData = repository.update { current ->
            current.copy(sheets = current.sheets.filterNot { it.id in ids })
        }
        override suspend fun updateData(transform: (AppData) -> AppData): AppData =
            repository.update(transform)
        override suspend fun replaceAll(data: AppData): AppData = repository.replaceAll(data)
    }

    @Volatile
    private var draftInstance: EntryDraftState? = null

    /**
     * 进程内唯一的草稿实例：旋屏时组合层即使收到 Bundle 快照，也永远返回这同一个实例，
     * 杜绝「Bundle 还原出的新实例替换掉进程里正带着未保存修改的旧实例」导致的旋屏丢字。
     */
    @Synchronized
    fun obtainDraft(today: java.time.LocalDate = java.time.LocalDate.now(), savedJson: String? = null): EntryDraftState {
        draftInstance?.let { return it }
        val restored = savedJson?.let { EntryDraftState.fromSavedJson(it, today) }
        val created = restored ?: EntryDraftState.empty(today)
        draftInstance = created
        return created
    }

    private val refreshCounter = MutableStateFlow(0L)
    /** 小组件刷新信号流（数据落库/设置/分数线/导入成功后自增）。 */
    val widgetRefreshFlow: StateFlow<Long> = refreshCounter

    val coordinator: DraftCoordinator = DraftCoordinator(
        draftProvider = { obtainDraft() },
        repo = repoAdapter,
        scope = appScope,
        onDataChanged = { refreshCounter.value = refreshCounter.value + 1 },
    )


    companion object {
        @Volatile
        private var instance: EntryRuntime? = null

        fun get(context: Context): EntryRuntime =
            instance ?: synchronized(this) {
                instance ?: EntryRuntime(context.applicationContext).also {
                    it.coordinator.start()
                    instance = it
                }
            }
    }
}
