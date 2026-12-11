package app.daylist.data

import android.content.Context
import app.daylist.daylist
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

class DaylistSchedule(context: Context) {
    private val repository = context.daylist.repository
    suspend fun defer(taskId: String, target: LocalDate) = repository.changePlan(taskId, target)
    suspend fun undo(taskId: String) = repository.changePlan(taskId, null)
}

internal fun shiftedPlan(task: Task, target: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Pair<String, String?> {
    val start = task.scheduleStart ?: return target.toString() to null
    val offset = ChronoUnit.DAYS.between(requireNotNull(TaskDates.date(start, zone)), target)
    fun shift(value: String): String = if (value.length == 10) LocalDate.parse(value).plusDays(offset).toString()
        else OffsetDateTime.parse(value).atZoneSameInstant(zone).plusDays(offset).toOffsetDateTime().toString()
    return shift(start) to task.scheduleEnd?.let(::shift)
}

internal fun sameDateValue(a: String?, b: String?) = a == b ||
    (a != null && b != null && a.length > 10 && b.length > 10 &&
        runCatching { OffsetDateTime.parse(a).isEqual(OffsetDateTime.parse(b)) }.getOrDefault(false))
