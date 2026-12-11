package app.daylist

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ImprovementsFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun todayPriorityCreationAndWidgetSizeSettingsWork() {
        val app = compose.activity.daylist
        runBlocking { app.repository.startDemo() }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("mode_checklist").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("important_demo-3").performScrollTo().performClick()
        compose.waitUntil(5000) { runBlocking { app.database.tasks().task("demo-3")!!.important } }
        compose.onNodeWithTag("task_list").performScrollToNode(hasTestTag("due_today_label"))
        compose.onNodeWithTag("due_today_label").assertExists()
        capture("important")
        compose.onNodeWithTag("add_task").performClick()
        compose.onNodeWithTag("edit_title").performTextReplacement("새로 추가한 간단한 일정")
        compose.onNodeWithTag("quick_day_1").performClick()
        capture("create-task")
        compose.onNodeWithTag("save_task").performScrollTo().performClick()
        compose.waitUntil(5000) { runBlocking { app.database.tasks().allTasks().any { it.title == "새로 추가한 간단한 일정" } } }
        val created = runBlocking { app.database.tasks().allTasks().single { it.title == "새로 추가한 간단한 일정" } }
        assertEquals(LocalDate.now().plusDays(1).toString(), created.start); assertEquals(created.start, created.end)
        assertTrue(runBlocking { app.database.tasks().edits().isEmpty() })
        compose.onNodeWithTag("task_list").performScrollToIndex(0)
        compose.onNodeWithTag("filter_3").performScrollTo().performClick()
        compose.onNodeWithText("이번 주 읽을 책 고르기").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("task_list").performScrollToIndex(0)
        compose.onNodeWithTag("settings_button").performClick()
        compose.onNodeWithTag("widget_size_0").performScrollTo().performClick()
        assertEquals(0, app.settings.widgetTextSize)
        compose.onNodeWithTag("widget_size_1").performClick()
        assertEquals(1, app.settings.widgetTextSize)
        compose.onNodeWithTag("widget_size_2").performClick()
        assertEquals(2, app.settings.widgetTextSize)
        capture("widget-size-settings")
        androidx.test.espresso.Espresso.pressBack()
        compose.activityRule.scenario.recreate()
        assertEquals(2, app.settings.widgetTextSize)
        assertTrue(runBlocking { app.database.tasks().task("demo-3")!!.important })
        assertNotNull(runBlocking { app.database.tasks().task(created.id) })
    }
    private fun capture(name: String) {
        compose.waitForIdle(); Thread.sleep(500)
        val instrument = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val bitmap = instrument.uiAutomation.takeScreenshot()
        val folder = java.io.File(instrument.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        java.io.FileOutputStream(java.io.File(folder, "$name.png")).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
