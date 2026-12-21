package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class HorizonHistoryTest {
    private fun event(i:Int,value:HorizonReaction,time:Long=i.toLong(),card:String="fact-test")=
        HorizonEvent("00000000-0000-0000-0000-"+i.toString().padStart(12,'0'),card,value,time)
    private val know=event(1,HorizonReaction.NEW)
    private val doubt=event(2,HorizonReaction.DISAGREE)
    private val plan=event(3,HorizonReaction.PLAN)
    private val tried=event(4,HorizonReaction.TRIED)
    private val clear=event(5,HorizonReaction.ACTION_CLEAR)
    @Test fun roundTripKeepsAllThreeAxesAndPreviousVersions(){
        val state=HorizonHistory.decode(HorizonHistory.encode(listOf(know,doubt,plan,tried,clear)))
        val axes=HorizonHistory.latest(state).getValue("fact-test")
        assertEquals(5,state.size)
        assertEquals(know,axes.getValue(HorizonAxis.KNOWLEDGE))
        assertEquals(doubt,axes.getValue(HorizonAxis.BELIEF))
        assertEquals(clear,axes.getValue(HorizonAxis.ACTION))
        assertFalse(clear.value.visible())
    }

    @Test fun downloadMergesWithoutDroppingAnOfflineEdit(){
        val downloaded=HorizonHistory.decode(HorizonHistory.encode(listOf(know,doubt)))
        val merged=HorizonHistory.merge(listOf(know,plan),downloaded)
        assertEquals(listOf(know,doubt,plan),merged)
        assertEquals(listOf(plan),merged.filter{e->downloaded.none{it.id==e.id}})
    }

    @Test fun uploadRetriesCasAndDuplicateRetryDoesNotWrite(){
        var remote=HorizonCloud.Remote("old",listOf(know))
        val local=listOf(plan)
        val attempted=mutableListOf<String?>()
        val write:(String?,String)->Int={sha,payload->
            attempted.add(sha)
            if(attempted.size==1){remote=HorizonCloud.Remote("other",listOf(know,doubt));409}
            else{
                assertEquals("other",sha)
                remote=HorizonCloud.Remote("new",HorizonHistory.decode(payload))
                200
            }
        }
        val result=HorizonLedger.upload(local,true,{remote},write)
        assertEquals(listOf(know,doubt,plan),result.events)
        assertEquals(result,HorizonLedger.upload(local,true,{remote},write))
        assertEquals(listOf("old","other"),attempted)
    }

    @Test fun createAndRecoverAlreadyWrittenHistoryAfterInterruptedAcknowledgement(){
        var remote=HorizonCloud.Remote(null,emptyList())
        var writes=0
        val write:(String?,String)->Int={sha,payload->
            assertNull(sha);writes++
            remote=HorizonCloud.Remote("new",HorizonHistory.decode(payload))
            throw java.io.IOException("test connection closed after PUT")
        }
        assertThrows(java.io.IOException::class.java){HorizonLedger.upload(listOf(know),false,{remote},write)}
        val recovered=HorizonLedger.upload(listOf(know),false,{remote},write)
        assertEquals(listOf(know),recovered.events)
        assertEquals(1,writes)
    }

    @Test fun missingRemoteAfterFirstSyncIsNeverRecreated(){
        assertThrows(IllegalArgumentException::class.java){
            HorizonLedger.upload(listOf(plan),true,{HorizonCloud.Remote(null,emptyList())},{_,_->error("unexpected write")})
        }
    }

    @Test fun corruptDuplicateIsNotSilentlyOverwritten(){
        assertThrows(IllegalArgumentException::class.java){
            HorizonHistory.merge(listOf(know),listOf(know.copy(value=HorizonReaction.KNOWN)))
        }
    }

    @Test fun legacyMigrationIsIdempotentAndDoesNotInventWhenItHappened(){
        val legacy=HorizonHistory.legacy("fact-test",HorizonMarks(true,true))
        assertEquals(2,HorizonHistory.merge(legacy,legacy).size)
        assertTrue(legacy.all{it.time==0L})
        assertEquals(know,HorizonHistory.latest(HorizonHistory.merge(legacy,listOf(know))).getValue("fact-test").getValue(HorizonAxis.KNOWLEDGE))
    }
}
