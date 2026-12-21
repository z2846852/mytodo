package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class GalleryExternalAccessTest {
    private val file=MediaObservation("content://media/external/images/media/48",10,20,100)
    @Test fun reusedIdOrExternalEditMustNeverMatch() {
        assertEquals(GalleryExternalAccess.Outcome.MATCH,GalleryExternalAccess.compare(file.key(),file.key()))
        assertEquals(GalleryExternalAccess.Outcome.CHANGED,GalleryExternalAccess.compare(file.key(),file.copy(modifiedSeconds=21).key()))
        assertEquals(GalleryExternalAccess.Outcome.CHANGED,GalleryExternalAccess.compare(file.key(),file.copy(addedSeconds=11).key()))
        assertEquals(GalleryExternalAccess.Outcome.NOT_VISIBLE,GalleryExternalAccess.compare(file.key(),null))
    }
    @Test fun mixedBatchReportsFailuresWithoutCountingKnownGoodOrDuplicates() {
        val keys=listOf("ok","changed","changed","gone","unknown")
        val blocked=GalleryExternalAccess.inspect(keys){key->when(key){
            "ok"->GalleryExternalAccess.Outcome.MATCH
            "changed"->GalleryExternalAccess.Outcome.CHANGED
            "gone"->GalleryExternalAccess.Outcome.NOT_VISIBLE
            else->GalleryExternalAccess.Outcome.UNVERIFIED
        }}
        assertEquals(GalleryExternalAccess.Report(changed=1,notVisible=1,unverified=1),blocked)
        assertEquals(3,blocked.blocked)
    }
}
