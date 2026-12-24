package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HorizonCorrectionsTest {
    private fun message(id: String, user: Boolean = false) = JSONObject()
        .put("id", id).put("source", "codex").put("thread_id", "synthetic-thread").put("message_id", id)
        .put("role", if (user) "user" else "assistant").put("origin", if (user) "self" else "ai_reply")
        .put("model", JSONObject.NULL).put("time_basis", "turn_started")
        .put("at", "2026-01-01T01:02:03.123456Z")
        .put("text", if (user) "引用：红色。我的要求是蓝色。" else "示例背景")

    private fun event(id: String, gap: String = "unknown") = JSONObject()
        .put("id", id).put("at", "2026-01-01T01:02:03.234Z").put("title", "颜色")
        .put("kind", "requirement").put("scope", "测试页面").put("interpretation", "示例解读")
        .put("quote", "我的要求是蓝色。").put("before_id", "before").put("correction_id", "user")
        .put("after_id", JSONObject.NULL).put("context_ids", JSONObject.NULL)
        .put("source_group", "demo").put("verification", "仅测试").put("gap", gap).apply {
            if (gap != "unknown") put("assessment_id", "reply").put("after_id", "reply")
        }

    private fun sample() = JSONObject().put("schema_version", 1)
        .put("messages", JSONArray().put(message("before")).put(message("user", true)))
        .put("events", JSONArray().put(event("first")))

    private fun parse(doc: JSONObject) = HorizonCorrections.parse(doc.toString())
    private fun rejected(doc: JSONObject) {
        assertThrows(Exception::class.java) { parse(doc) }
    }

    @Test fun mixedUserMessageWithoutAModelIsVisibleButUntested() {
        val doc = sample()
        val user = doc.getJSONArray("messages").getJSONObject(1).put("origin", "mixed")
        rejected(doc)
        user.put("self_quotes", JSONArray().put("蓝色"))
        rejected(doc)
        user.put("self_quotes", JSONArray().put("我的要求是蓝色。"))
        val data = parse(doc)
        val row = data.current.single()
        assertEquals(HorizonCorrections.Gap.UNKNOWN, row.gap)
        assertEquals("线索 · 未判定", row.gap.label)
        assertNull(row.assessment)
        assertNotEquals(row.quote, row.interpretation)
        assertEquals("引用：红色。我的要求是蓝色。", data.source(row.correction).text)
    }

    @Test fun rejectsDuplicateSourcesUnrelatedAssessmentsAndSummaryBackground() {
        rejected(sample().apply { getJSONArray("messages").put(message("copy").put("message_id", "before")) })
        val doc = sample()
        val reply = message("reply").put("model", "test-model")
        doc.getJSONArray("messages").put(reply)
        val row = event("next", "B").put("after_id", JSONObject.NULL)
        doc.getJSONArray("events").put(row)
        rejected(doc)
        row.put("context_ids", JSONArray().put("reply"))
        assertEquals("next", parse(doc).current.first().id)
        reply.put("thread_id", "other")
        rejected(doc)
        reply.put("thread_id", "synthetic-thread")
        doc.getJSONArray("messages").getJSONObject(0).put("origin", "ai_summary")
        rejected(doc)
    }

    @Test fun correctionsHaveAnIndependentFileLimit() {
        assertEquals(16_000_000, HorizonCorrections.MAX_BYTES)
        val doc = sample()
        doc.getJSONArray("messages").getJSONObject(0).put("text", "x".repeat(1_100_000))
        assertEquals("first", parse(doc).current.single().id)
        assertThrows(IllegalArgumentException::class.java) {
            HorizonCorrections.parse(" ".repeat(HorizonCorrections.MAX_BYTES + 1))
        }
    }

    @Test fun rankedCasesNeedAnIdentifiableReplyAndPreserveItsTime() {
        val doc = sample()
        val reply = message("reply")
        doc.getJSONArray("messages").put(reply)
        listOf("A", "C", "B", "D").forEach { doc.getJSONArray("events").put(event(it, it)) }
        rejected(doc)
        reply.put("model", "synthetic-1").put("origin", "ai_summary")
        rejected(doc)
        reply.put("origin", "ai_reply")
        val data = parse(doc)
        assertEquals(listOf("B", "D", "C", "first", "A"), data.current.map { it.id })
        assertEquals("2026-01-01T01:02:03.123456Z", data.source("reply").at)
        reply.put("at", "bad-time")
        rejected(doc)
    }

    @Test fun aNewVersionRetainsOldSourcesAndHidesSupersededEntries() {
        val doc = sample()
        val old = parse(doc)
        doc.getJSONArray("events").put(event("next").put("supersedes", "first").put("action", "查颜色"))
        val newer = parse(doc)
        assertTrue(newer.retains(old))
        assertFalse(old.retains(newer))
        assertEquals("查颜色", newer.current.single().action)
        doc.getJSONArray("events").getJSONObject(0).put("title", "覆盖旧标题")
        assertFalse(parse(doc).retains(old))
        val changed = sample()
        changed.getJSONArray("messages").getJSONObject(0).put("text", "替换背景")
        assertFalse(parse(changed).retains(old))
        doc.getJSONArray("events").getJSONObject(0).put("supersedes", "next")
        rejected(doc)
    }

    @Test fun invalidEvidenceAndMissingOrDuplicateReferencesAreRejected() {
        fun invalid(field: String, value: Any) {
            val doc = sample()
            doc.getJSONArray("events").getJSONObject(0).put(field, value)
            rejected(doc)
        }
        invalid("quote", "不存在的句子")
        invalid("gap", "B")
        invalid("gap", "other")
        invalid("before_id", "user")
        invalid("after_id", "user")
        invalid("correction_id", "before")
        invalid("context_ids", JSONArray().put("missing"))
        invalid("supersedes", "missing")
        rejected(sample().apply { getJSONArray("messages").getJSONObject(1).put("origin", "quoted") })
        rejected(sample().apply { getJSONArray("messages").put(message("before")) })
        rejected(sample().apply { getJSONArray("events").put(event("first")) })
        rejected(sample().put("schema_version", 2))
    }
}
