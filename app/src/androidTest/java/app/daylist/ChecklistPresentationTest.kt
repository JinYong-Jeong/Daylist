package app.daylist

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.daylist.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ChecklistPresentationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun visibilityPersistsAndTodayDeadlineHasItsOwnSection() {
        val app = compose.activity.daylist
        val today = LocalDate.now()
        runBlocking {
            app.repository.startDemo()
            app.database.tasks().clearTasks()
            app.database.tasks().putTasks(listOf(
                Task("due", "오늘 마감", start = today.minusDays(2).toString(), end = today.toString(), sourceId = "demo"),
                Task("later", "계속 진행", start = today.toString(), end = today.plusDays(3).toString(), important = true, sourceId = "demo"),
                Task("done", "완료 기록", completed = true, start = today.toString(), sourceId = "demo")
            ))
        }
        app.settings.showCompleted = false
        compose.waitForIdle()
        compose.onNodeWithTag("completed_visibility").assertIsOff().performClick()
        assertTrue(app.settings.showCompleted)
        compose.onNodeWithTag("task_list").performScrollToNode(hasTestTag("task_done"))
        compose.onNodeWithTag("task_done").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithTag("task_list").performScrollToIndex(0)
        compose.onNodeWithTag("completed_visibility").assertIsOn().performClick()
        compose.onNodeWithTag("task_list").performScrollToNode(hasTestTag("due_today_label"))
        compose.onNodeWithTag("due_today_label").assertIsDisplayed()
        compose.onNodeWithTag("task_due").assertExists()
        compose.onNodeWithTag("task_list").performScrollToNode(hasTestTag("due_today_divider"))
        compose.onNodeWithTag("task_done").assertDoesNotExist()
        assertFalse(SecureSettings(compose.activity).showCompleted)
        val instrument = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val bitmap = instrument.uiAutomation.takeScreenshot()
        val file = java.io.File(instrument.targetContext.getExternalFilesDir(null), "screenshots/checklist-1.3.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
    }
}
