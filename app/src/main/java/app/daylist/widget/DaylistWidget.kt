package app.daylist.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.*
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.layout.*
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.*
import androidx.glance.color.ColorProvider
import app.daylist.MainActivity
import app.daylist.TaskDetailActivity
import app.daylist.data.DaylistSchedule
import app.daylist.data.Task
import app.daylist.data.TaskDates
import app.daylist.daylist
import app.daylist.sync.SyncScheduler
import app.daylist.sync.Surfaces
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.CancellationException

private val expandedTask = stringPreferencesKey("expandedScheduleTask")
private val overdueView = booleanPreferencesKey("showOverdue")
private val lastMessage = stringPreferencesKey("scheduleMessage")
private val messageTask = stringPreferencesKey("scheduleMessageTask")
private val undoTask = stringPreferencesKey("undoScheduleTask")
private val taskExtra = ActionParameters.Key<String>("taskId")
private val createExtra = ActionParameters.Key<Boolean>("createTask")
private val choiceParam = ActionParameters.Key<String>("scheduleChoice")
private val shortDate = DateTimeFormatter.ofPattern("M/d")
private val ink = ColorProvider(Color(0xFF34281F), Color(0xFFF0E6DC))
private val muted = ColorProvider(Color(0xFF78695D), Color(0xFFC0AE9C))
private val accent = ColorProvider(Color(0xFF765342), Color(0xFFDEB997))

class ChecklistWidget : DaylistWidget()
class ChecklistReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = ChecklistWidget() }

open class DaylistWidget() : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        SyncScheduler.midnight(context)
        val dao = context.daylist.database.tasks()
        val initialTasks = dao.allTasks()
        val initialEdits = dao.edits()
        val initialSync = dao.sync()
        provideContent {
            // updateAll does not restart provideGlance while its session is alive.
            // Observe Room inside that bounded session so checks and network results render immediately.
            val allTasks by remember(dao) { dao.observeTasks() }.collectAsState(initialTasks)
            val edits by remember(dao) { dao.observeEdits() }.collectAsState(initialEdits)
            val sync by remember(dao) { dao.observeSync() }.collectAsState(initialSync)
            val revision by Surfaces.revision.collectAsState()
            val today = remember(revision) { LocalDate.now() }
            val showCompleted by context.daylist.settings.showCompletedFlow.collectAsState()
            val state = currentState<Preferences>()
            val overdue = allTasks.filter { TaskDates.overdue(it, today) }
            val showingOverdue = state[overdueView] == true
            val tasks = (if (showingOverdue) overdue else allTasks.filter { TaskDates.onDay(it, today) && (showCompleted || !it.completed) })
                .sortedWith(TaskDates.checklistOrdering(today))
            val waiting = edits.size
            val lastSync = sync?.lastSuccess ?: 0
            val configured = context.daylist.settings.hasConnection || context.daylist.settings.demo
            val demo = context.daylist.settings.demo
            val bodySize = listOf(12, 14, 17)[context.daylist.settings.widgetTextSize]
            Column(GlanceModifier.fillMaxSize().background(ColorProvider(Color(0xFFFAF4EC), Color(0xFF2A221D))).cornerRadius(24.dp).padding(12.dp)) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>())) {
                        Text(if (showingOverdue) "기한 지남" else "daylist.  체크리스트", style = TextStyle(color = ink, fontWeight = FontWeight.Bold, fontSize = (bodySize + 2).sp), maxLines = 1)
                        Text(today.format(DateTimeFormatter.ofPattern("M월 d일")) + if (demo) " · 예시" else " · ${tasks.count { !it.completed }}개 남음", style = TextStyle(color = muted, fontSize = (bodySize - 3).sp), maxLines = 1)
                    }
                    if (configured) Image(ImageProvider(app.daylist.R.drawable.ic_widget_add), "할 일 추가",
                        GlanceModifier.size(40.dp).clickable(actionStartActivity<MainActivity>(actionParametersOf(createExtra to true))).padding(8.dp), colorFilter = ColorFilter.tint(accent))
                    Image(ImageProvider(if (showCompleted) app.daylist.R.drawable.ic_visibility else app.daylist.R.drawable.ic_visibility_off),
                        contentDescription = if (showCompleted) "완료 항목 숨기기" else "완료 항목 보이기",
                        modifier = GlanceModifier.size(40.dp).clickable(actionRunCallback<CompletedVisibilityAction>()).padding(8.dp), colorFilter = ColorFilter.tint(muted))
                    Text("↻", modifier = GlanceModifier.padding(10.dp).clickable(actionRunCallback<RefreshAction>()), style = TextStyle(color = ink, fontSize = 24.sp))
                }
                if (configured && (overdue.isNotEmpty() || showingOverdue)) {
                    Text(if (showingOverdue) "‹ 오늘 목록" else "기한 지남 ${overdue.size}건 ›",
                        modifier = GlanceModifier.clickable(actionRunCallback<WidgetFilterAction>()).padding(vertical = 4.dp),
                        style = TextStyle(color = accent, fontSize = (bodySize - 1).sp))
                }
                if (!configured) {
                    Text("Notion을 연결하고\n하루의 흐름을 담아보세요.", GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>()), style = TextStyle(color = muted))
                } else if (tasks.isEmpty()) {
                    Text(if (showingOverdue) "기한이 지난 할 일이 없어요" else "일정이 없는 여유로운 하루", GlanceModifier.defaultWeight(), style = TextStyle(color = muted, fontSize = bodySize.sp))
                } else {
                    androidx.glance.appwidget.lazy.LazyColumn(GlanceModifier.defaultWeight()) {
                        // Keep each RemoteViews row attached to its task when checks or stars reorder it.
                        items(tasks.size, itemId = { index ->
                            java.util.UUID.nameUUIDFromBytes(tasks[index].id.toByteArray(Charsets.UTF_8)).mostSignificantBits and Long.MAX_VALUE
                        }) { index ->
                            val task = tasks[index]
                            Column(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                if (index > 0 && (TaskDates.dueToday(tasks[index - 1], today) != TaskDates.dueToday(task, today) || tasks[index - 1].pinned && !tasks[index - 1].completed && !(task.pinned && !task.completed))) {
                                    Spacer(GlanceModifier.height(6.dp))
                                    Box(GlanceModifier.fillMaxWidth().height(1.dp).background(ColorProvider(Color(0xFFD1BEAD), Color(0xFF5F4A3A)))) {}
                                    Spacer(GlanceModifier.height(6.dp))
                                }
                                if (index == 0 && TaskDates.dueToday(task, today)) Text("오늘까지", style = TextStyle(color = accent, fontWeight = FontWeight.Bold, fontSize = (bodySize - 2).sp))
                                WidgetTaskRow(task, bodySize, state[expandedTask] == task.id)
                            }
                        }
                    }
                }
                val message = state[lastMessage]
                val recentId = state[messageTask]
                if (configured && message != null && recentId != null && allTasks.any { it.id == recentId }) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, GlanceModifier.defaultWeight().clickable(actionStartActivity<TaskDetailActivity>(actionParametersOf(taskExtra to recentId))),
                            style = TextStyle(color = accent, fontSize = (bodySize - 2).sp), maxLines = 2)
                        val undoId = state[undoTask]
                        if (undoId != null && allTasks.any { it.id == undoId && it.canUndoSchedule }) {
                            ScheduleChoice("되돌리기", undoId, "undo", bodySize)
                        }
                    }
                }
                Spacer(GlanceModifier.height(6.dp))
                val status = when {
                    waiting > 0 -> "기기에 저장됨 · $waiting 개 전송 대기"
                    demo -> "예시 데이터 · 기기에서만 저장"
                    lastSync > 0 -> "동기화 " + java.time.Instant.ofEpochMilli(lastSync).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M/d HH:mm"))
                    else -> "앱을 열어 연결해 주세요"
                }
                Text(status, style = TextStyle(color = muted, fontSize = (bodySize - 4).coerceAtLeast(9).sp), maxLines = 1)
            }
        }
    }
    companion object {
        val PageId = ActionParameters.Key<String>("pageId")
    }
}

@Composable
private fun WidgetTaskRow(task: Task, bodySize: Int, expanded: Boolean) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CheckBox(checked = task.completed, text = "",
            modifier = GlanceModifier.width(38.dp).height(44.dp).semantics { contentDescription = "${task.title} 완료 체크" },
            colors = CheckboxDefaults.colors(checkedColor = accent, uncheckedColor = muted),
            onCheckedChange = actionRunCallback<CheckAction>(actionParametersOf(DaylistWidget.PageId to task.id)))
        Column(GlanceModifier.defaultWeight().clickable(actionStartActivity<TaskDetailActivity>(actionParametersOf(taskExtra to task.id))).padding(vertical = 4.dp)) {
            val marker = if (task.hasPriority) "[${task.priority ?: "미지정"}] " else if (task.important) "★ " else ""
            Text(marker + task.title, style = TextStyle(color = if (task.completed) muted else ink, fontSize = bodySize.sp), maxLines = 2)
            val period = TaskDates.period(task.copy(start = task.scheduleStart, end = task.scheduleEnd))
            val planLabel = if (task.plannedStart == null) period else "예정 $period"
            Text(planLabel, style = TextStyle(color = muted, fontSize = (bodySize - 3).sp), maxLines = 2)
            if (task.plannedStart != null) {
                val deadline = TaskDates.date(task.end ?: task.start)
                if (deadline != null) Text("원래 마감 ${deadline.format(shortDate)}",
                    style = TextStyle(color = muted, fontSize = (bodySize - 3).sp), maxLines = 1)
            }
        }
        if (!task.completed) {
            Image(ImageProvider(app.daylist.R.drawable.ic_widget_calendar), "${task.title} 일정 변경",
                GlanceModifier.size(40.dp).clickable(actionRunCallback<WidgetDateMenuAction>(actionParametersOf(DaylistWidget.PageId to task.id))).padding(10.dp),
                colorFilter = ColorFilter.tint(accent))
        }
    }
    if (expanded && !task.completed) {
        Row(GlanceModifier.fillMaxWidth().padding(start = 38.dp), verticalAlignment = Alignment.CenterVertically) {
            ScheduleChoice("내일", task.id, "tomorrow", bodySize)
            ScheduleChoice("다음 주 월요일", task.id, "monday", bodySize)
        }
    }
}

@Composable
private fun ScheduleChoice(label: String, taskId: String, choice: String, bodySize: Int) {
    Text(label, modifier = GlanceModifier.clickable(actionRunCallback<WidgetScheduleAction>(
        actionParametersOf(DaylistWidget.PageId to taskId, choiceParam to choice))).padding(horizontal = 8.dp, vertical = 6.dp),
        style = TextStyle(color = accent, fontWeight = FontWeight.Bold, fontSize = (bodySize - 1).sp))
}

private suspend fun changeWidget(context: Context, id: GlanceId, change: (MutablePreferences) -> Unit) {
    updateAppWidgetState(context, id) { change(it) }
    ChecklistWidget().update(context, id)
}

class WidgetFilterAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        changeWidget(context, glanceId) {
            it[overdueView] = !(it[overdueView] ?: false)
            it.remove(expandedTask)
        }
    }
}

class WidgetDateMenuAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[DaylistWidget.PageId] ?: return
        changeWidget(context, glanceId) {
            if (it[expandedTask] == id) it.remove(expandedTask) else it[expandedTask] = id
        }
    }
}

class WidgetScheduleAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[DaylistWidget.PageId] ?: return
        val choice = parameters[choiceParam] ?: return
        val schedule = DaylistSchedule(context)
        try {
            val title = context.daylist.database.tasks().task(id)?.title ?: error("항목을 찾을 수 없어요")
            val message = if (choice == "undo") {
                schedule.undo(id)
                "‘$title’ 일정을 되돌렸어요"
            } else {
                val today = LocalDate.now()
                val target = when (choice) {
                    "tomorrow" -> today.plusDays(1)
                    "monday" -> today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
                    else -> return
                }
                schedule.defer(id, target)
                "${target.format(shortDate)} 예정 · $title"
            }
            changeWidget(context, glanceId) {
                it.remove(expandedTask)
                it[lastMessage] = message
                it[messageTask] = id
                if (choice == "undo") it.remove(undoTask) else it[undoTask] = id
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            changeWidget(context, glanceId) {
                it[lastMessage] = e.localizedMessage ?: "일정을 변경하지 못했어요"
                it[messageTask] = id
            }
        }
    }
}
class CheckAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[DaylistWidget.PageId] ?: return
        try { context.daylist.repository.toggleCompleted(id) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { app.daylist.sync.Surfaces.update(context) }
    }
}
class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        app.daylist.sync.Surfaces.update(context)
        SyncScheduler.now(context)
    }
}

class CompletedVisibilityAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val settings = context.daylist.settings
        settings.showCompleted = !settings.showCompleted
        Surfaces.update(context)
    }
}
