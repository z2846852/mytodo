package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import org.json.JSONArray

class CognitionRunTest {
    private fun repo(name:String="z2846852/mydiary",privateRepo:Boolean=true,visibility:String="private",branch:String="master")=
        JSONObject().put("full_name",name).put("private",privateRepo).put("visibility",visibility).put("default_branch",branch)
    @Test fun cognitionUsesPrivateDiaryDefaultBranch(){
        assertEquals("master",CognitionRun.privateBranch(repo()))
        assertEquals("alternate",CognitionRun.privateBranch(repo(branch="alternate")))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsOldSourceRepo(){
        CognitionRun.privateBranch(repo(name="z2846852/mysoul"))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsPublicRepo(){
        CognitionRun.privateBranch(repo(privateRepo=false,visibility="public"))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsInternalVisibility(){
        CognitionRun.privateBranch(repo(visibility="internal"))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsMissingDefaultBranch(){
        CognitionRun.privateBranch(repo(branch=""))
    }
    private fun row(id:String,certainty:String="UNKNOWN",change:String="INITIAL")=JSONObject()
        .put("id",id).put("category","测试").put("question","问题").put("answer","未知")
        .put("certainty",certainty).put("evidence",JSONArray().put("资料不足")).put("change",change)
    private fun run(rows:JSONArray)=JSONObject().put("schema_version",1).put("questionnaire_version",1)
        .put("answer_version",1).put("run_id","run").put("date","2026-12-04").put("coverage","有限").put("items",rows).toString()
    @Test fun unknownAndMeta(){val r=CognitionRun.parse(run(JSONArray().put(row("Q001")).put(row("META","INFERENCE"))));assertEquals(1,r.count("UNKNOWN"));assertEquals(2,r.filtered("测试","问题",true).size);assertEquals(0,r.filtered("其他","",false).size)}
    @Test(expected=IllegalArgumentException::class) fun duplicateId(){CognitionRun.parse(run(JSONArray().put(row("Q001")).put(row("Q001")).put(row("META"))))}
    @Test(expected=IllegalArgumentException::class) fun missingMeta(){CognitionRun.parse(run(JSONArray().put(row("Q001")).put(row("Q002"))))}
    @Test fun unchangedFilter(){val r=CognitionRun.parse(run(JSONArray().put(row("Q001",change="UNCHANGED")).put(row("META",change="CHANGED"))));assertEquals(listOf("META"),r.filtered("","",true).map{it.id})}
}
