package com.gaokao.score.app.data

import com.gaokao.score.core.ScoreBasis

/**
 * 数据版本迁移：只做确定的结构性补齐，不猜测用户意图。
 *
 * 支持的输入版本 0..[SCHEMA_VERSION]；更高版本直接拒绝（抛 IllegalArgumentException）。
 * 迁移结果保证 `schemaVersion == SCHEMA_VERSION`，并由调用方再过一次 [AppDataValidator]。
 */
public object DataMigrations {

    public fun migrate(data: AppData): AppData {
        require(data.schemaVersion in 0..SCHEMA_VERSION) {
            "数据版本 ${data.schemaVersion} 超出支持范围 0..$SCHEMA_VERSION"
        }
        var current = data

        // v1 / v2 -> v3：补 createdAt（默认 0，模型默认值已处理）与显式日期字段。
        // 当时 Schema 里 examDate == null 就是“自动下一个 6 月 7 日”。
        if (current.schemaVersion < 3) {
            current = current.copy(
                schemaVersion = 3,
                settings = current.settings.copy(
                    examDateAuto = if (current.settings.examDate == null) true else false,
                ),
            )
        }

        // v3 -> v4：examDateAuto 显式化；历史空 lines（旧定义=用内置默认）展开成真实默认档位，
        // 这样删除最后一条自定义档位后重开 App 不会出现“列表空了又悄悄变回 15 条”。
        if (current.schemaVersion < 4) {
            val legacyAuto = current.settings.examDateAuto ?: (current.settings.examDate == null)
            current = current.copy(
                schemaVersion = 4,
                settings = current.settings.copy(examDateAuto = legacyAuto),
                lines = current.lines.ifEmpty {
                    com.gaokao.score.core.DefaultScoreLines.ALL.map { it.toDto() }
                },
            )
        }

        // 历史字段兼容规范化（与旧版 Mapper 的读取语义一致，避免升级把老用户拦进恢复页）：
        // - rank / totalRank < 1 在旧版 Mapper 里会被当作“没填排名”（null），统一在迁移层归一；
        // - createdAt < 0 在旧版里被 coerce 到 0，同样归一；
        // - line.total == 0 是 v0.5.x 分数线编辑弹窗允许填入的值：保留数值本身（与 ScoreLine 0..750 一致），
        //   不把它判为损坏；只有新版本 UI 的编辑弹窗引导填 1..750。
        val normalizedSheets = current.sheets.map { s ->
            val cleanScores = s.scores.map { sc ->
                if (sc.rank != null && sc.rank < 1) sc.copy(rank = null) else sc
            }
            s.copy(
                scores = cleanScores,
                totalRank = s.totalRank?.takeIf { it >= 1 },
                createdAt = s.createdAt.coerceAtLeast(0L),
            )
        }
        val normalizedLines = current.lines.ifEmpty {
            com.gaokao.score.core.DefaultScoreLines.ALL.map { it.toDto() }
        }
        val normalizedAuto = current.settings.examDateAuto ?: (current.settings.examDate == null)
        return current.copy(
            schemaVersion = SCHEMA_VERSION,
            sheets = normalizedSheets,
            lines = normalizedLines,
            settings = current.settings.copy(examDateAuto = normalizedAuto),
        )
    }

    public fun isSupportedBasis(value: String): Boolean =
        runCatching { ScoreBasis.valueOf(value) }.isSuccess
}
