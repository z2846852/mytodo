package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class GalleryActionsTest {
    @Test fun archiveAndTrashNeverEraseMarks(){
        val original=GalleryMark(GalleryState.REVIEWED,true,false,setOf("旅行"))
        val archived=GalleryActions.apply(original,"archive")
        assertFalse(GalleryActions.active(archived))
        assertEquals(original.tags,archived.tags)
        assertTrue(archived.favorite)
        val trashed=GalleryActions.apply(archived,"trash")
        assertEquals(GalleryState.TRASH,trashed.state)
        assertEquals(original,GalleryActions.apply(trashed,"reviewed"))
    }
    @Test fun independentHiddenAndFavorite(){
        val mark=GalleryActions.apply(GalleryMark(),"hidden","true")
        assertFalse(GalleryActions.active(mark))
        val favorite=GalleryActions.apply(mark,"favorite","true")
        assertTrue(favorite.favorite)
        assertTrue(favorite.hidden)
        assertTrue(GalleryActions.active(GalleryActions.apply(favorite,"hidden","false")))
    }
    @Test fun tagsAreIdempotent(){
        val a=GalleryActions.apply(GalleryMark(),"tag_add","  trip ")
        assertEquals(a,GalleryActions.apply(a,"tag_add","trip"))
        assertEquals(GalleryMark(),GalleryActions.apply(a,"tag_remove","trip"))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectBlankTag(){GalleryActions.apply(GalleryMark(),"tag_add"," ")}
    @Test(expected=IllegalArgumentException::class) fun noPhysicalDeletionCommand(){GalleryActions.apply(GalleryMark(),"delete_file")}
    @Test fun changedObservationDoesNotInheritIntent(){
        val a=MediaObservation("content://media/1",1,2,100)
        assertNotEquals(a.key(),a.copy(modifiedSeconds=3).key())
        assertNotEquals(a.key(),a.copy(addedSeconds=4).key())
        assertNotEquals(a.key(),a.copy(size=101).key())
        assertNotEquals(a.key(),a.copy(uri="content://media/2").key())
        assertEquals(a.key(),a.copy().key())
    }
}
