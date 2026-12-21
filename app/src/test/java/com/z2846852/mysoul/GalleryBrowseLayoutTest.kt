package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class GalleryBrowseLayoutTest {
    @Test fun rowsAreRecycledAndBounded(){
        assertEquals(0,GalleryBrowseLayout.rows(0))
        assertEquals(1,GalleryBrowseLayout.rows(1))
        assertEquals(1,GalleryBrowseLayout.rows(3))
        assertEquals(2,GalleryBrowseLayout.rows(4))
        assertEquals(33334,GalleryBrowseLayout.rows(100000))
    }
    @Test fun pinchChangesDensityAndRetainsAnchor(){
        assertEquals(2,GalleryBrowseLayout.zoomColumns(3,1.31f))
        assertEquals(4,GalleryBrowseLayout.zoomColumns(3,0.76f))
        assertEquals(3,GalleryBrowseLayout.zoomColumns(3,1.05f))
        assertEquals(2,GalleryBrowseLayout.zoomColumns(2,2f))
        assertEquals(6,GalleryBrowseLayout.zoomColumns(5,0.3f))
        assertEquals(20,GalleryBrowseLayout.zoomColumns(16,0.7f))
        assertEquals(20,GalleryBrowseLayout.zoomColumns(20,0.3f))
        assertEquals(5000,GalleryBrowseLayout.rows(100000,20))
        assertEquals(20000,GalleryBrowseLayout.rows(100000,5))
        assertEquals(0,GalleryBrowseLayout.reanchor(0,3,5))
        assertEquals(4,GalleryBrowseLayout.reanchor(6,3,5))
        assertEquals(8,GalleryBrowseLayout.reanchor(6,3,2))
    }
    @Test fun groupedRowsSeekAndDenseLayout(){
        val rows=GalleryBrowseLayout.groupRows(listOf("a","a","a","b","b"),2,true)
        assertEquals(listOf(0,0,2,3,3),rows.map{it.start})
        assertEquals(2,GalleryBrowseLayout.rowFor(rows,2))
        assertEquals(4,GalleryBrowseLayout.rowFor(rows,4))
        assertEquals(99999,GalleryBrowseLayout.seekIndex(100000,1f))
        assertEquals(0,GalleryBrowseLayout.seekIndex(100000,0f))
        assertEquals(1f,GalleryBrowseLayout.scrubSensitivity(10f),0.001f)
        assertEquals(0.1f,GalleryBrowseLayout.scrubSensitivity(100f),0.001f)
        assertEquals(0.51f,GalleryBrowseLayout.scrub(0.5f,100f,1000f,0.1f),0.001f)
        assertEquals(1f,GalleryBrowseLayout.scrub(0.99f,100f,100f,1f),0.001f)
        assertTrue(GalleryBrowseLayout.tileEdge(360,20,1)<20)
        assertFalse(GalleryBrowseLayout.showOverlay(true,20))
        assertFalse(GalleryBrowseLayout.showOverlay(false,3))
        assertTrue(GalleryBrowseLayout.showOverlay(true,3))
    }
    @Test fun originalImageDecodeIsBounded(){
        assertEquals(1,GalleryOriginalImage.sampleSize(1920,1080))
        assertEquals(2,GalleryOriginalImage.sampleSize(8000,4000))
        assertEquals(4,GalleryOriginalImage.sampleSize(16000,16000))
    }
    @Test fun returnDependsOnPositionNotDirection(){
        assertFalse(GalleryBrowseLayout.showReturn(0,0,64))
        assertFalse(GalleryBrowseLayout.showReturn(0,-63,64))
        assertTrue(GalleryBrowseLayout.showReturn(0,-64,64))
        assertTrue(GalleryBrowseLayout.showReturn(1,0,64))
    }
    @Test fun categoriesCanBeCombinedAndReset(){
        val one=GalleryBrowseLayout.toggle(emptySet(),1)
        assertEquals(setOf(GalleryTimeline.Kind.CAPTURE),one)
        val two=GalleryBrowseLayout.toggle(one,2)
        assertEquals(setOf(GalleryTimeline.Kind.CAPTURE,GalleryTimeline.Kind.SCREENSHOT),two)
        assertEquals(one,GalleryBrowseLayout.toggle(two,2))
        assertTrue(GalleryBrowseLayout.toggle(two,0).isEmpty())
        assertTrue(GalleryBrowseLayout.toggle(GalleryBrowseLayout.toggle(two,3),4).isEmpty())
    }
}
