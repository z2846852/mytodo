package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

/** Migration reuses the per-card task, not the title or a duplicate graph-derived task. */
class HorizonActionAliasTest {
    @Test fun importedNodeReopensExactExistingCocoonTaskWithoutRewritingItOrItsResults(){
        val old=TodoTaskList.captureCocoon(TodoState(),"card_1","a real fixture",10)
        val id=TodoTaskList.cocoonId("card_1")
        val done=TodoTaskList.update(old,id,"renamed fixture","preserved old note",TodoStatus.DONE,20)
        val restored=TodoTaskList.read(TodoTaskList.write(done))
        val found=TodoTaskList.findLinked(restored,"horizon:card_1","node")
        assertEquals(restored.tasks.single(),found)
        assertEquals(id,found!!.id)
        assertEquals(TodoStatus.DONE,found.status)
        assertEquals("card_1",found.cocoonSource);assertNull(found.thinkSource)
        assertEquals(restored,TodoTaskList.captureLinked(restored,"horizon:card_1","revised raw title",40,"node"))
        val reopened=TodoTaskList.update(restored,found.id,found.title,"new note",TodoStatus.OPEN,50)
        assertEquals(restored.pending.single().wire(),reopened.pending.first().wire())
        assertEquals(restored.pending.single().path,reopened.pending.first().path)
        assertEquals(1,reopened.tasks.size)
        assertEquals(reopened.tasks.single(),TodoTaskList.findLinked(reopened,"horizon:card_1","node"))
    }
    @Test fun migrationDoesNotChangeEstablishedNormalNodeIdentityOrCreateCocoonForNewNode(){
        val source="horizon:only-linked"
        val id=ActionBridge.taskId(source,"node")
        val direct=TodoTaskList.captureLinked(TodoState(),source,"new action",10,"node")
        assertEquals(id,direct.tasks.single().id)
        assertEquals(source,direct.tasks.single().thinkSource)
        assertEquals(direct,TodoTaskList.captureCocoon(direct,"only-linked","same action",30))
        assertEquals(direct,TodoTaskList.read(TodoTaskList.write(direct)))
        val old=TodoTaskList.captureCocoon(TodoState(),"only-linked","different earlier note",1)
        // These could have been created independently before the migration; don't delete or merge.
        val both=TodoState(direct.tasks+old.tasks)
        assertEquals(direct.tasks.single(),TodoTaskList.findLinked(both,source,"node"))
        assertEquals(both,TodoTaskList.captureLinked(both,source,"not duplicated",40,"node"))
    }
    @Test fun correctionAndNodeKindsAndLookalikesAreNotAliases(){
        val state=TodoTaskList.captureCocoon(TodoState(),"note","same title",10)
        assertNull(TodoTaskList.findLinked(state,"horizon:note","correction"))
        assertNull(TodoTaskList.findLinked(state,"note","node"))
        assertNull(TodoTaskList.findLinked(state,"horizon:note/","node"))
        assertNull(TodoTaskList.findLinked(state,"horizon:NOTE","node"))
        assertNull(TodoTaskList.findLinked(state,"horizon:another","node"))
        assertEquals(1,ActionBridge.linkedIds("horizon:"+"a".repeat(101),"node").size)
        assertEquals(1,ActionBridge.linkedIds("horizon:note","correction").size)
    }
}
