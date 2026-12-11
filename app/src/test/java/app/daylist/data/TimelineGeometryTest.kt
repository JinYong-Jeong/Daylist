package app.daylist.data

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TimelineGeometryTest {
    private val first = LocalDate.parse("2026-10-01")
    @Test fun dateRangeIncludesEndDayAndClipsBothSides() {
        val bar = TimelineGeometry.segment(Task("a", "기간", start = "2026-09-28", end = "2026-10-12"), first, 7)!!
        assertEquals(0.0, bar.offset, .0001); assertEquals(7.0, bar.length, .0001)
        assertTrue(bar.before); assertTrue(bar.after)
        assertEquals(3.0, TimelineGeometry.segment(Task("b", "사흘", start = "2026-10-02", end = "2026-10-04"), first, 7)!!.length, .0001)
    }
    @Test fun timedEventsUseLocalTimeAndMidnightDoesNotSpillToNextDay() {
        val task = Task("a", "밤 일정", start = "2026-10-01T12:00:00Z", end = "2026-10-01T15:00:00Z")
        val bar = TimelineGeometry.segment(task, first, 7, ZoneId.of("Asia/Seoul"))!!
        assertEquals(.875, bar.offset, .0001); assertEquals(.125, bar.length, .0001)
        assertNull(TimelineGeometry.segment(task, first.plusDays(1), 7, ZoneId.of("Asia/Seoul")))
    }
    @Test fun undatedAndOutsideWindowHaveNoBarButPointEventsRemainVisible() {
        assertNull(TimelineGeometry.segment(Task("a", "없음"), first, 7))
        assertNull(TimelineGeometry.segment(Task("a", "미래", start = "2026-10-08"), first, 7))
        assertNull(TimelineGeometry.segment(Task("a", "과거", start = "2026-09-30"), first, 7))
        assertTrue(TimelineGeometry.segment(Task("a", "한 시점", start = "2026-10-01T09:00:00+09:00"), first, 7)!!.length > 0)
    }
    @Test fun remotePriorityReplacesDisplayWhileLocalStarAndOrderArePreserved() {
        val old = Task("a", "로컬", important = true, sortOrder = 8)
        val remote = old.copy(title = "원격", important = false, sortOrder = null, priority = "하", hasPriority = true)
        val merged = SyncEngine.mergeRemote(remote, old, emptyList())
        assertEquals("하", merged.priority); assertFalse(merged.pinned); assertTrue(merged.important); assertEquals(8L, merged.sortOrder)
        val removed = SyncEngine.mergeRemote(remote.copy(hasPriority = false, priority = null), merged, emptyList())
        assertTrue(removed.pinned)
    }
    @Test fun priorityGroupsStayAheadOfManualRanks() {
        val high = Task("h", "상", hasPriority = true, priority = "상", sortOrder = 9)
        val medium = high.copy(id = "m", priority = "중", sortOrder = 0)
        val low = high.copy(id = "l", priority = "하", sortOrder = 0)
        assertEquals(listOf("h", "m", "l"), listOf(low, medium, high).sortedWith(TaskDates.ordering).map { it.id })
    }
}
