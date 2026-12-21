package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Test

class CognitionGraphDocumentTest {
    private val raw="""{"schema_version":1,"version":1,"coverage":"test","date_rule":"test",
        "periods":[{"id":"a","label":"A"}],
        "nodes":[{"id":1,"period":"a","theme":"T","label":"L","summary":"S","status":"DREAM",
          "evidence":[{"book":"梦.txt","line":42,"date":"2025-06-03","event":"undated",
          "kind":"dream","revision":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}]}],
        "edges":[]}"""
    @Test fun importsPinnedDreamSource(){
        val doc=CognitionGraphDocument.parse(raw)
        assertEquals(42,doc.nodes.single().evidence.single().line)
        assertEquals("2025-06-03",doc.nodes.single().evidence.single().date)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsInvalidEdge(){
        CognitionGraphDocument.parse(raw.replace("\"edges\":[]","\"edges\":[{\"from\":1,\"to\":2,\"kind\":\"X\",\"reason\":\"Y\"}]"))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsNonDreamSourceForDream(){
        CognitionGraphDocument.parse(raw.replace("梦.txt","回忆录.txt"))
    }
}
