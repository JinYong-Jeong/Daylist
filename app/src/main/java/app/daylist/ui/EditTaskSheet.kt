@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.daylist.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.daylist.data.Task
import app.daylist.data.TaskDates
import java.time.*

@Composable fun EditTaskSheet(task: Task, onDismiss: () -> Unit, onSave: (String, String?, String?) -> Unit,
    creating: Boolean = false, saving: Boolean = false, creationUncertain: Boolean = false,
    onAttach: (String) -> Unit = {}, onRetryCreation: () -> Unit = {}) {
    val context = LocalContext.current
    var title by remember(task.id) { mutableStateOf(task.title) }
    var start by remember(task.id) { mutableStateOf(task.start) }
    var end by remember(task.id) { mutableStateOf(task.end) }
    var allDay by remember(task.id) { mutableStateOf(task.start == null || task.start.length == 10) }
    var rangePicker by remember { mutableStateOf(false) }
    var retryConfirmation by remember { mutableStateOf(false) }
    var pageLink by remember { mutableStateOf("") }
    val invalidRange = start != null && end != null && TaskDates.sortMillis(end) < TaskDates.sortMillis(start)
    fun encode(date: LocalDate, time: LocalTime?) = if (time == null) date.toString() else date.atTime(time).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()
    fun changeDay(value: String?, isEnd: Boolean) {
        val date = TaskDates.date(value) ?: TaskDates.date(start) ?: LocalDate.now()
        DatePickerDialog(context, { _, year, month, day ->
            val chosen = encode(LocalDate.of(year, month + 1, day), if (allDay) null else TaskDates.time(value)?.let { LocalTime.parse(it) } ?: LocalTime.of(9,0))
            if (isEnd) end = chosen else {
                start = chosen
                if (end != null && TaskDates.sortMillis(end) < TaskDates.sortMillis(chosen)) end = chosen
            }
        }, date.year, date.monthValue - 1, date.dayOfMonth).show()
    }
    fun changeTime(value: String?, isEnd: Boolean) {
        val clock = TaskDates.time(value)?.let { LocalTime.parse(it) } ?: LocalTime.of(9,0)
        TimePickerDialog(context, { _, hour, minute ->
            val chosen = encode(TaskDates.date(value) ?: LocalDate.now(), LocalTime.of(hour, minute))
            if (isEnd) end = chosen else start = chosen
        }, clock.hour, clock.minute, true).show()
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 24.dp).padding(bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (creating) "새로운 할 일" else "작은 일 다듬기", style = MaterialTheme.typography.headlineMedium)
            OutlinedTextField(title, { if (it.length <= 2000) title = it }, label = { Text("제목") }, placeholder = { Text("어떤 일을 할까요?") }, modifier = Modifier.fillMaxWidth().testTag("edit_title"), shape = RoundedCornerShape(16.dp), maxLines = 3)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("오늘" to 0L, "내일" to 1L).forEach { (label, days) ->
                    FilterChip(selected = allDay && start == LocalDate.now().plusDays(days).toString() && (end == null || end == start),
                        onClick = { start = LocalDate.now().plusDays(days).toString(); end = start; allDay = true }, label = { Text(label) }, modifier = Modifier.testTag("quick_day_$days"))
                }
                OutlinedButton(onClick = { rangePicker = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("pick_range")) { Text("기간 선택") }
            }
            DateLine("부터", start, onDate = { changeDay(start, false) }, onTime = if (!allDay && start != null) { { changeTime(start, false) } } else null)
            if (start != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("종일", modifier = Modifier.weight(1f))
                    Switch(allDay, { value ->
                        allDay = value
                        start = TaskDates.date(start)?.let { encode(it, if (value) null else LocalTime.of(9,0)) }
                        end = TaskDates.date(end)?.let { encode(it, if (value) null else LocalTime.of(10,0)) }
                    })
                }
                DateLine("까지", end, onDate = { changeDay(end, true) }, onTime = if (!allDay && end != null) { { changeTime(end, true) } } else null)
                Row {
                    TextButton(onClick = { start = null; end = null; allDay = true }) { Text("날짜 지우기", fontSize = 12.sp) }
                    if (end != null) TextButton(onClick = { end = null }) { Text("종료만 지우기", fontSize = 12.sp) }
                }
            }
            if (invalidRange) Text("종료 날짜·시간은 시작 이후로 선택해 주세요.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            Button(onClick = { onSave(title, start, end) }, enabled = title.isNotBlank() && !invalidRange && !saving, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("save_task"), shape = RoundedCornerShape(16.dp)) { Text(if (saving) "저장 중…" else if (creating) "할 일 추가" else "변경 저장") }
            Text("네트워크가 없어도 기기에 먼저 저장합니다.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (creationUncertain) {
                HorizontalDivider()
                Text("Notion 생성 결과 확인", style = MaterialTheme.typography.titleMedium)
                Text("전송 중 연결이 끊겨 생성 결과를 확인하지 못했습니다. Notion에 이미 있다면 해당 할 일 페이지 링크를 연결하세요. 아직 없다면 다시 전송할 수 있습니다.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(pageLink, { pageLink = it }, label = { Text("이미 생성된 Notion 페이지 링크") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedButton(onClick = { onAttach(pageLink) }, enabled = pageLink.isNotBlank() && !saving) { Text("기존 페이지 연결") }
                TextButton(onClick = { retryConfirmation = true }, enabled = !saving) { Text("Notion에 없어요 · 다시 전송") }
            }
            if (task.url.startsWith("https://")) TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(task.url))) }, modifier = Modifier.fillMaxWidth()) {
                Text("Notion에서 열기"); Spacer(Modifier.width(6.dp)); Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(16.dp))
            }
        }
    }
    if (retryConfirmation) AlertDialog(onDismissRequest = { retryConfirmation = false }, title = { Text("새 할 일을 다시 전송할까요?") },
        text = { Text("Notion에 이미 생성되어 있으면 중복 항목이 생길 수 있습니다. Notion에서 확인한 뒤 진행해 주세요.") },
        confirmButton = { TextButton(onClick = { retryConfirmation = false; onRetryCreation() }) { Text("확인했어요 · 전송") } },
        dismissButton = { TextButton(onClick = { retryConfirmation = false }) { Text("취소") } })
    if (rangePicker) {
        fun utcMillis(date: LocalDate?) = date?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        val state = rememberDateRangePickerState(initialSelectedStartDateMillis = utcMillis(TaskDates.date(start)),
            initialSelectedEndDateMillis = utcMillis(TaskDates.date(end)))
        Dialog(onDismissRequest = { rangePicker = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxWidth().fillMaxHeight(.9f).padding(12.dp), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.background) {
                Column {
                    DateRangePicker(state, Modifier.weight(1f), title = { Text("언제부터 언제까지", Modifier.padding(start = 24.dp, top = 18.dp)) }, showModeToggle = false)
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { rangePicker = false }) { Text("취소") }
                        Button(enabled = state.selectedStartDateMillis != null && state.selectedEndDateMillis != null, onClick = {
                            val from = Instant.ofEpochMilli(state.selectedStartDateMillis!!).atZone(ZoneOffset.UTC).toLocalDate()
                            val to = Instant.ofEpochMilli(state.selectedEndDateMillis!!).atZone(ZoneOffset.UTC).toLocalDate()
                            start = encode(from, if (allDay) null else TaskDates.time(start)?.let(LocalTime::parse) ?: LocalTime.of(9, 0))
                            end = encode(to, if (allDay) null else TaskDates.time(end)?.let(LocalTime::parse) ?: LocalTime.of(10, 0))
                            rangePicker = false
                        }) { Text("기간 적용") }
                    }
                }
            }
        }
    }
}
@Composable private fun DateLine(label: String, value: String?, onDate: () -> Unit, onTime: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.CalendarToday, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, Modifier.padding(start = 10.dp).weight(1f), fontSize = 14.sp)
        TextButton(onClick = onDate) { Text(TaskDates.date(value)?.toString() ?: "날짜 추가", fontSize = 13.sp) }
        if (onTime != null) TextButton(onClick = onTime) { Text(TaskDates.time(value) ?: "09:00", fontSize = 13.sp) }
    }
}
