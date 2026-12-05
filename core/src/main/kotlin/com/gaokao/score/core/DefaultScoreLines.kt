package com.gaokao.score.core

/**
 * 内置默认分数线：广东物理类 750 分制，720 -> 440 每 20 分一档，共 15 档。
 *
 * 数据来自用户的基线表（docs/score-lines.md）。语数英物为原始分目标，
 * 化/地为赋分目标（再选科目赋分）。用户可修改、新建、删除，内置数据只是种子。
 */
public object DefaultScoreLines {

    private fun line(
        id: String,
        label: String,
        total: Int,
        chinese: Int,
        math: Int,
        english: Int,
        physics: Int,
        chemistry: Int,
        geography: Int,
    ): ScoreLine = ScoreLine(
        id = id,
        label = label,
        total = total,
        targets = mapOf(
            Subject.CHINESE to SubjectTarget(raw = chinese),
            Subject.MATH to SubjectTarget(raw = math),
            Subject.ENGLISH to SubjectTarget(raw = english),
            Subject.PHYSICS to SubjectTarget(raw = physics),
            Subject.CHEMISTRY to SubjectTarget(assigned = chemistry),
            Subject.GEOGRAPHY to SubjectTarget(assigned = geography),
        ),
    )

    /** 15 档默认分数线，按总分从高到低。 */
    public val ALL: List<ScoreLine> = listOf(
        line("line-720", "状元级", 720, 135, 148, 147, 100, 95, 95),
        line("line-700", "清北稳录", 700, 128, 145, 145, 98, 92, 92),
        line("line-680", "华五强基准线", 680, 122, 140, 140, 96, 91, 91),
        line("line-660", "中大/华工上限", 660, 118, 135, 135, 94, 89, 89),
        line("line-640", "985 中坚线", 640, 115, 130, 130, 90, 88, 87),
        line("line-620", "强势 211 线", 620, 112, 125, 125, 87, 86, 85),
        line("line-600", "省属 211 / 双一流线", 600, 108, 120, 120, 85, 84, 83),
        line("line-580", "一本守门员", 580, 105, 115, 115, 82, 82, 81),
        line("line-560", "特控线附近", 560, 102, 108, 108, 80, 80, 82),
        line("line-540", "公办本科线", 540, 100, 102, 102, 76, 80, 80),
        line("line-520", "本科中段", 520, 98, 96, 96, 73, 79, 78),
        line("line-500", "本科压线", 500, 96, 90, 90, 70, 78, 76),
        line("line-480", "民办本科线", 480, 94, 84, 84, 67, 76, 75),
        line("line-460", "专科头部", 460, 92, 78, 78, 64, 74, 74),
        line("line-440", "本科最低投档边缘", 440, 90, 72, 72, 62, 72, 72),
    )

    /** 一个"从零开始"的示例记录，便于首次打开时有内容可看。 */
    public fun sampleSheet(): ScoreSheet = ScoreSheet.of(
        id = "sample-1",
        date = java.time.LocalDate.of(2026, 9, 1),
        raws = mapOf(
            Subject.CHINESE to 96,
            Subject.MATH to 88,
            Subject.ENGLISH to 92,
            Subject.PHYSICS to 71,
            Subject.CHEMISTRY to 62,
            Subject.GEOGRAPHY to 58,
        ),
        assigned = mapOf(
            Subject.CHEMISTRY to 78,
            Subject.GEOGRAPHY to 76,
        ),
        note = "示例成绩（可删除）",
    )
}
