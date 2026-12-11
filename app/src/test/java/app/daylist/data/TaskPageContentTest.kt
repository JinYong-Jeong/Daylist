package app.daylist.data

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TaskPageContentTest {
    private val con = Connection("fake-token", "database", "source", "title", "date", "done", "tasks")
    private val note = TaskHandoff(UUID.randomUUID().toString(), "Muse", "표를 정리함\n다음 행동: 메모 속 문구",
        "서로 다른 두 실험 조건을 확인", "인계")

    private fun rich(text: String) = JSONArray().put(JSONObject().put("plain_text", text))
    private fun block(id: String, type: String, text: String, children: Boolean = false): JSONObject =
        JSONObject().put("id", id).put("type", type).put("has_children", children)
            .put(type, JSONObject().put("rich_text", rich(text)))

    @Test fun handoffsAndOrdinaryNotionBlocksShareOnePage() = runBlocking {
        val root = listOf(block("section", "heading_2", "실험", true),
            PageContent.handoffBlock(note).put("id", "remote").put("created_time", "2026-12-01T00:00:00Z"),
            block("subpage", "child_page", "", true), block("table", "table", "", true))
        val check = block("item", "to_do", "데이터 확인")
        check.getJSONObject("to_do").put("checked", true)
        val row = block("row", "table_row", "")
        row.getJSONObject("table_row").put("cells", JSONArray().put(rich("조건")).put(rich("시간")))
        val page = PageContent.read("page") { id -> when (id) {
            "page" -> root
            "section" -> listOf(check)
            "table" -> listOf(row)
            else -> error("Linked subpage must not be traversed")
        } }
        assertEquals(listOf("section","item","subpage","table","row"), page.blocks.map { it.id })
        assertEquals(1, page.blocks[1].depth)
        assertEquals(true, page.blocks[1].checked)
        assertEquals("조건  │  시간", page.blocks.last().text)
        assertEquals(note.copy(createdAt = 1796083200000L), page.handoffs.single())
    }

    @Test fun acceptsAgentWrittenRecordWithoutMachineGeneratedId() {
        val result = block("from-dot", "callout", "[Daylist] 결과\n대상: 나\n내용: 비교표 완성\n다음 행동: 확인")
        val note = PageContent.parseHandoff(result)!!
        assertEquals("from-dot", note.id)
        assertEquals("결과", note.kind)
        assertEquals("비교표 완성", note.context)
        assertNull(PageContent.parseHandoff(block("text", "paragraph", "보통 메모")))
    }

    @Test fun appendReconcilesOperationMarkerAcrossPaginationBeforeReplaying() = runBlocking {
        MockWebServer().use { server ->
            val api = NotionApi(baseUrl = server.url("/v1/").toString())
            fun response(children: JSONArray, next: String? = null) = MockResponse().setBody(
                JSONObject().put("results", children).put("has_more", next != null).put("next_cursor", next).toString())
            server.enqueue(response(JSONArray()))
            server.enqueue(MockResponse().setBody("{}"))
            api.appendTaskHandoff(con, "same-page", note)
            assertEquals("GET", server.takeRequest().method)
            val write = server.takeRequest()
            assertEquals("PATCH", write.method)
            assertEquals("/v1/blocks/same-page/children", write.path)
            val persisted = JSONObject(write.body.readUtf8()).getJSONArray("children").getJSONObject(0).put("id", "persisted")
            server.enqueue(response(JSONArray(), "next-token"))
            server.enqueue(response(JSONArray().put(persisted)))
            api.appendTaskHandoff(con, "same-page", note)
            assertEquals("GET", server.takeRequest().method)
            assertTrue(server.takeRequest().path!!.contains("start_cursor=next-token"))
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun movedCheckboxIsNotWrittenIntoAnotherPage() = runBlocking {
        MockWebServer().use { server ->
            val api = NotionApi(baseUrl = server.url("/v1/").toString())
            server.enqueue(MockResponse().setBody("""{"type":"to_do","parent":{"type":"block_id","block_id":"container"}}"""))
            server.enqueue(MockResponse().setBody("""{"type":"toggle","parent":{"type":"page_id","page_id":"other-page"}}"""))
            try { api.setBlockChecked(con, "original", "check", true); fail() }
            catch (expected: NotionFailure) { assertEquals(404, expected.status) }
            assertEquals(2, server.requestCount)
            assertEquals("GET", server.takeRequest().method)
            assertEquals("GET", server.takeRequest().method)
        }
    }
}
