package com.z2846852.mysoul

import org.json.JSONObject
import org.json.JSONTokener
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 保留整份来源和旧版本，茧房默认只展示最新版本。 */
internal class HorizonCorrections private constructor(
    private val messages: Map<String, Message>,
    private val events: Map<String, Event>
) {
    enum class Gap(val label: String, val explanation: String) {
        B("B · 优先复核", "我知道，本次模型没有答出。"),
        D("D · 共同未决", "我和本次模型都没有确定答案。"),
        C("C · 可选学习", "我还不知道，本次模型给出了答案。建议先核对来源。"),
        UNKNOWN("线索 · 未判定", "有本人原话，证据还不足以判断双方掌握程度。"),
        A("A · 低优先级", "我和本次模型都知道。")
    }

    data class Message(
        val id: String, val source: String, val thread: String, val messageId: String,
        val at: String, val timeBasis: String, val role: String, val origin: String,
        val model: String?, val text: String, val selfQuotes: List<String>
    )

    data class Event(
        val id: String, val at: Instant, val title: String, val kind: String, val scope: String,
        val interpretation: String, val quote: String, val before: String, val correction: String,
        val after: String?, val context: List<String>, val verification: String, val group: String,
        val supersedes: String?, val node: String?, val gap: Gap, val assessment: String?, val action: String?
    )

    private val replaced = events.values.mapNotNullTo(hashSetOf()) { it.supersedes }
    val current = events.values.filterNot { it.id in replaced }
        .sortedWith(compareBy<Event> { it.gap.ordinal }.thenByDescending { it.at })

    fun source(id: String): Message = messages.getValue(id)

    // 旧记录只能追加新版本，不能靠同 ID 改写或少传几条来覆盖本机。
    fun retains(old: HorizonCorrections): Boolean =
        old.messages.all { (id, row) -> messages[id] == row } &&
            old.events.all { (id, row) -> events[id] == row }

    companion object {
        const val MAX_BYTES = 16_000_000
        private fun JSONObject.field(key: String): String =
            requireNotNull(opt(key) as? String).also { require(it.isNotBlank()) }

        private fun JSONObject.optional(key: String): String? =
            if (isNull(key)) null else field(key)

        private fun utc(at: String): Instant = OffsetDateTime.parse(at).also {
            require(it.offset == ZoneOffset.UTC)
        }.toInstant()

        private fun message(row: JSONObject): Message = with(row) {
            val role = field("role")
            val origin = field("origin")
            require((role == "assistant" && origin in setOf("ai_reply", "ai_summary", "unknown")) ||
                (role == "user" && origin in setOf("self", "mixed", "quoted", "unknown")))
            val source = field("source")
            require(source in setOf("chatgpt", "codex"))
            val basis = field("time_basis")
            require(basis in setOf("message", "turn_started", "turn_completed"))
            val at = field("at")
            utc(at)
            val text = field("text")
            val selfQuotes = if (isNull("self_quotes")) emptyList() else getJSONArray("self_quotes").let { quotes ->
                List(quotes.length()) { index ->
                    (quotes.get(index) as String).also { require(it.isNotBlank() && it in text) }
                }
            }
            Message(field("id"), source, field("thread_id"), field("message_id"), at,
                basis, role, origin, optional("model"), text, selfQuotes)
        }

        private fun event(row: JSONObject, messages: Map<String, Message>): Event = with(row) {
            val before = messages.getValue(field("before_id"))
            val correction = messages.getValue(field("correction_id"))
            val after = optional("after_id")?.let(messages::getValue)
            require(before.id != after?.id)
            val quote = field("quote")
            require(correction.role == "user" && (correction.origin == "self" ||
                (correction.origin == "mixed" && quote in correction.selfQuotes)))
            require(listOfNotNull(before, after).all {
                it.role == "assistant" && it.source == correction.source && it.thread == correction.thread
            })
            require(quote in correction.text)
            val context = if (isNull("context_ids")) emptyList() else getJSONArray("context_ids").let { ids ->
                List(ids.length()) { messages.getValue(ids.get(it) as String).id }
            }
            val kind = field("kind")
            require(kind in setOf("fact", "preference", "requirement", "judgment"))
            val gap = when (val code = field("gap")) {
                "unknown" -> Gap.UNKNOWN
                else -> Gap.valueOf(code).also { require(it != Gap.UNKNOWN) }
            }
            val assessment = optional("assessment_id")?.let(messages::getValue)
            if (assessment != null) {
                require(assessment.role == "assistant" && assessment.origin == "ai_reply")
                require(assessment.thread == correction.thread && assessment.source == correction.source)
                require(assessment.id == before.id || assessment.id == after?.id || assessment.id in context)
            }
            if (gap != Gap.UNKNOWN) {
                require(before.origin == "ai_reply" && (after == null || after.origin == "ai_reply"))
                require(!assessment?.model.isNullOrBlank())
            }
            Event(field("id"), utc(field("at")), field("title"), kind, field("scope"),
                field("interpretation"), quote, before.id, correction.id, after?.id, context,
                field("verification"), field("source_group"), optional("supersedes"),
                optional("node_id"), gap, assessment?.id, optional("action"))
        }

        fun parse(raw: String): HorizonCorrections {
            require(raw.length <= MAX_BYTES && raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
            val tokens = JSONTokener(raw)
            val doc = JSONObject(tokens)
            require(tokens.nextClean() == '\u0000' && doc.get("schema_version") == 1)
            val messages = mutableMapOf<String, Message>()
            val identities = hashSetOf<Triple<String, String, String>>()
            val rows = doc.getJSONArray("messages")
            repeat(rows.length()) {
                val m = message(rows.getJSONObject(it))
                require(messages.put(m.id, m) == null)
                require(identities.add(Triple(m.source, m.thread, m.messageId)))
            }
            val events = mutableMapOf<String, Event>()
            val list = doc.getJSONArray("events")
            val successors = mutableMapOf<String, String>()
            repeat(list.length()) {
                val e = event(list.getJSONObject(it), messages)
                require(events.put(e.id, e) == null)
                e.supersedes?.let { previous -> require(successors.put(previous, e.id) == null) }
            }
            // 从每条历史的起点遍历，悬空引用和循环都会留下无法到达的事件。
            var visited = 0
            for (start in events.values.filter { it.supersedes == null }) {
                var id: String? = start.id
                while (id != null) {
                    visited++
                    id = successors[id]
                }
            }
            require(visited == events.size)
            return HorizonCorrections(messages, events)
        }
    }
}
