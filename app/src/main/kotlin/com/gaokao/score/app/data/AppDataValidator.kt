package com.gaokao.score.app.data

import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.Subject
import java.time.LocalDate

/**
 * 导入前的严格校验。
 *
 * 平时读本地数据可以宽容（坏掉的单条会被 Mapper 丢掉），但导入是“用外部文件整体覆盖”，
 * 必须在覆盖前说清楚文件哪里不合法；否则用户会得到一个看起来导入成功、实际缺数据的备份。
 */
public object AppDataValidator {

    public fun validate(data: AppData): List<String> {
        val errors = mutableListOf<String>()
        if (data.schemaVersion !in 0..SCHEMA_VERSION) {
            errors += "数据版本 ${data.schemaVersion} 不受支持"
        }
        validateSheets(data, errors)
        validateLines(data, errors)
        validateSettings(data, errors)
        return errors
    }

    private fun validateSheets(data: AppData, errors: MutableList<String>) {
        val ids = HashSet<String>()
        data.sheets.forEachIndexed { index, sheet ->
            val label = "第 ${index + 1} 条成绩"
            if (sheet.id.isBlank()) {
                errors += "$label 缺少 id"
            } else if (!ids.add(sheet.id)) {
                errors += "$label 的 id 重复：${sheet.id}"
            }
            if (runCatching { LocalDate.parse(sheet.date) }.isFailure) {
                errors += "$label 的日期无效：${sheet.date}"
            }
            if (sheet.createdAt < 0L) {
                errors += "$label 的创建时间为负：${sheet.createdAt}"
            }
            sheet.totalRank?.let { rank ->
                if (rank < 1) errors += "$label 的总分排名必须从 1 开始"
            }
            val seen = HashSet<String>()
            sheet.scores.forEach { score ->
                val subject = subjectOrNull(score.subject)
                if (subject == null) {
                    errors += "$label 含未知科目：${score.subject}"
                    return@forEach
                }
                if (!seen.add(score.subject)) {
                    errors += "$label 的 ${subject.label} 重复"
                }
                if (score.raw == null && score.assigned == null) {
                    errors += "$label 的 ${subject.label} 没有任何分数"
                }
                score.raw?.let { raw ->
                    if (raw !in 0..subject.fullScore) {
                        errors += "$label 的 ${subject.label} 原始分越界：$raw"
                    }
                }
                score.assigned?.let { assigned ->
                    if (!subject.hasAssigned) {
                        errors += "$label 的 ${subject.label} 不支持赋分"
                    } else if (assigned !in 0..subject.fullScore) {
                        errors += "$label 的 ${subject.label} 赋分越界：$assigned"
                    }
                }
                score.rank?.let { rank ->
                    if (rank < 1) errors += "$label 的 ${subject.label} 排名必须从 1 开始"
                }
            }
        }
    }

    private fun validateLines(data: AppData, errors: MutableList<String>) {
        val ids = HashSet<String>()
        data.lines.forEachIndexed { index, line ->
            val label = "第 ${index + 1} 条分数线"
            if (line.id.isBlank()) {
                errors += "$label 缺少 id"
            } else if (!ids.add(line.id)) {
                errors += "$label 的 id 重复：${line.id}"
            }
            if (line.label.isBlank()) errors += "$label 缺少名称"
            if (line.total !in 0..Subject.TOTAL_FULL_SCORE) {
                errors += "$label 的总分越界：${line.total}"
            }
            val seen = HashSet<String>()
            line.targets.forEach { target ->
                val subject = subjectOrNull(target.subject)
                if (subject == null) {
                    errors += "$label 含未知科目：${target.subject}"
                    return@forEach
                }
                if (!seen.add(target.subject)) {
                    errors += "$label 的 ${subject.label} 目标重复"
                }
                if (target.raw == null && target.assigned == null) {
                    errors += "$label 的 ${subject.label} 没有目标分"
                }
                target.raw?.let { raw ->
                    if (raw !in 0..subject.fullScore) {
                        errors += "$label 的 ${subject.label} 原始分目标越界：$raw"
                    }
                }
                target.assigned?.let { assigned ->
                    if (!subject.hasAssigned) {
                        errors += "$label 的 ${subject.label} 不支持赋分目标"
                    } else if (assigned !in 0..subject.fullScore) {
                        errors += "$label 的 ${subject.label} 赋分目标越界：$assigned"
                    }
                }
            }
        }
    }

    private fun validateSettings(data: AppData, errors: MutableList<String>) {
        if (runCatching { ScoreBasis.valueOf(data.settings.basis) }.isFailure) {
            errors += "展示口径无效：${data.settings.basis}"
        }
        data.settings.examDate?.let { raw ->
            if (runCatching { LocalDate.parse(raw) }.isFailure) {
                errors += "高考日期无效：$raw"
            }
        }
        data.settings.linked.keys.forEach { key ->
            if (subjectOrNull(key) == null) errors += "联动设置含未知科目：$key"
        }
    }
}
