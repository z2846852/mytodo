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
    @Test fun corruptedPayloadRejected() {
        val empty=HorizonHistory.encode(emptyList())
        val p=CocoonIntake.pack("com.z2846852.mythink","[]",empty,empty,false,JSONArray(),JSONObject())
        val j=JSONObject(p).put("sha256","0".repeat(64))
        assertTrue(runCatching{CocoonIntake.parse(j.toString())}.isFailure)
    }
}
