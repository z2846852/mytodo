package com.z2846852.mysoul
import java.time.LocalDate
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class FinanceLedgerTest {
    private val day=LocalDate.parse("2026-01-02")
    private fun entry(kind:FinanceLedger.Kind,fen:Long,from:String="A",to:String="",date:LocalDate=day)=
        FinanceLedger.Entry(UUID.randomUUID().toString(),date,kind,fen,from,to)

    @Test fun transferMovesOnceAndDoesNotInventMissingOpeningBalances(){
        val start=entry(FinanceLedger.Kind.BALANCE,10000)
        val move=entry(FinanceLedger.Kind.TRANSFER,3000,to="B")
        val rows=FinanceLedger.accounts(listOf(start,move)).associateBy{it.name}
        assertEquals(7000L,rows["A"]?.balance)
        assertNull(rows["B"]?.balance)
        val confirmed=entry(FinanceLedger.Kind.BALANCE,6000,"B")
        assertEquals(6000L,FinanceLedger.accounts(listOf(start,move,confirmed)).single{it.name=="B"}.balance)
    }

    @Test fun appendIsLosslessAndIdempotent(){
        val before="【卷｜一】\n【日记｜无｜财务流水】\n说明\n\n【日记｜无｜原章】\n原话\n"
        val e=entry(FinanceLedger.Kind.ADD,FinanceLedger.amount("1.000001万"))
        val after=FinanceLedger.append(before,e)
        assertEquals(listOf(e),FinanceLedger.read(after))
        assertEquals(before,after.replace(FinanceLedger.encode(e)+"\n\n",""))
        assertEquals(after,FinanceLedger.append(after,e))
        assertThrows(IllegalArgumentException::class.java){FinanceLedger.encode(entry(FinanceLedger.Kind.TRANSFER,100,to="A"))}
    }

    @Test fun balanceTableReplacesCurrentFiguresAndKeepsReadableTransfer(){
        val empty="【卷｜一】\n【日记｜无｜财务流水】\n说明\n"
        val initial=FinanceLedger.append(FinanceLedger.append(empty,
            entry(FinanceLedger.Kind.BALANCE,10000,"招行")),entry(FinanceLedger.Kind.BALANCE,2000,"平安"))
        val moved=FinanceLedger.append(initial,entry(FinanceLedger.Kind.TRANSFER,3000,"招行","平安"))
        val before=FinanceLedger.summary(initial)!!
        val after=FinanceLedger.summary(moved)!!
        assertTrue(before.contains("| 招行 | 100 元 |"))
        assertFalse(after.contains("| 招行 | 100 元 |"))
        assertTrue(after.contains("| 招行 | 70 元 |"))
        assertTrue(after.contains("| 平安 | 50 元 |"))
        assertTrue(after.contains("| 中行 | 未核对 |"))
        assertTrue(after.contains("招行 → 平安 · 30 元"))
        assertFalse(after.contains("@ledger-v1"))
        assertEquals(after,FinanceLedger.summary(moved))
        assertNull(FinanceLedger.summary("【卷｜一】\n【日记｜无｜其他】\n原文\n"))
    }

    @Test fun maturityMovesPrincipalOnceAndHidingDoesNotChangeBankTotal(){
        val empty="【卷｜一】\n【日记｜无｜财务流水】\n说明\n"
        val bank=FinanceLedger.append(empty,entry(FinanceLedger.Kind.BALANCE,9900,"招行"))
        val open=FinanceLedger.append(bank,entry(FinanceLedger.Kind.BALANCE,20000,"招行大额存单"))
        assertEquals(29900L,FinanceLedger.groups(FinanceLedger.accountCards(FinanceLedger.read(open))).first{it.name=="招行"}.subtotal)
        assertThrows(IllegalArgumentException::class.java){FinanceLedger.setArchived(open,"招行大额存单",day,true)}
        val next=FinanceLedger.settle(open,"招行大额存单","招行",day,UUID.randomUUID().toString())
        val rows=FinanceLedger.read(next)
        val hidden=FinanceLedger.archived(next,rows)
        assertEquals(setOf("招行大额存单"),hidden)
        assertEquals(1,rows.count{it.kind==FinanceLedger.Kind.TRANSFER})
        val visible=FinanceLedger.accountCards(rows).filterNot{it.name in hidden}
        assertEquals(29900L,FinanceLedger.groups(visible).first{it.name=="招行"}.subtotal)
        assertFalse(FinanceLedger.summary(next)!!.contains("| 招行大额存单 |"))
        val restored=FinanceLedger.setArchived(next,"招行大额存单",day,false)
        assertEquals(rows,FinanceLedger.read(restored))
        assertTrue(FinanceLedger.archived(restored,rows).isEmpty())
    }

    @Test fun partialGroupTotalsAreMarkedAndTransfersDefaultToBankCard(){
        val rows=listOf(entry(FinanceLedger.Kind.BALANCE,10000,"中行活钱宝"))
        val group=FinanceLedger.groups(FinanceLedger.accountCards(rows)).first{it.name=="中行"}
        assertEquals("中行",group.defaultTransfer)
        assertTrue(group.caption.contains("1 项待核对"))
    }
}
