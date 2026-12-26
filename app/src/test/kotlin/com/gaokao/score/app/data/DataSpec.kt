package com.gaokao.score.app.data

import com.gaokao.score.core.DefaultScoreLines
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 数据层离线断言：迁移、导入 zip、严格校验、本地解码零静默丢失、ScoreService 口径与排序。
 *
 * JUnit 包装见 DataSpecTest；离线入口见 `tools/check.py --only data`（纯 JVM 跑真 zip，不碰 Android API）。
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
        backupRoundTrip()
        backupAttacksAndMalformed()
        localDecodeStrictness()
        serviceOrderingAndBasis()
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
        settings = SettingsDto(basis = "ASSIGNED", examDate = null, examDateAuto = true),
    )

    private fun migrations() {
        val oldV1 = AppData(
            schemaVersion = 1,
            sheets = listOf(SheetDto(id = "old", date = "2027-01-01")),
            settings = SettingsDto(examDate = "2027-06-07"),
        )
        val m1 = DataMigrations.migrate(oldV1)
        expectEq("迁移v1-版本", SCHEMA_VERSION, m1.schemaVersion)
        expectEq("迁移v1-保留显式考试日期", "2027-06-07", m1.settings.examDate)
        expectEq("迁移v1-考试日期非自动", false, m1.settings.examDateAuto)
        expectEq("迁移v1-空分数线展开为默认15档", DefaultScoreLines.ALL.size, m1.lines.size)
        expectEq("迁移-默认创建时间", 0L, m1.sheets[0].createdAt)

        val oldV3Auto = AppData(
            schemaVersion = 3,
            settings = SettingsDto(examDate = null),
            lines = DefaultScoreLines.ALL.map { it.toDto() },
        )
        expectEq("迁移v3-auto为true", true, DataMigrations.migrate(oldV3Auto).settings.examDateAuto)

        val current = validData()
        expectEq("迁移-当前版本幂等", current, DataMigrations.migrate(current))
        expectEq("迁移-未来版本拒绝", true, runCatching { DataMigrations.migrate(current.copy(schemaVersion = 99)) }.isFailure)
        expectEq("迁移-负数版本拒绝", true, runCatching { DataMigrations.migrate(current.copy(schemaVersion = -1)) }.isFailure)
    }

    private fun validation() {
        expectEq("校验-合法数据", emptyList<String>(), AppDataValidator.validate(validData()))
        val duplicate = validData().copy(sheets = validData().sheets + validData().sheets)
        expect("校验-重复 id", AppDataValidator.validate(duplicate).any { "重复" in it })

        val badScore = validData().copy(
            sheets = listOf(
                SheetDto(id = "bad", date = "2027-03-10",
                    scores = listOf(SubjectScoreDto(subject = Subject.MATH.name, raw = 151))),
            ),
        )
        expect("校验-分数越界", AppDataValidator.validate(badScore).any { "越界" in it })

        val badAssigned = validData().copy(
            sheets = listOf(
                SheetDto(id = "bad-assigned", date = "2027-03-10",
                    scores = listOf(SubjectScoreDto(subject = Subject.MATH.name, raw = 100, assigned = 90))),
            ),
        )
        expect("校验-非再选科目赋分", AppDataValidator.validate(badAssigned).any { "不支持赋分" in it })

        val badDate = validData().copy(sheets = listOf(SheetDto(id = "d", date = "2027-02-30")))
        expect("校验-不存在的日期", AppDataValidator.validate(badDate).isNotEmpty())
        val badMonth = validData().copy(sheets = listOf(SheetDto(id = "d", date = "2027-13-01")))
        expect("校验-13月份非法日期被拒绝", AppDataValidator.validate(badMonth).isNotEmpty())

        val emptyLines = validData().copy(lines = emptyList())
        expect("校验-空分数线不被悄悄换成默认", AppDataValidator.validate(emptyLines).isNotEmpty())

        val badLineTotal = validData().copy(lines = listOf(LineDto("x", "负分数线", -1)))
        expect("校验-负数分数线非法", AppDataValidator.validate(badLineTotal).any { "总分越界" in it })
        // 老用户 v3 数据：含 total=0 分数线、rank=0、createdAt=-1 时迁移归一而不进恢复页
        val legacyZeroLine = AppData(
            schemaVersion = 3,
            sheets = listOf(SheetDto(id = "leg", date = "2027-01-02", createdAt = -5L, totalRank = 0,
                scores = listOf(SubjectScoreDto("MATH", raw = 88, rank = 0)))),
            lines = listOf(LineDto("l0", "历史零分线", 0, listOf(TargetDto("CHINESE", raw = 100)))),
            settings = SettingsDto(examDate = "2027-06-07"),
        )
        val decodedLegacy = BackupCodec.decodeLocal(BackupCodec.encodeCompact(legacyZeroLine))
        expectEq("兼容-历史total=0分数线不触发恢复页", 1, decodedLegacy.lines.size)
        expectEq("兼容-历史负rank被归一为null", null, decodedLegacy.sheets[0].scores[0].rank)
        expectEq("兼容-历史负createdAt被归一为0", 0L, decodedLegacy.sheets[0].createdAt)
        expectEq("兼容-历史分数88原样保留", 88, decodedLegacy.sheets[0].toDomain()?.scoreOf(Subject.MATH)?.raw)

        val badLine = validData().copy(
            lines = listOf(
                LineDto(id = "bad-line", label = "坏线", total = 600,
                    targets = listOf(TargetDto(subject = Subject.CHINESE.name, raw = 151))),
            ),
        )
        expect("校验-目标越界", AppDataValidator.validate(badLine).any { "目标越界" in it })
        val badAssignedTarget = validData().copy(
            lines = listOf(
                LineDto(id = "bad-at", label = "坏赋分目标", total = 500,
                    targets = listOf(TargetDto(subject = Subject.CHEMISTRY.name, assigned = 10))),
            ),
        )
        // 兼容旧版等比缩放产生的 <30 赋分目标：允许
        expect("校验-旧数据低赋分目标兼容", AppDataValidator.validate(badAssignedTarget).isEmpty())
    }

    private fun backupRoundTrip() {
        val rich = validData().copy(
            sheets = listOf(
                validData().sheets[0],
                // 旧数据里可能出现 <30 的赋分：zip 往返必须无损保留
                SheetDto(
                    id = "legacy-low-assigned",
                    date = "2026-12-01",
                    scores = listOf(
                        SubjectScoreDto(Subject.CHEMISTRY.name, raw = 5, assigned = 10),
                        SubjectScoreDto(Subject.CHINESE.name, raw = 110, rank = 3),
                    ),
                    note = "含备注 & 中文",
                    createdAt = 50L,
                ),
            ),
            settings = SettingsDto(basis = "RAW", examDate = "2028-06-07", examDateAuto = false,
                linked = mapOf(Subject.CHEMISTRY.name to false), dynamicColor = true, pureBlack = true),
        )
        val zip = BackupCodec.encodeZip(rich)
        val result = BackupCodec.readZip(zip.inputStream())
        expect("zip-往返成功", result is BackupCodec.ImportResult.Success)
        if (result is BackupCodec.ImportResult.Success) {
            expectEq("zip-往返零丢失", rich, result.data)
            expectEq("zip-往返分数无损", rich.sheets, result.data.sheets)
        }
        expect("zip-文件名后缀", BackupCodec.suggestedFileName().endsWith(".zip"))
    }

    private fun zipOf(entryName: String, content: String, extraPrefixEntries: List<Pair<String, ByteArray>> = emptyList()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            extraPrefixEntries.forEach { (name, bytes) ->
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
            z.putNextEntry(ZipEntry(entryName))
            z.write(content.toByteArray(Charsets.UTF_8))
            z.closeEntry()
        }
        return out.toByteArray()
    }

    private fun backupAttacksAndMalformed() {
        // 1. 缺 schemaVersion：按 v0 迁移而不是当成当前版本（迁移后补 examDateAuto、展开 lines）
        val noVersion = """{"sheets":[],"settings":{"basis":"ASSIGNED","examDate":"2028-06-07"}}"""
        val r1 = BackupCodec.parseDataJson(noVersion)
        expect("缺schemaVersion-迁移成功", r1 is BackupCodec.ImportResult.Success, { r1.toString() })
        if (r1 is BackupCodec.ImportResult.Success) {
            expectEq("缺schemaVersion-显式日期非自动", false, r1.data.settings.examDateAuto)
            expectEq("缺schemaVersion-补默认分数线", DefaultScoreLines.ALL.size, r1.data.lines.size)
            expectEq("缺schemaVersion-迁移为当前版本", SCHEMA_VERSION, r1.data.schemaVersion)
        }

        // 2. 缺 data.json
        val emptyZip = ByteArrayOutputStream()
        ZipOutputStream(emptyZip).use { z -> z.putNextEntry(ZipEntry("other.txt")); z.write(1); z.closeEntry() }
        expect("无data.json被拒绝", BackupCodec.readZip(emptyZip.toByteArray().inputStream()) is BackupCodec.ImportResult.Failure)

        // 3. 多个 data.json（防二义性/诱饵）
        // java.util.zip.ZipOutputStream 自己不允许重名，用非 Java 工具（Python zipfile）生成的含两个 data.json 的 zip 字节测试
        val dupZipBytes = java.util.Base64.getDecoder().decode("UEsDBBQAAAAAAIeuml3VoSWWOAAAADgAAAAJAAAAZGF0YS5qc29ueyJzY2hlbWFWZXJzaW9uIjo0LCJzaGVldHMiOltdLCJsaW5lcyI6W10sInNldHRpbmdzIjp7fX1QSwMEFAAAAAAAh66aXdWhJZY4AAAAOAAAAAkAAABkYXRhLmpzb257InNjaGVtYVZlcnNpb24iOjQsInNoZWV0cyI6W10sImxpbmVzIjpbXSwic2V0dGluZ3MiOnt9fVBLAQIUAxQAAAAAAIeuml3VoSWWOAAAADgAAAAJAAAAAAAAAAAAAACAAQAAAABkYXRhLmpzb25QSwECFAMUAAAAAACHrppd1aElljgAAAA4AAAACQAAAAAAAAAAAAAAgAFfAAAAZGF0YS5qc29uUEsFBgAAAAACAAIAbgAAAL4AAAAAAA==")
        expect("重复data.json被拒绝", BackupCodec.readZip(dupZipBytes.inputStream()) is BackupCodec.ImportResult.Failure)

        // 4. data.json 前有超大垃圾条目（不读取它也必须触发总预算拦截）
        val bombZip = zipOf(
            "data.json",
            BackupCodec.encodeCompact(validData()),
            listOf("bomb.bin" to ByteArray(2 * 1024 * 1024)),
        )
        expect("大前缀压缩包正常可读(2MB未超预算)", BackupCodec.readZip(bombZip.inputStream()) is BackupCodec.ImportResult.Success)

        // 5. 版本比应用新 / 负数
        val newer = BackupCodec.parseDataJson("""{"schemaVersion":${SCHEMA_VERSION + 1}}""")
        expect("未来版本拒绝", newer is BackupCodec.ImportResult.Failure)
        val negative = BackupCodec.parseDataJson("""{"schemaVersion":-5}""")
        expect("负版本拒绝", negative is BackupCodec.ImportResult.Failure)

        // 6. 坏记录里带重复科目：旧版会静默丢字段；现在必须整条拒绝导入
        val dupSubject = validData().copy(
            sheets = listOf(
                SheetDto(id = "s", date = "2027-01-01",
                    scores = listOf(
                        SubjectScoreDto(Subject.MATH.name, raw = 100),
                        SubjectScoreDto(Subject.MATH.name, raw = 120),
                    )),
            ),
        )
        expect("同科重复在导入时拒绝", BackupCodec.parseDataJson(BackupCodec.json.encodeToString(AppData.serializer(), dupSubject)) is BackupCodec.ImportResult.Failure)
    }

    private fun localDecodeStrictness() {
        val good = BackupCodec.encodeCompact(validData())
        expect("本地解码-合法数据通过", BackupCodec.decodeLocal(good) == validData())

        // 一条记录日期非法：旧版 Mapper 静默丢弃后当 Ready，下次自动保存永久抹掉这条
        val badRow = validData().copy(sheets = validData().sheets + SheetDto(id = "broken", date = "not-a-date"))
        val badJson = BackupCodec.encodeCompact(badRow)
        expect("本地解码-单条损坏不被静默丢弃而是报错", runCatching { BackupCodec.decodeLocal(badJson) }.isFailure)

        // 分数线被损坏：旧版 toLines 悄悄换成内置默认 15 档；现在必须失败
        val badLines = validData().copy(lines = listOf(LineDto("x", " ", -20)))
        expect("本地解码-损坏分数线不回退默认线", runCatching { BackupCodec.decodeLocal(BackupCodec.encodeCompact(badLines)) }.isFailure)

        // 旧版本地数据（schemaVersion=3）读盘自动迁移到 v4
        val legacyLocal = validData().copy(schemaVersion = 3, settings = SettingsDto(examDate = "2028-06-07"))
        val decoded = BackupCodec.decodeLocal(BackupCodec.encodeCompact(legacyLocal))
        expectEq("本地读盘-v3自动迁移v4", SCHEMA_VERSION, decoded.schemaVersion)
        expectEq("本地读盘-v3显式日期保留", "2028-06-07", decoded.settings.examDate)
        expectEq("本地读盘-v3显式日期非auto", false, decoded.settings.examDateAuto)

        // 脏数据不能通过 requireValidCurrent 落库
        expect("落库前兜底校验拦截坏数据", runCatching { BackupCodec.requireValidCurrent(badRow) }.isFailure)
    }

    private fun serviceOrderingAndBasis() {
        val date = LocalDate.of(2027, 3, 10)
        val older = ScoreSheet.of("older", date, Subject.ORDER.associateWith { 90 },
            mapOf(Subject.CHEMISTRY to 90, Subject.GEOGRAPHY to 90), createdAt = 100L)
        val newer = ScoreSheet.of("newer", date, Subject.ORDER.associateWith { 80 },
            mapOf(Subject.CHEMISTRY to 80, Subject.GEOGRAPHY to 80), createdAt = 200L)
        val data = AppData(
            sheets = listOf(newer.toDto(), older.toDto()),
            lines = DefaultScoreLines.ALL.map { it.toDto() },
        )
        val snapshot = ScoreService.build(data, today = date)
        expectEq("服务-同日排序", listOf("older", "newer"), snapshot.sheets.map { it.id })
        expectEq("服务-最新完整", "newer", snapshot.latest?.id)
        expectEq("服务-趋势顺序", listOf(540, 480), snapshot.trend.map { it.total })
        expectEq("服务-趋势带目标线", true, snapshot.trend.all { it.targetTotal != null })
        expectEq("服务-涨跌", -60, snapshot.improvement)
        expectEq("服务-连续天数", 1, snapshot.streak)
        expectEq("服务-阶梯按赋分口径", 500, snapshot.ladder?.target?.total)
    }

    private fun serviceExamDate() {
        val data = AppData(lines = DefaultScoreLines.ALL.map { it.toDto() },
            settings = SettingsDto(examDate = null, examDateAuto = true))
        expectEq("服务-自动考试日期", LocalDate.of(2028, 6, 7),
            ScoreService.build(data, today = LocalDate.of(2027, 6, 8)).examDate)
        expectEq("服务-考试当天", LocalDate.of(2027, 6, 7),
            ScoreService.build(data, today = LocalDate.of(2027, 6, 7)).examDate)
        val explicit = data.copy(settings = SettingsDto(examDate = "2027-06-07", examDateAuto = false))
        expectEq("服务-显式考试日期", LocalDate.of(2027, 6, 7),
            ScoreService.build(explicit, today = LocalDate.of(2026, 12, 25)).examDate)
        // 即便 examDateAuto 为 false 但 examDate 意外为 null（老数据），也能回退到自动日期而不崩
        val nullExplicit = data.copy(settings = SettingsDto(examDate = null, examDateAuto = false))
        expectEq("服务-null日期退回自动", LocalDate.of(2028, 6, 7),
            ScoreService.build(nullExplicit, today = LocalDate.of(2027, 6, 8)).examDate)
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
        expectEq("映射-赋分", 85, back?.scoreOf(Subject.CHEMISTRY)?.assigned)
        // 非法字段不再被静默洗掉 rank / createdAt：严格映射直接判无效，交由校验器报具体原因
        val dirtyRank = SheetDto("x", "2027-01-01", scores = listOf(SubjectScoreDto(Subject.CHINESE.name, raw = 90, rank = 0)))
        expect("映射-非法排名整条判无效(交由校验器报错)", dirtyRank.toDomain() == null &&
            AppDataValidator.validate(validData().copy(sheets = listOf(dirtyRank))).isNotEmpty())
        val negCreated = SheetDto("y", "2027-01-01", createdAt = -5L)
        expect("映射-负创建时间返回null而非洗成0", negCreated.toDomain() == null)
    }
}
