package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class CocoonIntakeTest {
    @Test fun stablePayloadPreservesUserLanguageAndExactIds() {
        val note=HorizonNote("card-a",HorizonKind.TRIAL,"原始繁體","內容")
        val notes=HorizonNotes.encode(listOf(note))
        val event=HorizonEvent("00000000-0000-4000-8000-000000000001",note.id,HorizonReaction.UNSURE,17)
        val events=HorizonHistory.encode(listOf(event)); val empty=HorizonHistory.encode(emptyList())
        val links=JSONArray().put(JSONObject().put("card_id",note.id).put("task_id","same-task"))
        fun pack()=CocoonIntake.pack("com.z2846852.mytodo",notes,events,empty,false,JSONArray(),JSONObject(),links)
        val p=CocoonIntake.parse(pack())
        assertEquals(p.sha,CocoonIntake.parse(pack()).sha)
        assertEquals(listOf(note),HorizonNotes.decode(p.body.getJSONArray("notes").toString()))
        assertEquals(listOf(event),HorizonHistory.decode(p.body.getJSONObject("reactions").toString()))
        assertEquals("same-task",p.body.getJSONArray("linked_actions").getJSONObject(0).getString("task_id"))
    }
    @Test fun retainRawUnknownFieldsWithoutPromotingThem() {
        val empty=HorizonHistory.encode(emptyList())
        val exact="""[ { "title": "未確定", "future_field": "不可丢失" } ]"""
        val original=JSONObject().put("notes",exact)
        val p=CocoonIntake.parse(CocoonIntake.pack("com.z2846852.mytodo","[]",empty,empty,false,JSONArray(),JSONObject(),JSONArray(),original))
        assertEquals(exact,p.body.getJSONObject("raw_source").getString("notes"))
        assertEquals(0,p.body.getJSONArray("notes").length())
    }
    @Test fun linkedActionWithoutACardIsData() {
        val empty=HorizonHistory.encode(emptyList())
        val links=JSONArray().put(JSONObject().put("card_id","gone").put("task_id","unchanged"))
        val p=CocoonIntake.parse(CocoonIntake.pack("com.z2846852.mytodo","[]",empty,empty,false,JSONArray(),JSONObject(),links))
        assertTrue(CocoonIntake.hasData(p))
    }
    @Test fun corruptedPayloadRejected() {
        val empty=HorizonHistory.encode(emptyList())
        val p=CocoonIntake.pack("com.z2846852.mythink","[]",empty,empty,false,JSONArray(),JSONObject())
        val j=JSONObject(p).put("sha256","0".repeat(64))
        assertTrue(runCatching{CocoonIntake.parse(j.toString())}.isFailure)
    }
}
