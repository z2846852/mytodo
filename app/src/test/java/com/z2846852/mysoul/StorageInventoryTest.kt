package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class StorageInventoryTest {
    @Test fun rollsBytesAndUnknownUpEachDirectoryButNotIntoOtherBranches() {
        val scan = StorageInventory("local_folder", "Private root")
        val media = scan.child(scan.root, "DCIM")
        val camera = scan.child(media, "Camera")
        val download = scan.child(scan.root, "Download")
        scan.add(camera, "clip.mp4", 9L, null)
        scan.add(camera, "future.jpg", null, null)
        scan.add(download, "document.pdf", 4L, "application/pdf")
        assertEquals(13L, scan.root.bytes)
        assertEquals(9L, media.bytes)
        assertEquals(4L, download.bytes)
        assertEquals(3, scan.root.count)
        assertEquals(1, scan.root.unknown)
        assertEquals(1, media.unknown)
        assertSame(camera, scan.child(media, "Camera"))
        assertEquals(listOf(9L, 9L, 4L), scan.orderedFolders().map { it.bytes })
    }

    @Test fun approximateUnseenSpaceIsNotMisrepresentedAsKnownOrCleanable() {
        val scan = StorageInventory("media", "local")
        scan.errors = 2
        scan.limited = true
        scan.add(scan.root, "unknown.jpg", -1, null)
        val export = scan.aiReport(100, 150)
        assertEquals(100L, export.getLong("internalUsedBytes"))
        assertEquals(0L, export.getLong("visibleKnownBytes"))
        assertEquals(1, export.getInt("unknownSizeCount"))
        assertTrue(export.getBoolean("scanLimitReached"))
        assertEquals(2, export.getInt("unreadableQueries"))
        assertFalse(export.has("cleanableBytes"))
    }

    @Test fun redactedReportOmitsPathNamesAndArbitraryMimeButPreservesMeaningfulHints() {
        val scan = StorageInventory("local_folder", "private-root-name")
        val folder = scan.child(scan.root, "private-directory-name")
        val dcim = scan.child(scan.root, "DCIM")
        scan.add(folder, "private-portrait-name.jpg", 11, "image/private-identifying-mime")
        scan.add(dcim, "movie.mp4", 4, null)
        val report = scan.aiReport(23, 100)
        assertFalse(report.toString().contains("private-"))
        assertFalse(report.toString().contains("movie.mp4"))
        val ranked = report.getJSONArray("largestFolders")
        assertEquals("D-1", ranked.getJSONObject(0).getString("id"))
        assertEquals("Other", ranked.getJSONObject(0).getString("standardCategory"))
        assertEquals(11L, ranked.getJSONObject(0).getJSONObject("categoryBytes").getLong("image"))
        assertEquals("DCIM", ranked.getJSONObject(1).getString("standardCategory"))
        assertEquals("F-1", report.getJSONArray("largestFiles").getJSONObject(0).getString("id"))
    }

    @Test fun largestFileReportKeepsOnly100AndDoesNotIncludeUnknownOrEmptyFolders() {
        val scan = StorageInventory("local_folder", "root")
        val empty = scan.child(scan.root, "Empty folder")
        scan.emptyFolders.add(empty)
        for (i in 1..110) scan.add(scan.root, "archive-$i.zip", i.toLong(), null)
        scan.add(scan.root, "unknown.7z", null, null)
        assertEquals(100, scan.orderedBiggest().size)
        assertEquals(110L, scan.orderedBiggest().first().size)
        assertEquals(11L, scan.orderedBiggest().last().size)
        assertTrue(scan.orderedFolders().isEmpty())
        assertEquals(1, scan.aiReport(0, 0).getInt("confirmedEmptyFolders"))
    }
    @Test fun identicalRelativePathsOnDifferentVolumesAreSeparate() {
        val scan = StorageInventory("media_volumes", "root")
        val internal = scan.child(scan.root, "Internal label")
        val sd = scan.child(scan.root, "Other label")
        val iDcim = scan.child(internal, "DCIM")
        val sdDcim = scan.child(sd, "DCIM")
        scan.add(iDcim, "a.jpg", 2L, null)
        scan.add(sdDcim, "b.jpg", 9L, null)
        assertEquals(2L, internal.bytes)
        assertEquals(9L, sd.bytes)
        val export = scan.aiReport(20, 100).getJSONArray("largestFolders")
        assertEquals(listOf("Other", "DCIM", "Other", "DCIM"),
            (0 until export.length()).map { export.getJSONObject(it).getString("standardCategory") })
    }
}