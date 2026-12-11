package app.daylist.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.daylist.daylist
import app.daylist.sync.SyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

internal data class PageKey(val source: String, val task: String) {
    val args get() = arrayOf(source, task)
}

internal data class PageEdit(val key: PageKey, val id: String, val kind: String, val value: JSONObject, val error: String?)

internal class PageDatabase(context: Context, name: String? = "daylist-pages.db") : SQLiteOpenHelper(context, name, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pages (source TEXT NOT NULL, task TEXT NOT NULL, fetched INTEGER NOT NULL, PRIMARY KEY(source,task))")
        db.execSQL("CREATE TABLE entries (source TEXT NOT NULL, task TEXT NOT NULL, kind TEXT NOT NULL, entry TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY(source,task,kind,entry))")
        db.execSQL("CREATE TABLE edits (id TEXT PRIMARY KEY, source TEXT NOT NULL, task TEXT NOT NULL, kind TEXT NOT NULL, value TEXT NOT NULL, error TEXT)")
        db.execSQL("CREATE INDEX edits_page ON edits(source,task)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun edits(source: String, task: String? = null): List<PageEdit> {
        val where = if (task == null) "source=?" else "source=? AND task=?"
        val args = if (task == null) arrayOf(source) else arrayOf(source, task)
        return readableDatabase.rawQuery("SELECT task,id,kind,value,error FROM edits WHERE $where ORDER BY rowid", args).use { c ->
            buildList {
                while (c.moveToNext()) add(PageEdit(PageKey(source, c.getString(0)), c.getString(1), c.getString(2),
                    JSONObject(c.getString(3)), c.getString(4)))
            }
        }
    }

    fun read(key: PageKey): TaskPageSnapshot {
        val db = readableDatabase
        val blocks = mutableListOf<TaskPageBlock>()
        val handoffs = linkedMapOf<String, TaskHandoff>()
        db.rawQuery("SELECT kind,value FROM entries WHERE source=? AND task=? ORDER BY rowid", key.args).use { c ->
            while (c.moveToNext()) {
                val value = JSONObject(c.getString(1))
                if (c.getString(0) == "note") {
                    val note = PageContent.decodeHandoff(value)
                    handoffs[note.id] = note
                } else blocks += PageContent.decodeBlock(value)
            }
        }
        val fetched = db.rawQuery("SELECT fetched FROM pages WHERE source=? AND task=?", key.args).use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        }
        val edits = edits(key.source, key.task)
        val checks = mutableMapOf<String, Boolean>()
        for (edit in edits) {
            if (edit.kind == "note") {
                val note = PageContent.decodeHandoff(edit.value)
                handoffs[note.id] = note.copy(pending = true)
            } else checks[edit.value.getString("block")] = edit.value.getBoolean("checked")
        }
        return TaskPageSnapshot(
            blocks.map { b -> checks[b.id]?.let { b.copy(checked = it) } ?: b },
            handoffs.values.sortedByDescending { it.createdAt }, fetched, edits.size, edits.firstNotNullOfOrNull { it.error })
    }

    fun save(key: PageKey, page: TaskPageSnapshot) = transaction {
        delete("entries", "source=? AND task=?", key.args)
        for (block in page.blocks) entry(this, key, "block", block.id, PageContent.encode(block))
        for (note in page.handoffs) entry(this, key, "note", note.id, PageContent.encode(note))
        execSQL("INSERT OR REPLACE INTO pages VALUES(?,?,?)", arrayOf(key.source, key.task, page.fetchedAt))
    }

    private fun entry(db: SQLiteDatabase, key: PageKey, kind: String, id: String, value: JSONObject) {
        db.execSQL("INSERT OR REPLACE INTO entries VALUES(?,?,?,?,?)", arrayOf(key.source, key.task, kind, id, value.toString()))
    }

    private fun apply(db: SQLiteDatabase, edit: PageEdit) {
        val key = edit.key
        if (edit.kind == "note") {
            entry(db, key, "note", edit.id, edit.value)
        } else {
            val id = edit.value.getString("block")
            val args = arrayOf(key.source,key.task,id)
            val current = db.rawQuery("SELECT value FROM entries WHERE source=? AND task=? AND kind='block' AND entry=?", args)
                .use { if (it.moveToFirst()) JSONObject(it.getString(0)) else null }
            if (current != null) {
                current.put("checked", edit.value.getBoolean("checked"))
                val v = ContentValues().apply { put("value", current.toString()) }
                db.update("entries", v, "source=? AND task=? AND kind='block' AND entry=?", args)
            }
        }
    }

    fun enqueue(edit: PageEdit, demo: Boolean) = transaction {
        if (demo) apply(this, edit) else execSQL("INSERT INTO edits(id,source,task,kind,value) VALUES(?,?,?,?,?)",
            arrayOf(edit.id, edit.key.source, edit.key.task, edit.kind, edit.value.toString()))
    }

    fun acknowledge(edit: PageEdit) = transaction {
        apply(this, edit)
        delete("edits", "id=?", arrayOf(edit.id))
    }

    fun fail(edit: PageEdit, reason: String) {
        writableDatabase.execSQL("UPDATE edits SET error=? WHERE id=?", arrayOf(reason,edit.id))
    }

    fun retry(key: PageKey) {
        writableDatabase.execSQL("UPDATE edits SET error=NULL WHERE source=? AND task=?", key.args)
    }
    fun discardFailed(key: PageKey) {
        writableDatabase.delete("edits", "source=? AND task=? AND error IS NOT NULL", key.args)
    }

    fun pendingOutside(source: String): Boolean = readableDatabase.rawQuery(
        "SELECT 1 FROM edits WHERE source<>? LIMIT 1", arrayOf(source)).use { it.moveToFirst() }

    private fun transaction(body: SQLiteDatabase.() -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try { db.body(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
}

class TaskPageStore(context: Context) {
    private val app = context.daylist
    private val db get() = database(app)
    private fun key(task: Task) = PageKey(task.sourceId, task.id)

    private fun checkSource(task: Task): Connection? {
        if (task.sourceId == "demo" && app.settings.demo) return null
        val connection = if (app.settings.demo) null else app.settings.connection()
        require(connection != null && connection.sourceId == task.sourceId) { "이 할 일을 불러온 Notion DB에 연결해 주세요." }
        return connection
    }

    fun observe(task: Task): Flow<TaskPageSnapshot> = changes.map { db.read(key(task)) }
        .distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun refresh(task: Task): Unit = withContext(Dispatchers.IO) {
        remoteLock.withLock {
            val connection = checkSource(task)
            val key = key(task)
            if (connection == null) {
                if (db.read(key).fetchedAt == 0L) db.save(key, demoPage(task))
            } else {
                val remoteId = remoteId(task) ?: return@withLock
                val page = try { app.api.readTaskPage(connection, remoteId) }
                    catch (e: CancellationException) { throw e }
                    catch (e: NotionFailure) { throw e }
                    catch (e: IOException) { throw IOException("Notion 본문을 불러오지 못했습니다. 네트워크를 확인해 주세요.", e) }
                db.save(key, page)
                if (db.read(key).error != null) {
                    db.retry(key)
                    SyncScheduler.now(app)
                }
            }
            changed()
        }
    }

    suspend fun addHandoff(task: Task, target: String, context: String, nextStep: String, kind: String = "인계") {
        val note = TaskHandoff(UUID.randomUUID().toString(), target.trim(), context.trim(), nextStep.trim(), kind.trim())
        require(note.target.isNotEmpty() && note.kind.isNotEmpty() && (note.context.isNotEmpty() || note.nextStep.isNotEmpty())) {
            "받는 대상과 전달할 내용을 입력해 주세요."
        }
        require(note.target.length <= 100 && note.kind.length <= 100 && note.context.length <= 2000 && note.nextStep.length <= 2000) {
            "내용과 다음 행동은 각각 2,000자까지 작성할 수 있습니다."
        }
        enqueue(task, PageEdit(key(task), note.id, "note", PageContent.encode(note), null))
    }

    suspend fun setChecked(task: Task, blockId: String, checked: Boolean) = withContext(Dispatchers.IO) {
        require(db.read(key(task)).blocks.any { it.id == blockId && it.type == "to_do" }) { "이 페이지의 체크 항목을 찾을 수 없습니다." }
        val value = JSONObject().put("block", blockId).put("checked", checked)
        enqueue(task, PageEdit(key(task), UUID.randomUUID().toString(), "check", value, null))
    }

    private suspend fun enqueue(task: Task, edit: PageEdit) = withContext(Dispatchers.IO) {
        val demo = checkSource(task) == null
        if (demo) remoteLock.withLock {
            if (db.read(edit.key).fetchedAt == 0L) db.save(edit.key, demoPage(task))
            db.enqueue(edit, true)
        } else db.enqueue(edit, false)
        changed()
        if (!demo) SyncScheduler.now(app)
    }

    suspend fun pendingOutside(sourceId: String): Boolean = withContext(Dispatchers.IO) { db.pendingOutside(sourceId) }

    suspend fun retry(task: Task) = withContext(Dispatchers.IO) {
        checkSource(task)
        db.retry(key(task))
        changed()
        SyncScheduler.now(app)
    }

    suspend fun discardFailed(task: Task) = withContext(Dispatchers.IO) {
        checkSource(task)
        db.discardFailed(key(task))
        changed()
        SyncScheduler.now(app)
    }

    suspend fun flush(): Boolean = withContext(Dispatchers.IO) {
        remoteLock.withLock {
            if (app.settings.demo) return@withLock true
            val connection = app.settings.connection() ?: return@withLock true
            val blocked = mutableSetOf<PageKey>()
            for (edit in db.edits(connection.sourceId)) {
                if (edit.error != null || edit.key in blocked) { blocked += edit.key; continue }
                val local = app.database.tasks().task(edit.key.task)
                if (local == null || local.sourceId != connection.sourceId) {
                    db.fail(edit, "원래 할 일을 찾을 수 없습니다. Notion DB와 페이지를 확인해 주세요.")
                    changed()
                    blocked += edit.key
                    continue
                }
                val id = remoteId(local)
                if (id == null) { blocked += edit.key; continue } // Await CREATE in the task outbox.
                try {
                    if (edit.kind == "note") app.api.appendTaskHandoff(connection, id, PageContent.decodeHandoff(edit.value))
                    else app.api.setBlockChecked(connection, id, edit.value.getString("block"), edit.value.getBoolean("checked"))
                    db.acknowledge(edit)
                } catch (e: CancellationException) { throw e }
                catch (e: NotionFailure) {
                    if (e.transient || e.status == 408) return@withLock false
                    db.fail(edit, e.safeMessage)
                    blocked += edit.key
                } catch (e: IOException) { return@withLock false }
                changed()
            }
            true
        }
    }

    private fun remoteId(task: Task) = task.notionId ?: task.id.takeUnless { it.startsWith("local:") }

    private fun demoPage(task: Task): TaskPageSnapshot {
        val blocks = if (!task.id.startsWith("demo-")) emptyList() else listOf(
            TaskPageBlock(task.id + "-heading", "heading_2", "진행 메모"),
            TaskPageBlock(task.id + "-text", "paragraph", task.title + "에 필요한 자료와 다음 행동을 모아 두는 페이지예요."),
            TaskPageBlock(task.id + "-todo", "to_do", "다음에 이어서 할 행동 정하기", checked = false),
        )
        return TaskPageSnapshot(blocks = blocks, fetchedAt = System.currentTimeMillis())
    }

    companion object {
        @Volatile private var instance: PageDatabase? = null
        private val changes = MutableStateFlow(0L)
        private val remoteLock = Mutex()
        private fun changed() = changes.update { it + 1 }
        private fun database(context: Context): PageDatabase = instance ?: synchronized(this) {
            instance ?: PageDatabase(context.applicationContext).also { instance = it }
        }
    }
}
