@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package app.daylist.ui

import android.app.DatePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.daylist.data.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable fun PriorityBadge(task: Task) {
    val ink = when (task.priority) { "상" -> MaterialTheme.colorScheme.primary; "중" -> MaterialTheme.colorScheme.onSurface; else -> MaterialTheme.colorScheme.onSurfaceVariant }
    Surface(color = ink.copy(alpha = .1f), shape = RoundedCornerShape(6.dp), modifier = Modifier.semantics { contentDescription = "중요도 ${task.priority ?: "미지정"}" }) {
        Text(task.priority ?: "미지정", Modifier.padding(horizontal = 7.dp, vertical = 4.dp), color = ink, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

fun LazyListScope.timelineBoard(
    tasks: List<Task>, first: LocalDate, days: Int, today: LocalDate, scroll: ScrollState,
    showCompleted: Boolean, onCompleted: () -> Unit, onFirst: (LocalDate) -> Unit, onDays: (Int) -> Unit,
    onEdit: (Task) -> Unit, onToggle: (Task) -> Unit, onImportant: (Task) -> Unit, pending: Set<String>,
    onMoveDate: (Task, LocalDate) -> Unit,
) {
    val eligible = tasks.filter { showCompleted || !it.completed }
    val dated = eligible.filter { TimelineGeometry.segment(it, first, days) != null }
        .sortedWith(compareBy<Task> { TaskDates.sortMillis(it.scheduleStart) }.thenBy { it.priorityRank }.thenBy { it.title })
    val cell = if (days == 7) 48.dp else 32.dp
    stickyHeader("timeline_axis") {
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).testTag("timeline_axis")) {
            val context = LocalContext.current
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(days == 7, { onDays(7) }, label = { Text("주") }, modifier = Modifier.testTag("timeline_week"))
                Spacer(Modifier.width(6.dp))
                FilterChip(days == 31, { onDays(31) }, label = { Text("월") }, modifier = Modifier.testTag("timeline_month"))
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onFirst(today) }, modifier = Modifier.testTag("timeline_today")) { Text("오늘") }
                FilterChip(showCompleted, onCompleted, label = { Text("완료 포함", fontSize = 11.sp) })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onFirst(first.minusDays(days.toLong())) }, modifier = Modifier.testTag("timeline_previous")) { Icon(Icons.Outlined.ChevronLeft, "이전 기간") }
                TextButton(onClick = {
                    DatePickerDialog(context, { _, y, m, d -> onFirst(LocalDate.of(y, m + 1, d)) }, first.year, first.monthValue - 1, first.dayOfMonth).show()
                }, modifier = Modifier.weight(1f)) {
                    Text("${first.format(DateTimeFormatter.ofPattern("yyyy.M.d"))} – ${first.plusDays(days - 1L).format(DateTimeFormatter.ofPattern("M.d"))}", fontSize = 12.sp)
                }
                IconButton(onClick = { onFirst(first.plusDays(days.toLong())) }, modifier = Modifier.testTag("timeline_next")) { Icon(Icons.Outlined.ChevronRight, "다음 기간") }
            }
            Text("막대를 길게 눌러 좌우로 끌면 할 날짜가 바뀌어요", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp))
            Row(Modifier.fillMaxWidth().height(48.dp)) {
                Box(Modifier.width(124.dp).fillMaxHeight(), contentAlignment = Alignment.CenterStart) { Text("할 일 · ${dated.size}", fontSize = 12.sp, fontWeight = FontWeight.Medium) }
                Row(Modifier.weight(1f).horizontalScroll(scroll).testTag("timeline_horizontal")) {
                    repeat(days) { index ->
                        val day = first.plusDays(index.toLong())
                        Column(Modifier.width(cell).fillMaxHeight().background(if (day == today) MaterialTheme.colorScheme.primaryContainer else Color.Transparent), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text(day.dayOfMonth.toString(), fontSize = 12.sp, fontWeight = if (day == today) FontWeight.Bold else FontWeight.Normal)
                            Text(listOf("월", "화", "수", "목", "금", "토", "일")[day.dayOfWeek.value - 1], fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
    if (dated.isEmpty()) item("timeline_empty") {
        Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("이 기간에는 일정이 없어요", fontSize = 14.sp)
            val nearest = eligible.filter { it.scheduleStart != null }.minByOrNull { kotlin.math.abs((TaskDates.date(it.scheduleStart) ?: today).toEpochDay() - first.toEpochDay()) }
            if (nearest != null) TextButton(onClick = { onFirst(TaskDates.date(nearest.scheduleStart) ?: today) }) { Text("가까운 일정으로 이동") }
        }
    }
    items(dated, key = { "timeline:${it.id}" }) { task ->
        val context = LocalContext.current
        val segment = TimelineGeometry.segment(task, first, days)!!
        val step = with(LocalDensity.current) { cell.toPx() }
        val moveDate by rememberUpdatedState(onMoveDate)
        var drag by remember(task.id) { mutableFloatStateOf(0f) }
        val line = MaterialTheme.colorScheme.outlineVariant
        val todayColor = MaterialTheme.colorScheme.primary.copy(alpha = .12f)
        val bar = if (task.completed) MaterialTheme.colorScheme.surfaceVariant else when (task.priority) {
            "상" -> MaterialTheme.colorScheme.primary
            "하" -> MaterialTheme.colorScheme.outlineVariant
            else -> MaterialTheme.colorScheme.primaryContainer
        }
        val text = if (task.priority == "상" && !task.completed) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
        Row(Modifier.fillMaxWidth().height(72.dp).testTag("timeline_row_${task.id}")) {
            Row(Modifier.width(124.dp).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onToggle(task) }, modifier = Modifier.size(32.dp).testTag("timeline_check_${task.id}")) {
                    Icon(if (task.completed) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, "${task.title} 완료 상태", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f).fillMaxHeight().clickable {
                    context.startActivity(app.daylist.TaskDetailActivity.intent(context, task.id))
                }.padding(end = 6.dp), verticalArrangement = Arrangement.Center) {
                    Text(task.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 11.sp, lineHeight = 15.sp, textDecoration = if (task.completed) TextDecoration.LineThrough else TextDecoration.None)
                    if (task.hasPriority) Text("중요도 ${task.priority ?: "미지정"}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else if (task.important) Text("★ 중요", fontSize = 9.sp, color = MaterialTheme.colorScheme.primary)
                    Text(TaskDates.label(task), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Box(Modifier.weight(1f).horizontalScroll(scroll)) {
                Box(Modifier.width(cell * days).fillMaxHeight()) {
                    Canvas(Modifier.matchParentSize()) {
                        val step = cell.toPx()
                        val todayIndex = today.toEpochDay() - first.toEpochDay()
                        if (todayIndex in 0 until days.toLong()) drawRect(todayColor, topLeft = Offset(todayIndex * step, 0f), size = androidx.compose.ui.geometry.Size(step, size.height))
                        repeat(days + 1) { drawLine(line.copy(alpha = .5f), Offset(it * step, 0f), Offset(it * step, size.height), 1f) }
                        drawLine(line.copy(alpha = .4f), Offset(0f, size.height), Offset(size.width, size.height), 1f)
                    }
                    Box(Modifier.offset(x = cell * segment.offset.toFloat(), y = 17.dp).width((cell * segment.length.toFloat()).coerceAtLeast(6.dp)).height(38.dp)
                        .graphicsLayer { translationX = drag }
                        .pointerInput(task.id, task.scheduleStart, step) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { drag = 0f }, onDragCancel = { drag = 0f },
                                onDragEnd = {
                                    val shift = (drag / step).roundToInt().toLong()
                                    drag = 0f
                                    val start = TaskDates.date(task.scheduleStart)
                                    if (shift != 0L && start != null) moveDate(task, start.plusDays(shift))
                                },
                                onDrag = { change, distance -> change.consume(); drag += distance.x }
                            )
                        }.clip(RoundedCornerShape(7.dp)).background(bar).clickable { onEdit(task) }
                        .semantics { contentDescription = "${task.title}, ${TimelineGeometry.label(task)}" }.testTag("timeline_bar_${task.id}"), contentAlignment = Alignment.CenterStart) {
                        Text((if (segment.before) "‹ " else "") + task.title + if (segment.after) " ›" else "", color = text, fontSize = 11.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp))
                    }
                }
            }
        }
    }
    val undated = eligible.filter { it.scheduleStart == null }
    if (undated.isNotEmpty()) {
        item("undated_label") { Text("날짜 없음 · ${undated.size}", Modifier.padding(top = 24.dp, bottom = 12.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(undated, key = { "undated:${it.id}" }) { TaskRow(it, it.id in pending, onToggle, onEdit, onImportant) }
    }
}
