package app.daylist.data

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TaskDatesTest {
    private val today = LocalDate.of(2026, 10, 1)
    @Test fun rangesIncludeBothEndpoints() {
        val task = Task("a", "기간 일정", start = "2026-09-30", end = "2026-10-02")
        assertTrue(TaskDates.onDay(task, today))
        assertTrue(TaskDates.onDay(task, LocalDate.of(2026, 10, 2)))
        assertFalse(TaskDates.onDay(task, LocalDate.of(2026, 10, 3)))
        assertFalse(TaskDates.overdue(task, today))
    }
    @Test fun dateOnlyIsNeverShiftedByTimezone() {
        assertEquals(today, TaskDates.date("2026-10-01", ZoneId.of("America/Los_Angeles")))
        assertEquals(today, TaskDates.date("2026-09-30T23:30:00Z", ZoneId.of("Asia/Seoul")))
    }
    @Test fun completedOverdueAndUndatedDoNotPolluteToday() {
        assertFalse(TaskDates.inToday(Task("a", "완료", true, "2026-09-30"), today))
        assertFalse(TaskDates.inToday(Task("a", "미완료", false, "2026-09-30"), today))
        assertFalse(TaskDates.inToday(Task("a", "날짜 없음"), today))
    }
    @Test fun localDirtyFieldsSurviveRemoteMerge() {
        val remote = Task("a", "서버에서 바뀐 제목", false, "2026-10-02")
        val local = Task("a", "옛 제목", true, "2026-10-01")
        val merged = SyncEngine.mergeRemote(remote, local, listOf(PendingEdit(pageId = "a", payload = "{\"completed\":true}")))
        assertTrue(merged.completed)
        assertEquals(remote.title, merged.title)
        assertEquals(remote.start, merged.start)
    }
    @Test fun timelineOrdersActualTimeAcrossDifferentOffsets() {
        val earlier = Task("earlier", "서울 오전 9시", start = "2026-10-01T09:00:00+09:00")
        val later = Task("later", "서울 오전 10시", start = "2026-10-01T01:00:00Z")
        assertEquals(listOf("earlier", "later"), listOf(later, earlier).sortedWith(TaskDates.ordering).map { it.id })
    }
    @Test fun pendingDateRemovalSurvivesRemoteMerge() {
        val remote = Task("a", "제목", start = "2026-10-01", end = "2026-10-02")
        val merged = SyncEngine.mergeRemote(remote, remote.copy(start = null, end = null), listOf(PendingEdit(pageId = "a", payload = "{\"start\":null,\"end\":null}")))
        assertNull(merged.start); assertNull(merged.end)
    }
    @Test fun extractsDatabaseIdWithoutConfusingViewId() {
        assertEquals("11111111-1111-4111-8111-111111111111", NotionApi.normalizeDatabaseId("https://www.notion.so/Tasks-11111111111141118111111111111111?v=22222222222242228222222222222222"))
    }
    @Test(expected = IllegalArgumentException::class) fun invalidDatabaseIdRejected() { NotionApi.normalizeDatabaseId("not an id") }
    @Test fun todayOnlyIncludesCurrentDatesAndActiveRanges() {
        assertTrue(TaskDates.inToday(Task("a", "오늘", start = today.toString()), today))
        assertTrue(TaskDates.inToday(Task("b", "진행 중", start = "2026-09-28", end = today.toString()), today))
        assertFalse(TaskDates.inToday(Task("c", "기한 지남", start = "2026-09-28", end = "2026-09-30"), today))
        assertFalse(TaskDates.inToday(Task("d", "미래", start = "2026-10-02"), today))
    }
    @Test fun localImportanceSurvivesRemotePullWithoutPendingEdits() {
        val remote = Task("a", "서버 제목", sourceId = "db")
        val local = remote.copy(id = "local:stable", notionId = "a", important = true)
        val merged = SyncEngine.mergeRemote(remote, local, emptyList())
        assertTrue(merged.important); assertEquals("local:stable", merged.id); assertEquals("a", merged.notionId)
    }
    @Test fun importancePrecedesTimeButCompletedTasksStayLast() {
        val normal = Task("normal", "보통", start = "2026-10-01")
        val important = Task("important", "중요", start = "2026-10-02", important = true)
        val done = important.copy(id = "done", completed = true)
        assertEquals(listOf("important", "normal", "done"), listOf(done, normal, important).sortedWith(TaskDates.ordering).map { it.id })
    }

    @Test fun dueTodayUsesEndAndExcludesCompletedAndOverdue() {
        val day = java.time.LocalDate.of(2026, 10, 29)
        val due = Task("due", "오늘 마감", start = "2026-10-01", end = "2026-10-29")
        assertTrue(TaskDates.dueToday(due, day))
        assertFalse(TaskDates.dueToday(due.copy(end = "2026-10-30"), day))
        assertFalse(TaskDates.dueToday(due.copy(end = "2026-10-28"), day))
        assertFalse(TaskDates.dueToday(due.copy(completed = true), day))
        assertFalse(TaskDates.dueToday(due.copy(start = null, end = null), day))
        assertTrue(TaskDates.dueToday(due.copy(start = "2026-10-29", end = null), day))
        val high = due.copy(id = "high", end = "2026-10-30", important = true)
        assertEquals(listOf("due", "high"), listOf(high, due).sortedWith(TaskDates.checklistOrdering(day)).map { it.id })
    }
    @Test fun periodShowsBothDatesAcrossYearsAndMissingDates() {
        assertEquals("2026.12.31 – 2027.1.2", TaskDates.period(Task("a", "기간", start = "2026-12-31", end = "2027-01-02")))
        assertEquals("2026.10.29", TaskDates.period(Task("a", "하루", start = "2026-10-29", end = "2026-10-29")))
        assertEquals("날짜 없음", TaskDates.period(Task("a", "미정")))
    }
}
