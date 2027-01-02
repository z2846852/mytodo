package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class TodoSyncRunTest {
    @Test fun repeatOnlyForLocalChangesNotResumeOrManualRefresh(){
        val run=TodoSyncRun()
        val first=run.begin(false)!!
        assertNull(run.begin(false))
        assertTrue(run.isBusy)
        assertFalse(run.finish(first)!!.repeat)
        val next=run.begin(false)!!
        assertNull(run.begin(true))
        assertNull(run.begin(true))
        assertTrue(run.finish(next)!!.repeat)
        assertFalse(run.isBusy)
    }
    @Test fun cancelledRequestCannotFinishOrAffectNewRequest(){
        val run=TodoSyncRun()
        val old=run.begin(false)!!
        run.begin(true)
        run.cancel()
        assertFalse(old.valid)
        assertFalse(run.isBusy)
        val next=run.begin(false)!!
        assertNull(run.finish(old))
        assertTrue(run.isCurrent(next))
        assertTrue(next.valid)
        assertFalse(run.finish(next)!!.repeat)
        assertFalse(next.valid)
    }
    @Test fun duplicateResultIgnoredAfterCompletion(){
        val run=TodoSyncRun()
        val first=run.begin(false)!!
        assertNotNull(run.finish(first))
        assertNull(run.finish(first))
        assertFalse(run.isBusy)
    }
}
