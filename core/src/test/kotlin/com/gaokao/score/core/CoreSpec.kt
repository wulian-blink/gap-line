package com.gaokao.score.core

import java.time.LocalDate

/**
 * 与框架无关的核心规则校验。JUnit 包装见 JUnitCoreSpec，离线校验见 VerifyMain。
 * 全部用纯 Kotlin 写，便于在没有 Gradle / Android SDK 的机器上直接跑。
 */
public object CoreSpec {

    private val failures = mutableListOf<String>()

    private fun expect(name: String, condition: Boolean, detail: () -> String = { "" }): Unit {
        if (!condition) failures += "$name ${detail()}"
    }

    private fun expectEq(name: String, expected: Any?, actual: Any?): Unit =
        expect(name, expected == actual) { "expected=<$expected> actual=<$actual>" }

    public fun runAll(): List<String> {
        failures.clear()
        totals()
        levels()
        targetSelection()
        ladder()
        defaultLines()
        assessment()
        rawBasis()
        stats()
        partialSheets()
        insights()
        chronology()
        examCalendar()
        assignment()
        invariants()
        return failures.toList()
    }

    // ---------- 1. 总分合成 ----------
    private fun totals() {
        val sheet = DefaultScoreLines.sampleSheet()
        expectEq("总分(赋分口径)", 501, sheet.total(ScoreBasis.ASSIGNED))
        expectEq("总分(原始分口径)", 467, sheet.total(ScoreBasis.RAW))
        expectEq("化学赋分虚高", 16, sheet.assignedInflation(Subject.CHEMISTRY))
        expectEq("数学无赋分虚高", null, sheet.assignedInflation(Subject.MATH))
    }

    // ---------- 2. 色阶阈值 ----------
    private fun levels() {
        // 150 分科目：<=4 浅，5..12 中，>=13 深
        expectEq("数学差4分=浅", Level.LIGHT, ScoreEngine.levelOf(4, 150))
        expectEq("数学差5分=中", Level.MEDIUM, ScoreEngine.levelOf(5, 150))
        expectEq("数学差12分=中", Level.MEDIUM, ScoreEngine.levelOf(12, 150))
        expectEq("数学差13分=深", Level.DEEP, ScoreEngine.levelOf(13, 150))
        expectEq("数学超13分=深", Level.DEEP, ScoreEngine.levelOf(-13, 150))
        // 100 分科目：<=3 浅，4..8 中，>=9 深
        expectEq("物化地差3分=浅", Level.LIGHT, ScoreEngine.levelOf(3, 100))
        expectEq("物化地差4分=中", Level.MEDIUM, ScoreEngine.levelOf(4, 100))
        expectEq("物化地差8分=中", Level.MEDIUM, ScoreEngine.levelOf(8, 100))
        expectEq("物化地差9分=深", Level.DEEP, ScoreEngine.levelOf(9, 100))
        // 持平
        expectEq("差0分=持平", Level.NONE, ScoreEngine.levelOf(0, 150))
        // 方向
        expectEq("方向-差距", Direction.GAP, ScoreEngine.directionOf(5))
        expectEq("方向-超出", Direction.EXCEED, ScoreEngine.directionOf(-5))
        expectEq("方向-持平", Direction.EVEN, ScoreEngine.directionOf(0))
    }

    // ---------- 3. 目标线自动进阶 ----------
    private fun targetSelection() {
        val lines = DefaultScoreLines.ALL
        fun pick(total: Int): String? = ScoreEngine.pickTargetLine(lines, total)?.label
        expectEq("430→440档", "本科最低投档边缘", pick(430))
        expectEq("440→460档(超过即进阶)", "专科头部", pick(440))
        expectEq("441→460档", "专科头部", pick(441))
        expectEq("619→620档", "强势 211 线", pick(619))
        expectEq("621→640档", "985 中坚线", pick(621))
        expectEq("719→720档", "状元级", pick(719))
        expectEq("720→封顶", null, pick(720))
        expectEq("735→封顶", null, pick(735))
        // 已跨过的最高档
        expectEq("441已跨440", 440, ScoreEngine.highestAchievedLine(lines, 441)?.total)
        expectEq("721已跨720", 720, ScoreEngine.highestAchievedLine(lines, 721)?.total)
    }

    private fun ladder() {
        val lines = DefaultScoreLines.ALL
        val mid = ScoreEngine.ladder(lines, 454)
        expectEq("阶梯-已过", 440, mid.achieved?.total)
        expectEq("阶梯-目标", 460, mid.target?.total)
        expectEq("阶梯-下一档", 480, mid.next?.total)

        val top = ScoreEngine.ladder(lines, 720)
        expectEq("阶梯-封顶已过", 720, top.achieved?.total)
        expectEq("阶梯-封顶无目标", null, top.target)
        expectEq("阶梯-封顶无下一档", null, top.next)
    }

    // ---------- 4. 内置数据自洽 ----------
    private fun defaultLines() {
        val lines = DefaultScoreLines.ALL
        expectEq("默认档数", 15, lines.size)
        expectEq("id 唯一", lines.size, lines.map { it.id }.toSet().size)
        expectEq("总分降序", lines.sortedByDescending { it.total }, lines)
        lines.forEach { line ->
            val sum = Subject.ORDER.sumOf { line.targetOf(it, ScoreBasis.ASSIGNED) ?: 0 }
            expectEq("${line.total}档六科目标之和", line.total, sum)
            val rawSum = line.targetSum(ScoreBasis.RAW)
            // 原始分口径下六科都有目标（化/地由赋分反推估算），且目标和严格单调
            expect("${line.total}档原始分口径六科目标齐全", line.hasAllTargets(ScoreBasis.RAW))
            expectEq("${line.total}档 basisTotal(RAW)=targetSum(RAW)", rawSum, line.basisTotal(ScoreBasis.RAW))
            expect("${line.total}档原始分门槛低于赋分门槛", rawSum <= line.total) { "rawSum=$rawSum total=${line.total}" }
            expect("${line.total}档化地赋分目标存在", line.targetOf(Subject.CHEMISTRY, ScoreBasis.ASSIGNED) != null)
        }
    }

    // ---------- 5. 整体评估 ----------
    private fun assessment() {
        val sheet = DefaultScoreLines.sampleSheet() // 赋分总 501
        val a = ScoreEngine.assess(sheet, DefaultScoreLines.ALL, ScoreBasis.ASSIGNED)
        expectEq("评估总分", 501, a.actualTotal)
        expectEq("目标线", 520, a.targetLine?.total)
        expectEq("总分差", 19, a.totalDelta)
        expectEq("总分方向", Direction.GAP, a.totalDirection)
        expectEq("未封顶", false, a.isCapped)
        expectEq("分科数", 6, a.subjects.size)

        val bySubject = a.subjects.associateBy { it.subject }
        // 目标线 520：98/96/96/73/79/78
        expectEq("语文差", 2, bySubject[Subject.CHINESE]?.delta)
        expectEq("语文浅红", Level.LIGHT, bySubject[Subject.CHINESE]?.level)
        expectEq("数学差", 8, bySubject[Subject.MATH]?.delta)
        expectEq("数学中红", Level.MEDIUM, bySubject[Subject.MATH]?.level)
        expectEq("英语浅红", Level.LIGHT, bySubject[Subject.ENGLISH]?.level)
        expectEq("物理差", 2, bySubject[Subject.PHYSICS]?.delta)
        expectEq("化学差", 1, bySubject[Subject.CHEMISTRY]?.delta)
        expectEq("地理差", 2, bySubject[Subject.GEOGRAPHY]?.delta)
        expectEq("无深红科目", 0, a.weakSubjects.size)

        // 封顶场景
        val top = ScoreSheet.of(
            id = "top",
            date = LocalDate.of(2027, 3, 1),
            raws = mapOf(
                Subject.CHINESE to 138, Subject.MATH to 150, Subject.ENGLISH to 148,
                Subject.PHYSICS to 100, Subject.CHEMISTRY to 95, Subject.GEOGRAPHY to 96,
            ),
            assigned = mapOf(Subject.CHEMISTRY to 98, Subject.GEOGRAPHY to 97),
        )
        val capped = ScoreEngine.assess(top, DefaultScoreLines.ALL, ScoreBasis.ASSIGNED)
        expectEq("封顶总分", 731, capped.actualTotal)
        expectEq("封顶标志", true, capped.isCapped)
        expectEq("封顶无总分差", null, capped.totalDelta)
        expectEq("封顶已跨720", 720, capped.achievedLine?.total)
    }

    // ---------- 6. 原始分口径（门槛 = 各科原始分目标之和，化/地缺 raw 时按赋分反推） ----------
    private fun rawBasis() {
        val sheet = DefaultScoreLines.sampleSheet() // 原始分 467，赋分 501
        val lines = DefaultScoreLines.ALL
        val a = ScoreEngine.assess(sheet, lines, ScoreBasis.RAW)
        expectEq("原始分总分", 467, a.actualTotal)
        // 480 档原始分目标和 = 94+84+84+67+rawFor(76=63)+rawFor(75=61) = 453 <= 467，进阶到 500 档（目标和 475）
        expectEq("原始分目标线档位 label", "本科压线", a.targetLine?.label)
        expectEq("原始分目标门槛分(赋分标定的500档=475)", 475, a.targetTotal)
        expectEq("原始分总分差=475-467", 8, a.totalDelta)
        val bySubject = a.subjects.associateBy { it.subject }
        expectEq("原始分口径语文有目标", true, bySubject[Subject.CHINESE]?.hasTarget)
        expectEq("原始分口径化学有反推目标", true, bySubject[Subject.CHEMISTRY]?.hasTarget)
        expectEq("原始分口径化学目标=66", 66, bySubject[Subject.CHEMISTRY]?.target)
        expectEq("原始分口径化学差=66-62=4", 4, bySubject[Subject.CHEMISTRY]?.delta)
        expectEq("原始分口径地理差=63-58=5", 5, bySubject[Subject.GEOGRAPHY]?.delta)
        // 核心不变量：有目标时 总分差 == 六科 delta 之和
        expectEq(
            "原始分总分差等于六科差之和",
            a.totalDelta,
            a.subjects.sumOf { it.delta ?: 0 },
        )
        // 赋分口径同样满足 总分差 == 六科差之和
        val assigned = ScoreEngine.assess(sheet, lines, ScoreBasis.ASSIGNED)
        expectEq("赋分总分差等于六科差之和", assigned.totalDelta, assigned.subjects.sumOf { it.delta ?: 0 })
        // 显式填了化/地原始分目标时不反推
        val explicitRaw = lines.map { line ->
            if (line.total != 500) line else line.copy(
                targets = line.targets + (Subject.CHEMISTRY to SubjectTarget(assigned = 78, raw = 80)),
            )
        }
        expectEq(
            "显式原始分目标优先于反推",
            80,
            ScoreEngine.assess(sheet, explicitRaw, ScoreBasis.RAW)
                .subjects.first { it.subject == Subject.CHEMISTRY }.target,
        )
        // 只填了总分的自定义线：basisTotal 退回 total，六科无目标不影响总分门槛
        val custom = listOf(ScoreLine("bare", "纯总分线", 520))
        expectEq("纯总分线仍可选中", 520, ScoreEngine.pickTargetLine(custom, 500, ScoreBasis.ASSIGNED)?.basisTotal(ScoreBasis.ASSIGNED))
        expectEq("纯总分线原始分门槛退回 total", 520, ScoreEngine.pickTargetLine(custom, 500, ScoreBasis.RAW)?.basisTotal(ScoreBasis.RAW))
    }

    // ---------- 7. 趋势与督促 ----------
    private fun stats() {
        val today = LocalDate.of(2027, 3, 10)
        val sheets = listOf(
            ScoreSheet.of("a", today.minusDays(2), mapOf(Subject.CHINESE to 90, Subject.MATH to 80,
                Subject.ENGLISH to 85, Subject.PHYSICS to 60, Subject.CHEMISTRY to 55, Subject.GEOGRAPHY to 50),
                mapOf(Subject.CHEMISTRY to 70, Subject.GEOGRAPHY to 68)),
            ScoreSheet.of("b", today.minusDays(1), mapOf(Subject.CHINESE to 95, Subject.MATH to 88,
                Subject.ENGLISH to 90, Subject.PHYSICS to 65, Subject.CHEMISTRY to 60, Subject.GEOGRAPHY to 55),
                mapOf(Subject.CHEMISTRY to 75, Subject.GEOGRAPHY to 72)),
            ScoreSheet.of("c", today, mapOf(Subject.CHINESE to 98, Subject.MATH to 92,
                Subject.ENGLISH to 94, Subject.PHYSICS to 68, Subject.CHEMISTRY to 62, Subject.GEOGRAPHY to 58),
                mapOf(Subject.CHEMISTRY to 78, Subject.GEOGRAPHY to 76)),
        )
        expectEq("连续记录天数", 3, Stats.streakDays(sheets, today))
        expectEq("断档后连续天数", 1, Stats.streakDays(listOf(sheets[0], sheets[2]), today))
        expectEq("无记录连续天数", 0, Stats.streakDays(emptyList(), today))
        expectEq("倒计时天数", 89L, Stats.daysUntil(LocalDate.of(2027, 3, 10), LocalDate.of(2027, 6, 7)))
        val trend = Stats.trend(sheets, DefaultScoreLines.ALL)
        expectEq("趋势点数", 3, trend.size)
        // c: 98+92+94+68=352, +78+76=506；b: 95+88+90+65=338, +75+72=485
        expectEq("趋势末点", 506, trend.last().total)
        expectEq("趋势逐点目标线非空", true, trend.all { it.targetTotal != null })
        expectEq("趋势逐点差距一致", trend.last().gapToTarget, trend.last().targetTotal!! - trend.last().total)
        expectEq("最近提升", 21, Stats.recentImprovement(sheets))
    }

    // ---------- 8. 半条记录（卷面没填满 / 只有赋分） ----------
    private fun partialSheets() {
        val today = LocalDate.of(2027, 3, 10)
        val half = ScoreSheet(
            id = "half",
            date = today,
            scores = mapOf(
                Subject.CHINESE to SubjectScore(Subject.CHINESE, 100),
                // 只填了赋分没填卷面（联动关掉时可能出现）
                Subject.CHEMISTRY to SubjectScore(Subject.CHEMISTRY, null, 87),
            ),
        )
        expectEq("半条-未完成", false, half.isComplete)
        expectEq("半条-已填 1 科", 1, half.filledCount)
        expectEq("完整-完成", true, DefaultScoreLines.sampleSheet().isComplete)
        expectEq("完整-已填 6 科", 6, DefaultScoreLines.sampleSheet().filledCount)
        expectEq("半条-只有赋分取赋分", 87, half.scoreOf(Subject.CHEMISTRY)?.value(ScoreBasis.ASSIGNED))
        expectEq("半条-只有赋分卷面 valueOrNull 为 null", null, half.scoreOf(Subject.CHEMISTRY)?.valueOrNull(ScoreBasis.RAW))
        expectEq("半条-卷面口径无值", false, half.scoreOf(Subject.CHEMISTRY)?.hasValue(ScoreBasis.RAW))
        expectEq("半条-赋分口径有值", true, half.scoreOf(Subject.CHEMISTRY)?.hasValue(ScoreBasis.ASSIGNED))
        expectEq("半条-算不出赋分虚高", null, half.assignedInflation(Subject.CHEMISTRY))

        // 半条不进总分趋势 / 不计总分涨跌，但单科分析和打卡都算
        val full1 = ScoreSheet.of(
            "f1", today.minusDays(1),
            Subject.ORDER.associateWith { 90 },
            mapOf(Subject.CHEMISTRY to 90, Subject.GEOGRAPHY to 90),
        )
        val full2 = ScoreSheet.of(
            "f2", today.minusDays(3),
            Subject.ORDER.associateWith { 80 },
            mapOf(Subject.CHEMISTRY to 80, Subject.GEOGRAPHY to 80),
        )
        val mixed = listOf(full2, half, full1)
        expectEq("半条-趋势跳过", 2, Stats.trend(mixed, DefaultScoreLines.ALL).size)
        expectEq("半条-趋势末点", 540, Stats.trend(mixed, DefaultScoreLines.ALL).last().total)
        // f1(540) - f2(480) = 60；半条不参与，否则会算出 90 - 100 之类的假数
        expectEq("半条-涨跌跳过", 60, Stats.recentImprovement(mixed))
        // 今天有半条、昨天有 f1，所以连续两天；半条现在是主动记的单科/小测
        expectEq("半条-也算连续天数", 2, Stats.streakDays(mixed, today))
        expectEq("只有半条-连续天数", 1, Stats.streakDays(listOf(half), today))

        // 未完整记录没有总分，也不能被当成 0 分
        expectEq("半条-总分为空", null, half.totalOrNull(ScoreBasis.ASSIGNED))
        expectEq("完整-总分", 540, full1.totalOrNull(ScoreBasis.ASSIGNED))
        expectEq("半条-已填科目数", 2, half.enteredCount)
        expectEq("半条-有内容", true, half.hasAnyScore)

        // 单科趋势包含半条；只完整考试时排除
        val chinese = Stats.subjectTrend(mixed, Subject.CHINESE, ScoreBasis.ASSIGNED)
        expectEq("单科趋势-含半条点数", 3, chinese.size)
        expectEq("单科趋势-含半条末点", 100, chinese.last().value)
        expectEq("单科趋势-半条标记", false, chinese.last().complete)
        expectEq("单科趋势-只完整点数", 2, Stats.subjectTrend(
            mixed, Subject.CHINESE, ScoreBasis.ASSIGNED, completeOnly = true,
        ).size)

        val chemistry = Stats.subjectSummary(mixed, Subject.CHEMISTRY, ScoreBasis.ASSIGNED)
        expectEq("单科统计-含半条点数", 3, chemistry.points.size)
        expectEq("单科统计-末点", 87, chemistry.latest?.value)
        expectEq("单科统计-平均", 257.0 / 3.0, chemistry.average)
        expectEq("单科统计-最高", 90, chemistry.max)
        expectEq("单科统计-最低", 80, chemistry.min)
        expectEq("单科统计-极差", 10, chemistry.range)
        expectEq("单科统计-较上次", -3, chemistry.latestDelta)
        expectEq("单科统计-原始分排除只有赋分的半条", 2, Stats.subjectTrend(
            mixed, Subject.CHEMISTRY, ScoreBasis.RAW,
        ).size)
    }

    // ---------- 8b. 首页洞察：本次变化 / 长期短板 ----------
    private fun insights() {
        val s1 = ScoreSheet.of(
            "i1", LocalDate.of(2026, 10, 20),
            mapOf(
                Subject.CHINESE to 103, Subject.MATH to 62, Subject.ENGLISH to 94,
                Subject.PHYSICS to 40, Subject.CHEMISTRY to 76, Subject.GEOGRAPHY to 87,
            ),
            mapOf(Subject.CHEMISTRY to 76, Subject.GEOGRAPHY to 87),
        )
        val s2 = ScoreSheet.of(
            "i2", LocalDate.of(2026, 11, 10),
            mapOf(
                Subject.CHINESE to 99, Subject.MATH to 68, Subject.ENGLISH to 96,
                Subject.PHYSICS to 41, Subject.CHEMISTRY to 88, Subject.GEOGRAPHY to 92,
            ),
            mapOf(Subject.CHEMISTRY to 88, Subject.GEOGRAPHY to 92),
        )
        val s3 = ScoreSheet.of(
            "i3", LocalDate.of(2026, 11, 26),
            mapOf(
                Subject.CHINESE to 108, Subject.MATH to 62, Subject.ENGLISH to 76,
                Subject.PHYSICS to 43, Subject.CHEMISTRY to 77, Subject.GEOGRAPHY to 88,
            ),
            mapOf(Subject.CHEMISTRY to 77, Subject.GEOGRAPHY to 88),
        )
        val insight = Insights.build(listOf(s1, s2, s3), DefaultScoreLines.ALL)
        expectEq("洞察-总分变化", -30, insight.totalDelta)
        expectEq("洞察-波动数", 2, insight.movers.size)
        expectEq("洞察-波动第一科", Subject.ENGLISH, insight.movers[0].subject)
        expectEq("洞察-波动第一值", -20, insight.movers[0].delta)
        expectEq("洞察-波动第二科", Subject.CHEMISTRY, insight.movers[1].subject)
        expectEq("洞察-波动第二值", -11, insight.movers[1].delta)
        expectEq("洞察-长期短板", Subject.PHYSICS, insight.weak?.subject)
        expectEq("洞察-长期短板差值", 21, insight.weak?.delta)
        expectEq("洞察-停滞数", 1, insight.plateau.size)
        expectEq("洞察-停滞科目", Subject.PHYSICS, insight.plateau[0].subject)
        expectEq("洞察-停滞三次", listOf(40, 41, 43), insight.plateau[0].values)
        expectEq("洞察-停滞极差", 3, insight.plateau[0].range)
        expectEq("洞察-停滞差距", 21, insight.plateau[0].gap)

        // 半条记录不影响洞察：它不参与完整考试序列
        val partial = ScoreSheet(
            id = "i4",
            date = LocalDate.of(2026, 11, 27),
            scores = mapOf(Subject.ENGLISH to SubjectScore(Subject.ENGLISH, 100)),
        )
        val withPartial = Insights.build(listOf(s1, s2, s3, partial), DefaultScoreLines.ALL)
        expectEq("洞察-忽略半条总分变化", -30, withPartial.totalDelta)
        expectEq("洞察-忽略半条波动数", 2, withPartial.movers.size)
    }

    // ---------- 8c. 同一天多次记录的唯一顺序 ----------
    private fun chronology() {
        val date = LocalDate.of(2027, 3, 10)
        val older = ScoreSheet.of(
            "older", date,
            Subject.ORDER.associateWith { 90 },
            mapOf(Subject.CHEMISTRY to 90, Subject.GEOGRAPHY to 90),
            createdAt = 100L,
        )
        val newer = ScoreSheet.of(
            "newer", date,
            Subject.ORDER.associateWith { 80 },
            mapOf(Subject.CHEMISTRY to 80, Subject.GEOGRAPHY to 80),
            createdAt = 200L,
        )
        // 输入顺序故意反过来：结果必须由 createdAt 决定，而不是列表顺序。
        val ordered = SheetOrder.sorted(listOf(newer, older))
        expectEq("同一天-排序", listOf("older", "newer"), ordered.map { it.id })
        expectEq("同一天-趋势顺序", listOf(540, 480), Stats.trend(listOf(newer, older), DefaultScoreLines.ALL).map { it.total })
        expectEq("同一天-涨跌用最新创建", -60, Stats.recentImprovement(listOf(newer, older)))
        expectEq("同一天-洞察总分变化", -60, Insights.build(listOf(newer, older), DefaultScoreLines.ALL).totalDelta)

        // 没有 createdAt 的旧数据（都是 0）仍按输入顺序稳定排列。
        val legacyA = older.copy(id = "legacy-a", createdAt = 0L)
        val legacyB = newer.copy(id = "legacy-b", createdAt = 0L)
        expectEq("旧数据-稳定排序", listOf("legacy-b", "legacy-a"), SheetOrder.sorted(listOf(legacyB, legacyA)).map { it.id })
    }

    // ---------- 8d. 默认高考日期 ----------
    private fun examCalendar() {
        expectEq("高考日-年初", LocalDate.of(2027, 6, 7), ExamCalendar.nextExamDate(LocalDate.of(2027, 1, 1)))
        expectEq("高考日-当天", LocalDate.of(2027, 6, 7), ExamCalendar.nextExamDate(LocalDate.of(2027, 6, 7)))
        expectEq("高考日-次日", LocalDate.of(2028, 6, 7), ExamCalendar.nextExamDate(LocalDate.of(2027, 6, 8)))
        expectEq("高考日-年末", LocalDate.of(2028, 6, 7), ExamCalendar.nextExamDate(LocalDate.of(2027, 12, 31)))
    }

    // ---------- 9. 再选科目赋分估算 ----------
    private fun assignment() {
        // 表结构与端点：五档端点由 GRADES 决定，TABLE 必须精确对齐（不靠四舍五入碰巧）
        expectEq("赋分表长度", 101, AssignScore.TABLE.size)
        expectEq("卷面0赋分", 30, AssignScore.TABLE[0])
        expectEq("卷面100赋分", 100, AssignScore.TABLE[100])
        expectEq("B档起点55", 71, AssignScore.TABLE[55])
        expectEq("A档起点74", 83, AssignScore.TABLE[74])

        // 手算抽样点（对不上就是档内线性公式写错了）
        listOf(
            10 to 36, 20 to 43, 30 to 53, 40 to 61, 50 to 68,
            60 to 74, 70 to 80, 80 to 87, 90 to 93,
        ).forEach { (raw, want) ->
            expectEq("卷面 $raw 赋分", want, AssignScore.assign(raw))
        }

        // 单调性 + 平滑性：赋分是阶梯函数，只允许持平或 +1，不允许倒挂/跳档
        var monotonic = true
        var stepAtMostOne = true
        for (i in 1..100) {
            val delta = AssignScore.TABLE[i] - AssignScore.TABLE[i - 1]
            if (delta < 0) monotonic = false
            if (delta > 1) stepAtMostOne = false
        }
        expectEq("赋分单调不减", true, monotonic)
        expectEq("相邻赋分最多 +1", true, stepAtMostOne)

        // 覆盖：30..100 每个赋分都至少有一个卷面分能取到（否则会出现"赋分断层"）
        expectEq("赋分 30..100 全覆盖", (30..100).toList(), AssignScore.TABLE.distinct().sorted())

        // 反查自洽：assign(rawFor(a)) == a；rawFor(assign(raw)) <= raw（floor 语义）
        var roundTrip = true
        for (a in 30..100) {
            if (AssignScore.assign(AssignScore.rawFor(a)) != a) roundTrip = false
        }
        expectEq("赋分反查可回环", true, roundTrip)
        var floorAtMostRaw = true
        for (raw in 0..100) {
            if (AssignScore.rawFor(AssignScore.assign(raw)) > raw) floorAtMostRaw = false
        }
        expectEq("反查取最小卷面分", true, floorAtMostRaw)

        // 越界不抛异常：按边界 clamp
        expectEq("卷面 -10 按 0 算", 30, AssignScore.assign(-10))
        expectEq("卷面 200 按 100 算", 100, AssignScore.assign(200))
        expectEq("赋分 0 反向 clamp 到 30", 0, AssignScore.rawFor(0))
        expectEq("赋分 999 反向 clamp 到 100", 100, AssignScore.rawFor(999))

        // 每档首尾与 TABLE 对齐
        AssignScore.GRADES.forEach { band ->
            expectEq("${band.level}档卷面下界", band.assignedFrom, AssignScore.TABLE[band.rawFrom])
            expectEq("${band.level}档卷面上界", band.assignedTo, AssignScore.TABLE[band.rawTo])
        }
        // 五档首尾相接覆盖 0..100，不重叠不留缝
        val chained = AssignScore.GRADES.sortedBy { it.rawFrom }
            .zipWithNext()
            .all { (lower, higher) -> lower.rawTo + 1 == higher.rawFrom }
        expectEq("五档卷面首尾相接", true, chained)
        expectEq("档数", 5, AssignScore.GRADES.size)
    }

    // ---------- 10. 不变量与防护 ----------
    private fun invariants() {
        val sheet = DefaultScoreLines.sampleSheet()
        expectEq("六科齐全", 6, sheet.scores.size)
        expectEq("物理无赋分", null, sheet.scoreOf(Subject.PHYSICS)?.assigned)
        expectEq("总分上限常量", 750, Subject.TOTAL_FULL_SCORE)

        var threw = false
        try {
            SubjectScore(Subject.CHINESE, 151)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("超满分被拒绝", true, threw)

        threw = false
        try {
            SubjectScore(Subject.MATH, 100, 90)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("非再选科目禁止赋分", true, threw)

        threw = false
        try {
            SubjectScore(Subject.CHINESE)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("卷面赋分都空被拒绝", true, threw)

        threw = false
        try {
            ScoreLine("x", "  ", 600)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("空名称被拒绝", true, threw)

        // 排名：从 1 开始；总分排名同样
        threw = false
        try {
            SubjectScore(Subject.CHINESE, 100, rank = 0)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("单科排名 0 被拒绝", true, threw)

        threw = false
        try {
            ScoreSheet(
                id = "bad-rank",
                date = LocalDate.of(2027, 1, 1),
                scores = mapOf(Subject.CHINESE to SubjectScore(Subject.CHINESE, 100)),
                totalRank = 0,
            )
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("总分排名 0 被拒绝", true, threw)

        // 域层兼容旧数据 0..100，录入层限制官方 30..100（滚轮会对 <30 的旧值补档）
        expectEq("旧数据赋分 20 可无损读取", 20, SubjectScore(Subject.CHEMISTRY, 10, 20).assigned)
        expectEq("赋分下限常量 30", 30, AssignScore.MIN_ASSIGNED)
        expectEq("赋分 >100 被拒绝", true, runCatching { SubjectScore(Subject.CHEMISTRY, 70, 101) }.isFailure)
        expectEq("空 id 被拒绝", true, runCatching {
            ScoreSheet("  ", LocalDate.of(2027, 1, 1), mapOf(Subject.CHINESE to SubjectScore(Subject.CHINESE, 100)))
        }.isFailure)

        val ranked = ScoreSheet.of(
            id = "ranked",
            date = LocalDate.of(2027, 1, 2),
            raws = Subject.ORDER.associateWith { 90 },
            ranks = mapOf(Subject.CHINESE to 12),
            totalRank = 120,
        )
        expectEq("单科排名保留", 12, ranked.scoreOf(Subject.CHINESE)?.rank)
        expectEq("总分排名保留", 120, ranked.totalRank)

        // 只有赋分的再选科目也要能进记录（联动关掉时可能只填了赋分）
        val assignedOnly = ScoreSheet.of(
            id = "assigned-only",
            date = LocalDate.of(2027, 1, 3),
            raws = mapOf(Subject.CHINESE to 100),
            assigned = mapOf(Subject.CHEMISTRY to 80),
        )
        expectEq("只有赋分的科目保留", 80, assignedOnly.scoreOf(Subject.CHEMISTRY)?.assigned)
        expectEq("只有赋分-卷面为空", null, assignedOnly.scoreOf(Subject.CHEMISTRY)?.raw)
        expectEq("只有赋分-赋分口径有值", true, assignedOnly.scoreOf(Subject.CHEMISTRY)?.hasValue(ScoreBasis.ASSIGNED))
        expectEq("只有赋分-原始分口径无值", false, assignedOnly.scoreOf(Subject.CHEMISTRY)?.hasValue(ScoreBasis.RAW))

        // 卷面只有、赋分为空的再选科目：赋分口径按卷面回退，hasValue 与 value 必须一致
        val rawOnly = SubjectScore(Subject.CHEMISTRY, raw = 70)
        expectEq("卷面-only-赋分口径有值", true, rawOnly.hasValue(ScoreBasis.ASSIGNED))
        expectEq("卷面-only-赋分口径取值", 70, rawOnly.value(ScoreBasis.ASSIGNED))

        // 键与值不一致、目标分越界、创建时间为负都要在构造时拒绝
        threw = false
        try {
            ScoreSheet(
                id = "mismatch",
                date = LocalDate.of(2027, 1, 1),
                scores = mapOf(Subject.CHINESE to SubjectScore(Subject.MATH, 100)),
            )
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("成绩表键值不一致被拒绝", true, threw)

        threw = false
        try {
            ScoreLine(
                id = "bad-target",
                label = "越界",
                total = 600,
                targets = mapOf(Subject.MATH to SubjectTarget(raw = 151)),
            )
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("单科目标越界被拒绝", true, threw)

        threw = false
        try {
            ScoreSheet.of(
                id = "negative-created",
                date = LocalDate.of(2027, 1, 1),
                raws = Subject.ORDER.associateWith { 90 },
                createdAt = -1L,
            )
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("负创建时间被拒绝", true, threw)

        threw = false
        try {
            ScoreEngine.assess(
                ScoreSheet(
                    id = "partial",
                    date = LocalDate.of(2027, 1, 1),
                    scores = mapOf(Subject.CHINESE to SubjectScore(Subject.CHINESE, 100)),
                ),
                DefaultScoreLines.ALL,
            )
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        expectEq("未完整记录不做总分评估", true, threw)

        // 目标分摊：新建/改总分时各科之和必须精确等于目标总分（含极端 1 / 750 与上界场景）
        DefaultScoreLines.ALL.forEach { template ->
            listOf(1, 200, 440, 560, 650, 720, 750).forEach { wantTotal ->
                val allocated = TargetAllocator.allocateForTotal(template, wantTotal)
                val sum = Subject.ORDER.sumOf { allocated[it]?.assigned ?: allocated[it]?.raw ?: 0 }
                expectEq("${template.total}->${wantTotal} 分摊和精确等于总分", wantTotal, sum)
                Subject.ORDER.forEach { subject ->
                    val v = allocated[subject]!!.let { it.assigned ?: it.raw ?: 0 }
                    expect("${subject.label} 分摊在满分内", v in 0..subject.fullScore) { "$subject=$v" }
                }
            }
        }

        // 自定义分数线：用户新建一条 610
        val custom = DefaultScoreLines.ALL + ScoreLine("custom-610", "我的目标", 610)
        expectEq("自定义线参与进阶", 610, ScoreEngine.pickTargetLine(custom, 601)?.total)
        expectEq("自定义线覆盖默认档", 620, ScoreEngine.pickTargetLine(custom, 611)?.total)
    }
}
