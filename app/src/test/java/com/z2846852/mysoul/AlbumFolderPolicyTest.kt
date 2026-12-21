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

    @Test fun onlyExplicitlyAskedOrFixedFoldersAreIncluded() {
        val folders = AlbumFolderInventory(3, listOf("fixed", "selected", "unselected", "blocked", "fresh")
            .map { AlbumFolderSize(it, 1, 100L, 0) }, 7)
        val rules = mapOf("fixed" to AlbumFolderRule.Always, "blocked" to AlbumFolderRule.Block)
        assertEquals(setOf("fixed", "selected"), folders.selected(rules, setOf("selected", "blocked", "vanished")))
        assertEquals(setOf("fixed"), folders.selected(rules, emptySet()))
        assertTrue(folders.selected(emptyMap(), emptySet()).isEmpty())
        assertEquals(AlbumFolderRule.Ask, AlbumFolderRule.read("not a stored mode"))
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
