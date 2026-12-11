package app.daylist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.daylist.ui.DaylistTheme
import app.daylist.ui.TaskDetailScreen

class TaskDetailActivity : ComponentActivity() {
    private var taskId by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        taskId = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
        setContent {
            DaylistTheme(daylist.settings.theme) {
                TaskDetailScreen(taskId, onBack = { finish() })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        taskId = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
    }

    companion object {
        const val EXTRA_TASK_ID = "taskId"

        fun intent(context: Context, taskId: String): Intent =
            Intent(context, TaskDetailActivity::class.java).putExtra(EXTRA_TASK_ID, taskId)
    }
}
