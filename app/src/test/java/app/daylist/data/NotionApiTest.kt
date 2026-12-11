package app.daylist.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test

class NotionApiTest {
    private val server = MockWebServer()
    private lateinit var api: NotionApi
    private val connection = Connection("test-token", "database", "source", "title", "date-id", "check-id", "Tasks")
    @Before fun setup() { server.start(); api = NotionApi(baseUrl = server.url("v1/").toString()) }
    @After fun finish() { server.shutdown() }
    private fun page(id: String) = """{"id":"$id","properties":{"Renamed title":{"id":"title","title":[{"plain_text":"안녕 "},{"plain_text":"세상"}]},"Renamed date":{"id":"date-id","date":null},"Done":{"id":"check-id","checkbox":false}},"url":"https://notion.so/$id"}"""
    @Test fun fetchPaginatesAndUsesStablePropertyIds() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"results":[${page("a")}],"has_more":true,"next_cursor":"next"}"""))
        server.enqueue(MockResponse().setBody("""{"results":[${page("b")}],"has_more":false}"""))
        val result = api.fetch(connection)
        assertEquals(listOf("a", "b"), result.map { it.id })
        assertEquals("안녕 세상", result.first().title)
        assertNull(result.first().start)
        val first = server.takeRequest()
        assertEquals("/v1/data_sources/source/query", first.path)
        assertEquals("2026-03-11", first.getHeader("Notion-Version"))
        assertEquals("next", JSONObject(server.takeRequest().body.readUtf8()).getString("start_cursor"))
    }
    @Test fun patchOnlySendsChangedFieldAndAbsoluteValue() = runBlocking {
        server.enqueue(MockResponse().setBody("{}"))
        api.patch(connection, "a", """{"completed":true}""")
        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        val properties = JSONObject(request.body.readUtf8()).getJSONObject("properties")
        assertEquals(1, properties.length())
        assertTrue(properties.getJSONObject("check-id").getBoolean("checkbox"))
    }
    @Test fun deferCreatesPlanPropertyOnDemandAndLeavesDeadlineUntouched() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400))
        server.enqueue(MockResponse().setBody("""{"properties":{}}"""))
        repeat(2) { server.enqueue(MockResponse().setBody("{}")) }
        api.patch(connection, "a", """{"plannedStart":"2026-12-12","plannedEnd":null}""")
        val first = server.takeRequest().body.readUtf8()
        assertEquals("/v1/data_sources/source", server.takeRequest().path)
        val add = server.takeRequest()
        assertEquals("PATCH", add.method)
        assertTrue(JSONObject(add.body.readUtf8()).getJSONObject("properties").getJSONObject("할 날짜").has("date"))
        assertEquals(first, server.takeRequest().body.readUtf8())
        assertEquals(setOf("할 날짜"), JSONObject(first).getJSONObject("properties").keys().asSequence().toSet())
    }
    @Test fun rateLimitPreservesRetryAfterWithoutLeakingResponseBody() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "120").setBody("secret details"))
        try { api.fetch(connection); fail("Expected failure") }
        catch(e: NotionFailure) { assertEquals(120, e.retrySeconds); assertTrue(e.transient); assertFalse(e.safeMessage.contains("secret")) }
    }
    @Test fun partialQueryNeverReturnsACompleteLookingSnapshot() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"results":[${page("a")}],"has_more":true,"next_cursor":"next"}"""))
        server.enqueue(MockResponse().setResponseCode(503))
        try { api.fetch(connection); fail("Incomplete snapshot must fail") } catch(e: NotionFailure) { assertEquals(503, e.status) }
    }
    @Test fun datesCanBeClearedExplicitly() = runBlocking {
        server.enqueue(MockResponse().setBody("{}"))
        api.patch(connection, "a", """{"start":null,"end":null}""")
        assertTrue(JSONObject(server.takeRequest().body.readUtf8()).getJSONObject("properties").getJSONObject("date-id").isNull("date"))
    }
    @Test fun createsPageInDataSourceWithSimpleTitleAndDateRange() = runBlocking {
        server.enqueue(MockResponse().setBody(page("created")))
        val result = api.create(connection, """{"title":"새 할 일","completed":false,"start":"2026-10-01","end":"2026-10-03"}""")
        assertEquals("created", result.id)
        val request = server.takeRequest()
        assertEquals("POST", request.method); assertEquals("/v1/pages", request.path)
        val body = JSONObject(request.body.readUtf8())
        assertEquals("source", body.getJSONObject("parent").getString("data_source_id"))
        val props = body.getJSONObject("properties")
        assertEquals(3, props.length())
        assertEquals("새 할 일", props.getJSONObject("title").getJSONArray("title").getJSONObject(0).getJSONObject("text").getString("content"))
        assertEquals("2026-10-03", props.getJSONObject("date-id").getJSONObject("date").getString("end"))
    }
    @Test fun createDoesNotAutomaticallyReplayServerFailure() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        try { api.create(connection, """{"title":"새 할 일"}"""); fail() } catch (_: NotionFailure) { }
        assertEquals(1, server.requestCount)
    }
    @Test fun attachingExistingPageRejectsOtherDataSource() = runBlocking {
        val body = JSONObject(page("a")).put("parent", JSONObject().put("data_source_id", "another-source"))
        server.enqueue(MockResponse().setBody(body.toString()))
        try { api.retrieve(connection, "a"); fail() } catch (_: IllegalArgumentException) { }
    }
    @Test fun optionalPriorityCanAppearAndDisappearWithoutReconnecting() {
        val row = JSONObject(page("a"))
        assertFalse(NotionApi.parseTask(row, connection).hasPriority)
        for (value in listOf("상", "중", "하")) {
            row.getJSONObject("properties").put("중요도", JSONObject().put("type", "select").put("select", JSONObject().put("name", value)))
            val task = NotionApi.parseTask(row, connection)
            assertTrue(task.hasPriority); assertEquals(value, task.priority)
        }
        row.getJSONObject("properties").put("중요도", JSONObject().put("type", "select").put("select", JSONObject.NULL))
        assertTrue(NotionApi.parseTask(row, connection).hasPriority); assertNull(NotionApi.parseTask(row, connection).priority)
        row.getJSONObject("properties").remove("중요도")
        assertFalse(NotionApi.parseTask(row, connection).hasPriority)
    }
}
