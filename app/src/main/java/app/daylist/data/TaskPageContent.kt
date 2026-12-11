package app.daylist.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant

data class TaskPageBlock(
    val id: String, val type: String, val text: String, val depth: Int = 0,
    val checked: Boolean? = null, val url: String? = null,
)

data class TaskHandoff(
    val id: String, val target: String, val context: String, val nextStep: String,
    val kind: String = "인계", val pending: Boolean = false, val createdAt: Long = System.currentTimeMillis(),
)

data class TaskPageSnapshot(
    val blocks: List<TaskPageBlock> = emptyList(),
    val handoffs: List<TaskHandoff> = emptyList(),
    val fetchedAt: Long = 0, val pendingCount: Int = 0, val error: String? = null,
)

internal object PageContent {
    private const val PREFIX = "[Daylist] "
    private const val NEXT = "\n다음 행동: "
    private const val REF = "\n기록 ID: "
    private const val CONTEXT = "\n내용: "
    private val recordId = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    private val childDocuments = setOf("child_page", "child_database", "link_to_page")

    private fun richText(runs: JSONArray?): String = (0 until (runs?.length() ?: 0)).joinToString("") { i ->
        val part = runs!!.optJSONObject(i)
        part?.string("plain_text") ?: part?.optJSONObject("text")?.string("content")
            ?: part?.optJSONObject("equation")?.string("expression").orEmpty()
    }

    private fun JSONObject.string(key: String) = if (isNull(key)) null else optString(key)

    private fun firstLink(parts: JSONArray?): String? = (0 until (parts?.length() ?: 0)).firstNotNullOfOrNull {
        val part = parts!!.optJSONObject(it)
        part?.string("href") ?: part?.optJSONObject("text")?.optJSONObject("link")?.string("url")
    }

    private fun webUrl(value: String?): String? = value?.takeIf {
        it.startsWith("https://", true) || it.startsWith("http://", true)
    }

    fun block(raw: JSONObject, depth: Int = 0): TaskPageBlock {
        val id = raw.getString("id")
        val type = raw.getString("type")
        val content = raw.optJSONObject(type) ?: JSONObject()
        val rich = content.optJSONArray("rich_text")
        val caption = richText(content.optJSONArray("caption"))
        val pageLink = when (type) {
            "child_page", "child_database" -> id
            "link_to_page" -> content.string(content.optString("type"))
            else -> null
        }
        val url = webUrl(content.string("url") ?: content.optJSONObject("external")?.string("url")
            ?: content.optJSONObject("file")?.string("url") ?: firstLink(rich)
            ?: pageLink?.let { "https://www.notion.so/" + it.replace("-", "") })
        val text = when (type) {
            "table_row" -> content.optJSONArray("cells")?.let { cells ->
                (0 until cells.length()).joinToString("  │  ") { richText(cells.optJSONArray(it)) }
            }.orEmpty()
            "equation" -> content.string("expression").orEmpty()
            else -> richText(rich).ifBlank {
                content.string("title") ?: caption.ifBlank { content.string("name") ?: url.orEmpty() }
            }
        }
        return TaskPageBlock(id, type, text, depth, if (type == "to_do") content.optBoolean("checked") else null, url)
    }

    fun handoffBlock(note: TaskHandoff): JSONObject {
        val parts = JSONArray()
        fun part(value: String) {
            if (value.isEmpty()) return
            parts.put(JSONObject().put("type", "text").put("text", JSONObject().put("content", value)))
        }
        part(PREFIX + note.kind + "\n대상: " + note.target)
        part(CONTEXT)
        part(note.context)
        part(NEXT)
        part(note.nextStep)
        part(REF + note.id)
        return JSONObject().put("object", "block").put("type", "paragraph")
            .put("paragraph", JSONObject().put("rich_text", parts))
    }

    fun parseHandoff(raw: JSONObject): TaskHandoff? {
        val type = raw.optString("type")
        if (type !in setOf("paragraph", "callout", "quote")) return null
        val runs = raw.optJSONObject(type)?.optJSONArray("rich_text") ?: return null
        val text = richText(runs)
        if (!text.startsWith(PREFIX)) return null
        val header = text.substringBefore(CONTEXT)
        val kind = header.removePrefix(PREFIX).substringBefore('\n').trim()
        if (!header.contains("\n대상: ") || kind.isBlank() || !text.contains(CONTEXT) || !text.contains(NEXT)) return null
        val target = header.substringAfter("\n대상: ").trim()
        val body = text.substringAfter(CONTEXT)
        val footer = text.substringAfterLast(REF, "")
        val id = if (recordId.matches(footer)) footer else raw.getString("id")
        val withoutId = if (recordId.matches(footer)) body.substringBeforeLast(REF) else body
        val segmented = runs.length() == 6 && richText(JSONArray().put(runs.get(3))) == NEXT
        val context = if (segmented) richText(JSONArray().put(runs.get(2))) else withoutId.substringBefore(NEXT)
        val next = if (segmented) richText(JSONArray().put(runs.get(4))) else withoutId.substringAfter(NEXT)
        val time = runCatching { Instant.parse(raw.string("created_time")).toEpochMilli() }.getOrDefault(0L)
        return TaskHandoff(id, target, context, next, kind, createdAt = time)
    }

    suspend fun read(pageId: String, children: suspend (String) -> List<JSONObject>): TaskPageSnapshot {
        val blocks = mutableListOf<TaskPageBlock>()
        val handoffs = mutableListOf<TaskHandoff>()
        val visited = mutableSetOf<String>()
        suspend fun visit(parent: String, depth: Int) {
            if (!visited.add(parent)) return
            if (depth > 100 || visited.size > 10_000) throw IOException("Notion 본문의 중첩 범위가 너무 깊습니다.")
            for (raw in children(parent)) {
                val note = parseHandoff(raw)
                if (note != null) handoffs += note else blocks += block(raw, depth)
                if (raw.optBoolean("has_children") && raw.optString("type") !in childDocuments) {
                    visit(raw.getString("id"), depth + 1)
                }
            }
        }
        visit(pageId, 0)
        return TaskPageSnapshot(blocks, handoffs.distinctBy { it.id }.sortedByDescending { it.createdAt }, System.currentTimeMillis())
    }

    fun encode(block: TaskPageBlock): JSONObject = JSONObject().put("id", block.id).put("type", block.type)
        .put("text", block.text).put("depth", block.depth).put("checked", block.checked).put("url", block.url)

    fun decodeBlock(value: JSONObject) = TaskPageBlock(value.getString("id"), value.getString("type"),
        value.getString("text"), value.getInt("depth"), if (value.has("checked")) value.getBoolean("checked") else null,
        value.string("url"))

    fun encode(note: TaskHandoff): JSONObject = JSONObject().put("id", note.id).put("target", note.target)
        .put("context", note.context).put("next", note.nextStep).put("kind", note.kind).put("time", note.createdAt)

    fun decodeHandoff(value: JSONObject) = TaskHandoff(value.getString("id"), value.getString("target"),
        value.getString("context"), value.getString("next"), value.getString("kind"), createdAt = value.getLong("time"))
}
