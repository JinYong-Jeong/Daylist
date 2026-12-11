package app.daylist

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.*
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun checklistTimelineEditingAndThemeWorkOffline() {
        val app = compose.activity.daylist
        runBlocking { app.repository.startDemo() }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("mode_checklist").fetchSemanticsNodes().isNotEmpty() }
        capture("checklist")
        compose.onNodeWithTag("check_demo-2").performScrollTo().performClick()
        compose.waitUntil(5000) { runBlocking { app.database.tasks().task("demo-2")?.completed == true } }
        assertTrue(runBlocking { app.database.tasks().edits().isEmpty() })
        compose.onNodeWithTag("task_list").performScrollToIndex(0)
        compose.onNodeWithTag("mode_timeline").performScrollTo().performClick()
        compose.onNodeWithText("한눈에 보는 흐름.").assertExists()
        compose.onNodeWithTag("task_list").performScrollToIndex(4)
        capture("timeline")
        compose.onNodeWithTag("timeline_row_demo-3").performScrollTo()
        compose.onAllNodesWithText("디자인 레퍼런스 살펴보기")[0].performClick()
        compose.onNodeWithTag("detail_edit").performClick()
        compose.onNodeWithTag("edit_title").performTextReplacement("오프라인에서 수정한 할 일")
        compose.onNodeWithTag("save_task").performScrollTo().performClick()
        compose.waitUntil(5000) { runBlocking { app.database.tasks().task("demo-3")?.title == "오프라인에서 수정한 할 일" } }
        androidx.test.espresso.Espresso.pressBack()
        compose.onNodeWithTag("task_list").performScrollToIndex(0)
        compose.onNodeWithTag("settings_button").performClick()
        compose.onNodeWithText("다크").performScrollTo().performClick()
        capture("settings-dark")
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
        capture("home-dark")
        compose.activityRule.scenario.recreate()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("mode_timeline").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("dark", app.settings.theme)
        assertTrue(runBlocking { app.database.tasks().task("demo-2")!!.completed })
        assertEquals("오프라인에서 수정한 할 일", runBlocking { app.database.tasks().task("demo-3")!!.title })
    }
    private fun capture(name: String) {
        compose.waitForIdle()
        // Semantics can become ready before the emulator has presented the frame.
        Thread.sleep(350)
        val instrument = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrument.uiAutomation.takeScreenshot()
        val folder = File(instrument.targetContext.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
        FileOutputStream(File(folder, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
