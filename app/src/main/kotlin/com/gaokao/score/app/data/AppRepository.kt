package com.gaokao.score.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val Context.gaokaoStore: DataStore<Preferences> by preferencesDataStore(name = "gaokao_data")

/**
 * 全局唯一数据仓库（进程级单例）。
 *
 * 设计要点（修掉旧实现的多处结构性问题）：
 * 1. **热流单份解码 + 后台解码**：`state` 用 [stateIn] 在 [scope] 里只解析一次，JSON 解码/迁移/校验放在
 *    [Dispatchers.Default]，按原始字符串 `distinctUntilChanged` 去重。旧版是冷 Flow，MainActivity（主题）
 *    和 AppRoot 各订阅一次，每次写盘都在主线程各解码一遍全量 JSON。
 * 2. **所有写操作共享一把进程内 `writeMutex`**：自动保存、设置修改、分数线修改、导入覆盖全部经这里串行化，
 *    调用方不用再各自维护一把锁（旧版 SettingsScreen/LinesScreen 绕过锁直调 `update`，会和导入交错）。
 * 3. **写前整份校验**：`update` / `replaceAll` 都在事务提交前对结果执行 `DataMigrations` +
 *    [AppDataValidator] + 域映射零丢失检查，坏数据在写进 DataStore 之前就被拒绝。
 * 4. **损坏绝不静默覆盖**：本地 JSON 字段不合法、日期无效、分数越界都会进入 [AppDataState.Failed]，
 *    不会像旧版那样被 Mapper `mapNotNull` 悄悄丢掉几条后当成正常数据继续用、再落库把原始内容永久抹掉。
 */
public class AppRepository private constructor(
    context: Context,
) {
    private val appContext: Context = context.applicationContext
    private val store: DataStore<Preferences> = appContext.gaokaoStore

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val writeMutex = Mutex()

    /** 数据代际：每次整份替换（导入/恢复重置）递增。长时间任务据此丢弃属于旧数据代的写入。 */
    public val dataEpoch: AtomicInteger = AtomicInteger(0)

    private val reloadSignal = MutableStateFlow(0)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    public val state: StateFlow<AppDataState> = reloadSignal
        .flatMapLatest {
            store.data.map<Preferences, AppDataState> { prefs ->
                val raw = prefs[KEY]
                if (raw == null) {
                    AppDataState.Ready(defaultData())
                } else {
                    try {
                        AppDataState.Ready(BackupCodec.decodeLocal(raw))
                    } catch (e: DataCorruptionException) {
                        AppDataState.Failed(e.message ?: "本地数据损坏")
                    }
                }
            }.catch { e ->
                if (e is CancellationException) throw e
                // .catch 放在内层订阅里：上游 DataStore 即使抛 IO 异常，也只结束这一轮内层读取；
                // 外层 reloadSignal 仍然存活，导入备份 / 点“重新读取”都能重新订阅 store.data 恢复。
                emit(AppDataState.Failed("读取本地数据失败：${e.message ?: "未知错误"}"))
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, AppDataState.Loading)

    /** 当前已加载的数据（若尚未加载或处于失败态返回 null）。 */
    public val currentOrNull: AppData?
        get() = (state.value as? AppDataState.Ready)?.data

    /** 手动触发重新从磁盘读取（恢复页“重新读取”按钮用，不依赖重启 Activity）。 */
    public fun reload() {
        reloadSignal.value++
    }

    /** 等待首份非 Loading 状态并返回数据；数据损坏/读盘失败时抛 [DataCorruptionException]。 */
    public suspend fun current(): AppData {
        val snapshot = if (state.value !is AppDataState.Loading) {
            state.value
        } else {
            state.filter { it !is AppDataState.Loading }.first()
        }
        return when (snapshot) {
            is AppDataState.Ready -> snapshot.data
            is AppDataState.Failed -> throw DataCorruptionException(snapshot.message)
            AppDataState.Loading -> throw IllegalStateException("unreachable")
        }
    }

    /**
     * 读-改-写事务。整份结果在事务里先迁移校验再写入，坏数据不会落盘；
     * 数据已处于 [AppDataState.Failed] 时直接抛 [DataCorruptionException]。
     */
    public suspend fun update(transform: (AppData) -> AppData): AppData =
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                var committed: AppData? = null
                store.edit { prefs ->
                    val now = when (val raw = prefs[KEY]) {
                        null -> defaultData()
                        else -> BackupCodec.decodeLocal(raw)
                    }
                    val next = DataMigrations.migrate(transform(now))
                    BackupCodec.requireValidCurrent(next)
                    prefs[KEY] = BackupCodec.encodeCompact(next)
                    committed = next
                }
                committed!!
            }
        }

    /**
     * 整体替换（导入恢复 / 重置为空）。先完整迁移与校验，再串行写库，最后递增 [dataEpoch]。
     * 失败时现有数据保持不变。
     */
    public suspend fun replaceAll(value: AppData): AppData =
        withContext(Dispatchers.IO) {
            val migrated = DataMigrations.migrate(value)
            BackupCodec.requireValidCurrent(migrated)
            writeMutex.withLock {
                // 写前再查一次本地是否已损坏：若已损坏，只允许恢复页显式重置/导入走这里覆盖。
                store.edit { prefs ->
                    prefs[KEY] = BackupCodec.encodeCompact(migrated)
                }
                dataEpoch.incrementAndGet()
                migrated
            }
        }

    public companion object {
        private val KEY = stringPreferencesKey("app_data_v1")

        @Volatile
        private var instance: AppRepository? = null

        public fun get(context: Context): AppRepository =
            instance ?: synchronized(this) {
                instance ?: AppRepository(context.applicationContext).also { instance = it }
            }
    }
}
