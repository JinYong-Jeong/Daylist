@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.daylist.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.daylist.data.*
import kotlinx.coroutines.delay
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable fun DaylistRoot(vm: DaylistViewModel = viewModel(), createRequest: Int = 0) {
    val showCompleted by vm.app.settings.showCompletedFlow.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val edits by vm.edits.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    val syncing by vm.repository.syncing.collectAsStateWithLifecycle()
    val configVersion by vm.repository.configurationVersion.collectAsStateWithLifecycle()
    var theme by remember { mutableStateOf(vm.app.settings.theme) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var connection by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Task?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val configured = remember(configVersion) { vm.app.settings.hasConnection || vm.app.settings.demo }
    val demo = remember(configVersion) { vm.app.settings.demo }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(createRequest, configured) {
        if (createRequest > 0 && configured) creating = true
    }
    LaunchedEffect(vm) {
        vm.notices.collect { notice ->
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(notice.message, if (notice.undoId != null) "되돌리기" else null, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed && notice.undoId != null) vm.action {
                if (notice.undoPlan) DaylistSchedule(vm.app).undo(notice.undoId)
                else vm.repository.setCompleted(notice.undoId, notice.undoValue)
            }
        }
    }
    DaylistTheme(theme) {
        Scaffold(containerColor = MaterialTheme.colorScheme.background, snackbarHost = { SnackbarHost(snackbar) }, floatingActionButton = {
            if (configured) ExtendedFloatingActionButton(onClick = { creating = true }, modifier = Modifier.testTag("add_task"),
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("할 일 추가") })
        }) { insets ->
            Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
                if (configured) HomeScreen(tasks, edits, sync, syncing, demo, showCompleted,
                    onShowCompleted = { vm.app.settings.showCompleted = !showCompleted; vm.action { app.daylist.sync.Surfaces.update(vm.app) } },
                    onToggle = vm::toggle, onEdit = { editing = it }, onSettings = { settings = true },
                    onImportant = { task -> vm.action { vm.repository.setImportant(task.id, !task.important) } },
                    onMoveDate = { task, date -> vm.action {
                        DaylistSchedule(vm.app).defer(task.id, date)
                        vm.notices.emit(Notice("할 날짜를 ${date.monthValue}월 ${date.dayOfMonth}일로 옮겼어요.", task.id, undoPlan = true))
                    } },
                    onReorder = { ids ->
                        try { vm.repository.reorderTasks(ids) }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { vm.notices.emit(Notice(e.message ?: "순서를 저장하지 못했습니다.")) }
                    },
                    onRefresh = { vm.action { vm.repository.refresh(); vm.notices.emit(Notice(if (demo) "예시 데이터는 기기에 저장되어 있어요." else "연결되면 최신 내용을 가져옵니다.")) } },
                    onConnect = { connection = true })
                else WelcomeScreen(onConnect = { connection = true }, onDemo = { vm.action { vm.repository.startDemo() } })
            }
        }
        if (settings) SettingsSheet(vm, theme, onTheme = { theme = it; vm.app.settings.theme = it }, onConnect = { settings = false; connection = true }, onDismiss = { settings = false })
        if (connection) ConnectionSheet(vm, onDismiss = { connection = false })
        if (creating) {
            val draft = remember { Task("new", "", start = LocalDate.now().toString(), end = LocalDate.now().toString()) }
            EditTaskSheet(draft, creating = true, saving = saving, onDismiss = { if (!saving) creating = false }, onSave = { title, start, end ->
                if (!saving) { saving = true; vm.action {
                    try { vm.repository.createTask(title, start, end); creating = false; vm.notices.emit(Notice("새 할 일을 저장했어요.")) }
                    finally { saving = false }
                } }
            })
        }
        editing?.let { task -> EditTaskSheet(task, saving = saving, onDismiss = { if (!saving) editing = null }, onSave = { title, start, end ->
            if (!saving) { saving = true; vm.action {
                try { vm.repository.editTask(task, title, start, end); editing = null; vm.notices.emit(Notice("변경 내용을 저장했어요.")) }
                finally { saving = false }
            } }
        }, creationUncertain = edits.any { it.pageId == task.id && it.kind == "CREATE" && it.started && it.error != null },
            onAttach = { link -> vm.action { vm.repository.attachCreation(task.id, link); editing = null; vm.notices.emit(Notice("Notion 페이지를 연결했어요.")) } },
            onRetryCreation = { vm.action { vm.repository.retryCreation(task.id); editing = null } }) }
    }
}

@Composable private fun WelcomeScreen(onConnect: () -> Unit, onDemo: () -> Unit) {
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp)) {
        Brand()
        Spacer(Modifier.height(68.dp))
        Text("LESS NOISE, MORE DAY.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text("할 일은 Notion에.\n하루는 가볍게.", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(18.dp))
        Text("익숙한 할 일 목록을\n체크리스트와 타임라인으로 만나보세요.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(40.dp))
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text("하루를 채우는 작은 일들", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp)); Text("첫 번째 작은 성취", textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.primary)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.RadioButtonUnchecked, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp)); Text("나만의 속도로, 하나씩", color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Feature(Icons.Outlined.Widgets, "홈 위젯")
            Feature(Icons.Outlined.CloudDone, "Notion 동기화")
            Feature(Icons.Outlined.OfflinePin, "오프라인 저장")
        }
        Spacer(Modifier.height(40.dp))
        Button(onClick = onConnect, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp)) {
            Text("Notion 연결", fontWeight = FontWeight.SemiBold); Spacer(Modifier.width(12.dp)); Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(18.dp))
        }
        TextButton(onClick = onDemo, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("demo_button")) { Text("예시로 둘러보기") }
        Text("토큰은 이 기기에 암호화되어 저장됩니다.", Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun Feature(icon: ImageVector, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun Brand() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Check, null, Modifier.size(25.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(5.dp))
        Text("daylist.", fontSize = 23.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
    }
}

@Composable private fun HomeScreen(
    tasks: List<Task>, edits: List<PendingEdit>, sync: SyncState?, syncing: Boolean, demo: Boolean,
    showCompleted: Boolean, onShowCompleted: () -> Unit,
    onToggle: (Task) -> Unit, onEdit: (Task) -> Unit, onSettings: () -> Unit, onRefresh: () -> Unit, onConnect: () -> Unit,
    onImportant: (Task) -> Unit,
    onMoveDate: (Task, LocalDate) -> Unit,
    onReorder: suspend (List<String>) -> Unit,
) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { today = LocalDate.now(); delay(60_000) }
        }
    }
    val pending = remember(edits) { edits.mapTo(hashSetOf()) { it.pageId } }
    val todayTasks = remember(tasks, today) { tasks.filter { TaskDates.inToday(it, today) } }
    val completed = todayTasks.count { it.completed }
    val results = remember(tasks, filter, query, today, mode) {
        tasks.filter { task -> task.title.contains(query, ignoreCase = true) && when {
            mode == 1 -> true
            filter == 0 -> TaskDates.inToday(task, today)
            filter == 2 -> task.scheduleStart == null
            filter == 3 -> TaskDates.overdue(task, today)
            else -> true
        } }.sortedWith(if (mode == 0) TaskDates.checklistOrdering(today) else TaskDates.ordering)
    }
    val listState = rememberLazyListState()
    val reorder = rememberChecklistReorder(listState, results, onReorder).also { it.today = today }
    var firstEpoch by rememberSaveable { mutableLongStateOf(LocalDate.now().minusDays(1).toEpochDay()) }
    var days by rememberSaveable { mutableIntStateOf(7) }
    val timelineScroll = rememberScrollState()
    LaunchedEffect(firstEpoch, days) { timelineScroll.scrollTo(0) }
    val active = reorder.rows.filterNot { it.completed }
    val due = active.filter { TaskDates.dueToday(it, today) }
    val important = active.filter { it.pinned && !TaskDates.dueToday(it, today) }
    val regular = active.filter { !it.pinned && !TaskDates.dueToday(it, today) }
    val done = reorder.rows.filter { it.completed }
    LazyColumn(Modifier.widthIn(max = 680.dp).fillMaxSize().testTag("task_list").reorderGestures(reorder, mode == 0), state = listState, userScrollEnabled = reorder.dragging == null, contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 100.dp)) {
        item("toolbar") {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                Brand(); Spacer(Modifier.weight(1f))
                IconToggleButton(checked = showCompleted, onCheckedChange = { onShowCompleted() }, modifier = Modifier.testTag("completed_visibility")) {
                    Icon(if (showCompleted) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                        if (showCompleted) "완료 항목 숨기기" else "완료 항목 보이기", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Outlined.Search, "검색", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(onClick = onSettings, modifier = Modifier.testTag("settings_button")) { Icon(Icons.Outlined.Tune, "설정", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        item("heading") {
            Text(today.format(DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Text(if (mode == 0) "오늘의 작은 성취." else "한눈에 보는 흐름.", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(10.dp))
            Text(if (mode == 0) "하나씩 마치며, 나만의 속도로." else "같은 할 일, 시작부터 끝까지 한눈에.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(26.dp))
        }
        if (searching) item("search") {
            OutlinedTextField(query, { query = it }, placeholder = { Text("할 일 검색") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp), shape = RoundedCornerShape(16.dp), leadingIcon = { Icon(Icons.Outlined.Search, null) })
        }
        if (mode == 0) item("progress") {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Row(Modifier.fillMaxWidth().padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("TODAY'S PROGRESS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(9.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("$completed", fontSize = 32.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(" / ${todayTasks.size} 완료", Modifier.padding(start = 5.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.primary, fontSize = 14.sp)
                        }
                    }
                    Box(Modifier.size(62.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(progress = { if (todayTasks.isEmpty()) 0f else completed.toFloat() / todayTasks.size }, modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.13f), strokeWidth = 4.dp)
                        Icon(Icons.Outlined.Check, null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
        }
        item("modes") {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp)) {
                ModeButton("체크리스트", Icons.Outlined.Checklist, mode == 0, Modifier.weight(1f).testTag("mode_checklist")) { mode = 0 }
                ModeButton("타임라인", Icons.Outlined.ViewTimeline, mode == 1, Modifier.weight(1f).testTag("mode_timeline")) { mode = 1 }
            }
            Spacer(Modifier.height(18.dp))
        }
        item("status") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (mode == 0) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                        listOf("오늘", "전체", "날짜 없음", "기한 지남").forEachIndexed { i, label ->
                            FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text(label, fontSize = 12.sp) }, modifier = Modifier.padding(end = 6.dp).testTag("filter_$i"))
                        }
                    }
                } else Text("일정 타임라인", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh, enabled = !syncing) {
                    if (syncing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.Refresh, "새로고침", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(21.dp))
                }
            }
            if (mode == 0) Text("길게 눌러 순서 변경 · 같은 구역·중요도 안에서 이동", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
            if (demo) {
                Row(Modifier.fillMaxWidth().clickable(onClick = onConnect).padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("예시 공간", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                    Text(" · 내 Notion 연결하기", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.padding(start = 4.dp).size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                val status = when {
                    syncing -> "Notion과 동기화 중"
                    edits.isNotEmpty() -> "기기에 저장됨 · ${edits.size}개 변경 전송 대기"
                    sync?.lastSuccess != null && sync.lastSuccess > 0 -> "마지막 동기화 " + Instant.ofEpochMilli(sync.lastSuccess).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M/d HH:mm"))
                    else -> "첫 동기화를 기다리고 있어요"
                }
                Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 14.dp))
            }
            if (sync?.error != null) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                    Text(sync.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp))
                }
            }
        }
        if (mode == 0 && due.isNotEmpty()) {
            item("due_today_label") { Box(Modifier.testTag("due_today_label")) { SectionLabel("오늘까지", due.size) } }
            items(due, key = { "row:${it.id}" }) { task -> TaskRow(task, task.id in pending, onToggle, onEdit, onImportant, modifier = reorder.rowModifier(task)) }
            item("due_today_divider") { HorizontalDivider(Modifier.padding(vertical = 14.dp).testTag("due_today_divider"), color = MaterialTheme.colorScheme.outlineVariant) }
        }
        if (mode == 0 && important.isNotEmpty()) {
            item("important_label") { SectionLabel("★ 중요한 일", important.size) }
            items(important, key = { "row:${it.id}" }) { task -> TaskRow(task, task.id in pending, onToggle, onEdit, onImportant, overdue = TaskDates.overdue(task, today), modifier = reorder.rowModifier(task)) }
            if (regular.isNotEmpty()) item("important_divider") { HorizontalDivider(Modifier.padding(vertical = 14.dp).testTag("important_divider"), color = MaterialTheme.colorScheme.outlineVariant) }
        }
        if (mode == 0) {
            if (active.isEmpty()) item("empty") { EmptyState(if (query.isNotBlank()) "찾는 할 일이 없어요" else if (done.isNotEmpty()) "여기까지, 잘 마쳤어요" else "비워둔 만큼 여유롭게", if (query.isNotBlank()) "다른 단어로 검색해 보세요." else "아래 + 버튼으로 할 일을 추가해 보세요.") }
            items(regular, key = { "row:${it.id}" }) { task -> TaskRow(task, task.id in pending, onToggle, onEdit, onImportant, overdue = TaskDates.overdue(task, today), modifier = reorder.rowModifier(task)) }
        } else {
            timelineBoard(results, LocalDate.ofEpochDay(firstEpoch), days, today, timelineScroll,
                showCompleted, { onShowCompleted() }, { firstEpoch = it.toEpochDay() }, { days = it },
                onEdit, onToggle, onImportant, pending, onMoveDate)
        }
        if (mode == 0 && done.isNotEmpty()) {
            item("completed_header") {
                TextButton(onClick = { onShowCompleted() }, modifier = Modifier.fillMaxWidth().padding(top = 14.dp).testTag("completed_toggle")) {
                    Text("완료한 항목 ${done.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp)); Icon(if (showCompleted) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (showCompleted) items(done, key = { "row:${it.id}" }) { TaskRow(it, it.id in pending, onToggle, onEdit, onImportant, modifier = reorder.rowModifier(it)) }
        }
        item("footer") {
            Spacer(Modifier.height(26.dp))
            Text("조금씩, 꾸준히.", Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .6f), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable private fun ModeButton(label: String, icon: ImageVector, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent, label = "tab")
    Row(modifier.clip(RoundedCornerShape(13.dp)).background(bg).clickable(onClick = onClick).padding(vertical = 13.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(7.dp))
        Text(label, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun SectionLabel(label: String, count: Int) {
    Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp)); Text("$count", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable internal fun TaskRow(task: Task, pending: Boolean, onToggle: (Task) -> Unit, onEdit: (Task) -> Unit, onImportant: (Task) -> Unit, overdue: Boolean = false, timeline: Boolean = false, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("task_${task.id}")) {
        Row(Modifier.fillMaxWidth().padding(start = 7.dp, end = 3.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(task.completed, { onToggle(task) }, modifier = Modifier.semantics { contentDescription = "${task.title} 완료 상태" }.testTag("check_${task.id}"))
            Column(Modifier.weight(1f).clickable(onClickLabel = "상세 보기") {
                context.startActivity(app.daylist.TaskDetailActivity.intent(context, task.id))
            }.testTag("detail_${task.id}").padding(vertical = 8.dp)) {
                Text(task.title, fontSize = 15.sp, lineHeight = 22.sp, color = if (task.completed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (task.completed) TextDecoration.LineThrough else TextDecoration.None, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                if (task.plannedStart != null) Text("할 날짜 · ${TaskDates.label(task)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text((if (overdue) "기한 지남 · " else "") + TaskDates.period(task), fontSize = 11.sp, color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (pending) { Spacer(Modifier.width(6.dp)); Icon(Icons.Outlined.CloudUpload, "전송 대기", Modifier.size(12.dp), tint = MaterialTheme.colorScheme.primary) }
                }
                if (timeline && task.end != null && TaskDates.time(task.end) != null) Text("${TaskDates.time(task.start)} – ${TaskDates.time(task.end)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { onEdit(task) }, modifier = Modifier.testTag("edit_${task.id}")) {
                Icon(Icons.Outlined.Edit, "제목·기간 수정", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (task.hasPriority) Box(Modifier.padding(horizontal = 10.dp)) { PriorityBadge(task) } else IconToggleButton(checked = task.important, onCheckedChange = { onImportant(task) }, modifier = Modifier.testTag("important_${task.id}")) {
                Icon(if (task.important) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                    if (task.important) "중요 표시 해제" else "중요 표시", modifier = Modifier.size(20.dp),
                    tint = if (task.important) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
            }
        }
    }
}
@Composable private fun EmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 35.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.Spa, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = .7f))
        Spacer(Modifier.height(16.dp)); Text(title, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp)); Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
