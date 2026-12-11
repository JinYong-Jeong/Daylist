package app.daylist

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.daylist.data.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TaskPageQueueTest {
    @Test fun localEditsSurviveReopenAndNeverCrossSources() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-page-" + UUID.randomUUID() + ".db"
        val page = PageKey("one", "local:abc")
        val other = PageKey("two", page.task)
        val check = TaskPageBlock("block", "to_do", "결과 확인", checked = false)
        val edit = PageEdit(page, "check-id", "check", JSONObject().put("block", check.id).put("checked", true), null)
        val note = TaskHandoff(UUID.randomUUID().toString(), "Dot", "내용", "자료 확인")
        val handoff = PageEdit(page, note.id, "note", PageContent.encode(note), null)
        try {
            PageDatabase(context, name).use { db ->
                db.save(page, TaskPageSnapshot(blocks = listOf(check), fetchedAt = 1234))
                db.enqueue(edit, false)
                db.enqueue(handoff, false)
                db.save(page, TaskPageSnapshot(blocks = listOf(check), fetchedAt = 5678))
            }
            PageDatabase(context, name).use { db ->
                val state = db.read(page)
                assertEquals(2, state.pendingCount)
                assertEquals(true, state.blocks.single().checked)
                assertTrue(state.handoffs.single().pending)
                assertEquals(0, db.read(other).pendingCount)
                assertTrue(db.pendingOutside(other.source))
                db.fail(edit, "권한 확인")
                assertEquals("권한 확인", db.read(page).error)
                db.discardFailed(page)
                assertEquals(false, db.read(page).blocks.single().checked)
                db.acknowledge(handoff)
                assertFalse(db.read(page).handoffs.single().pending)
                assertFalse(db.pendingOutside(other.source))
            }
        } finally { context.deleteDatabase(name) }
    }
}
