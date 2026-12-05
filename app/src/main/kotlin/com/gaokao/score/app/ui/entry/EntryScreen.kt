package com.gaokao.score.app.ui.entry

import android.app.DatePickerDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gaokao.score.app.data.AppRepository
import com.gaokao.score.app.data.ScoreService
import com.gaokao.score.app.data.toDto
import com.gaokao.score.app.widget.WidgetUpdater
import com.gaokao.score.core.ScoreSheet
import com.gaokao.score.core.Subject
import com.gaokao.score.core.SubjectScore
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.launch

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

    val latest = snapshot.latest
    val rawText = remember {
        mutableStateMapOf<Subject, String>().apply {
            Subject.ORDER.forEach { subject ->
                val value = latest?.scoreOf(subject)?.raw
                put(subject, value?.toString() ?: "")
            }
        }
    }
    val assignedText = remember {
        mutableStateMapOf<Subject, String>().apply {
            listOf(Subject.CHEMISTRY, Subject.GEOGRAPHY).forEach { subject ->
                val value = latest?.scoreOf(subject)?.assigned
                put(subject, value?.toString() ?: "")
            }
        }
    }
    var date by remember { mutableStateOf(LocalDate.now()) }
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
                    { _, year, month, day -> date = LocalDate.of(year, month + 1, day) },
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
                                value = rawText[subject].orEmpty(),
                                onValueChange = { rawText[subject] = it },
                                label = "${subject.label} 卷面",
                                modifier = Modifier.weight(1f),
                            )
                            NumberField(
                                value = assignedText[subject].orEmpty(),
                                onValueChange = { assignedText[subject] = it },
                                label = "${subject.label} 赋分",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        NumberField(
                            value = rawText[subject].orEmpty(),
                            onValueChange = { rawText[subject] = it },
                            label = "${subject.label}（满分 ${subject.fullScore}）",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        error?.let {
            Text(text = it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }

        Button(
            onClick = {
                val result = buildSheet(date, rawText, assignedText)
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

@Composable
private fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { input -> onValueChange(input.filter { it.isDigit() }.take(3)) },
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

private fun buildSheet(
    date: LocalDate,
    rawText: Map<Subject, String>,
    assignedText: Map<Subject, String>,
): SheetResult {
    val scores = mutableMapOf<Subject, SubjectScore>()
    Subject.ORDER.forEach { subject ->
        val raw = rawText[subject]?.toIntOrNull()
            ?: return SheetResult.Error("请填写${subject.label}的卷面分")
        if (raw !in 0..subject.fullScore) {
            return SheetResult.Error("${subject.label} 应在 0..${subject.fullScore} 之间")
        }
        val assigned = if (subject.hasAssigned) {
            val text = assignedText[subject].orEmpty()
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
