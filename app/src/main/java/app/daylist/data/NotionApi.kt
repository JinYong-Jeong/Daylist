package app.daylist.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class NotionFailure(val status: Int, val safeMessage: String, val retrySeconds: Long = 0) : IOException(safeMessage) {
    val transient get() = status == 429 || status >= 500 || status == 409
}
data class SourceChoice(val id: String, val name: String)

interface NotionGateway {
    suspend fun fetch(connection: Connection): List<Task>
    suspend fun patch(connection: Connection, pageId: String, payload: String)
    suspend fun create(connection: Connection, payload: String): Task = error("Creation is not supported by this gateway")
}

class NotionApi(
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS).callTimeout(35, TimeUnit.SECONDS).build(),
    private val baseUrl: String = "https://api.notion.com/v1/",
) : NotionGateway {
    private val requestGate = Mutex()
    // A page POST has no documented idempotency guarantee. Never let the HTTP client replay it.
    private val singleAttemptClient = client.newBuilder().retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build()
    private var lastRequestNanos = 0L
    private var cooldownUntil = 0L
    private suspend fun request(token: String, path: String, method: String = "GET", body: JSONObject? = null, singleAttempt: Boolean = false): JSONObject = withContext(Dispatchers.IO) {
      requestGate.withLock {
        val cooldown = cooldownUntil - System.currentTimeMillis()
        if (cooldown > 0) throw NotionFailure(429, "Notion 요청 제한이 풀리면 다시 시도합니다.", (cooldown + 999) / 1000)
        val waitMillis = (350_000_000L - (System.nanoTime() - lastRequestNanos)) / 1_000_000
        if (waitMillis > 0) delay(waitMillis)
        lastRequestNanos = System.nanoTime()
        val request = Request.Builder().url(baseUrl + path).header("Authorization", "Bearer $token")
            .header("Notion-Version", "2026-03-11")
            .method(method, body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        (if (singleAttempt) singleAttemptClient else client).newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val text = when(response.code) {
                    401 -> "Notion 토큰이 올바르지 않습니다. 설정에서 다시 연결해 주세요."
                    403 -> "Notion 연결의 콘텐츠 읽기·수정·추가 권한을 확인해 주세요."
                    404 -> "Notion 페이지를 찾을 수 없습니다. DB 연결 권한이나 삭제 여부를 확인해 주세요."
                    400 -> "Notion 속성이 변경되었거나 값이 올바르지 않습니다. 연결 설정을 확인해 주세요."
                    429 -> "Notion 요청이 잠시 제한되었습니다. 자동으로 다시 시도합니다."
                    else -> "Notion 연결이 지연되고 있습니다. (HTTP ${response.code})"
                }
                val retrySeconds = response.header("Retry-After")?.toLongOrNull()?.coerceAtLeast(0) ?: 0
                if (retrySeconds > 0) cooldownUntil = System.currentTimeMillis() + retrySeconds * 1000
                throw NotionFailure(response.code, text, retrySeconds)
            }
            JSONObject(response.body?.string() ?: "{}")
        }
      }
    }
    suspend fun sources(token: String, databaseId: String): List<SourceChoice> {
        val result = request(token, "databases/$databaseId").getJSONArray("data_sources")
        return (0 until result.length()).map { val item = result.getJSONObject(it); SourceChoice(item.getString("id"), item.optString("name", "할 일")) }
    }
    suspend fun validate(token: String, databaseId: String, source: SourceChoice): Connection {
        val result = request(token, "data_sources/${source.id}")
        val props = result.getJSONObject("properties")
        fun property(name: String, type: String): String {
            val found = props.optJSONObject(name) ?: throw IllegalArgumentException("'$name' 속성이 필요합니다. Notion DB에서 확인해 주세요.")
            require(found.optString("type") == type) { "'$name' 속성의 형식은 $type 이어야 합니다." }
            return found.getString("id")
        }
        return Connection(token, databaseId, source.id, property("이름", "title"), property("날짜", "date"), property("완료", "checkbox"), source.name)
    }
    override suspend fun fetch(connection: Connection): List<Task> {
        val tasks = mutableListOf<Task>()
        var cursor: String? = null
        val seenCursors = mutableSetOf<String>()
        do {
            val body = JSONObject().put("page_size", 100)
            cursor?.let { body.put("start_cursor", it) }
            val response = request(connection.token, "data_sources/${connection.sourceId}/query", "POST", body)
            val rows = response.getJSONArray("results")
            for (i in 0 until rows.length()) {
                val page = rows.getJSONObject(i)
                if (page.optBoolean("in_trash", false)) continue
                tasks += parseTask(page, connection)
            }
            cursor = if (response.optBoolean("has_more")) response.optString("next_cursor").takeIf { it.isNotBlank() && it != "null" }
                ?: throw IOException("Notion 응답에 다음 페이지 정보가 없습니다.") else null
            if (cursor != null && (!seenCursors.add(cursor) || tasks.size > 50_000)) throw IOException("Notion 목록을 모두 가져오지 못했습니다.")
        } while (cursor != null)
        return tasks
    }
    override suspend fun patch(connection: Connection, pageId: String, payload: String) {
        val body = JSONObject().put("properties", properties(connection, payload))
        try {
            request(connection.token, "pages/$pageId", "PATCH", body)
        } catch (failure: NotionFailure) {
            if (failure.status != 400 || !body.getJSONObject("properties").has(PLAN_PROPERTY)) throw failure
            val path = "data_sources/${connection.sourceId}"
            val schema = request(connection.token, path).getJSONObject("properties")
            if (schema.has(PLAN_PROPERTY)) {
                if (schema.getJSONObject(PLAN_PROPERTY).optString("type") != "date") {
                    throw NotionFailure(400, "'할 날짜' 속성의 형식을 날짜로 설정한 후 새로고침해 주세요.")
                }
                throw failure
            }
            // Provision only on an intentional plan change, never on first connection or ordinary sync.
            try {
                request(connection.token, path, "PATCH", JSONObject().put("properties",
                    JSONObject().put(PLAN_PROPERTY, JSONObject().put("date", JSONObject()))))
            } catch (schemaError: NotionFailure) {
                if (schemaError.status == 403) throw NotionFailure(403,
                    "Notion DB에 '할 날짜' 날짜 속성을 추가한 뒤 새로고침해 주세요. 변경은 기기에 저장되어 있어요.")
                throw schemaError
            }
            request(connection.token, "pages/$pageId", "PATCH", body)
        }
    }
    override suspend fun create(connection: Connection, payload: String): Task {
        val body = JSONObject().put("parent", JSONObject().put("type", "data_source_id").put("data_source_id", connection.sourceId))
            .put("properties", properties(connection, payload))
        return parseTask(request(connection.token, "pages", "POST", body, singleAttempt = true), connection)
    }
    suspend fun retrieve(connection: Connection, pageId: String): Task {
        val page = request(connection.token, "pages/$pageId")
        require(page.optJSONObject("parent")?.optString("data_source_id") == connection.sourceId && !page.optBoolean("in_trash")) {
            "현재 연결한 DB의 할 일 페이지 링크를 입력해 주세요."
        }
        return parseTask(page, connection)
    }
    internal suspend fun pageChildren(connection: Connection, parent: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val after = cursor?.let { "&start_cursor=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
            val page = request(connection.token, "blocks/$parent/children?page_size=100$after")
            val items = page.getJSONArray("results")
            for (i in 0 until items.length()) {
                val block = items.getJSONObject(i)
                if (!block.optBoolean("in_trash") && !block.optBoolean("archived")) result += block
            }
            cursor = if (page.optBoolean("has_more")) page.optString("next_cursor").takeIf {
                it.isNotBlank() && it != "null" && seen.add(it)
            } ?: throw IOException("Notion 본문의 다음 부분을 불러오지 못했습니다.") else null
        } while (cursor != null)
        return result
    }

    internal suspend fun readTaskPage(connection: Connection, pageId: String): TaskPageSnapshot =
        PageContent.read(pageId) { parent -> pageChildren(connection, parent) }

    internal suspend fun appendTaskHandoff(connection: Connection, pageId: String, note: TaskHandoff) {
        val children = pageChildren(connection, pageId)
        if (children.any { PageContent.parseHandoff(it)?.id == note.id }) return
        val payload = JSONObject().put("children", JSONArray().put(PageContent.handoffBlock(note)))
        request(connection.token, "blocks/$pageId/children", "PATCH", payload, singleAttempt = true)
    }

    internal suspend fun setBlockChecked(connection: Connection, pageId: String, blockId: String, checked: Boolean) {
        // A cached block may have moved to another task while this edit was offline.
        var current = blockId
        val seen = mutableSetOf<String>()
        while (true) {
            val block = request(connection.token, "blocks/$current")
            if (block.optBoolean("in_trash") || block.optBoolean("archived") ||
                (current == blockId && block.optString("type") != "to_do")) {
                throw NotionFailure(404, "원래 페이지에서 이 체크 항목을 찾을 수 없습니다.")
            }
            val parent = block.optJSONObject("parent")
            val type = parent?.optString("type").orEmpty()
            val owner = parent?.optString(type).orEmpty()
            if (type == "page_id" && owner.replace("-", "").equals(pageId.replace("-", ""), ignoreCase = true)) break
            if (type != "block_id" || owner.isBlank() || !seen.add(owner) || seen.size > 100)
                throw NotionFailure(404, "체크 항목이 원래 페이지에서 이동되었습니다. 본문을 새로고침해 주세요.")
            current = owner
        }
        request(connection.token, "blocks/$blockId", "PATCH", JSONObject().put("to_do", JSONObject().put("checked", checked)))
    }
    private fun properties(connection: Connection, payload: String): JSONObject {
        val edit = JSONObject(payload)
        val properties = JSONObject()
        if (edit.has("completed")) properties.put(connection.completedProperty, JSONObject().put("checkbox", edit.getBoolean("completed")))
        if (edit.has("title")) properties.put(connection.titleProperty, JSONObject().put("title", JSONArray().put(
            JSONObject().put("text", JSONObject().put("content", edit.getString("title"))))))
        if (edit.has("start")) {
            val date = if (edit.isNull("start")) JSONObject.NULL else JSONObject().put("start", edit.getString("start"))
                .put("end", if (edit.isNull("end")) JSONObject.NULL else edit.getString("end"))
            properties.put(connection.dateProperty, JSONObject().put("date", date))
        }
        if (edit.has("plannedStart")) {
            val value = if (edit.isNull("plannedStart")) JSONObject.NULL else JSONObject()
                .put("start", edit.getString("plannedStart")).put("end", edit.opt("plannedEnd") ?: JSONObject.NULL)
            properties.put(PLAN_PROPERTY, JSONObject().put("date", value))
        }
        return properties
    }
    companion object {
        const val PLAN_PROPERTY = "할 날짜"
        fun normalizeDatabaseId(input: String): String {
            val beforeQuery = input.trim().substringBefore('?').substringBefore('#')
            val match = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|[0-9a-fA-F]{32}").findAll(beforeQuery).lastOrNull()?.value
                ?: throw IllegalArgumentException("Notion Database ID 또는 DB 페이지 링크를 입력해 주세요.")
            val compact = match.replace("-", "").lowercase()
            return "${compact.take(8)}-${compact.substring(8,12)}-${compact.substring(12,16)}-${compact.substring(16,20)}-${compact.substring(20)}"
        }
        fun parseTask(page: JSONObject, connection: Connection): Task {
            val props = page.getJSONObject("properties")
            fun property(id: String): JSONObject = props.keys().asSequence().map { props.getJSONObject(it) }
                .firstOrNull { it.optString("id") == id } ?: throw IllegalArgumentException("Notion 속성을 찾을 수 없습니다. 설정에서 연결을 확인해 주세요.")
            val title = property(connection.titleProperty).getJSONArray("title")
            val text = (0 until title.length()).joinToString("") { val part = title.getJSONObject(it); part.optString("plain_text", part.optJSONObject("text")?.optString("content") ?: "") }
            val date = property(connection.dateProperty).optJSONObject("date")
            fun stringOrNull(key: String, dateValue: JSONObject? = date): String? {
                val value = dateValue?.optString(key)?.takeIf { it.isNotBlank() && it != "null" } ?: return null
                if (value.length == 10 || runCatching { java.time.OffsetDateTime.parse(value) }.isSuccess) return value
                val zone = dateValue.optString("time_zone").takeIf { it.isNotBlank() && it != "null" }
                    ?: throw IllegalArgumentException("시간대 없는 Notion 날짜를 해석할 수 없습니다.")
                return java.time.LocalDateTime.parse(value).atZone(java.time.ZoneId.of(zone)).toOffsetDateTime().toString()
            }
            val priorityProperty = props.optJSONObject("중요도")
            val priority = priorityProperty?.let { p ->
                when (p.optString("type")) {
                    "select", "status" -> p.optJSONObject(p.optString("type"))?.optString("name")
                    "rich_text" -> p.optJSONArray("rich_text")?.let { a -> (0 until a.length()).joinToString("") { a.getJSONObject(it).optString("plain_text", a.getJSONObject(it).optJSONObject("text")?.optString("content") ?: "") } }
                    else -> null
                }
            }?.trim()?.takeIf { it in listOf("상", "중", "하") }
            val plan = props.optJSONObject(PLAN_PROPERTY)?.optJSONObject("date")
            return Task(page.getString("id"), text.ifBlank { "제목 없음" }, property(connection.completedProperty).getBoolean("checkbox"),
                stringOrNull("start"), stringOrNull("end"), page.optString("url"), page.optString("last_edited_time"), connection.sourceId,
                priority = priority, hasPriority = priorityProperty != null, plannedStart = stringOrNull("start", plan), plannedEnd = stringOrNull("end", plan))
        }
    }
}
