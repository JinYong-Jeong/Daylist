package app.daylist

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.daylist.data.DaylistDatabase
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), DaylistDatabase::class.java)
    @Test fun v13UpdateKeepsDeadlineAndQueuedEdits() {
        val name = "migration-v3-${System.nanoTime()}"
        helper.createDatabase(name, 3).apply {
            execSQL("INSERT INTO tasks (id,title,completed,start,url,remoteEdited,sourceId) VALUES ('old','기존 할 일',0,'2026-12-11','','','source')")
            execSQL("INSERT INTO outbox (pageId,payload,createdAt,attempts,sourceId) VALUES ('old','{}',1,0,'source')")
            close()
        }
        helper.runMigrationsAndValidate(name, 4, true, DaylistDatabase.MIGRATION_3_4).apply {
            query("SELECT start,plannedStart,canUndoSchedule FROM tasks WHERE id='old'").use {
                assertTrue(it.moveToFirst()); assertEquals("2026-12-11", it.getString(0)); assertTrue(it.isNull(1)); assertEquals(0,it.getInt(2))
            }
            query("SELECT COUNT(*) FROM outbox WHERE pageId='old'").use { assertTrue(it.moveToFirst()); assertEquals(1,it.getInt(0)) }
            close()
        }
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(name)
    }
    @Test fun upgradeFromTwoPreservesStarAndDefaultsOptionalPriority() {
        val name = "migration-v2-${System.nanoTime()}"
        helper.createDatabase(name, 2).apply {
            execSQL("INSERT INTO tasks (id,title,completed,url,remoteEdited,sourceId,important) VALUES ('old','별표',0,'','','source',1)")
            close()
        }
        helper.runMigrationsAndValidate(name, 3, true, DaylistDatabase.MIGRATION_2_3).apply {
            query("SELECT important,sortOrder,priority,hasPriority FROM tasks WHERE id='old'").use {
                assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)); assertTrue(it.isNull(1)); assertTrue(it.isNull(2)); assertEquals(0, it.getInt(3))
            }
            close()
        }
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(name)
    }
    @Test fun upgradePreservesExistingTasksAndOutbox() {
        val name = "migration-${System.nanoTime()}"
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO tasks (id,title,completed,start,end,url,remoteEdited,sourceId) VALUES ('old','기존 할 일',1,'2026-10-01',NULL,'','','source')")
            execSQL("INSERT INTO outbox (pageId,payload,createdAt,attempts,error,sourceId) VALUES ('old','{\"completed\":true}',1,0,NULL,'source')")
            close()
        }
        helper.runMigrationsAndValidate(name, 2, true, DaylistDatabase.MIGRATION_1_2).apply {
            query("SELECT title, completed, important, notionId FROM tasks WHERE id='old'").use {
                assertTrue(it.moveToFirst()); assertEquals("기존 할 일", it.getString(0)); assertEquals(1, it.getInt(1))
                assertEquals(0, it.getInt(2)); assertTrue(it.isNull(3))
            }
            query("SELECT kind, started, payload FROM outbox WHERE pageId='old'").use {
                assertTrue(it.moveToFirst()); assertEquals("PATCH", it.getString(0)); assertEquals(0, it.getInt(1))
                assertEquals("{\"completed\":true}", it.getString(2))
            }
            close()
        }
        InstrumentationRegistry.getInstrumentation().targetContext.deleteDatabase(name)
    }
}
