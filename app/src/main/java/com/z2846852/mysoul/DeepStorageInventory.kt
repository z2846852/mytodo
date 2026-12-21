package com.z2846852.mysoul

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.ArrayDeque

/** Metadata traversal of caller-supplied shared roots only. Never opens file content. */
internal object DeepStorageInventory {
    data class Volume(val label: String, val path: Path)
    private data class Pending(val path: Path, val root: Path, val folder: StorageInventory.Folder, val depth: Int)

    fun scan(
        volumes: List<Volume>,
        unavailableVolumes: Int = 0,
        maxEntries: Int = 200_000,
        checkActive: () -> Unit = {}
    ): StorageInventory {
        require(maxEntries > 0)
        val result = StorageInventory("shared_storage", "共享存储")
        result.unavailableVolumes = unavailableVolumes
        val queue = ArrayDeque<Pending>()
        val roots = mutableListOf<Path>()
        for ((label, source) in volumes) {
            checkActive()
            try {
                val mapped = source.toAbsolutePath().normalize()
                // Reject root aliases as well as symlink descendants; root must be platform canonical.
                val root = mapped.toRealPath()
                if (mapped != root || Files.isSymbolicLink(mapped)) {
                    result.skippedPaths++
                    continue
                }
                if (!Files.isDirectory(root, NOFOLLOW_LINKS)) {
                    result.errors++
                    continue
                }
                if (roots.any { root.startsWith(it) || it.startsWith(root) }) {
                    result.skippedPaths++
                    continue
                }
                roots.add(root)
                queue.add(Pending(root, root, result.child(result.root, label), 0))
            } catch (_: IOException) {
                result.errors++
            } catch (_: SecurityException) {
                result.errors++
            }
        }
        result.scannedVolumes = roots.size
        var entries = 0
        while (queue.isNotEmpty()) {
            checkActive()
            val node = queue.removeFirst()
            try {
                if (node.path.toRealPath() != node.path || !Files.isDirectory(node.path, NOFOLLOW_LINKS)) {
                    result.skippedPaths++
                    continue
                }
                Files.newDirectoryStream(node.path).use { children ->
                    var hasEntries = false
                    for (child in children) {
                        checkActive()
                        hasEntries = true
                        if (++entries > maxEntries) {
                            result.limited = true
                            return result
                        }
                        val name = child.fileName.toString()
                        if (isRestricted(node.root.relativize(child)) || Files.isSymbolicLink(child) ||
                            roots.any { it != node.root && child == it }) {
                            result.skippedPaths++
                            continue
                        }
                        try {
                            val attrs = Files.readAttributes(child, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                            if (attrs.isDirectory) {
                                if (node.depth >= 64) { result.limited = true; continue }
                                queue.add(Pending(child, node.root, result.child(node.folder, name), node.depth + 1))
                            } else if (attrs.isRegularFile) {
                                result.add(node.folder, name, attrs.size(), null)
                            } else result.skippedPaths++
                        } catch (_: IOException) {
                            result.errors++
                        } catch (_: SecurityException) {
                            result.errors++
                        }
                    }
                    if (!hasEntries) result.emptyFolders.add(node.folder)
                }
            } catch (_: IOException) {
                result.errors++
            } catch (_: java.nio.file.DirectoryIteratorException) {
                result.errors++
            } catch (_: SecurityException) {
                result.errors++
            }
        }
        return result
    }

    private fun isRestricted(relative: Path): Boolean = relative.nameCount >= 2 &&
        relative.getName(0).toString().equals("Android", ignoreCase = true) &&
        (relative.getName(1).toString().equals("data", ignoreCase = true) ||
            relative.getName(1).toString().equals("obb", ignoreCase = true))
}
