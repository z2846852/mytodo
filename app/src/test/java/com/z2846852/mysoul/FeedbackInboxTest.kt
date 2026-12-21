package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class FeedbackInboxTest {
    @Test fun offlineAddEditDeleteAndDiff(){
        val base=FeedbackInbox.empty
        val added=FeedbackInbox.add(base,"设置左，更新右")
        val id=FeedbackInbox.rows(added).single().getString("id")
        assertEquals(1,FeedbackInbox.diff(base,added).size)
        val edited=FeedbackInbox.edit(added,id,"设置在左边")
        assertEquals(id,FeedbackInbox.rows(edited).single().getString("id"))
        assertTrue(FeedbackInbox.diff(added,edited).single().startsWith("~"))
        assertTrue(FeedbackInbox.rows(FeedbackInbox.delete(edited,id)).isEmpty())
    }
    @Test fun mergeIndependentFeedbackAndRejectSameIdConflict(){
        val base=FeedbackInbox.empty
        val local=FeedbackInbox.add(base,"本地")
        val remote=FeedbackInbox.add(base,"远端")
        assertEquals(2,FeedbackInbox.rows(FeedbackInbox.merge(base,local,remote)).size)
        val id=FeedbackInbox.rows(local).single().getString("id")
        assertTrue(runCatching{FeedbackInbox.merge(local,FeedbackInbox.edit(local,id,"A"),FeedbackInbox.edit(local,id,"B"))}.isFailure)
        assertEquals(1,FeedbackInbox.rows(FeedbackInbox.merge(base,local,local)).size)
    }
}
