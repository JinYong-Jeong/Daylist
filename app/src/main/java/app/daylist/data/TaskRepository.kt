package app.daylist.data

import android.content.Context
import androidx.room.withTransaction
import app.daylist.sync.SyncScheduler
import app.daylist.sync.Surfaces
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime

class TaskRepository(
    private val context: Context,
    private val db: DaylistDatabase,
    val settings: SecureSettings,
    val api: NotionApi,
) {
    val dao = db.tasks()
    val syncing = MutableStateFlow(false)
    val configurationVersion = MutableStateFlow(0)
    private val syncMutex = Mutex()
    internal suspend fun changePlan(id: String, target: LocalDate?) {
        db.withTransaction {
            val task = dao.task(id) ?: error("할 일을 찾을 수 없어요.")
            val updated = if (target == null) {
                check(task.canUndoSchedule) { "일정이 다시 변경되어 되돌릴 수 없어요." }
                task.copy(plannedStart = task.previousPlannedStart, plannedEnd = task.previousPlannedEnd,
                    canUndoSchedule = false, previousPlannedStart = null, previousPlannedEnd = null)
            } else {
                val (start, end) = shiftedPlan(task, target)
                if (sameDateValue(task.scheduleStart, start) && sameDateValue(task.scheduleEnd, end)) return@withTransaction
                task.copy(plannedStart = start, plannedEnd = end, previousPlannedStart = task.plannedStart,
                    previousPlannedEnd = task.plannedEnd, canUndoSchedule = true)
            }
            val patch = JSONObject().put("plannedStart", updated.plannedStart ?: JSONObject.NULL)
                .put("plannedEnd", updated.plannedEnd ?: JSONObject.NULL)
            persist(task, patch, updated)
        }
        afterEdit()
    }
    suspend fun reorderTasks(ids: List<String>) {
        require(ids.distinct().size == ids.size) { "중복된 할 일이 있습니다." }
        db.withTransaction {
            val all = dao.allTasks().sortedWith(TaskDates.ordering)
            val requested = ids.mapNotNull { id -> all.find { it.id == id } }
            if (requested.size < 2) return@withTransaction
            val first = requested.first()
            require(requested.all { it.sourceId == first.sourceId && it.priorityGroup == first.priorityGroup && it.completed == first.completed }) { "같은 중요도 그룹 안에서 순서를 바꿔 주세요." }
            val group = all.filter { it.sourceId == first.sourceId && it.priorityGroup == first.priorityGroup && it.completed == first.completed }
            val selected = requested.mapTo(hashSetOf()) { it.id }
            val sequence = requested.iterator()
            // Replace only visible slots: tasks hidden by today's filter or search keep their place.
            group.map { if (it.id in selected) sequence.next() else it }.forEachIndexed { index, task -> dao.setSortOrder(task.id, index.toLong()) }
        }
        Surfaces.update(context)
    }
    suspend fun setCompleted(pageId: String, value: Boolean) {
        saveEdit(pageId, JSONObject().put("completed", value)) { it.copy(completed = value) }
    }
    suspend fun toggleCompleted(pageId: String) {
        db.withTransaction {
            val current = dao.task(pageId) ?: return@withTransaction
            val value = !current.completed
            // Widget renders can lag behind taps. Serialize each tap against the latest local row;
            // the durable outbox still stores an absolute value, never a replayable toggle.
            persist(current, JSONObject().put("completed", value), current.copy(completed = value))
        }
        afterEdit()
    }
    suspend fun setImportant(pageId: String, important: Boolean) {
        dao.setImportant(pageId, important)
        Surfaces.update(context)
    }
    suspend fun createTask(title: String, start: String?, end: String?) {
        validateTask(title, start, end)
        db.withTransaction {
            val source = if (settings.demo) "demo" else settings.connection()?.sourceId ?: error("Notion을 먼저 연결해 주세요.")
            val task = Task("local:${java.util.UUID.randomUUID()}", title.trim(), start = start, end = end, sourceId = source)
            dao.putTask(task)
            if (!settings.demo) dao.addEdit(PendingEdit(pageId = task.id, sourceId = source, kind = "CREATE", payload = payload(task).toString()))
        }
        afterEdit()
    }
    suspend fun retryCreation(pageId: String) = syncMutex.withLock {
        require(dao.edits().any { it.pageId == pageId && it.kind == "CREATE" && it.started && it.error != null }) {
            "생성 결과를 다시 확인 중이거나 이미 전송된 할 일입니다."
        }
        dao.retryCreation(pageId)
        afterEdit()
    }
    suspend fun attachCreation(pageId: String, pageLink: String) = syncMutex.withLock {
        val connection = settings.connection() ?: error("Notion을 먼저 연결해 주세요.")
        val remote = api.retrieve(connection, NotionApi.normalizeDatabaseId(pageLink))
        db.withTransaction {
            val local = dao.task(pageId) ?: error("할 일을 찾을 수 없습니다.")
            val create = dao.edits().firstOrNull { it.pageId == pageId && it.kind == "CREATE" } ?: error("이미 연결된 할 일입니다.")
            require(local.sourceId == connection.sourceId) { "원래 DB로 연결해 주세요." }
            require(dao.allTasks().none { it.id != pageId && it.notionId == remote.id }) { "이미 다른 할 일과 연결된 페이지입니다." }
            require(dao.edits().none { it.pageId == remote.id }) { "기존 페이지의 변경을 먼저 동기화해 주세요." }
            dao.removeTask(remote.id)
            dao.attachNotion(pageId, remote.id, remote.url)
            dao.acknowledge(create.id)
            dao.addEdit(PendingEdit(pageId = pageId, payload = payload(local).toString(), sourceId = connection.sourceId))
        }
        afterEdit()
    }
    private fun payload(task: Task) = JSONObject().put("title", task.title).put("completed", task.completed)
        .put("start", task.start ?: JSONObject.NULL).put("end", task.end ?: JSONObject.NULL)
    suspend fun editTask(original: Task, title: String, start: String?, end: String?) {
        validateTask(title, start, end)
        // Compare with the editor's original values so unrelated remote fields remain intact.
        db.withTransaction {
            val current = dao.task(original.id) ?: return@withTransaction
            val patch = JSONObject()
            val titleChanged = title.trim() != original.title
            val datesChanged = start != original.start || end != original.end
            if (titleChanged) patch.put("title", title.trim())
            if (datesChanged) patch.put("start", start ?: JSONObject.NULL).put("end", end ?: JSONObject.NULL)
            if (patch.length() == 0) return@withTransaction
            persist(current, patch, current.copy(title = if (titleChanged) title.trim() else current.title,
                start = if (datesChanged) start else current.start, end = if (datesChanged) end else current.end))
        }
        afterEdit()
    }
    private fun validateTask(title: String, start: String?, end: String?) {
        require(title.isNotBlank() && title.length <= 2000) { "제목은 1~2,000자로 입력해 주세요." }
        if (start != null) {
            require(TaskDates.date(start) != null) { "시작 날짜 형식을 확인해 주세요." }
            require(end == null || TaskDates.date(end) != null) { "종료 날짜 형식을 확인해 주세요." }
            require(end == null || (end.length == 10) == (start.length == 10)) { "시작과 종료 날짜의 시간 형식을 맞춰 주세요." }
            val valid = if (end == null) true else if (start.length == 10) LocalDate.parse(end) >= LocalDate.parse(start)
                else !OffsetDateTime.parse(end).isBefore(OffsetDateTime.parse(start))
            require(valid) { "종료는 시작 이후여야 합니다." }
        } else require(end == null) { "시작 날짜를 먼저 선택해 주세요." }
    }
    private suspend fun saveEdit(id: String, payload: JSONObject, transform: (Task) -> Task) {
        db.withTransaction {
            val current = dao.task(id) ?: return@withTransaction
            val updated = transform(current)
            if (updated != current) persist(current, payload, updated)
        }
        afterEdit()
    }
    private suspend fun persist(current: Task, payload: JSONObject, updated: Task) {
        if (!settings.demo) {
            val connection = settings.connection() ?: error("Notion을 먼저 연결해 주세요.")
            check(current.sourceId == connection.sourceId) { "새 DB를 불러오는 중입니다. 새로고침 후 다시 시도해 주세요." }
            dao.addEdit(PendingEdit(pageId = current.id, payload = payload.toString(), sourceId = connection.sourceId))
        }
        dao.putTask(updated)
    }
    private suspend fun afterEdit() {
        if (!settings.demo) SyncScheduler.now(context)
        Surfaces.update(context)
    }
    suspend fun connect(connection: Connection) = syncMutex.withLock {
        require(!TaskPageStore(context).pendingOutside(connection.sourceId)) { "인수인계 메모를 동기화한 뒤 다른 DB로 연결해 주세요." }
        require(dao.edits().all { it.sourceId == connection.sourceId }) { "미전송 변경을 동기화한 뒤 다른 DB로 연결해 주세요." }
        // Validate access and fetch all pages before replacing a working connection.
        val remote = api.fetch(connection)
        db.withTransaction {
            // Recheck after network I/O: a user may have edited the old DB while fetching.
            require(!TaskPageStore(context).pendingOutside(connection.sourceId)) { "인수인계 메모를 동기화한 뒤 다른 DB로 연결해 주세요." }
            require(dao.edits().all { it.sourceId == connection.sourceId }) { "미전송 변경을 동기화한 뒤 다른 DB로 연결해 주세요." }
            val pending = dao.edits().groupBy { it.pageId }
            val local = dao.allTasks().associateBy { it.notionId ?: it.id }
            settings.save(connection)
            dao.clearTasks()
            dao.putTasks(remote.map { SyncEngine.mergeRemote(it, local[it.id], pending[local[it.id]?.id ?: it.id].orEmpty()) })
            local.values.filter { it.sourceId == connection.sourceId &&
                (it.id in pending || (it.id.startsWith("local:") && it.notionId != null && it.remoteEdited.isBlank())) &&
                remote.none { r -> r.id == (it.notionId ?: it.id) } }.forEach { dao.putTask(it) }
            dao.retryEdits()
            dao.putSync(SyncState(lastSuccess = System.currentTimeMillis()))
        }
        configurationVersion.value++
        SyncScheduler.periodic(context)
        SyncScheduler.now(context)
        Surfaces.update(context)
    }
    suspend fun sync(): Boolean = syncMutex.withLock {
        if (settings.demo || !settings.hasConnection) { Surfaces.update(context); return@withLock true }
        val previous = dao.sync() ?: SyncState()
        if (previous.retryAfter > System.currentTimeMillis()) return@withLock false
        syncing.value = true
        try {
            val connection = settings.connection() ?: return@withLock true
            SyncEngine(db, api).sync(connection)
            true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            val message = when(e) {
                is NotionFailure -> e.safeMessage
                is java.io.IOException -> "인터넷 연결을 기다리고 있어요. 변경은 기기에 저장되어 있습니다."
                is IllegalArgumentException, is IllegalStateException -> e.message ?: "연결 설정을 확인해 주세요."
                else -> "동기화하지 못했습니다. 설정에서 Notion 연결을 확인해 주세요."
            }
            dao.putSync(previous.copy(error = message, retryAfter = if (e is NotionFailure) System.currentTimeMillis() + e.retrySeconds * 1000 else 0))
            !(e is java.io.IOException && (e !is NotionFailure || e.transient))
        } finally {
            syncing.value = false
            Surfaces.update(context)
        }
    }
    suspend fun refresh() {
        dao.retryEdits()
        SyncScheduler.now(context)
    }
    suspend fun startDemo() = syncMutex.withLock {
        require(!TaskPageStore(context).pendingOutside("demo")) { "인수인계 메모를 먼저 동기화해 주세요." }
        check(!settings.hasConnection && dao.edits().isEmpty()) { "연결된 DB에서는 예시를 불러올 수 없습니다." }
        val day = LocalDate.now()
        fun at(offset: Int, time: String) = day.plusDays(offset.toLong()).atTime(java.time.LocalTime.parse(time)).atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime().toString()
        val rows = listOf(
            Task("demo-1", "천천히, 오늘의 우선순위 정하기", true, day.toString()),
            Task("demo-2", "새 프로젝트 아이디어 정리", false, at(0,"09:30"), at(0,"10:30")),
            Task("demo-3", "디자인 레퍼런스 살펴보기", false, at(0,"14:00"), at(0,"15:00")),
            Task("demo-4", "가볍게 걷고 생각 비우기", false, at(0,"18:30")),
            Task("demo-5", "이번 주 읽을 책 고르기", false, day.minusDays(1).toString()),
            Task("demo-6", "다음 주를 위한 작은 계획", false, day.plusDays(1).toString()),
            Task("demo-7", "아이디어를 첫 화면으로 만들기", false, day.plusDays(2).toString(), day.plusDays(4).toString()),
            Task("demo-8", "언젠가 가보고 싶은 곳 모으기"),
        ).map { it.copy(sourceId = "demo") }
        db.withTransaction { dao.clearTasks(); dao.putTasks(rows); dao.putSync(SyncState()) }
        settings.demo = true
        configurationVersion.value++
        Surfaces.update(context)
    }
}
