package app.daylist.data

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

data class TimelineSegment(val offset: Double, val length: Double, val before: Boolean, val after: Boolean)

object TimelineGeometry {
    fun segment(task: Task, first: LocalDate, days: Int, zone: ZoneId = ZoneId.systemDefault()): TimelineSegment? {
        fun position(value: String): Double = if (value.length == 10) LocalDate.parse(value).toEpochDay().toDouble() else {
            val local = OffsetDateTime.parse(value).atZoneSameInstant(zone)
            local.toLocalDate().toEpochDay() + local.toLocalTime().toSecondOfDay() / 86400.0
        }
        val start = task.scheduleStart ?: return null
        return runCatching {
            val from = position(start) - first.toEpochDay()
            val to = task.scheduleEnd?.let { position(it) - first.toEpochDay() + if (it.length == 10) 1.0 else 0.0 }
                ?: (from + if (start.length == 10) 1.0 else .08)
            val actualEnd = maxOf(to, from + .02)
            if (actualEnd <= 0 || from >= days) null else {
                val left = from.coerceAtLeast(0.0); val right = actualEnd.coerceAtMost(days.toDouble())
                TimelineSegment(left, right - left, from < 0, actualEnd > days)
            }
        }.getOrNull()
    }
    fun label(task: Task): String {
        fun part(value: String): String = TaskDates.date(value)?.toString().orEmpty() + (TaskDates.time(value)?.let { " $it" } ?: "")
        return task.scheduleStart?.let { part(it) + (task.scheduleEnd?.takeIf { end -> end != it }?.let { end -> " ~ ${part(end)}" } ?: "") } ?: "날짜 없음"
    }
}
