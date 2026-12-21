package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class CognitionEvidenceDocumentTest {
    private val raw="""{"schema_version":2,"version":2,"coverage":{"method":"test"},
      "evidence":[{"id":"a","book":"杂记.txt","revision":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "line_start":1,"line_end":2,"kind":"self_report","observation":"Synthetic",
        "time":{"recorded":null,"event":"one day"}}],
      "models":[{"id":"b","title":"Synthetic","status":"hypothesis","observations":["Test"],
        "support":["a"],"counterevidence":[],"hypotheses":[],
        "evolution":[{"event":"later","claim":"Maybe","evidence":["a"]}]}]}"""
    @Test fun readsEvidenceGroupsWithNullableRecordedDate(){
        val d=CognitionEvidenceDocument.parse(raw)
        assertEquals(listOf("a"),d.models.single().support)
        assertEquals(listOf("a"),d.models.single().evolution.single().evidence)
        assertNull(d.evidence.getValue("a").recorded)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsDanglingEvidence(){
        CognitionEvidenceDocument.parse(raw.replace("\"support\":[\"a\"]","\"support\":[\"z\"]"))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsUnexpectedBook(){
        CognitionEvidenceDocument.parse(raw.replace("杂记.txt","other.txt"))
    }

    private val unified="""{"schema_version":2,"version":3,"coverage":{"method":"synthetic"},
      "evidence":[],
      "models":[
        {"id":"a","title":"A","status":"legacy_unreviewed","observations":["Pending review"],
         "support":[],"counterevidence":[],"theme":"T","legacy_clues":[
           {"id":1,"label":"Old","summary":"Old claim","status":"SELF","period":"Early",
            "evidence":[{"book":"与小v的对话","line":null,"revision":null,"date":null,"event":"unknown","kind":"chat"}]}],
         "internal_legacy_relations":[{"kind":"Contrast","reason":"Pending"}]},
        {"id":"b","title":"B","status":"hypothesis","observations":["Test"],"support":[],"counterevidence":[]}],
      "relations":[{"from":"a","to":"b","kind":"Pending","reasons":[{"kind":"Contrast","reason":"Review"}]}]}"""
    @Test fun unifiedKeepsLegacyCluesSeparateFromReviewedEvidence(){
        val d=CognitionEvidenceDocument.parse(unified)
        assertEquals(3,d.version)
        assertEquals("T",d.models.first().theme)
        assertEquals(1,d.models.first().legacyClues.size)
        assertEquals(1,d.models.first().internalRelations.size)
        assertEquals(0,d.evidence.size)
        assertEquals(0,d.models.first().support.size)
        assertEquals("b",d.relations.single().to)
    }
    @Test fun chapterCoverageSeparatesReadFromIndexed(){
        val json=raw.replace("\"method\":\"test\"",
            "\"method\":\"test\",\"indexed_chapters\":10,\"chapter_review_counts\":{\"indexed_only\":4,\"heading_triaged\":1,\"excerpt_reviewed\":2,\"close_read\":3}")
        val c=CognitionEvidenceDocument.parse(json).chapterCoverage!!
        assertEquals(10,c.indexed)
        assertEquals(3,c.closeRead)
        assertEquals(2,c.excerptReviewed)
        assertNull(CognitionEvidenceDocument.parse(raw).chapterCoverage)
        assertNull(CognitionEvidenceDocument.parse(json.replace("\"close_read\":3","\"close_read\":4")).chapterCoverage)
    }

    @Test fun refreshesStaleOrOldSchemaCachesButNotRecentReads(){
        val time=1_000_000L
        assertTrue(CognitionRefreshPolicy.shouldRefresh(2,time,time))
        assertTrue(CognitionRefreshPolicy.shouldRefresh(3,0L,time))
        assertTrue(CognitionRefreshPolicy.shouldRefresh(3,time,time+600_000L))
        assertTrue(CognitionRefreshPolicy.shouldRefresh(3,time+1,time))
        assertFalse(CognitionRefreshPolicy.shouldRefresh(3,time,time+599_999L))
    }

    @Test(expected=IllegalArgumentException::class) fun rejectsDanglingUnifiedRelation(){
        CognitionEvidenceDocument.parse(unified.replace("\"to\":\"b\"","\"to\":\"missing\""))
    }
}
