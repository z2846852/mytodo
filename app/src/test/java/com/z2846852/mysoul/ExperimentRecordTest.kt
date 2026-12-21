package com.z2846852.mysoul
import org.junit.Test
import org.junit.Assert.*

class ExperimentRecordTest {
    private val plan=ExperimentRecord(71,"试用实验","探索","PLAN","有人愿意试用","1小时","","","","Q001")
    @Test fun roundTripPreservesDefinition(){
        assertEquals(plan,ExperimentRecord.parse(plan.payload()))
        assertTrue(plan.sameStar(71,"试用实验","探索"))
        assertFalse(plan.sameStar(71,"新项目","探索"))
        assertFalse(plan.sameStar(71,"试用实验","其他分类"))
    }
    @Test fun failuresAreValidButNeedAnObservation(){
        assertFalse(plan.copy(phase="FAILURE").valid())
        val failed=plan.copy(phase="FAILURE",outcome="无人愿意试用",feedback="三次明确拒绝")
        assertTrue(failed.valid())
        assertEquals(failed,ExperimentRecord.parse(failed.payload()))
        assertFalse(plan.copy(hypothesis=" ").valid())
        assertFalse(plan.copy(phase="UNKNOWN").valid())
        assertTrue(plan.copy(phase="INCONCLUSIVE",outcome="证据不足").valid())
    }
}
