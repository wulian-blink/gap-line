package com.gaokao.score.app.data

import kotlinx.serialization.Serializable

/**
 * 数据版本。改动结构时 +1，导入时做兼容提示。
 *
 * v3：记录增加 `createdAt`（同一天多次记录的唯一排序键）；
 *     `settings.examDate` 改为可空，空表示“自动取下一个 6 月 7 日”。
 */
public const val SCHEMA_VERSION: Int = 3

@Serializable
public data class SubjectScoreDto(
    val subject: String,
    /** 卷面分。可空：联动关掉时用户可能只填了赋分，这时记录是"半条"。 */
    val raw: Int? = null,
    val assigned: Int? = null,
    /** 单科排名（1 起）。老数据没有这个字段，读出来是 null。 */
    val rank: Int? = null,
)

@Serializable
public data class SheetDto(
    val id: String,
    val date: String,
    val scores: List<SubjectScoreDto> = emptyList(),
    val note: String = "",
    /** 总分排名（1 起）。只在六科完整时展示；老数据缺省为 null。 */
    val totalRank: Int? = null,
    /** 创建时间（毫秒）。v2 及更早的数据没有这个字段，读出为 0；同一天仍按列表顺序稳定排序。 */
    val createdAt: Long = 0L,
)

@Serializable
public data class TargetDto(
    val subject: String,
    val raw: Int? = null,
    val assigned: Int? = null,
)

@Serializable
public data class LineDto(
    val id: String,
    val label: String,
    val total: Int,
    val targets: List<TargetDto> = emptyList(),
)

@Serializable
public data class SettingsDto(
    /** "ASSIGNED" 或 "RAW"。 */
    val basis: String = "ASSIGNED",
    /**
     * 高考日期（ISO-8601）。null = 自动：取今天之后的下一个 6 月 7 日。
     *
     * 旧版本把默认值写死成 "2027-06-07"，所以老数据里这个字段通常是一个显式字符串。
     * 迁移时**不猜测**用户有没有改过它，原样保留；设置页提供“恢复自动”入口。
     */
    val examDate: String? = null,
    /**
     * 每科「卷面 ↔ 赋分」联动开关，键是科目名（见 [com.gaokao.score.core.Subject]）。
     *
     * 缺省 = 联动：老数据里没有这个字段，读出来就当全开，行为跟改版前一致。
     * 只有再选科目（化/地）有意义，其余科目读了也会被忽略。
     */
    val linked: Map<String, Boolean> = emptyMap(),
    /**
     * 是否从系统壁纸取色（Material You，Android 12+）。
     *
     * 默认关闭：这个 App 的识别度有一半来自品牌绿，跟随壁纸会把它冲掉。
     * 想要"整机一个色调"的用户可以在设置里打开。
     */
    val dynamicColor: Boolean = false,
    /** 深色模式下用纯黑背景（OLED 省电，也减少夜间眩光）。 */
    val pureBlack: Boolean = false,
)

/** 全部持久化数据（也是导入导出 zip 中 data.json 的结构）。 */
@Serializable
public data class AppData(
    val schemaVersion: Int = SCHEMA_VERSION,
    val sheets: List<SheetDto> = emptyList(),
    /** 为空表示使用内置默认分数线。 */
    val lines: List<LineDto> = emptyList(),
    val settings: SettingsDto = SettingsDto(),
)
