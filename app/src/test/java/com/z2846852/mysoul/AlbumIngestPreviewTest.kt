package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumIngestPreviewTest {
    @Test fun currentItemUsesRelativeFolderAndKeepsTrialSeparate() {
        val movie = IngestPreviewItem("content://media/synthetic/1", "sample.mp4",
            "Movies/Synthetic/sample.mp4", false, false)
        assertEquals("Movies/Synthetic", movie.folder)
        assertFalse(movie.image)
        assertEquals(AlbumProcessingText("文件夹 · Movies/Synthetic", "sample.mp4"),
            AlbumProcessingText.from(movie, true, true))
        val trial = IngestPreviewItem("content://media/synthetic/2", "sample.png",
            "手动试传/sample.png", true, true)
        assertEquals("手动试传", trial.folder)
        assertTrue(trial.trial)
        assertEquals("相册根目录",
            IngestPreviewItem("content://media/synthetic/3", "sample.png", "sample.png", true, false).folder)
    }

    @Test fun activeRunnerKeepsTextRegionBetweenFiles() {
        val empty = AlbumProcessingText.from(null, true, false)
        assertNotNull(empty)
        assertEquals("正在处理待传队列", empty?.file)
        assertEquals(empty, AlbumProcessingText.from(null, true, true))
    }

    @Test fun inactiveOrUnauthorizedNeverShowsCurrentFileName() {
        val item = IngestPreviewItem("content://media/synthetic/1", "sample.png",
            "Pictures/Synthetic/sample.png", true, false)
        assertNull(AlbumProcessingText.from(item, false, true))
        assertNull(AlbumProcessingText.from(null, false, false))
        assertEquals(AlbumProcessingText.from(null, true, false),
            AlbumProcessingText.from(item, true, false))
    }
}
