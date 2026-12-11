package app.daylist.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

@Entity(tableName = "tasks")
data class Task(
    @PrimaryKey val id: String,
    val title: String,
    val completed: Boolean = false,
    val start: String? = null,
    val end: String? = null,
    val url: String = "",
    val remoteEdited: String = "",
    val sourceId: String = "",
    @ColumnInfo(defaultValue = "0") val important: Boolean = false,
    val notionId: String? = null,
    val sortOrder: Long? = null,
    val priority: String? = null,
    @ColumnInfo(defaultValue = "0") val hasPriority: Boolean = false,
    val plannedStart: String? = null,
    val plannedEnd: String? = null,
    @ColumnInfo(defaultValue = "0") val canUndoSchedule: Boolean = false,
    val previousPlannedStart: String? = null,
    val previousPlannedEnd: String? = null,
) {
    val scheduleStart get() = plannedStart ?: start
    val scheduleEnd get() = if (plannedStart == null) end else plannedEnd
    val pinned get() = if (hasPriority) priority == "상" else important
    val priorityGroup get() = if (hasPriority) "notion:${priority.orEmpty()}" else "local:$important"
    val priorityRank get() = if (hasPriority) when (priority) { "상" -> 0; "중" -> 1; "하" -> 2; else -> 3 } else if (important) 0 else 1
}

@Entity(tableName = "outbox", indices = [Index("pageId")])
data class PendingEdit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pageId: String,
    val payload: String,
    val createdAt: Long = System.currentTimeMillis(),
    val attempts: Int = 0,
    val error: String? = null,
    val sourceId: String = "",
    @ColumnInfo(defaultValue = "'PATCH'") val kind: String = "PATCH",
    @ColumnInfo(defaultValue = "0") val started: Boolean = false,
)

@Entity(tableName = "sync_state")
data class SyncState(
    @PrimaryKey val id: Int = 1,
    val lastSuccess: Long = 0,
    val error: String? = null,
    val retryAfter: Long = 0,
)

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks") fun observeTasks(): Flow<List<Task>>
    @Query("SELECT * FROM tasks") suspend fun allTasks(): List<Task>
    @Query("SELECT * FROM tasks WHERE id = :id") suspend fun task(id: String): Task?
    @Upsert suspend fun putTasks(tasks: List<Task>)
    @Upsert suspend fun putTask(task: Task)
    @Query("DELETE FROM tasks WHERE id = :id") suspend fun removeTask(id: String)
    @Query("DELETE FROM tasks") suspend fun clearTasks()
    @Query("UPDATE tasks SET important = :important WHERE id = :id") suspend fun setImportant(id: String, important: Boolean)
    @Query("UPDATE tasks SET sortOrder = :rank WHERE id = :id") suspend fun setSortOrder(id: String, rank: Long)
    @Query("UPDATE tasks SET notionId = :notionId, url = :url WHERE id = :id") suspend fun attachNotion(id: String, notionId: String, url: String)
    @Insert suspend fun addEdit(edit: PendingEdit): Long
    @Query("SELECT * FROM outbox ORDER BY id") fun observeEdits(): Flow<List<PendingEdit>>
    @Query("SELECT * FROM outbox ORDER BY id") suspend fun edits(): List<PendingEdit>
    @Query("DELETE FROM outbox WHERE id = :id") suspend fun acknowledge(id: Long)
    @Query("UPDATE outbox SET attempts = attempts + 1, error = :error WHERE id = :id") suspend fun failEdit(id: Long, error: String)
    @Query("UPDATE outbox SET error = NULL WHERE NOT (kind = 'CREATE' AND started = 1)") suspend fun retryEdits()
    @Query("UPDATE outbox SET started = :started WHERE id = :id") suspend fun markStarted(id: Long, started: Boolean)
    @Query("UPDATE outbox SET started = 0, error = NULL WHERE pageId = :id AND kind = 'CREATE'") suspend fun retryCreation(id: String)
    @Query("SELECT * FROM sync_state WHERE id = 1") fun observeSync(): Flow<SyncState?>
    @Query("SELECT * FROM sync_state WHERE id = 1") suspend fun sync(): SyncState?
    @Upsert suspend fun putSync(state: SyncState)
}

@Database(entities = [Task::class, PendingEdit::class, SyncState::class], version = 4, exportSchema = true)
abstract class DaylistDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao
    companion object {
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN plannedStart TEXT")
                db.execSQL("ALTER TABLE tasks ADD COLUMN plannedEnd TEXT")
                db.execSQL("ALTER TABLE tasks ADD COLUMN canUndoSchedule INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN previousPlannedStart TEXT")
                db.execSQL("ALTER TABLE tasks ADD COLUMN previousPlannedEnd TEXT")
            }
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN sortOrder INTEGER")
                db.execSQL("ALTER TABLE tasks ADD COLUMN priority TEXT")
                db.execSQL("ALTER TABLE tasks ADD COLUMN hasPriority INTEGER NOT NULL DEFAULT 0")
            }
        }
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tasks ADD COLUMN important INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tasks ADD COLUMN notionId TEXT")
                db.execSQL("ALTER TABLE outbox ADD COLUMN kind TEXT NOT NULL DEFAULT 'PATCH'")
                db.execSQL("ALTER TABLE outbox ADD COLUMN started INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}

object TaskDates {
    fun date(value: String?, zone: ZoneId = ZoneId.systemDefault()): LocalDate? {
        if (value.isNullOrBlank()) return null
        return runCatching {
            if (value.length == 10) LocalDate.parse(value)
            else OffsetDateTime.parse(value).atZoneSameInstant(zone).toLocalDate()
        }.getOrNull()
    }
    fun time(value: String?, zone: ZoneId = ZoneId.systemDefault()): String? =
        if (value == null || value.length <= 10) null else runCatching {
            OffsetDateTime.parse(value).atZoneSameInstant(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
        }.getOrNull()
    fun onDay(task: Task, day: LocalDate): Boolean {
        val start = date(task.scheduleStart) ?: return false
        val end = date(task.scheduleEnd) ?: start
        return day >= start && day <= end
    }
    fun overdue(task: Task, today: LocalDate): Boolean = !task.completed &&
        (date(task.end) ?: date(task.start))?.isBefore(today) == true
    fun inToday(task: Task, today: LocalDate = LocalDate.now()) = onDay(task, today)
    fun dueToday(task: Task, today: LocalDate = LocalDate.now()): Boolean =
        !task.completed && (date(task.end) ?: date(task.start)) == today
    fun checklistOrdering(today: LocalDate) = compareBy<Task> { it.completed }
        .thenBy { !dueToday(it, today) }.then(TaskDates.ordering)
    fun period(task: Task): String {
        val start = date(task.start) ?: return "날짜 없음"
        val end = date(task.end)
        val format = DateTimeFormatter.ofPattern("yyyy.M.d")
        val from = start.format(format) + (time(task.start)?.let { " $it" } ?: "")
        val to = end?.format(format)?.plus(time(task.end)?.let { " $it" } ?: "")
        return if (to == null || to == from) from else "$from – $to"
    }
    fun label(task: Task, today: LocalDate = LocalDate.now()): String {
        val start = date(task.scheduleStart) ?: return "날짜 없음"
        val end = date(task.scheduleEnd)
        val day = when(start) { today -> "오늘"; today.plusDays(1) -> "내일"; else -> start.format(DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN)) }
        val clock = time(task.scheduleStart)
        return if (end != null && end != start) "$day – ${end.format(DateTimeFormatter.ofPattern("M월 d일"))}" else day + (clock?.let { " · $it" } ?: "")
    }
    fun sortMillis(value: String?): Long = if (value == null) Long.MAX_VALUE else runCatching {
        if (value.length == 10) LocalDate.parse(value).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        else OffsetDateTime.parse(value).toInstant().toEpochMilli()
    }.getOrDefault(Long.MAX_VALUE)
    val ordering = compareBy<Task> { it.completed }.thenBy { it.priorityRank }.thenBy { it.sortOrder ?: Long.MAX_VALUE }.thenBy { sortMillis(it.scheduleStart) }.thenBy { it.title }.thenBy { it.id }
}
