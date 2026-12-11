package app.daylist

import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.mutableIntStateOf
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import app.daylist.ui.DaylistRoot
import app.daylist.sync.SyncScheduler
import app.daylist.sync.Surfaces
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val newTaskRequest = mutableIntStateOf(0)
    private fun consumeShortcut(input: Intent) {
        if (input.getBooleanExtra("createTask", false)) {
            input.removeExtra("createTask")
            newTaskRequest.intValue++
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeShortcut(intent)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeShortcut(intent)
        setContent { DaylistRoot(createRequest = newTaskRequest.intValue) }
    }
    override fun onStart() {
        super.onStart()
        if (daylist.settings.hasConnection) SyncScheduler.now(this)
        daylist.scope.launch { Surfaces.update(this@MainActivity) }
    }
}
