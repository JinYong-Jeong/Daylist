package app.daylist

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.daylist.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class SyncEngineTest {
    private lateinit var db: DaylistDatabase
    private val connection = Connection("test", "db", "source", "title", "date", "done", "Tasks")
    @Before fun setup() { db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, DaylistDatabase::class.java).build() }
    @After fun finish() { db.close() }
    private suspend fun enqueue(value: Boolean): Long = db.withTransaction {
        db.tasks().putTask(Task("a", "기존 제목", value, sourceId = "source"))
        db.tasks().addEdit(PendingEdit(pageId = "a", payload = """{"completed":$value}""", sourceId = "source"))
    }
    @Test fun editArrivingDuringUploadSurvivesAckAndStalePull() = runBlocking {
        enqueue(true)
        var serverValue = false
        var injectEdit = true
        val sent = mutableListOf<Boolean>()
        val api = object : NotionGateway {
            override suspend fun patch(connection: Connection, pageId: String, payload: String) {
                serverValue = JSONObject(payload).getBoolean("completed"); sent += serverValue
                if (injectEdit) { injectEdit = false; enqueue(false) }
            }
            override suspend fun fetch(connection: Connection) = listOf(Task("a", "새 서버 제목", serverValue, sourceId = "source"))
        }
        val engine = SyncEngine(db, api)
        engine.sync(connection)
        assertEquals(1, db.tasks().edits().size)
        assertFalse(db.tasks().task("a")!!.completed)
        assertEquals("새 서버 제목", db.tasks().task("a")!!.title)
        engine.sync(connection)
        assertEquals(listOf(true, false), sent)
        assertTrue(db.tasks().edits().isEmpty())
        assertFalse(db.tasks().task("a")!!.completed)
    }
    @Test fun networkFailurePreservesLocalStateAndQueue() = runBlocking {
        enqueue(true)
        val api = object : NotionGateway {
            override suspend fun patch(connection: Connection, pageId: String, payload: String) { throw IOException("offline") }
            override suspend fun fetch(connection: Connection): List<Task> = error("Must not pull after failed ordered send")
        }
        try { SyncEngine(db, api).sync(connection); fail() } catch (_: IOException) { }
        assertEquals(1, db.tasks().edits().size)
        assertTrue(db.tasks().task("a")!!.completed)
    }
    @Test fun processRestartRetainsOutbox() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "durability-test-${System.nanoTime()}.db"
        var disk = Room.databaseBuilder(context, DaylistDatabase::class.java, name).build()
        try {
            disk.withTransaction {
                disk.tasks().putTask(Task("a", "오프라인 변경", true, sourceId = "source"))
                disk.tasks().addEdit(PendingEdit(pageId = "a", payload = "{\"completed\":true}", sourceId = "source"))
            }
            disk.close()
            disk = Room.databaseBuilder(context, DaylistDatabase::class.java, name).build()
            assertTrue(disk.tasks().task("a")!!.completed)
            assertEquals(1, disk.tasks().edits().size)
        } finally { disk.close(); context.deleteDatabase(name) }
    }
    @Test fun remoteDeletionCannotRemovePendingLocalChanges() = runBlocking {
        enqueue(true)
        db.tasks().putTask(Task("b", "삭제된 정상 항목", sourceId = "source"))
        val api = object : NotionGateway {
            override suspend fun patch(connection: Connection, pageId: String, payload: String) { throw NotionFailure(404, "삭제된 페이지") }
            override suspend fun fetch(connection: Connection) = emptyList<Task>()
        }
        SyncEngine(db, api).sync(connection)
        assertNotNull(db.tasks().task("a")); assertNull(db.tasks().task("b"))
        assertNotNull(db.tasks().edits().single().error)
    }
    @Test fun duplicateSendAfterLostResponseIsIdempotent() = runBlocking {
        enqueue(true)
        var serverValue = false
        var loseResponse = true
        var sends = 0
        val api = object : NotionGateway {
            override suspend fun patch(connection: Connection, pageId: String, payload: String) {
                serverValue = JSONObject(payload).getBoolean("completed"); sends++
                if (loseResponse) { loseResponse = false; throw IOException("response lost") }
            }
            override suspend fun fetch(connection: Connection) = listOf(Task("a", "Task", serverValue, sourceId = "source"))
        }
        try { SyncEngine(db, api).sync(connection) } catch (_: IOException) { }
        SyncEngine(db, api).sync(connection)
        assertEquals(2, sends); assertTrue(serverValue); assertTrue(db.tasks().edits().isEmpty())
    }
}
