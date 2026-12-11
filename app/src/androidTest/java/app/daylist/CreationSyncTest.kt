package app.daylist

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.daylist.data.*
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class CreationSyncTest {
    private lateinit var db: DaylistDatabase
    private val connection = Connection("test", "db", "source", "title", "date", "done", "Tasks")
    private val draft = Task("local:draft", "새 할 일", start = "2026-10-01", end = "2026-10-03", sourceId = "source", important = true)
    @Before fun setup() { db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, DaylistDatabase::class.java).build() }
    @After fun finish() { db.close() }
    private suspend fun enqueue() = db.withTransaction {
        db.tasks().putTask(draft)
        db.tasks().addEdit(PendingEdit(pageId = draft.id, sourceId = "source", kind = "CREATE", payload = """{"title":"새 할 일","completed":false,"start":"2026-10-01","end":"2026-10-03"}"""))
    }
    @Test fun creationKeepsStableIdImportanceAndEditsMadeDuringUpload() = runBlocking {
        enqueue()
        var completed = false
        var creates = 0
        val api = object : NotionGateway {
            override suspend fun create(connection: Connection, payload: String): Task {
                creates++
                db.withTransaction {
                    db.tasks().putTask(draft.copy(completed = true))
                    db.tasks().addEdit(PendingEdit(pageId = draft.id, payload = """{"completed":true}""", sourceId = "source"))
                }
                return draft.copy(id = "remote", important = false)
            }
            override suspend fun patch(connection: Connection, pageId: String, payload: String) {
                assertEquals("remote", pageId); completed = true
            }
            override suspend fun fetch(connection: Connection) = listOf(draft.copy(id = "remote", important = false, completed = completed, remoteEdited = "edited"))
        }
        val sync = SyncEngine(db, api)
        sync.sync(connection)
        assertEquals(1, db.tasks().allTasks().size)
        val local = db.tasks().task(draft.id)!!
        assertEquals("remote", local.notionId); assertTrue(local.important); assertTrue(local.completed)
        assertEquals("PATCH", db.tasks().edits().single().kind)
        sync.sync(connection)
        assertEquals(1, creates); assertTrue(completed); assertTrue(db.tasks().edits().isEmpty())
        assertTrue(db.tasks().task(draft.id)!!.important)
    }
    @Test fun lostCreationResponseNeverAutomaticallyCreatesDuplicate() = runBlocking {
        enqueue()
        var creates = 0
        val api = object : NotionGateway {
            override suspend fun create(connection: Connection, payload: String): Task { creates++; throw IOException("response lost") }
            override suspend fun patch(connection: Connection, pageId: String, payload: String) = error("Must not patch unresolved draft")
            override suspend fun fetch(connection: Connection) = emptyList<Task>()
        }
        val sync = SyncEngine(db, api)
        sync.sync(connection)
        db.tasks().retryEdits() // Normal refresh must not blindly replay an ambiguous POST.
        sync.sync(connection)
        assertEquals(1, creates)
        assertNotNull(db.tasks().task(draft.id)); assertTrue(db.tasks().edits().single().started)
        assertEquals(SyncEngine.CREATION_UNCERTAIN, db.tasks().edits().single().error)
    }
    @Test fun restartAfterPostBeginsRequiresReconciliation() = runBlocking {
        val op = enqueue()
        db.tasks().markStarted(op, true)
        val api = object : NotionGateway {
            override suspend fun create(connection: Connection, payload: String): Task = error("Must not repeat in-flight POST")
            override suspend fun patch(connection: Connection, pageId: String, payload: String) = error("No PATCH expected")
            override suspend fun fetch(connection: Connection) = emptyList<Task>()
        }
        SyncEngine(db, api).sync(connection)
        assertEquals(SyncEngine.CREATION_UNCERTAIN, db.tasks().edits().single().error)
        assertNotNull(db.tasks().task(draft.id))
    }
    @Test fun rejectedRateLimitedCreationCanRetrySafely() = runBlocking {
        enqueue()
        var attempts = 0
        val api = object : NotionGateway {
            override suspend fun create(connection: Connection, payload: String): Task {
                attempts++; if (attempts == 1) throw NotionFailure(429, "잠시 후 재시도", 1)
                return draft.copy(id = "remote")
            }
            override suspend fun patch(connection: Connection, pageId: String, payload: String) = Unit
            override suspend fun fetch(connection: Connection) = emptyList<Task>() // Query can lag behind creation.
        }
        val sync = SyncEngine(db, api)
        try { sync.sync(connection); fail() } catch (_: NotionFailure) { }
        assertFalse(db.tasks().edits().single().started)
        sync.sync(connection)
        assertEquals(2, attempts); assertTrue(db.tasks().edits().isEmpty()); assertNotNull(db.tasks().task(draft.id))
    }
    @Test fun repositoryQueuesNewTaskAndLaterEditsWhileImportanceStaysLocal() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "creation-test-${System.nanoTime()}-"
        val isolated = object : android.content.ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) = context.getSharedPreferences(prefix + name, mode)
        }
        val settings = SecureSettings(isolated)
        try {
            assertFalse(context.daylist.settings.hasConnection)
            settings.save(connection)
            val repository = TaskRepository(context, db, settings, NotionApi())
            repository.createTask("오프라인에서 추가", "2026-10-01", "2026-10-03")
            val local = db.tasks().allTasks().single()
            assertTrue(local.id.startsWith("local:")); assertNull(local.notionId)
            assertEquals("CREATE", db.tasks().edits().single().kind)
            repository.setImportant(local.id, true)
            assertEquals(1, db.tasks().edits().size)
            repository.setCompleted(local.id, true)
            assertEquals(listOf("CREATE", "PATCH"), db.tasks().edits().map { it.kind })
            assertTrue(db.tasks().task(local.id)!!.completed); assertTrue(db.tasks().task(local.id)!!.important)
        } finally { context.deleteSharedPreferences(prefix + "daylist_settings") }
    }
}
