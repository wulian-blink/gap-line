package com.gaokao.score.app.ui.entry

import android.app.DatePickerDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.toDto
import com.gaokao.score.app.ui.Motion
import com.gaokao.score.app.ui.motionDuration
import com.gaokao.score.app.widget.WidgetUpdater
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.launch

/** 录入页的两份草稿：卷面分 / 赋分（只有再选科目有后者）。 */
private enum class DraftField { RAW, ASSIGNED }

/**
 * 一次录入的草稿状态（6 科的输入原文）。
 *
 * 为什么把它单独拎成一个类：以前两个 `SnapshotStateMap` 直接挂在 EntryScreen 的父作用域上，
 * 父作用域里只要出现一次 `rawText[subject]`，整页（6 个 OutlinedTextField + 所有 Card）
 * 就都订阅了这两个 map —— 敲一个字符，整页重组。现在父级只把 draft 往下传、从不读值，
 * 读 map 的动作全部发生在最内层的 [NumberField] 里，一次按键只重组当前那个输入框。
 *
 * 另外它实现了 rememberSaveable 的 Saver：切页签（或进程被回收）后输入内容还在，
 * 以前用 remember，切走就全丢了。
 */
private class EntryDraft(
    val raw: SnapshotStateMap<Subject, String>,
    val assigned: SnapshotStateMap<Subject, String>,
) {
    /** 取某一份 map。只返回引用，不读任何值，所以调用它不会订阅状态。 */
    fun field(kind: DraftField): SnapshotStateMap<Subject, String> = when (kind) {
        DraftField.RAW -> raw
        DraftField.ASSIGNED -> assigned
    }

    companion object {
        /** 用上一条记录的分数作初值；没有历史记录就是全空。 */
        fun from(latest: ScoreSheet?): EntryDraft {
            val raw = mutableStateMapOf<Subject, String>()
            val assigned = mutableStateMapOf<Subject, String>()
            Subject.ORDER.forEach { subject ->
                val score = latest?.scoreOf(subject)
                raw[subject] = score?.raw?.toString().orEmpty()
                if (subject.hasAssigned) {
                    assigned[subject] = score?.assigned?.toString().orEmpty()
                }
            }
            return EntryDraft(raw = raw, assigned = assigned)
        }
    }
}

/**
 * 把两份 map 拍平成字符串列表存进 Bundle（共 6 + 2 = 8 项）：
 * 先是 Subject.ORDER 的 6 个卷面分，再是有赋分的科目的赋分。
 * 顺序由 core 的 [Subject.ORDER] / [Subject.hasAssigned] 唯一决定，所以还原一定能对上。
 */
private val EntryDraftSaver: Saver<EntryDraft, Any> = listSaver<EntryDraft, String>(
    save = { draft ->
        Subject.ORDER.map { draft.raw[it].orEmpty() } +
            Subject.ORDER.filter { it.hasAssigned }.map { draft.assigned[it].orEmpty() }
    },
    restore = { saved ->
        val raw = mutableStateMapOf<Subject, String>()
        val assigned = mutableStateMapOf<Subject, String>()
        Subject.ORDER.forEachIndexed { index, subject ->
            raw[subject] = saved.getOrNull(index).orEmpty()
        }
        Subject.ORDER.filter { it.hasAssigned }.forEachIndexed { index, subject ->
            assigned[subject] = saved.getOrNull(Subject.ORDER.size + index).orEmpty()
        }
        EntryDraft(raw = raw, assigned = assigned)
    },
)

/** 成绩录入：语数英物填原始分；化/地填卷面分 + 赋分。 */
@Composable
public fun EntryScreen(
    snapshot: ScoreService.Snapshot,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val repository = remember { AppRepository.get(context) }
    val scope = rememberCoroutineScope()

    // 初值只在这里读一次 snapshot，之后的输入全靠 draft 自己，不和外部数据抢重组。
    val latest = snapshot.latest
    val draft = rememberSaveable(saver = EntryDraftSaver) { EntryDraft.from(latest) }

    // 日期存成 ISO 字符串再解析：String 一定是 Bundle 可存的，比直接塞 LocalDate 少一层顾虑。
    var dateIso by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val date = remember(dateIso) {
        runCatching { LocalDate.parse(dateIso) }.getOrNull() ?: LocalDate.now()
    }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("记录一次成绩", style = MaterialTheme.typography.titleLarge)

        OutlinedButton(
            onClick = {
                DatePickerDialog(
                    context,
                    { _, year, month, day -> dateIso = LocalDate.of(year, month + 1, day).toString() },
                    date.year,
                    date.monthValue - 1,
                    date.dayOfMonth,
                ).show()
            },
        ) {
            Text("考试日期：${date}")
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Subject.ORDER.forEach { subject ->
                    if (subject.hasAssigned) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            NumberField(
                                draft = draft,
                                subject = subject,
                                kind = DraftField.RAW,
                                label = "${subject.label} 卷面",
                                modifier = Modifier.weight(1f),
                            )
                            NumberField(
                                draft = draft,
                                subject = subject,
                                kind = DraftField.ASSIGNED,
                                label = "${subject.label} 赋分",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        NumberField(
                            draft = draft,
                            subject = subject,
                            kind = DraftField.RAW,
                            label = "${subject.label}（满分 ${subject.fullScore}）",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // 错误提示的高度变化用动画撑开，避免整列内容"跳"一下。
        val errorMessage = error
        AnimatedVisibility(
            visible = errorMessage != null,
            enter = fadeIn(animationSpec = tween(motionDuration(Motion.Fast))) +
                expandVertically(animationSpec = tween(motionDuration(Motion.Fast))),
            exit = fadeOut(animationSpec = tween(motionDuration(Motion.Fast))) +
                shrinkVertically(animationSpec = tween(motionDuration(Motion.Fast))),
        ) {
            Text(
                text = errorMessage.orEmpty(),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Button(
            onClick = {
                val result = buildSheet(date, draft)
                when (result) {
                    is SheetResult.Error -> error = result.message
                    is SheetResult.Ok -> {
                        error = null
                        scope.launch {
                            repository.update { data -> data.copy(sheets = data.sheets + result.sheet.toDto()) }
                            runCatching { WidgetUpdater.refreshAll(context) }
                            onSaved()
                        }
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存这次成绩")
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "提示：赋分取决于全省排名，学校给的是赋分就直接填赋分；只有卷面分时，赋分可以先不填。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 单个数字输入框。
 *
 * 关键点：[draft] 的 map 只在本函数内部读（`map[subject]`），父级不读，
 * 所以一次按键的重组范围就被限制在这一个输入框上。
 */
@Composable
private fun NumberField(
    draft: EntryDraft,
    subject: Subject,
    kind: DraftField,
    label: String,
    modifier: Modifier = Modifier,
) {
    val map = draft.field(kind)
    val value = map[subject].orEmpty()
    OutlinedTextField(
        value = value,
        onValueChange = { input -> map[subject] = input.filter { it.isDigit() }.take(3) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

private sealed interface SheetResult {
    data class Ok(val sheet: ScoreSheet) : SheetResult
    data class Error(val message: String) : SheetResult
}

/** 只在点击"保存"时调用（不在组合期跑），所以这里读 draft 的 map 不会产生订阅。 */
private fun buildSheet(date: LocalDate, draft: EntryDraft): SheetResult {
    val scores = mutableMapOf<Subject, SubjectScore>()
    Subject.ORDER.forEach { subject ->
        val raw = draft.raw[subject]?.toIntOrNull()
            ?: return SheetResult.Error("请填写${subject.label}的卷面分")
        if (raw !in 0..subject.fullScore) {
            return SheetResult.Error("${subject.label} 应在 0..${subject.fullScore} 之间")
        }
        val assigned = if (subject.hasAssigned) {
            val text = draft.assigned[subject].orEmpty()
            if (text.isBlank()) null else text.toIntOrNull()
                ?: return SheetResult.Error("${subject.label}赋分格式不对")
        } else {
            null
        }
        if (assigned != null && assigned !in 0..subject.fullScore) {
            return SheetResult.Error("${subject.label} 赋分应在 0..${subject.fullScore} 之间")
        }
        scores[subject] = SubjectScore(subject = subject, raw = raw, assigned = assigned)
    }
    return SheetResult.Ok(
        ScoreSheet(
            id = UUID.randomUUID().toString(),
            date = date,
            scores = scores,
            note = "",
        ),
    )
}
