package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumFolderTest {
    private val a = "1".repeat(32)
    private val b = "2".repeat(32)
    private val body = """{"folders":[{"id":"$a","name":"相册","default":true},{"id":"$b","name":"相册","default":false}]}"""
    @Test fun resolveByIdNeverByNameOrPosition() {
        val rows = AlbumFolder.parse(body)
        assertEquals("/v1", AlbumFolder.resolve(rows, null)?.prefix)
        assertEquals("/v1/folders/$b", AlbumFolder.resolve(rows, b)?.prefix)
        assertNull(AlbumFolder.resolve(rows.take(1), b))
        assertNull(AlbumFolder.resolve(emptyList(), b))
    }

    @Test fun badRowsNeverDowngradeToLegacy() {
        listOf(body.replace(b, a), body.replace("false", "true"), body.replace("true", "false"),
            body.replace(b, "../"), body.replace("相册", "D:/album"), """{"folders":[]}""",
            body.replace("true", "\"true\"")).forEach {
            assertTrue(runCatching { AlbumFolder.parse(it) }.isFailure)
        }
    }
}
