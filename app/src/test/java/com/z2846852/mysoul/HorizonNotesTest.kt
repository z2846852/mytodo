package com.z2846852.mysoul

import org.junit.Assert.assertEquals
import org.junit.Test

class HorizonNotesTest{
    @Test fun preservesThreeKindsAndText(){
        val notes=HorizonKind.entries.map{HorizonNote(it.name,it,"标题 ${it.label}","来源\n原文「引号」")}
        assertEquals(notes,HorizonNotes.decode(HorizonNotes.encode(notes)))
    }

    @Test fun knownAndTriedAreIndependent(){
        listOf(HorizonMarks(),HorizonMarks(known=true),HorizonMarks(tried=true),HorizonMarks(true,true)).forEach{
            assertEquals(it,HorizonMarks.decode(it.encode()))
        }
    }

    @Test fun hidesExactLegacyDemoWithoutChangingRealCards() {
        val sample=HorizonFacts.Entry("fact-fixture","样本","示例","旧版示例","https://example.org")
        val revised=sample.copy(detail="用户修改的同一张")
        val other=sample.copy(id="fact-user-card")
        val hashes=setOf(HorizonFacts.fingerprint(sample))
        assertEquals(listOf(revised,other),HorizonFacts.visible(listOf(sample,revised,other),false,hashes))
        assertEquals(listOf(sample),HorizonFacts.visible(listOf(sample),true,hashes))
        assertEquals(emptyList<HorizonFacts.Entry>(),HorizonFacts.parse("{\"schema\":1,\"facts\":[]}"))
    }

    @Test fun addingAndEditingDoNotDuplicateAnEntry(){
        val fact=HorizonNote("1",HorizonKind.FACT,"事实","原出处")
        val trial=HorizonNote("2",HorizonKind.TRIAL,"尝试","一步")
        val edited=fact.copy(detail="新出处")
        val both=HorizonNotes.upsert(listOf(fact),trial)
        assertEquals(listOf(trial,edited),HorizonNotes.upsert(both,edited))
    }
}
