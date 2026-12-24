package com.gaokao.score.app.data

import com.gaokao.score.core.DefaultScoreLines
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import java.time.LocalDate

/**
 * 数据层离线断言：迁移、导入校验、ScoreService 的排序/日期口径。
 *
 * 与 core/entry 的断言同一套写法（纯 Kotlin + 自己收集失败），
 * JUnit 包装见 DataSpecTest，离线入口见 tools/datacheck。
 */
public object DataSpec {

    private val failures = mutableListOf<String>()

    private fun expect(name: String, condition: Boolean, detail: () -> String = { "" }) {
        if (!condition) failures += name + " " + detail()
    }

    private fun expectEq(name: String, expected: Any?, actual: Any?) {
        expect(name, expected == actual) { "expected=<${expected}> actual=<${actual}>" }
    }

    public fun runAll(): List<String> {
        failures.clear()
        migrations()
        validation()
        serviceOrdering()
        serviceExamDate()
        mapperRoundTrip()
        return failures.toList()
    }

    private fun validData(): AppData = AppData(
        schemaVersion = SCHEMA_VERSION,
        sheets = listOf(
            SheetDto(
                id = "s1",
                date = "2027-03-10",
                scores = Subject.ORDER.map { subject ->
                    SubjectScoreDto(
                        subject = subject.name,
                        raw = 90,
                        assigned = if (subject.hasAssigned) 90 else null,
                    )
                },
                createdAt = 100L,
            ),
        ),
        lines = DefaultScoreLines.ALL.map { it.toDto() },
        settings = SettingsDto(basis = "ASSIGNED", examDate = null),
    )

    private fun migrations() {
        val old = AppData(
            schemaVersion = 2,
            sheets = listOf(SheetDto(id = "old", date = "2027-01-01")),
            settings = SettingsDto(examDate = "2027-06-07"),
        )
        val migrated = DataMigrations.migrate(old)
        expectEq("迁移-版本", SCHEMA_VERSION, migrated.schemaVersion)
        expectEq("迁移-保留显式考试日期", "2027-06-07", migrated.settings.examDate)
        expectEq("迁移-默认创建时间", 0L, migrated.sheets[0].createdAt)
        expectEq("迁移-当前版本不变", migrated, DataMigrations.migrate(migrated))
        expectEq("默认-考试日期自动", null, SettingsDto().examDate)
    }

    private fun validation() {
        expectEq("校验-合法数据", emptyList<String>(), AppDataValidator.validate(validData()))

        val duplicate = validData().copy(sheets = validData().sheets + validData().sheets)
        expect("校验-重复 id", AppDataValidator.validate(duplicate).any { "重复" in it })

        val badScore = validData().copy(
            sheets = listOf(
                SheetDto(
                    id = "bad",
                    date = "2027-03-10",
                    scores = listOf(SubjectScoreDto(subject = Subject.MATH.name, raw = 151)),
                ),
            ),
        )
        expect("校验-分数越界", AppDataValidator.validate(badScore).any { "越界" in it })

        val badAssigned = validData().copy(
            sheets = listOf(
                SheetDto(
                    id = "bad-assigned",
                    date = "2027-03-10",
                    scores = listOf(SubjectScoreDto(subject = Subject.MATH.name, raw = 100, assigned = 90)),
                ),
            ),
        )
        expect("校验-非再选科目赋分", AppDataValidator.validate(badAssigned).any { "不支持赋分" in it })

        val badLine = validData().copy(
            lines = listOf(
                LineDto(
                    id = "bad-line",
                    label = "坏线",
                    total = 600,
                    targets = listOf(TargetDto(subject = Subject.CHINESE.name, raw = 151)),
                ),
            ),
        )
        expect("校验-目标越界", AppDataValidator.validate(badLine).any { "目标越界" in it })

        val badSettings = validData().copy(
            settings = SettingsDto(basis = "WHAT", examDate = "not-a-date", linked = mapOf("NOPE" to true)),
        )
        val settingsErrors = AppDataValidator.validate(badSettings)
        expect("校验-口径无效", settingsErrors.any { "展示口径" in it })
        expect("校验-日期无效", settingsErrors.any { "高考日期" in it })
        expect("校验-未知联动科目", settingsErrors.any { "联动设置" in it })
    }

    private fun serviceOrdering() {
        val date = LocalDate.of(2027, 3, 10)
        val older = ScoreSheet.of(
            id = "older",
            date = date,
            raws = Subject.ORDER.associateWith { 90 },
            assigned = mapOf(Subject.CHEMISTRY to 90, Subject.GEOGRAPHY to 90),
            createdAt = 100L,
        )
        val newer = ScoreSheet.of(
            id = "newer",
            date = date,
            raws = Subject.ORDER.associateWith { 80 },
            assigned = mapOf(Subject.CHEMISTRY to 80, Subject.GEOGRAPHY to 80),
            createdAt = 200L,
        )
        val data = AppData(
            sheets = listOf(newer.toDto(), older.toDto()),
            lines = DefaultScoreLines.ALL.map { it.toDto() },
        )
        val snapshot = ScoreService.build(data, today = LocalDate.of(2027, 3, 10))
        expectEq("服务-同日排序", listOf("older", "newer"), snapshot.sheets.map { it.id })
        expectEq("服务-最新完整", "newer", snapshot.latest?.id)
        expectEq("服务-趋势顺序", listOf(540, 480), snapshot.trend.map { it.total })
        expectEq("服务-涨跌", -60, snapshot.improvement)
        expectEq("服务-连续天数", 1, snapshot.streak)
    }

    private fun serviceExamDate() {
        val data = AppData(
            lines = DefaultScoreLines.ALL.map { it.toDto() },
            settings = SettingsDto(examDate = null),
        )
        expectEq(
            "服务-自动考试日期",
            LocalDate.of(2028, 6, 7),
            ScoreService.build(data, today = LocalDate.of(2027, 6, 8)).examDate,
        )
        expectEq(
            "服务-考试当天",
            LocalDate.of(2027, 6, 7),
            ScoreService.build(data, today = LocalDate.of(2027, 6, 7)).examDate,
        )
        val explicit = data.copy(settings = SettingsDto(examDate = "2027-06-07"))
        expectEq(
            "服务-显式考试日期",
            LocalDate.of(2027, 6, 7),
            ScoreService.build(explicit, today = LocalDate.of(2026, 12, 25)).examDate,
        )
        val invalid = data.copy(settings = SettingsDto(examDate = "bad"))
        expectEq(
            "服务-无效日期退回自动",
            LocalDate.of(2028, 6, 7),
            ScoreService.build(invalid, today = LocalDate.of(2027, 6, 8)).examDate,
        )
    }

    private fun mapperRoundTrip() {
        val sheet = ScoreSheet(
            id = "round",
            date = LocalDate.of(2027, 1, 2),
            scores = mapOf(
                Subject.CHINESE to SubjectScore(Subject.CHINESE, 100, rank = 12),
                Subject.CHEMISTRY to SubjectScore(Subject.CHEMISTRY, raw = 70, assigned = 85),
            ),
            note = "备注",
            totalRank = 120,
            createdAt = 987654321L,
        )
        val back = sheet.toDto().toDomain()
        expectEq("映射-创建时间", 987654321L, back?.createdAt)
        expectEq("映射-总分排名", 120, back?.totalRank)
        expectEq("映射-单科排名", 12, back?.scoreOf(Subject.CHINESE)?.rank)
        expectEq("映射-备注", "备注", back?.note)
        expectEq("映射-只有赋分的科目", 85, back?.scoreOf(Subject.CHEMISTRY)?.assigned)
        expectEq("映射-默认创建时间", 0L, SheetDto(id = "x", date = "2027-01-01").createdAt)
    }
}
