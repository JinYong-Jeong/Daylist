package app.daylist.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.daylist.DaylistApp
import app.daylist.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class Notice(val message: String, val undoId: String? = null, val undoValue: Boolean = false, val undoPlan: Boolean = false)
class DaylistViewModel(application: Application) : AndroidViewModel(application) {
    val app = application as DaylistApp
    val repository = app.repository
    val tasks = repository.dao.observeTasks().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val edits = repository.dao.observeEdits().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val sync = repository.dao.observeSync().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val notices = MutableSharedFlow<Notice>(extraBufferCapacity = 8)
    fun action(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e }
        catch (e: Exception) { notices.emit(Notice(e.message ?: "작업을 완료하지 못했습니다.")) }
    }
    fun toggle(task: Task) = action {
        repository.setCompleted(task.id, !task.completed)
        notices.emit(Notice(if (!task.completed) "하나 더 마쳤어요." else "미완료로 변경했어요.", task.id, task.completed))
    }
}
