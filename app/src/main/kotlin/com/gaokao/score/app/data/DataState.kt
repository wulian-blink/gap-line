package com.gaokao.score.app.data

/** 数据仓库对外暴露的读取状态。损坏的数据不会被悄悄当成空数据覆盖。 */
public sealed interface AppDataState {
    /** 首次从磁盘读取中（尚未有任何结果）。 */
    public data object Loading : AppDataState

    /** 正常读取到数据（包括首次启动时的默认数据）。 */
    public data class Ready(public val data: AppData) : AppDataState

    /**
     * 读取失败：JSON 损坏、字段越界/不一致、版本比当前应用新、或 DataStore 读盘失败。
     *
     * 此时 [AppRepository.update] 会拒绝写入，界面进入恢复页（重新读取 / 导入备份 / 确认重置），
     * 在用户确认前绝不写入任何内容。
     */
    public data class Failed(public val message: String) : AppDataState
}

/** 本地持久化数据损坏（读取失败 / 试图在损坏数据上写入）时抛出。 */
public class DataCorruptionException(message: String) : Exception(message)
