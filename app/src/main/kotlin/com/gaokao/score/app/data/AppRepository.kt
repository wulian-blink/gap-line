package com.gaokao.score.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.io.IOException

/** 全局数据仓库：单文件 JSON 存在 DataStore 里。 */
public class AppRepository private constructor(
    private val context: Context,
) {
    private val store: DataStore<Preferences> = context.gaokaoStore

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    public val data: Flow<AppData> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs -> prefs[KEY]?.let { decode(it) } ?: defaultData() }

    public suspend fun current(): AppData = data.first()

    public suspend fun update(transform: (AppData) -> AppData) {
        store.edit { prefs ->
            val now = prefs[KEY]?.let { decode(it) } ?: defaultData()
            prefs[KEY] = encode(transform(now))
        }
    }

    /** 整体替换（导入恢复用）。 */
    public suspend fun replaceAll(value: AppData) {
        store.edit { prefs -> prefs[KEY] = encode(value) }
    }

    private fun decode(raw: String): AppData? =
        runCatching { json.decodeFromString(AppData.serializer(), raw) }.getOrNull()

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
