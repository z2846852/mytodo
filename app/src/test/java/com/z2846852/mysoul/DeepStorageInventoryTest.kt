package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class DeepStorageInventoryTest {
    @Rule @JvmField val temp = TemporaryFolder()

    private fun fill(root: Path, relative: String, size: Int) {
        val file = root.resolve(relative)
        Files.createDirectories(file.parent)
        Files.write(file, ByteArray(size))
    }
    private fun volume(root: Path, label: String = "测试存储") =
        DeepStorageInventory.Volume(label, root.toRealPath())

    @Test fun scansDownloadRootAndOnlyTrulyEmptyDirectoriesWhileSkippingRestrictedStorage() {
        val root = temp.newFolder().toPath()
        fill(root, "Download/copy.zip", 9)
        fill(root, "Android/data/testapp/data.dat", 31)
        fill(root, "Android/obb/testapp/data.obb", 41)
        fill(root, "Android/media/public.png", 13)
        Files.createDirectories(root.resolve("Download/empty"))
        val r = DeepStorageInventory.scan(listOf(volume(root)))
        assertEquals(22L, r.root.bytes)
        assertEquals(2, r.root.count)
        assertEquals(2, r.skippedPaths)
        assertEquals(1, r.scannedVolumes)
        assertEquals(listOf("empty"), r.emptyFolders.map { it.name })
        val dirs = r.aiReport(100, 150).getJSONArray("largestFolders")
        assertTrue((0 until dirs.length()).any { dirs.getJSONObject(it).getString("standardCategory") == "Download" })
    }

    @Test fun deduplicatesRootsAndKeepsRealRemovableVolumeSeparate() {
        val first = temp.newFolder().toPath()
        val second = temp.newFolder().toPath()
        fill(first, "DCIM/a.jpg", 4)
        fill(second, "DCIM/a.jpg", 5)
        val r = DeepStorageInventory.scan(listOf(volume(first, "internal"), volume(first, "alias"),
            volume(first.resolve("DCIM"), "nested"), volume(second, "SD")))
        assertEquals(9L, r.root.bytes)
        assertEquals(2, r.root.count)
        assertEquals(2, r.scannedVolumes)
        assertEquals(2, r.skippedPaths)
        assertEquals(setOf("internal", "SD"), r.root.folders.keys)
    }

    @Test fun neverFollowsLinksAndDoesNotCallLinkOnlyFolderEmpty() {
        val root = temp.newFolder().toPath()
        val outside = temp.newFolder().toPath()
        fill(outside, "private.txt", 88)
        val links = Files.createDirectories(root.resolve("links"))
        val linked = runCatching { Files.createSymbolicLink(links.resolve("outside"), outside) }
        assumeTrue("Runtime cannot create symlinks (Windows policy)", linked.isSuccess)
        val r = DeepStorageInventory.scan(listOf(volume(root)))
        assertEquals(0, r.root.count)
        assertEquals(1, r.skippedPaths)
        assertTrue(r.emptyFolders.isEmpty())
    }

    @Test fun reportsUnavailableAndDoesNotMarkUnreadableRootEmpty() {
        val notDirectory = temp.newFile().toPath()
        val r = DeepStorageInventory.scan(listOf(volume(notDirectory)), unavailableVolumes = 2)
        assertEquals(1, r.errors)
        assertEquals(2, r.unavailableVolumes)
        assertEquals(0, r.scannedVolumes)
        assertTrue(r.emptyFolders.isEmpty())
    }

    @Test fun capsEnumerationAndCooperatesWithCancellation() {
        val root = temp.newFolder().toPath()
        fill(root, "one.zip", 7)
        fill(root, "two.zip", 8)
        val r = DeepStorageInventory.scan(listOf(volume(root)), maxEntries = 1)
        assertEquals(1, r.root.count)
        assertTrue(r.limited)
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            DeepStorageInventory.scan(listOf(volume(root))) {
                if (++calls == 3) error("cancelled")
            }
        }
        assertEquals(3, calls)
    }
}
