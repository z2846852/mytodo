package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class FinanceDiaryTest {
    private val source = """
【卷｜测试】
【日记｜无｜金钱doing】
样例银行略大额存单1.6 2年20271206
平安大额存单1.8 12w*2 20290102 20290102 2.0 15w*2 20290201 20290202
【20261009】
42.5w
【预计20261109】
预计45w
【20261209】
43w
【日记｜无｜其他】
900w
""".trimStart()
    @Test fun onlyFinanceSectionsAndExplicitDates(){
        val rows=FinanceDiary.extract(source,"local")
        assertFalse(rows.any{it.text.contains("900w")})
        assertEquals(LocalDate.of(2026,10,9),rows.first{it.text=="42.5w"}.date)
        assertTrue(rows.first{it.text.contains("预计45w")}.planned)
        assertFalse(FinanceDiary.balanceCandidates(rows).any{it.planned})
    }
    @Test fun repeatedMaturityIsTwoDepositsAndMissingPrincipalIsUnknown(){
        val deposits=FinanceDiary.deposits(FinanceDiary.extract(source,"local"))
        assertEquals(5,deposits.size)
        assertNull(deposits.first().principal)
        assertEquals(2,deposits.count{it.maturity==LocalDate.of(2029,1,2)})
        assertEquals("540000",deposits.mapNotNull{it.principal}.reduce{a,b->a+b}.toPlainString())
    }
    @Test fun historicalCopiesAreNotNewTransactions(){
        val current=FinanceDiary.extract(source,"local")
        val historical=FinanceDiary.extract(source,"commit")
        assertEquals(current,FinanceDiary.merge(current,historical))
    }
    @Test fun legacyHeadingsAndInvalidDateRemainReadable(){
        val old="第1卷 旧版\n第2章金钱doing\n【20260230】\n12w\n第3章其他\n50w"
        val rows=FinanceDiary.extract(old,"commit")
        assertNull(rows.first{it.text=="12w"}.date)
        assertFalse(rows.any{it.text=="50w"})
    }
    @Test fun mismatchedCountDoesNotInventPrincipal(){
        val rows=FinanceDiary.extract("第1章金钱doing\n平安大额存单1.8 12w*3 20290102 20290103","local")
        val deposits=FinanceDiary.deposits(rows)
        assertEquals(2,deposits.size)
        assertTrue(deposits.all{it.principal==null})
    }
}
