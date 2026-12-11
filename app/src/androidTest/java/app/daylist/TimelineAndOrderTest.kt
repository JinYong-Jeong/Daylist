package app.daylist

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.daylist.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class TimelineAndOrderTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun movingTimelineBarReschedulesThePeriodAndPreservesItsDeadline() {
        val app = compose.activity.daylist
        runBlocking { app.repository.startDemo() }
        val original = runBlocking { app.database.tasks().task("demo-2")!! }
        compose.onNodeWithTag("mode_timeline").performScrollTo().performClick()
        compose.onNodeWithTag("task_list").performScrollToNode(hasTestTag("timeline_today"))
        compose.onNodeWithTag("timeline_today").performClick()
        val tag = "timeline_bar_demo-2"
        compose.onNodeWithTag("task_list").performScrollToNode(hasTestTag(tag))
        val dayWidth = with(compose.density) { 48.dp.toPx() }
        compose.onNodeWithTag(tag).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(750)
        compose.onNodeWithTag(tag).performTouchInput { moveBy(Offset(dayWidth, 0f), delayMillis = 400); up() }
        val tomorrow = LocalDate.now().plusDays(1)
        compose.waitUntil(10_000) {
            runBlocking { TaskDates.date(app.database.tasks().task(original.id)?.plannedStart) == tomorrow }
        }
        val moved = runBlocking { app.database.tasks().task(original.id)!! }
        assertEquals(original.start, moved.start)
        assertEquals(original.end, moved.end)
        assertEquals(TaskDates.time(original.start), TaskDates.time(moved.plannedStart))
        assertEquals(TaskDates.time(original.end), TaskDates.time(moved.plannedEnd))
        runBlocking { DaylistSchedule(app).undo(original.id) }
        assertNull(runBlocking { app.database.tasks().task(original.id)!!.plannedStart })
    }
    @Test fun longPressReordersAndCalendarShowsSameTasksAsBars() {
        val app = compose.activity.daylist
        runBlocking { app.repository.startDemo() }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("task_demo-2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("task_demo-2").performScrollTo()
        compose.onNodeWithTag("task_list").performScrollToIndex(5)
        compose.onNodeWithTag("task_demo-3").assertIsDisplayed()
        val first = compose.onNodeWithTag("task_demo-2").getUnclippedBoundsInRoot()
        val second = compose.onNodeWithTag("task_demo-3").getUnclippedBoundsInRoot()
        val distance = with(compose.density) { ((second.top + second.bottom - first.top - first.bottom) / 2f).toPx() }
        compose.onNodeWithTag("task_demo-2").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithTag("task_demo-2").performTouchInput { moveBy(Offset(0f, distance), delayMillis = 400); up() }
        compose.waitUntil(8000) { runBlocking { app.database.tasks().task("demo-2")!!.sortOrder != null } }
        val ids = runBlocking { app.database.tasks().allTasks().filter { TaskDates.inToday(it) && !it.completed }.sortedWith(TaskDates.ordering).map { it.id } }
        assertTrue(ids.indexOf("demo-3") < ids.indexOf("demo-2"))
        compose.activityRule.scenario.recreate()
        assertEquals(ids, runBlocking { app.database.tasks().allTasks().filter { TaskDates.inToday(it) && !it.completed }.sortedWith(TaskDates.ordering).map { it.id } })
        val today = LocalDate.now()
        runBlocking {
            app.database.tasks().putTasks(listOf(
                Task("range-a", "디자인 시안", start = today.minusDays(1).toString(), end = today.plusDays(3).toString(), sourceId = "demo", hasPriority = true, priority = "상"),
                Task("range-b", "앱 기능 개발", start = today.plusDays(1).toString(), end = today.plusDays(6).toString(), sourceId = "demo", hasPriority = true, priority = "중"),
                Task("range-c", "검토 및 배포", start = today.plusDays(3).toString(), end = today.plusDays(5).toString(), sourceId = "demo", hasPriority = true, priority = "하"),
            ))
        }
        compose.onNodeWithTag("task_list").performScrollToIndex(0)
        compose.onNodeWithTag("mode_timeline").performScrollTo().performClick()
        compose.onNodeWithTag("timeline_row_range-a").performScrollTo()
        compose.onNodeWithTag("timeline_bar_range-a").assertExists()
        capture("timeline-week")
        compose.onNodeWithTag("timeline_month").performClick()
        compose.onNodeWithTag("timeline_horizontal").performTouchInput { swipeLeft() }
        compose.onNodeWithTag("timeline_today").performClick()
        compose.onNodeWithTag("task_list").performScrollToNode(hasTestTag("timeline_row_range-b"))
        capture("timeline-month")
        compose.onNodeWithTag("timeline_check_range-b").performClick()
        compose.waitUntil(5000) { runBlocking { app.database.tasks().task("range-b")!!.completed } }
        assertTrue(runBlocking { app.database.tasks().edits().isEmpty() })
    }
    @Test fun filteredReorderPreservesHiddenTasksAndRemoteMergeKeepsRanks() {
        val app = compose.activity.daylist
        runBlocking {
            app.repository.startDemo()
            val group = app.database.tasks().allTasks().filter { !it.completed }.sortedWith(TaskDates.ordering)
            val visible = group.filter { TaskDates.inToday(it) }.map { it.id }.reversed()
            app.repository.reorderTasks(visible)
            val after = app.database.tasks().allTasks().filter { !it.completed }.sortedWith(TaskDates.ordering)
            group.forEachIndexed { index, task -> if (task.id !in visible) assertEquals(task.id, after[index].id) }
            assertEquals(visible, after.filter { it.id in visible }.map { it.id })
            assertTrue(app.database.tasks().edits().isEmpty())
            val local = after.first()
            assertEquals(local.sortOrder, SyncEngine.mergeRemote(local.copy(sortOrder = null), local, emptyList()).sortOrder)
        }
    }
    private fun capture(name: String) {
        compose.waitForIdle(); Thread.sleep(400)
        val instrument = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrument.uiAutomation.takeScreenshot()
        val folder = java.io.File(instrument.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        java.io.FileOutputStream(java.io.File(folder, "$name.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
