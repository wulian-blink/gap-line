package com.gaokao.score.core

/**
 * 高考科目。广东 3+1+2 物理类：语数英 + 物理为原始分，化学/地理为再选科目（赋分）。
 */
public enum class Subject(
    public val label: String,
    public val fullScore: Int,
    public val isElective: Boolean,
) {
    CHINESE("语文", 150, false),
    MATH("数学", 150, false),
    ENGLISH("英语", 150, false),
    PHYSICS("物理", 100, false),
    CHEMISTRY("化学", 100, true),
    GEOGRAPHY("地理", 100, true),
    ;

    /** 该科目是否支持赋分（只有再选科目有赋分）。 */
    public val hasAssigned: Boolean get() = isElective

    public companion object {
        /** 稳定的展示顺序：语数英物化地。 */
        public val ORDER: List<Subject> = listOf(CHINESE, MATH, ENGLISH, PHYSICS, CHEMISTRY, GEOGRAPHY)

        /** 总分上限，750。 */
        public const val TOTAL_FULL_SCORE: Int = 750
    }
}
