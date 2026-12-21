package com.z2846852.mysoul
import org.junit.Assert.*
import org.junit.Test
class GalleryFilterTest {
    @Test fun boundsAndCombinedTypes(){
        val k=GalleryTimeline.Kind.values()
        val f=GalleryFilter(100,200,LocationFilter.PRESENT,setOf(k[0],k[2]))
        assertTrue(f.metadataMatches(100,k[0]))
        assertTrue(f.metadataMatches(200,k[2]))
        assertFalse(f.metadataMatches(99,k[0]))
        assertFalse(f.metadataMatches(201,k[0]))
        assertFalse(f.metadataMatches(-1,k[0]))
        assertFalse(f.metadataMatches(150,k[1]))
        assertTrue(f.locationMatches(MediaLocation.PRESENT))
        assertFalse(f.locationMatches(MediaLocation.UNKNOWN))
    }
    @Test fun unknownNeverMeansNoLocation(){
        assertFalse(GalleryFilter(location=LocationFilter.ABSENT).locationMatches(MediaLocation.UNKNOWN))
        assertTrue(GalleryFilter(location=LocationFilter.UNKNOWN).locationMatches(MediaLocation.UNKNOWN))
        assertTrue(GalleryFilter().locationMatches(MediaLocation.UNKNOWN))
    }
    @Test fun browseScopesAndFacets(){
        val range=GalleryDateScope(start="2026-01-01",end="2026-01-31")
        assertTrue(range.includes("2026-01-01"))
        assertTrue(range.includes("2026-01-31"))
        assertFalse(range.includes("2026-02-01"))
        assertFalse(range.includes(GalleryTimeline.UNKNOWN))
        assertTrue(GalleryDateScope(all=true).includes(GalleryTimeline.UNKNOWN))
        assertFalse(GalleryDateScope().includes("2026-01-01"))
        val filter=GalleryFilter(camera="Canon EOS",province="中国 · 广东省")
        assertTrue(filter.active)
        assertFalse(filter.facetsMatch(null))
        assertTrue(filter.facetsMatch(GalleryMediaMeta("Canon EOS","中国","中国 · 广东省")))
        assertFalse(filter.facetsMatch(GalleryMediaMeta("Canon EOS","中国","中国 · 湖南省")))
        assertEquals("Canon EOS",GalleryMediaMeta.cameraName("Canon","Canon EOS"))
        assertEquals(listOf("A" to 2,"B" to 1),GalleryMediaMeta.counts(listOf("B","A","A")))
    }
    @Test fun decimalSizes(){
        assertEquals(524288L,GalleryFilter.bytesFromMiB("0.5"))
        assertNull(GalleryFilter.bytesFromMiB(""))
        assertTrue(runCatching{GalleryFilter.bytesFromMiB("-1")}.isFailure)
        assertTrue(runCatching{GalleryFilter(100,50)}.isFailure)
    }
}
