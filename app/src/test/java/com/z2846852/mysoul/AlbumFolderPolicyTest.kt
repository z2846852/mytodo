package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumFolderPolicyTest {
    @Test fun normalizedExactFolderWithStableVolume() {
        val internal = AlbumFolderKey.of("external_primary", "DCIM/Camera/")
        assertEquals("external_primary/DCIM/Camera", internal)
        assertEquals(internal, AlbumFolderKey.of("external_primary", "DCIM/Camera"))
        assertNotEquals(internal, AlbumFolderKey.of("17ac-4311", "DCIM/Camera/"))
        assertNotEquals(internal, AlbumFolderKey.of("external_primary", "DCIM/Camera/Screenshots/"))
        assertNotEquals(internal, AlbumFolderKey.of("external_primary", "DCIM/camera"))
        assertEquals("DCIM/Camera", AlbumFolderKey.label(checkNotNull(internal)))
    }

    @Test fun unknownOrUnsafePathsNeverInheritAFolder() {
        listOf(null, "", "/", "/DCIM", "DCIM//Camera", "DCIM/../Camera", "./Camera", "DCIM/ /Camera",
            "DCIM\\Camera", "DCIM/Camera//", "DCIM/Camera/\u0001").forEach {
            assertNull(it, AlbumFolderKey.of("external_primary", it))
        }
        assertNull(AlbumFolderKey.of(null, "DCIM"))
        assertNull(AlbumFolderKey.of("invalid/volume", "DCIM"))
    }

    @Test fun selectionsSurviveReopenAndNewFoldersDefaultOff() {
        val saved = AlbumVideoSelection.saveVisible(emptySet(), setOf("Camera", "x视频"), setOf("Camera"))
        assertEquals(setOf("Camera"), saved)
        assertFalse(AlbumVideoSelection.includes(false, "new", saved))
        assertEquals(emptySet<String>(), AlbumVideoSelection.saveVisible(saved, setOf("Camera", "new"), emptySet()))
        assertEquals(saved, AlbumVideoSelection.saveVisible(saved, setOf("new"), emptySet()))
    }
    @Test fun activePartialIsHeldAndCanBeResumedWithoutChangingCompletedItems() {
        val folder = "external_primary/Pictures/x视频"
        assertEquals("video_held", AlbumVideoSelection.reconcile("pending", folder, emptySet(), true))
        assertEquals("video_held", AlbumVideoSelection.reconcile("pending", null, setOf(folder), true))
        assertEquals("pending", AlbumVideoSelection.reconcile("video_held", folder, setOf(folder), true))
        assertEquals("uploaded", AlbumVideoSelection.reconcile("uploaded", folder, emptySet(), true))
        assertEquals("duplicate", AlbumVideoSelection.reconcile("duplicate", folder, emptySet(), true))
    }
    @Test fun searchAndSizeSortDoNotChangeTheSavedScope() {
        val a = AlbumFolderSize("external_primary/DCIM/Camera", 1, 100L, 0)
        val b = AlbumFolderSize("external_primary/Movies/Large", 2, 900L, 0)
        val c = AlbumFolderSize("external_primary/DCIM/Camera/Sub", 1, 400L, 0)
        val all = listOf(c, b, a)
        val selected = setOf(a.key)
        assertEquals(listOf(a,c,b), AlbumFolderBrowser.visible(all, "", selected, false))
        assertEquals(listOf(c,a), AlbumFolderBrowser.visible(all, "caMERA", selected, true))
        assertEquals(listOf(b,c,a), AlbumFolderBrowser.visible(all, "", selected, true))
        assertEquals(setOf(a.key), selected)
        assertFalse(AlbumVideoSelection.includes(false, c.key, selected))
    }

    @Test fun photosNeverDependOnVideoFolderSelection() {
        val camera = "external_primary/DCIM/Camera"
        val downloads = "external_primary/Download"
        assertTrue(AlbumVideoSelection.includes(true, null, emptySet()))
        assertTrue(AlbumVideoSelection.includes(true, camera, setOf(downloads)))
        assertFalse(AlbumVideoSelection.includes(false, camera, setOf(downloads)))
        assertTrue(AlbumVideoSelection.includes(false, downloads, setOf(downloads)))
        assertFalse(AlbumVideoSelection.includes(false, null, setOf(downloads)))
        assertFalse(AlbumVideoSelection.includes(false, camera, emptySet()))
        assertNull(AlbumVideoSelection.checkpointFolder(true, camera))
        assertEquals(camera, AlbumVideoSelection.checkpointFolder(false, camera))
    }
}
