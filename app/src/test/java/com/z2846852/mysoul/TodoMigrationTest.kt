package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class TodoMigrationTest {
    private val id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    private fun root() = JSONObject().put("schema", TodoMigration.SCHEMA)
    private fun document(doc: JSONObject) = TodoMigration.decode(doc.toString())
    private fun mustReject(block: () -> Unit) {
        try { block(); fail("expected an import error") } catch (_: IllegalArgumentException) { }
    }
    private fun catalog() = JSONArray((1..100).map { id ->
        JSONObject().put("id",id).put("category","分类 "+((id-1)/10)).put("title","心愿 $id").put("keyword","测试")
    })
    private fun welfare(catalog: Boolean = true) = JSONObject().put("selected",JSONArray(listOf(1,8)))
        .put("notes",JSONObject().put("8","本机备注")).apply {
            if (catalog) put("catalog", catalog())
        }
    private fun rule(folder: String = "external_primary/DCIM/Camera", value: String = "Block") =
        JSONObject().put(folder,value)
    private fun experiment() = JSONObject().put("schema_version",1).put("id",id).put("kind","experiment")
        .put("captured_at","2026-12-21T06:30:00Z")
        .put("payload", JSONObject().put("star_id",1).put("topic","测试").put("category","类别")
            .put("phase","PLAN").put("hypothesis","验证"))
    private fun note(title: String = "草稿") =
        HorizonNote(id,HorizonKind.TRIAL,title,"内容 { [ ] } 和双引号\"")

    @Test fun importHasStrictFeatureBoundaries() {
        assertEquals(TodoMigration.Data(),document(root()))
        for (key in listOf("pat","pair","computer_album_v1","endpoint","checkpoint","receipts","diary","finance"))
            mustReject { document(root().put(key,"TEST_PLACEHOLDER")) }
        mustReject { document(root().put("horizon", JSONObject().put("token", "TEST_PLACEHOLDER"))) }
        mustReject { document(root().put("welfare",welfare().put("baseline",JSONObject()))) }
        mustReject { document(root().put("experiments",JSONArray().put(experiment().put("kind","belief")))) }
        mustReject { TodoMigration.decode(root().toString()+"{}") }
        mustReject { TodoMigration.decode("[".repeat(13)+"]".repeat(13)) }
    }

    @Test fun canonicalRecordsRoundTripAndDeduplicate() {
        val event = HorizonEvent(id,"fact-example",HorizonReaction.PLAN,0)
        val notes = JSONArray(HorizonNotes.encode(listOf(note())))
        val h = JSONObject().put("notes",notes).put("events",JSONObject(HorizonHistory.encode(listOf(event))))
        val s = root().put("horizon", h).put("welfare",welfare())
            .put("experiments",JSONArray().put(experiment()).put(experiment()))
            .put("videoRules",rule())
        val first = document(s)
        assertEquals(note(),first.notes.single())
        assertEquals(event,first.events.single())
        assertEquals(100,first.welfare?.catalog?.size)
        assertEquals(setOf(1,8),first.welfare?.selected)
        assertEquals("2026-12-21T06:30:00Z",first.experiments.single().at)
        assertEquals(AlbumFolderRule.Block,first.rules.values.single())
        assertEquals(first,TodoMigration.merge(first,first))
    }

    @Test fun conflictsDoNotSilentlyOverwriteEditsOrReviveDeselectedWishes() {
        val first = TodoMigration.Data(notes=listOf(note()),rules=document(root().put("videoRules",rule())).rules)
        mustReject { TodoMigration.merge(first,TodoMigration.Data(notes=listOf(note("另一版标题")))) }
        mustReject { TodoMigration.merge(first,document(root().put("videoRules",rule(value="Always")))) }
        val w = document(root().put("welfare",welfare()))
        mustReject { TodoMigration.merge(w,w.copy(welfare=w.welfare!!.copy(selected=setOf(8)))) }
        val earlier = document(root().put("experiments",JSONArray().put(experiment())))
        val later = document(root().put("experiments",JSONArray().put(experiment().put("captured_at","2026-12-22T06:30:00Z"))))
        mustReject { TodoMigration.merge(earlier,later) }
    }

    @Test fun rejectMissingIdentityNoncanonicalNumbersAndUnknownRules() {
        mustReject { document(root().put("welfare",welfare(catalog=false))) }
        mustReject { document(root().put("welfare",welfare().put("selected",JSONArray(listOf("1"))))) }
        mustReject { document(root().put("videoRules",rule("external_primary/DCIM/../Camera"))) }
        mustReject { document(root().put("videoRules",rule(value="SomethingElse"))) }
        assertTrue(document(root().put("videoRules",rule(value="Ask"))).rules.isEmpty())
        val body = JSONObject().put("notes",JSONArray().put(JSONObject().put("id","fact-example").put("kind","TRIAL")
            .put("title","示例").put("detail","详情")))
        mustReject { document(root().put("horizon",body)) }
    }

    @Test fun replacedWelfareSlotsAreNotTransferred() {
        val local = document(root().put("welfare",welfare())).welfare!!
        val added = local.catalog!!.map { if (it.id==8) it.copy(title="用途已不同") else it }
        try {
            WelfareSync.checkImportedCatalog(local.catalog,added,WelfareSync.State(local.selected,local.notes))
            fail("should reject newly assigned active slot")
        } catch (_: WelfareSync.Conflict) { }
        val unused = added.map { if (it.id==8) local.catalog[7] else if (it.id==2) it.copy(title="未选择的新内容") else it }
        WelfareSync.checkImportedCatalog(local.catalog,unused,WelfareSync.State(local.selected,local.notes))
    }

    @Test fun importedCloudAcknowledgementsPreserveDeletionAndUncheckIntent() {
        val event = HorizonEvent(id,"fact-example",HorizonReaction.PLAN,0)
        val encoded = JSONObject(HorizonHistory.encode(listOf(event)))
        val h = JSONObject().put("events",encoded).put("confirmed",encoded).put("remoteSeen",true)
        val w = JSONObject().put("selected",JSONArray()).put("notes",JSONObject()).put("catalog",catalog())
            .put("base",JSONObject().put("selected",JSONArray(listOf(8))).put("notes",JSONObject()))
            .put("baseExists",true).put("baseBranch","master")
        val bundle = document(root().put("horizon",h).put("welfare",w))
        assertTrue(bundle.horizonRemoteSeen)
        assertEquals(listOf(event),bundle.horizonConfirmed)
        assertEquals(emptySet<Int>(),bundle.welfare!!.selected)
        assertEquals(setOf(8),bundle.welfare.baseline!!.selected)
        val remote = WelfareSync.State(selected=setOf(8))
        val merged = WelfareSync.merge(WelfareSync.State(bundle.welfare.baseline.selected,bundle.welfare.baseline.notes),
            WelfareSync.State(bundle.welfare.selected,bundle.welfare.notes),remote)
        assertEquals(emptySet<Int>(),merged.selected)
        mustReject { document(root().put("horizon",h.put("remoteSeen",false))) }
        mustReject { document(root().put("welfare",w.put("baseExists",false))) }
        mustReject { document(root().put("welfare",w.put("baseExists",true).put("baseBranch","../master"))) }
    }

    @Test fun boundedUtf8ReadsDoNotAcceptReplacementCharacters() {
        val sample = "\uFEFF"+root().toString()
        assertEquals(root().toString(),TodoMigration.readJson(ByteArrayInputStream(sample.toByteArray())))
        mustReject { TodoMigration.readJson(ByteArrayInputStream(ByteArray(TodoMigration.MAX_BYTES+1))) }
        try {
            TodoMigration.readJson(ByteArrayInputStream(byteArrayOf(0xC3.toByte(),0x28)))
            fail("bad UTF-8")
        } catch (_: java.nio.charset.CharacterCodingException) { }
    }
}
