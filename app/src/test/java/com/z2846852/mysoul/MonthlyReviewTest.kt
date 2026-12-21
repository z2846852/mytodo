package com.z2846852.mysoul

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class MonthlyReviewTest {
    @Test fun reminderBoundaries(){
        assertEquals(YearMonth.of(2026,12),MonthlyReview.due(LocalDate.of(2027,1,1),1))
        assertEquals(YearMonth.of(2026,11),MonthlyReview.due(LocalDate.of(2027,1,4),5))
        assertEquals(YearMonth.of(2026,12),MonthlyReview.due(LocalDate.of(2027,1,5),5))
    }
    @Test fun fixedQuestionsAndIndependentRequest(){
        val prior=JSONObject().put("next_questions",JSONArray(listOf("新问题","验证问题")))
        val request=MonthlyReview.request(YearMonth.of(2026,12),prior)
        assertEquals(listOf("F1","F2","F3","D1","D2"),MonthlyReview.ids(request))
        val answers=JSONObject()
        assertFalse(MonthlyReview.allAnswered(request,answers))
        MonthlyReview.ids(request).forEach{answers.put(it,"private answer")}
        assertTrue(MonthlyReview.allAnswered(request,answers))
        assertFalse(request.toString().contains("private answer"))
        assertEquals("private answer",MonthlyReview.self(request,answers).getJSONObject("answers").getString("F1"))
    }
    @Test fun onlyApprovedPaths(){
        assertTrue(MonthlyReview.isPath("data/cognition/monthly-review/2026-12/request.json"))
        assertFalse(MonthlyReview.isPath("data/cognition/monthly-review/2026-13/request.json"))
        assertFalse(MonthlyReview.isPath("data/cognition/monthly-review/2026-12/other.json"))
        assertFalse(MonthlyReview.isPath("data/events/belief/2026-12-01/x.json"))
    }
    @Test fun independentValidation(){
        val r=MonthlyReview.request(YearMonth.of(2026,12))
        val answers=JSONObject()
        MonthlyReview.ids(r).forEach{answers.put(it,JSONObject().put("answer","未知").put("certainty","UNKNOWN").put("evidence",JSONArray()))}
        val result=JSONObject().put("schema_version",1).put("month","2026-12").put("answers",answers)
        MonthlyReview.validateIndependent(r,result)
        assertThrows(IllegalArgumentException::class.java){MonthlyReview.validateIndependent(r,JSONObject(result.toString()).put("month","2026-11"))}
        answers.getJSONObject("F1").put("certainty","FACT")
        assertThrows(IllegalArgumentException::class.java){MonthlyReview.validateIndependent(r,result)}
    }
    @Test fun comparisonValidation(){
        val r=MonthlyReview.request(YearMonth.of(2026,12))
        val differences=JSONObject().put("F1","缺证据").put("F2","一致").put("F3","待验证")
        val c=JSONObject().put("schema_version",1).put("month","2026-12").put("differences",differences)
            .put("next_questions",JSONArray(listOf("追问"))).put("action","做一次测试").put("verification","保留结果")
        MonthlyReview.validateComparison(r,c)
        assertThrows(IllegalArgumentException::class.java){MonthlyReview.validateComparison(r,JSONObject(c.toString()).put("next_questions",JSONArray()))}
    }
}
