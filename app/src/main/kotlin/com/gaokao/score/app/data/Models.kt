package com.gaokao.score.app.data

import kotlinx.serialization.Serializable

/**
 * 数据版本。改动持久化结构时 +1，导入时按 [DataMigrations] 迁移。
 *
 * - v1：初始（记录 / 分数线 / 设置）。
 * - v2：记录增加单科/总分排名（`rank`、`totalRank`）。
 * - v3：记录增加 `createdAt`（同一天多次记录的排序键）；`settings.examDate` 允许为 null。
 * - v4：新增 `settings.examDateAuto`（显式区分“跟随下一个 6 月 7 日”和“用户指定日期”，
 *       不再靠字符串是否为 null 猜测）；分数线 `targets[].assigned` 上限允许到满分 100。
 *       v1~v3 数据在 [DataMigrations] 里无损升级；旧版 App 导入 v4 备份会被拒绝（设计如此）。
 */
public const val SCHEMA_VERSION: Int = 4

@Serializable
public data class SubjectScoreDto(
    val subject: String,
    /** 卷面分（0..满分），可空：联动关掉时可能只填了赋分。 */
    val raw: Int? = null,
    /** 赋分（仅化学/地理，0..满分；录入层限制 30..100，旧值兼容读取）。 */
    val assigned: Int? = null,
    /** 单科排名（1 起）。 */
    val rank: Int? = null,
)

@Serializable
public data class SheetDto(
    val id: String,
    val date: String,
    val scores: List<SubjectScoreDto> = emptyList(),
    val note: String = "",
    val totalRank: Int? = null,
    /** 创建时间（毫秒）。 */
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
     * 高考日期（ISO-8601）。`examDateAuto = true` 时忽略此字段，自动取下一个 6 月 7 日；
     * `examDateAuto = false` 时使用这里存的显式日期。
     */
    val examDate: String? = null,
    /**
     * 是否自动取“下一个 6 月 7 日”（v4 新增）。
     * 默认 null 表示老数据尚未迁移：v1~v3 里 `examDate == null` 表示自动、非 null 表示显式日期，
     * 由 [DataMigrations] 转成非空的 true/false。代码里新建设置请直接传 true 或 false。
     */
    val examDateAuto: Boolean? = null,
    /** 每科「卷面 ↔ 赋分」联动开关，键是科目名（缺省视为联动）。 */
    val linked: Map<String, Boolean> = emptyMap(),
    /** 是否从系统壁纸取色（Material You，Android 12+）。 */
    val dynamicColor: Boolean = false,
    /** 深色模式下用纯黑背景（OLED）。 */
    val pureBlack: Boolean = false,
) {
    /** 生效的高考日期：自动模式取下一个 6 月 7 日，显式模式取 [examDate]（无效则退回自动）。 */
    public fun resolvedExamDate(today: java.time.LocalDate): java.time.LocalDate {
        val auto = examDateAuto ?: (examDate == null)
        if (auto) return com.gaokao.score.core.ExamCalendar.nextExamDate(today)
        return examDate?.let { raw ->
            runCatching { java.time.LocalDate.parse(raw) }.getOrNull()
        } ?: com.gaokao.score.core.ExamCalendar.nextExamDate(today)
    }
}

/** 全部持久化数据（也是导入导出 zip 中 data.json 的结构）。 */
@Serializable
public data class AppData(
    val schemaVersion: Int = SCHEMA_VERSION,
    val sheets: List<SheetDto> = emptyList(),
    /** 分数线档位列表（迁移后保证非空，至少为内置 15 档）。 */
    val lines: List<LineDto> = emptyList(),
    val settings: SettingsDto = SettingsDto(),
)
