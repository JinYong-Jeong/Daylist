package app.daylist

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.daylist.data.TaskPageStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskDetailFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun checklistTitleOpensBodyAndHandoffPersistsAfterReopening() {
        val app = compose.activity.daylist
        runBlocking { app.repository.startDemo() }
        val task = runBlocking { app.repository.dao.task("demo-2")!! }
        val store = TaskPageStore(app)
        fun openDetail() {
            compose.onNodeWithTag("task_list").performScrollToNode(hasTestTag("detail_demo-2"))
            compose.onNodeWithTag("detail_demo-2").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("detail_title").fetchSemanticsNodes().isNotEmpty() }
        }
        openDetail()
        compose.onNodeWithTag("detail_title").assertTextEquals(task.title)
        val blockTag = "body_check_demo-2-todo"
        compose.onNodeWithTag("detail_list").performScrollToNode(hasTestTag(blockTag))
        val oldValue = runBlocking { store.observe(task).first().blocks.first { it.type == "to_do" }.checked!! }
        compose.onNodeWithTag(blockTag).performClick()
        compose.waitUntil(5_000) { runBlocking { store.observe(task).first().blocks.first { it.type == "to_do" }.checked == !oldValue } }
        compose.onNodeWithTag("detail_list").performScrollToNode(hasTestTag("handoff_tab"))
        compose.onNodeWithTag("handoff_tab").performClick()
        compose.onNodeWithTag("new_handoff").performScrollTo().performClick()
        compose.onNodeWithText("뮤즈").performClick()
        val note = "검토를 마친 표 ${System.nanoTime()}"
        compose.onNodeWithTag("handoff_context").performTextInput(note)
        compose.onNodeWithTag("handoff_next").performTextInput("결과 비교")
        compose.onNodeWithTag("save_handoff").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { store.observe(task).first().handoffs.any { it.target == "뮤즈" && it.context == note && it.nextStep == "결과 비교" } } }
        androidx.test.espresso.Espresso.pressBack()
        openDetail()
        compose.onNodeWithTag("handoff_tab").performClick()
        compose.onNodeWithTag("detail_list").performScrollToNode(hasText(note))
        compose.onNodeWithText(note).assertIsDisplayed()
        androidx.test.espresso.Espresso.pressBack()
    }
}
