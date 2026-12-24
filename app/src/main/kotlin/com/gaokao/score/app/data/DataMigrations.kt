package com.gaokao.score.app.data

/**
 * 数据版本迁移。
 *
 * 迁移只做“确定”的事：补齐新字段的默认值、把 schemaVersion 推到当前值。
 * 不猜测用户意图——例如旧数据里的 examDate 是显式字符串，就不会自动改成“跟随日期”。
 */
public object DataMigrations {

    public fun migrate(data: AppData): AppData {
        require(data.schemaVersion in 0..SCHEMA_VERSION) {
            "数据版本 ${data.schemaVersion} 超出支持范围 0..$SCHEMA_VERSION"
        }
        if (data.schemaVersion == SCHEMA_VERSION) return data
        // v1 -> v2：增加排名字段（可空，默认 null），旧数据无需改写。
        // v2 -> v3：增加 createdAt（默认 0）与可空 examDate（旧值原样保留）。
        return data.copy(schemaVersion = SCHEMA_VERSION)
    }
}
