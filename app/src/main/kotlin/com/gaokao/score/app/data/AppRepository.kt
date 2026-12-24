package com.gaokao.score.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/**
 * 全局数据仓库：单文件 JSON 存在 DataStore 里。
 *
 * 读取失败（JSON 损坏 / 版本比应用新 / IO 错误）会以 [AppDataState.Failed] 暴露给界面，
 * 并且 [update] 会拒绝写入。旧实现在这里直接返回默认数据，下一次自动保存就把原始内容
 * 覆盖成空数据——这是“打开 App 成绩全没了”最隐蔽的一条路径。
 */
public class AppRepository private constructor(
    private val context: Context,
) {
    private val store: DataStore<Preferences> = context.gaokaoStore

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
        // null 字段不写进 JSON：备份更干净，旧版本读新备份时缺字段也能落到默认值。
        explicitNulls = false
    }

    public val state: Flow<AppDataState> = store.data
        .map { prefs -> decodeState(prefs[KEY]) }
        .catch { e ->
            if (e is CancellationException) throw e
            // DataStore 的损坏异常不一定是 IOException（也可能是 CorruptionException）；
            // 只要不是取消，就统一变成“读取失败”，由恢复页处理，绝不假装是空数据。
            emit(AppDataState.Failed("读取本地数据失败：${e.message ?: "未知错误"}"))
        }

    /** 读取当前数据；数据损坏时抛 [DataCorruptionException]，绝不返回默认数据。 */
    public suspend fun current(): AppData = when (val snapshot = state.first()) {
        is AppDataState.Ready -> snapshot.data
        is AppDataState.Failed -> throw DataCorruptionException(snapshot.message)
    }

    public suspend fun update(transform: (AppData) -> AppData) {
        store.edit { prefs ->
            val now = when (val snapshot = decodeState(prefs[KEY])) {
                is AppDataState.Ready -> snapshot.data
                is AppDataState.Failed -> throw DataCorruptionException(snapshot.message)
            }
            prefs[KEY] = encode(transform(now))
        }
    }

    /** 整体替换（导入恢复用）。 */
    public suspend fun replaceAll(value: AppData) {
        val migrated = DataMigrations.migrate(value)
        store.edit { prefs -> prefs[KEY] = encode(migrated) }
    }

    private fun decodeState(raw: String?): AppDataState {
        if (raw == null) return AppDataState.Ready(defaultData())
        return try {
            val decoded = json.decodeFromString(AppData.serializer(), raw)
            if (decoded.schemaVersion > SCHEMA_VERSION) {
                AppDataState.Failed(
                    "本地数据版本（${decoded.schemaVersion}）比当前应用（$SCHEMA_VERSION）新，请先升级应用",
                )
            } else {
                AppDataState.Ready(DataMigrations.migrate(decoded))
            }
        } catch (error: Exception) {
            AppDataState.Failed("本地数据解析失败：${error.message ?: "格式不正确"}")
        }
    }

    private fun encode(value: AppData): String = json.encodeToString(AppData.serializer(), value)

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

private val Context.gaokaoStore: DataStore<Preferences> by preferencesDataStore(name = "gaokao_data")
