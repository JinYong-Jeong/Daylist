package app.daylist.data

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/** ACK deletes only that operation. New edits and remote merges serialize in Room transactions. */
class SyncEngine(private val db: DaylistDatabase, private val api: NotionGateway) {
    private val dao = db.tasks()
    suspend fun sync(connection: Connection) {
        val snapshot = dao.edits()
        val blockedPages = mutableSetOf<String>()
        val createdThisRun = mutableSetOf<String>()
        for (edit in snapshot) {
            check(edit.sourceId == connection.sourceId) { "미전송 변경의 DB가 현재 연결과 다릅니다. 원래 DB로 연결해 주세요." }
            if (edit.kind == "CREATE" && edit.started) {
                if (edit.error == null) dao.failEdit(edit.id, CREATION_UNCERTAIN)
                blockedPages += edit.pageId
                continue
            }
            if (edit.error != null || edit.pageId in blockedPages) { blockedPages += edit.pageId; continue }
            if (edit.kind == "CREATE") {
                // Persist before the POST: after a crash or lost response, another POST could duplicate it.
                dao.markStarted(edit.id, true)
                try {
                    val created = api.create(connection, edit.payload)
                    db.withTransaction {
                        dao.attachNotion(edit.pageId, created.id, created.url)
                        dao.acknowledge(edit.id)
                    }
                    createdThisRun += edit.pageId
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (e is NotionFailure && e.status in 400..499 && e.status != 408) {
                        dao.markStarted(edit.id, false)
                        if (e.transient || e.status == 401 || e.status == 403) throw e
                        dao.failEdit(edit.id, e.safeMessage)
                    } else dao.failEdit(edit.id, CREATION_UNCERTAIN)
                    blockedPages += edit.pageId
                }
                continue
            }
            try {
                val task = dao.task(edit.pageId) ?: error("전송할 할 일을 찾을 수 없습니다.")
                if (task.id.startsWith("local:") && task.notionId == null) { blockedPages += edit.pageId; continue }
                api.patch(connection, task.notionId ?: task.id, edit.payload)
                dao.acknowledge(edit.id)
            } catch (e: NotionFailure) {
                if (e.transient || e.status == 401 || e.status == 403) throw e
                dao.failEdit(edit.id, e.safeMessage)
                blockedPages += edit.pageId
            }
        }
        // No deletions until every remote page has loaded successfully.
        val remote = api.fetch(connection)
        db.withTransaction {
            val local = dao.allTasks().associateBy { it.id }
            val localByRemote = local.values.associateBy { it.notionId ?: it.id }
            val pending = dao.edits().groupBy { it.pageId }
            val merged = remote.map { row ->
                val existing = localByRemote[row.id]
                mergeRemote(row, existing, pending[existing?.id ?: row.id].orEmpty())
            }
            dao.putTasks(merged)
            val ids = merged.mapTo(hashSetOf()) { it.id }
            local.values.filter { it.id !in ids && it.id !in pending && it.id !in createdThisRun &&
                !(it.id.startsWith("local:") && it.remoteEdited.isBlank()) }.forEach { dao.removeTask(it.id) }
            val failed = dao.edits().firstOrNull { it.error != null }
            dao.putSync(SyncState(lastSuccess = System.currentTimeMillis(), error = failed?.error))
        }
    }
    companion object {
        const val CREATION_UNCERTAIN = "새 할 일의 Notion 생성 결과를 확인해 주세요. 할 일을 열어 이미 생성된 페이지를 연결하거나 재전송할 수 있습니다."
        fun mergeRemote(remote: Task, local: Task?, edits: List<PendingEdit>): Task {
            if (local == null || local.sourceId != remote.sourceId) return remote
            val fields = edits.flatMap { JSONObject(it.payload).keys().asSequence().toList() }.toSet()
            val planPending = "plannedStart" in fields
            val undoValid = local.canUndoSchedule && (planPending ||
                (sameDateValue(local.plannedStart, remote.plannedStart) && sameDateValue(local.plannedEnd, remote.plannedEnd)))
            return remote.copy(
                id = local.id, notionId = local.notionId, important = local.important, sortOrder = local.sortOrder,
                completed = if ("completed" in fields) local.completed else remote.completed,
                title = if ("title" in fields) local.title else remote.title,
                start = if ("start" in fields) local.start else remote.start,
                end = if ("start" in fields) local.end else remote.end,
                plannedStart = if (planPending) local.plannedStart else remote.plannedStart,
                plannedEnd = if (planPending) local.plannedEnd else remote.plannedEnd,
                canUndoSchedule = undoValid,
                previousPlannedStart = if (undoValid) local.previousPlannedStart else null,
                previousPlannedEnd = if (undoValid) local.previousPlannedEnd else null,
            )
        }
    }
}
