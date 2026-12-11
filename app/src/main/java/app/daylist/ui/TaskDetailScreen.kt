@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.daylist.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.daylist.data.*
import app.daylist.daylist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun TaskDetailScreen(taskId: String, onBack: () -> Unit) {
    val app = LocalContext.current.daylist
    val flow = remember(app, taskId) { app.repository.dao.observeTasks().map { rows -> rows.firstOrNull { it.id == taskId } } }
    var loaded by remember(taskId) { mutableStateOf(false) }
    var task by remember(taskId) { mutableStateOf<Task?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(flow, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            flow.collect { task = it; loaded = true }
        }
    }
    val current = task
    if (current != null) key(current.sourceId, current.id) {
        TaskPage(current, onBack)
    } else {
        Scaffold(topBar = { DetailBar(onBack) }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (loaded) Text("이 할 일을 목록에서 찾을 수 없어요.") else CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun DetailBar(onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(title = { Text("할 일 상세", style = MaterialTheme.typography.titleMedium) }, navigationIcon = {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "뒤로") }
    }, actions = actions, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background))
}

@Composable
private fun TaskPage(task: Task, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.daylist
    val store = remember(app) { TaskPageStore(app) }
    val pageFlow = remember(store, task.id, task.sourceId, task.notionId) { store.observe(task) }
    val snapshot by pageFlow.collectAsStateWithLifecycle(initialValue = null)
    val blocks = snapshot?.blocks.orEmpty()
    val numbers = remember(blocks) {
        val counters = mutableMapOf<Int, Int>()
        buildMap {
            blocks.forEach { block ->
                counters.keys.removeAll { it > block.depth }
                if (block.type == "numbered_list_item") {
                    val number = (counters[block.depth] ?: 0) + 1
                    counters[block.depth] = number
                    put(block.id, number)
                } else counters.remove(block.depth)
            }
        }
    }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var composeNote by rememberSaveable { mutableStateOf(false) }
    var previousNoteId by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var fetching by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf<String?>(null) }
    val pageLink = task.pageLink()
    val demo = task.sourceId == "demo" || app.settings.demo

    LaunchedEffect(task.id, task.notionId, lifecycle, refreshKey) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            fetching = true
            refreshError = null
            try {
                store.refresh(task)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val network = context.getSystemService(ConnectivityManager::class.java)
                val online = network?.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                refreshError = if (!online) "오프라인이에요. 연결 후 다시 시도해 주세요." else e.message ?: "Notion 본문을 불러오지 못했어요."
            } finally {
                fetching = false
            }
        }
    }
    fun report(message: String) { scope.launch { snackbar.showSnackbar(message) } }
    fun open(intent: Intent) {
        try { context.startActivity(intent) }
        catch (_: ActivityNotFoundException) { report("열 수 있는 앱이 없어요.") }
    }
    fun openLink(url: String) {
        if (Uri.parse(url).scheme in setOf("https", "http")) open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
    fun write(action: suspend () -> Unit) {
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { report(e.message ?: "저장하지 못했어요. 다시 시도해 주세요.") }
        }
    }
    fun share(note: TaskHandoff) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, task.title).putExtra(Intent.EXTRA_TEXT, handoffText(task.title, pageLink, note))
        open(Intent.createChooser(send, "메모를 공유할 앱 선택"))
    }
    fun copy(note: TaskHandoff) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return report("클립보드를 열 수 없어요.")
        clipboard.setPrimaryClip(ClipData.newPlainText(task.title, handoffText(task.title, pageLink, note)))
        report("공유 문구를 복사했어요.")
    }
    fun mail(note: TaskHandoff) {
        val subject = "[Daylist] ${task.title}"
        val body = handoffText(task.title, pageLink, note)
        val uri = Uri.parse("mailto:?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}")
        open(Intent(Intent.ACTION_SENDTO, uri).putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, body))
    }

    Scaffold(
        topBar = {
            DetailBar(onBack) {
                IconButton(onClick = { editing = true }, modifier = Modifier.testTag("detail_edit")) { Icon(Icons.Outlined.Edit, "제목·기간 수정") }
                IconButton(onClick = { refreshKey++ }, enabled = !fetching) { Icon(Icons.Outlined.Refresh, "본문 새로고침") }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        val data = snapshot
        val error = refreshError ?: data?.error
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 680.dp).fillMaxSize().testTag("detail_list"),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item("overview") {
                    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Column(Modifier.fillMaxWidth().padding(21.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(if (task.completed) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null, Modifier.size(16.dp))
                                Text(if (task.completed) "완료" else "진행 중", style = MaterialTheme.typography.labelMedium)
                            }
                            Text(task.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("detail_title"))
                            Text("Notion 기간  ${TaskDates.period(task)}", style = MaterialTheme.typography.bodySmall)
                            if (task.plannedStart != null) Text("할 날짜  ${TaskDates.period(task.copy(start = task.plannedStart, end = task.plannedEnd))}", style = MaterialTheme.typography.bodySmall)
                            if (pageLink != null) TextButton(onClick = { openLink(pageLink) }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                                Text("Notion에서 열기"); Spacer(Modifier.width(6.dp)); Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(15.dp))
                            }
                        }
                    }
                }
                item("sections") {
                    TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                        Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("페이지 본문") }, modifier = Modifier.testTag("body_tab"))
                        Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("이어쓰기" + (data?.handoffs?.size?.takeIf { it > 0 }?.let { " $it" } ?: "")) }, modifier = Modifier.testTag("handoff_tab"))
                    }
                }
                item("status") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (fetching) LinearProgressIndicator(Modifier.fillMaxWidth())
                        val status = buildList {
                            if (demo) add("예시 공간")
                            if ((data?.fetchedAt ?: 0L) > 0 && !demo) add("기기에 저장된 본문 · ${shortTime(data!!.fetchedAt)}")
                            if ((data?.pendingCount ?: 0) > 0) add("변경 ${data!!.pendingCount}개 전송 대기")
                        }
                        if (status.isNotEmpty()) Text(status.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!error.isNullOrBlank()) {
                            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    if (data?.error != null) write { store.retry(task); refreshKey++ }
                                    else refreshKey++
                                }, enabled = !fetching) { Text("다시 시도") }
                                if (data?.error != null) TextButton(onClick = { confirmDiscard = true }) { Text("실패한 변경 취소") }
                            }
                        }
                    }
                }
                if (tab == 0) {
                    if (blocks.isEmpty() && !fetching && data != null && error == null) item("empty_body") {
                        Text(if (pageLink == null && !demo) "Notion 페이지가 연결되면 본문이 여기에 표시돼요." else "아직 작성된 본문이 없어요.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(blocks, key = { "block:${it.id}" }) { block ->
                        PageBlock(block, numbers[block.id], onLink = ::openLink, onCheck = { checked -> write { store.setChecked(task, block.id, checked) } })
                    }
                } else {
                    item("compose_note") {
                        FilledTonalButton(onClick = { previousNoteId = null; composeNote = true }, modifier = Modifier.fillMaxWidth().testTag("new_handoff")) {
                            Icon(Icons.Outlined.EditNote, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("이어쓰기 남기기")
                        }
                    }
                    val notes = data?.handoffs.orEmpty()
                    if (notes.isEmpty()) item("empty_notes") {
                        Text("Dot이나 뮤즈가 이어서 볼 진행 상황과 다음 행동을 남겨보세요.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(notes, key = { "note:${it.id}" }) { note ->
                        HandoffCard(note, demo, onContinue = { previousNoteId = note.id; composeNote = true },
                            onShare = { share(note) }, onCopy = { copy(note) }, onMail = { mail(note) })
                    }
                }
            }
        }
    }
    if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false }, title = { Text("실패한 변경을 취소할까요?") },
        text = { Text("이 페이지에서 전송에 실패한 기기 변경을 삭제합니다. 이 작업은 되돌릴 수 없어요.") },
        confirmButton = { TextButton(onClick = {
            confirmDiscard = false
            write { store.discardFailed(task); refreshKey++ }
        }) { Text("실패한 변경 삭제") } }, dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("닫기") } })
    val previousNote = snapshot?.handoffs?.firstOrNull { it.id == previousNoteId }
    if (composeNote && (previousNoteId == null || previousNote != null)) HandoffEditor(previousNote, saving = saving, onDismiss = { if (!saving) composeNote = false }, onSave = { target, kind, body, next ->
        if (!saving) {
            saving = true
            write {
                try { store.addHandoff(task, target, body, next, kind); composeNote = false }
                finally { saving = false }
            }
        }
    })
    if (editing) EditTaskSheet(task, saving = saving, onDismiss = { if (!saving) editing = false }, onSave = { title, start, end ->
        if (!saving) {
            saving = true
            write {
                try { app.repository.editTask(task, title, start, end); editing = false }
                finally { saving = false }
            }
        }
    })
}

private fun Task.pageLink(): String? {
    if (sourceId == "demo") return null
    if (url.startsWith("https://")) return url
    val compactId = (notionId ?: id).replace("-", "")
    return if (compactId.matches(Regex("[a-fA-F0-9]{32}"))) "https://www.notion.so/$compactId" else null
}

private fun shortTime(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("M/d HH:mm"))

internal fun handoffText(title: String, pageLink: String?, note: TaskHandoff): String = buildString {
    appendLine("${note.target} · ${note.kind}")
    appendLine(title)
    if (note.context.isNotBlank()) appendLine(note.context)
    if (note.nextStep.isNotBlank()) appendLine("다음 행동 · ${note.nextStep}")
    if (pageLink != null) {
        appendLine()
        appendLine("원래 Notion 페이지 · $title")
        appendLine(pageLink)
        appendLine()
        appendLine("페이지 쓰기 권한이 있으면 작업 후 위 페이지 맨 아래에 결과를 한 문단으로 추가해 줘. 아래 꺾쇠 부분을 채워 줘.")
        appendLine("[Daylist] 결과")
        appendLine("대상: 나")
        appendLine("내용: <결과와 근거 링크>")
        append("다음 행동: <이어서 할 일 또는 완료>")
    }
}.trimEnd()

@Composable
private fun PageBlock(block: TaskPageBlock, number: Int?, onLink: (String) -> Unit, onCheck: (Boolean) -> Unit) {
    val type = block.type
    val text = block.text
    val indent = (block.depth.coerceIn(0, 5) * 13).dp
    if (type == "divider") { HorizontalDivider(Modifier.padding(start = indent)); return }
    val checked = block.checked
    val style = when (type) {
        "heading_1" -> MaterialTheme.typography.headlineSmall
        "heading_2" -> MaterialTheme.typography.titleLarge
        "heading_3", "child_page" -> MaterialTheme.typography.titleMedium
        "code" -> MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        else -> MaterialTheme.typography.bodyLarge
    }
    Row(Modifier.fillMaxWidth().padding(start = indent), verticalAlignment = Alignment.Top) {
        if (checked != null) {
            Checkbox(checked, onCheckedChange = onCheck, modifier = Modifier.semantics { contentDescription = "$text 완료 상태" }.testTag("body_check_${block.id}"))
        } else if (type in setOf("bulleted_list_item", "numbered_list_item", "quote", "toggle")) {
            val marker = when (type) { "quote" -> "┃"; "toggle" -> "▸"; "numbered_list_item" -> "$number."; else -> "•" }
            Text(marker, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 9.dp))
        }
        Column(Modifier.weight(1f).padding(top = if (checked != null) 11.dp else 0.dp)) {
            if (text.isNotBlank() && text != block.url) Text(text, style = style, textDecoration = if (checked == true) TextDecoration.LineThrough else null)
            block.url?.takeIf { Uri.parse(it).scheme in setOf("http", "https") }?.let { url ->
                val linkLabel = when (type) {
                    "image" -> "이미지 열기"
                    "file", "pdf", "video", "audio" -> "첨부 파일 열기"
                    "child_page", "link_to_page", "child_database" -> "연결된 페이지 열기"
                    else -> "링크 열기 · " + Uri.parse(url).host.orEmpty()
                }
                Text(linkLabel, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, textDecoration = TextDecoration.Underline,
                    modifier = Modifier.clickable { onLink(url) }.padding(vertical = 6.dp))
            }
        }
    }
}

@Composable
private fun HandoffCard(note: TaskHandoff, demo: Boolean, onContinue: () -> Unit, onShare: () -> Unit, onCopy: () -> Unit, onMail: () -> Unit) {
    var showMenu by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("${note.target} · ${note.kind}", style = MaterialTheme.typography.titleMedium)
            Text(listOfNotNull(shortTime(note.createdAt), when { demo -> "예시 기록"; note.pending -> "전송 대기"; else -> "Notion에 저장됨" }).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (note.context.isNotBlank()) Text(note.context, style = MaterialTheme.typography.bodyMedium)
            if (note.nextStep.isNotBlank()) Text("다음 행동 · ${note.nextStep}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalButton(onClick = onContinue, modifier = Modifier.testTag("continue_${note.id}")) { Text("이어서 기록") }
                TextButton(onClick = onShare) {
                    Icon(Icons.Outlined.Share, null, Modifier.size(16.dp)); Spacer(Modifier.width(5.dp)); Text("공유")
                }
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(onClick = { showMenu = true }) { Icon(Icons.Outlined.MoreVert, "공유 옵션") }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(text = { Text("공유 문구 복사") }, onClick = { showMenu = false; onCopy() })
                        if (note.target == "뮤즈" || note.target.equals("Muse", ignoreCase = true))
                            DropdownMenuItem(text = { Text("뮤즈 메일 초안 열기") }, onClick = { showMenu = false; onMail() })
                    }
                }
            }
        }
    }
}

@Composable
private fun HandoffEditor(previous: TaskHandoff?, saving: Boolean, onDismiss: () -> Unit, onSave: (String, String, String, String) -> Unit) {
    var target by rememberSaveable { mutableStateOf(when {
        previous?.kind == "결과" -> "나"
        previous?.target.equals("Dot", ignoreCase = true) -> "뮤즈"
        else -> "Dot"
    }) }
    var kind by rememberSaveable { mutableStateOf("인계") }
    var body by rememberSaveable { mutableStateOf(previous?.context.orEmpty()) }
    var next by rememberSaveable { mutableStateOf(previous?.nextStep.orEmpty()) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 22.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (previous == null) "이어쓰기 남기기" else "이어서 기록", style = MaterialTheme.typography.headlineMedium)
            Text("이어받을 상대", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Dot", "뮤즈", "나").forEach { FilterChip(selected = target == it, onClick = { target = it }, label = { Text(it) }) }
            }
            Text("기록 종류", style = MaterialTheme.typography.labelMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("인계", "결과", "결정").forEach { FilterChip(selected = kind == it, onClick = { kind = it }, label = { Text(it) }) }
            }
            OutlinedTextField(body, { if (it.length <= 2000) body = it }, label = { Text(when(kind) { "결과" -> "어떤 결과가 나왔나요?"; "결정" -> "무엇을 결정했나요?"; else -> "어디까지 진행했나요?" }) },
                modifier = Modifier.fillMaxWidth().testTag("handoff_context"), minLines = 2, maxLines = 6)
            OutlinedTextField(next, { if (it.length <= 2000) next = it }, label = { Text("다음 행동 (선택)") }, modifier = Modifier.fillMaxWidth().testTag("handoff_next"), maxLines = 3)
            Button(enabled = (body.isNotBlank() || next.isNotBlank()) && !saving, onClick = { onSave(target, kind, body.trim(), next.trim()) },
                modifier = Modifier.fillMaxWidth().testTag("save_handoff")) { Text(if (saving) "저장 중…" else "페이지에 기록") }
        }
    }
}
