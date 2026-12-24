package com.gaokao.score.app.data

/** 数据仓库对外暴露的读取状态。损坏的数据不会被悄悄当成空数据覆盖。 */
public sealed interface AppDataState {

    /** 正常读取到数据（包括首次启动时的默认数据）。 */
    public data class Ready(public val data: AppData) : AppDataState

    /**
     * 读取失败：JSON 损坏、版本比当前应用新、或 DataStore 读盘失败。
     *
     * 此时 [AppRepository.update] 会拒绝写入，界面应提供“导入备份/重置”的恢复路径，
     * 而不是用默认数据继续跑——那会在下一次自动保存时把原始数据彻底覆盖掉。
     */
    public data class Failed(public val message: String) : AppDataState
}

/** 试图修改一份已经损坏的数据时抛出，避免写入把原始内容覆盖掉。 */
public class DataCorruptionException(message: String) : Exception(message)
