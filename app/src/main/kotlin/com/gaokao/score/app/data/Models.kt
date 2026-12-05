package com.gaokao.score.app.data

import kotlinx.serialization.Serializable

/** 数据版本。改动结构时 +1，导入时做兼容提示。 */
public const val SCHEMA_VERSION: Int = 1

@Serializable
public data class SubjectScoreDto(
    val subject: String,
    val raw: Int,
    val assigned: Int? = null,
)

@Serializable
public data class SheetDto(
    val id: String,
    val date: String,
    val scores: List<SubjectScoreDto> = emptyList(),
    val note: String = "",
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
    /** 高考日期（ISO-8601，默认 6 月 7 日）。 */
    val examDate: String = "2027-06-07",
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
