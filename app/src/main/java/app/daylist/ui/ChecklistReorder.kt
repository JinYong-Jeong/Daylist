package app.daylist.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import app.daylist.data.Task
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Stable
class ChecklistReorder(private val list: LazyListState, private val scope: CoroutineScope) {
    var today = java.time.LocalDate.now()
    private fun sameGroup(a: Task, b: Task?) = b != null && a.priorityGroup == b.priorityGroup && a.completed == b.completed &&
        app.daylist.data.TaskDates.dueToday(a, today) == app.daylist.data.TaskDates.dueToday(b, today)
    var latest: List<Task> = emptyList()
    var save: suspend (List<String>) -> Unit = {}
    var preview by mutableStateOf<List<String>?>(null)
    var dragging by mutableStateOf<String?>(null)
    var center by mutableFloatStateOf(0f)
    var saving by mutableStateOf(false)
    private var initial: List<String> = emptyList()
    val rows: List<Task> get() {
        val positions = preview?.withIndex()?.associate { it.value to it.index } ?: return latest
        return latest.sortedBy { positions[it.id] ?: Int.MAX_VALUE }
    }
    private fun taskFor(key: Any) = latest.find { "row:${it.id}" == key }
    fun start(y: Float): Boolean {
        if (saving) return false
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return false
        val task = taskFor(item.key) ?: return false
        dragging = task.id; center = item.offset + item.size / 2f
        initial = latest.map { it.id }; preview = initial
        return true
    }
    fun move(delta: Float) { center += delta; rearrange() }
    fun rearrange() {
        val dragged = latest.find { it.id == dragging } ?: return
        val target = list.layoutInfo.visibleItemsInfo.firstOrNull {
            val task = taskFor(it.key)
            task != null && task.id != dragged.id && sameGroup(task, dragged) &&
                center >= it.offset && center < it.offset + it.size
        }?.let { taskFor(it.key) } ?: return
        val ids = preview?.toMutableList() ?: return
        val from = ids.indexOf(dragged.id); val to = ids.indexOf(target.id)
        if (from >= 0 && to >= 0) { ids.add(to, ids.removeAt(from)); preview = ids }
    }
    fun finish(cancelled: Boolean) {
        val dragged = latest.find { it.id == dragging }
        val ids = rows.filter { sameGroup(it, dragged) }.map { it.id }
        val changed = preview != initial
        dragging = null
        if (cancelled || !changed || dragged == null) { preview = null; return }
        persist(ids)
    }
    private fun persist(ids: List<String>) {
        saving = true
        scope.launch { try { save(ids) } finally { preview = null; saving = false } }
    }
    fun accessibilityMove(task: Task, step: Int): Boolean {
        if (saving || dragging != null) return false
        val group = rows.filter { sameGroup(it, task) }.map { it.id }.toMutableList()
        val from = group.indexOf(task.id); val to = from + step
        if (from < 0 || to !in group.indices) return false
        group.add(to, group.removeAt(from)); persist(group); return true
    }
    fun rowModifier(task: Task): Modifier = Modifier.zIndex(if (dragging == task.id) 1f else 0f).graphicsLayer {
        if (dragging == task.id) {
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "row:${task.id}" }
            translationY = item?.let { center - it.offset - it.size / 2f } ?: 0f
            shadowElevation = 12f; scaleX = 1.015f; scaleY = 1.015f
        }
    }.semantics {
        customActions = listOf(CustomAccessibilityAction("위로 이동") { accessibilityMove(task, -1) }, CustomAccessibilityAction("아래로 이동") { accessibilityMove(task, 1) })
    }
    suspend fun autoScroll() {
        while (dragging != null) {
            val layout = list.layoutInfo
            val edge = 100f
            val delta = when {
                center < layout.viewportStartOffset + edge -> -18f
                center > layout.viewportEndOffset - edge -> 18f
                else -> 0f
            }
            if (delta != 0f) { list.scrollBy(delta); rearrange() }
            delay(16)
        }
    }
}

@Composable fun rememberChecklistReorder(list: LazyListState, tasks: List<Task>, save: suspend (List<String>) -> Unit): ChecklistReorder {
    val scope = rememberCoroutineScope()
    val state = remember(list, scope) { ChecklistReorder(list, scope) }
    state.latest = tasks; state.save = save
    LaunchedEffect(state.dragging) { state.autoScroll() }
    return state
}

@Composable fun Modifier.reorderGestures(state: ChecklistReorder, enabled: Boolean): Modifier {
    val haptics = LocalHapticFeedback.current
    return if (!enabled) this else pointerInput(state) {
        detectDragGesturesAfterLongPress(
            onDragStart = { if (state.start(it.y)) haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
            onDragEnd = { state.finish(false) }, onDragCancel = { state.finish(true) },
            onDrag = { change, amount -> if (state.dragging != null) { change.consume(); state.move(amount.y) } },
        )
    }
}
