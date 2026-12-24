package com.gaokao.score.core

import java.time.LocalDate

/**
 * 高考日期的默认值。
 *
 * 默认 6 月 7 日；年份取“下一个高考年”——今年还没到 6 月 7 日就是今年，
 * 过了就是明年。6 月 7 日当天仍算今天（倒计时 0 天）。
 *
 * 以前默认值写死成 `2027-06-07`，到了 2027 年 6 月 8 日以后，新装用户一打开就是
 * “高考已过 1 天”。默认值必须跟着日期走。
 */
public object ExamCalendar {

    public const val MONTH: Int = 6
    public const val DAY: Int = 7

    /** [today] 当天或之后的下一个 6 月 7 日。 */
    public fun nextExamDate(today: LocalDate): LocalDate {
        val thisYear = LocalDate.of(today.year, MONTH, DAY)
        return if (today.isAfter(thisYear)) {
            LocalDate.of(today.year + 1, MONTH, DAY)
        } else {
            thisYear
        }
    }
}
