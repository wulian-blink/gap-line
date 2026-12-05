package com.gaokao.score.app.data

import com.gaokao.score.core.DefaultScoreLines
import com.gaokao.score.core.ScoreBasis
import com.gaokao.score.core.ScoreLine
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import com.gaokao.score.core.SubjectTarget
import java.time.LocalDate

internal fun subjectOrNull(key: String): Subject? =
    Subject.values().firstOrNull { it.name == key }

public fun ScoreSheet.toDto(): SheetDto = SheetDto(
    id = id,
    date = date.toString(),
    scores = Subject.values().mapNotNull { subject ->
        scores[subject]?.let { s ->
            SubjectScoreDto(subject = s.subject.name, raw = s.raw, assigned = s.assigned)
        }
    },
    note = note,
)

public fun SheetDto.toDomain(): ScoreSheet? {
    val date = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
    val map = scores.mapNotNull { dto ->
        val subject = subjectOrNull(dto.subject) ?: return@mapNotNull null
        runCatching { SubjectScore(subject, dto.raw, dto.assigned) }.getOrNull()
    }.associateBy { it.subject }
    return ScoreSheet(id = id, date = date, scores = map, note = note)
}

public fun ScoreLine.toDto(): LineDto = LineDto(
    id = id,
    label = label,
    total = total,
    targets = targets.map { (subject, target) ->
        TargetDto(subject = subject.name, raw = target.raw, assigned = target.assigned)
    },
)

public fun LineDto.toDomain(): ScoreLine? {
    if (label.isBlank()) return null
    val targetMap = targets.mapNotNull { dto ->
        val subject = subjectOrNull(dto.subject) ?: return@mapNotNull null
        subject to SubjectTarget(raw = dto.raw, assigned = dto.assigned)
    }.toMap()
    return runCatching { ScoreLine(id = id, label = label, total = total, targets = targetMap) }
        .getOrNull()
}

/** 用户自定义分数线；为空时回退到内置 15 档。 */
public fun List<LineDto>.toLines(): List<ScoreLine> {
    val parsed = mapNotNull { it.toDomain() }.sortedByDescending { it.total }
    return if (parsed.isEmpty()) DefaultScoreLines.ALL else parsed
}

public fun ScoreBasis.toKey(): String = name

public fun basisFromKey(key: String): ScoreBasis =
    runCatching { ScoreBasis.valueOf(key) }.getOrDefault(ScoreBasis.ASSIGNED)

public fun defaultData(): AppData = AppData(
    schemaVersion = SCHEMA_VERSION,
    sheets = emptyList(),
    lines = DefaultScoreLines.ALL.map { it.toDto() },
    settings = SettingsDto(),
)
