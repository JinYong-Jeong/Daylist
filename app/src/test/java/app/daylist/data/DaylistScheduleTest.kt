package app.daylist.data

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DaylistScheduleTest {
    @Test fun shiftsRangeAndClockTimeWithOriginalDeadlinePreserved() {
        val task = Task("1","세미나",start="2026-12-10T14:30:00+09:00",end="2026-12-11T15:30:00+09:00")
        val target = LocalDate.parse("2026-12-14")
        val (start, end) = shiftedPlan(task, target, ZoneId.of("Asia/Seoul"))
        val moved = task.copy(plannedStart = start, plannedEnd = end)
        assertTrue(sameDateValue("2026-12-14T14:30:00+09:00", start))
        assertTrue(sameDateValue("2026-12-15T15:30:00+09:00", end))
        assertTrue(TaskDates.onDay(moved,target))
        assertTrue(TaskDates.dueToday(moved, LocalDate.parse("2026-12-11")))
        assertFalse(TaskDates.onDay(moved, LocalDate.parse("2026-12-11")))
    }
    @Test fun unscheduledTaskGetsADayWithoutCreatingADeadline() {
        val date = LocalDate.parse("2026-12-12")
        assertEquals(date.toString() to null, shiftedPlan(Task("1","자료"), date))
    }
    @Test fun remotePlanChangesInvalidateOldUndo() {
        val local = Task("a","",sourceId="s", plannedStart="2026-12-12", canUndoSchedule=true)
        val remote = local.copy(plannedStart="2026-12-14",canUndoSchedule=false)
        assertFalse(SyncEngine.mergeRemote(remote,local,emptyList()).canUndoSchedule)
        val pending = PendingEdit(pageId="a",sourceId="s",payload="""{"plannedStart":"2026-12-12","plannedEnd":null}""")
        assertEquals(local, SyncEngine.mergeRemote(remote,local,listOf(pending)))
    }
}
