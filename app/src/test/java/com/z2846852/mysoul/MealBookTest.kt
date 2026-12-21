package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class MealBookTest {
    @Test fun cookingAndTasteAreIndependent(){
        var state=MealBook.edit(emptyList(),null,MealCard("测试菜"),1)
        val id=MealBook.latest(state).single().cardId
        state=MealBook.edit(state,id,MealCard("测试菜",cooked=true),2)
        assertEquals(MealTaste.NONE,MealBook.latest(state).single().card.taste)
        state=MealBook.edit(state,id,MealCard("测试菜",cooked=true,taste=MealTaste.DISLIKE),3)
        val cooked=MealBook.latest(state).single().card
        assertTrue(cooked.cooked)
        assertEquals(MealTaste.DISLIKE,cooked.taste)
        state=MealBook.edit(state,id,cooked.copy(cooked=false),4)
        assertEquals(cooked.copy(cooked=false),MealBook.latest(state).single().card)
        assertEquals(4,state.size)
        assertEquals(state,MealBook.decode(MealBook.encode(state)))
    }

    @Test fun unionRetainsBothOfflineDishesAndPreviousRevisions(){
        val left=MealBook.edit(emptyList(),null,MealCard("菜一"),10)
        val right=MealBook.edit(emptyList(),null,MealCard("菜二"),11)
        val union=MealBook.merge(left,right,left)
        assertEquals(setOf("菜一","菜二"),MealBook.latest(union).map{it.card.dish}.toSet())
        val revised=MealBook.edit(union,left.single().cardId,MealCard("菜一",note="下次少盐"),12)
        assertEquals(3,revised.size)
        assertEquals("下次少盐",MealBook.latest(revised).first().card.note)
    }

    @Test fun inspirationOnlyContainsExplicitSelection(){
        val one=MealBook.edit(emptyList(),null,MealCard("已选菜","食材甲","少盐",cooked=true,taste=MealTaste.DISLIKE),1)
        val other=MealBook.edit(emptyList(),null,MealCard("未选菜"),2)
        val cards=MealBook.latest(MealBook.merge(one,other)).filter{it.cardId==one.single().cardId}
        val text=MealBook.prompt(cards)
        assertTrue(text.contains("已选菜｜做过｜不喜欢"))
        assertFalse(text.contains("未选菜"))
    }

    @Test fun retryMergesLatestRemoteAndConfirmsTheWrite(){
        val local=MealBook.edit(emptyList(),null,MealCard("本机菜"),1)
        val peer=MealBook.edit(emptyList(),null,MealCard("另一台设备"),2)
        var remote=MealUpload.Remote("original",emptyList())
        var attempts=0
        val verified=MealUpload.write(local,false,{remote}){sha,data->
            assertEquals(sha,remote.sha)
            attempts++
            if(attempts==1){remote=MealUpload.Remote("peer",peer);409}
            else {remote=MealUpload.Remote("final",MealBook.decode(data));200}
        }
        assertEquals(2,attempts)
        assertEquals(MealBook.merge(local,peer),verified.edits)
    }

    @Test fun deletedRemoteIsNotRecreatedAndCorruptRecordsAreRejected(){
        val local=MealBook.edit(emptyList(),null,MealCard("不应上传"),1)
        var wrote=false
        assertThrows(IllegalArgumentException::class.java){
            MealUpload.write(local,true,{MealUpload.Remote(null,emptyList())}){_,_->wrote=true;200}
        }
        assertFalse(wrote)
        assertThrows(IllegalArgumentException::class.java){MealBook.edit(emptyList(),null,MealCard(" "),1)}
        assertThrows(IllegalArgumentException::class.java){MealBook.decode("""{"schema":7,"edits":[]}""")}
    }
}
