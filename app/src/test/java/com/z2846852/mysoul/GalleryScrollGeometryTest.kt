package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class GalleryScrollGeometryTest {
    @Test fun mixedRowsUseActualDistanceNotPhotoCount(){
        val geometry=GalleryScrollGeometry(intArrayOf(500,40,100,40,100,100,100,100),200)
        assertEquals(880L,geometry.maxOffset)
        assertEquals(440L,geometry.offset(.5f))
        assertEquals(GalleryScrollGeometry.Target(0,440),geometry.locate(440))
        assertEquals(GalleryScrollGeometry.Target(5,0),geometry.locate(780))
        assertEquals(1f,geometry.fraction(880),0.001f)
    }
    @Test fun bottomAccountsForViewportAndDoesNotClampAtHalf(){
        val geometry=GalleryScrollGeometry(IntArray(21){100},600)
        assertEquals(1500L,geometry.maxOffset)
        assertEquals(GalleryScrollGeometry.Target(7,50),geometry.locate(geometry.offset(.5f)))
        assertEquals(GalleryScrollGeometry.Target(15,0),geometry.locate(geometry.offset(1f)))
        assertEquals(0.5f,geometry.fraction(geometry.currentOffset(7,50)),0.001f)
    }
    @Test fun tinyEmptyAndLargeLists(){
        assertEquals(0L,GalleryScrollGeometry(intArrayOf(30,40),100).maxOffset)
        assertEquals(GalleryScrollGeometry.Target(0,0),GalleryScrollGeometry(intArrayOf(),100).locate(0))
        val geometry=GalleryScrollGeometry(IntArray(100000){30000},1000)
        assertTrue(geometry.maxOffset>Int.MAX_VALUE)
        for(i in 0..100){
            val offset=geometry.offset(i/100f)
            val target=geometry.locate(offset)
            assertEquals(offset,geometry.currentOffset(target.position,target.inset))
        }
    }
}
