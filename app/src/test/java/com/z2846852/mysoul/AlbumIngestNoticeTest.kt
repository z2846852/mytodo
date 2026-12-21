package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class AlbumIngestNoticeTest {
    @Test fun scanningCountsDiscoveriesButNeverShowsInventedDenominator() {
        val n = IngestNotice(photos = IngestNoticeCounts(137), videos = IngestNoticeCounts(6), state = "scanning")
        val text = n.content(Locale.US)
        assertTrue(n.ongoing)
        assertEquals("本轮已发现 137 张照片 · 6 段视频", text.collapsed)
        assertTrue(text.expanded.contains("扫描完才确定本轮总数"))
        assertFalse(text.expanded.contains("/"))
        assertFalse(text.expanded.contains("已同步"))
    }

    @Test fun normalUploadSeparatesMediaAndConfirmedDuplicatesFromCopiesAndFailures() {
        val n = IngestNotice(true, IngestNoticeCounts(49132, 1419, 1939, 17),
            IngestNoticeCounts(73, 9, 1, 2), "running")
        val text = n.content(Locale.US)
        assertEquals(49205, n.total)
        assertEquals(3368, n.synced)
        assertEquals("照片 3,358/49,132 已同步", text.title)
        assertEquals("新复制 1,419 · 重复已核对 1,939", text.collapsed)
        assertTrue(text.expanded.contains("本轮视频 10/73 已同步"))
        assertTrue(text.expanded.contains("17 张照片 · 2 段视频"))
    }

    @Test fun videoOnlyBatchNeverCountsVideoAsPhotos() {
        val n = IngestNotice(true, videos = IngestNoticeCounts(41, 1, 2), state = "running")
        assertEquals("视频 3/41 已同步", n.content(Locale.US).title)
        assertTrue(n.content(Locale.US).expanded.contains("本轮照片 0/0 已同步"))
    }

    @Test fun pausedAndDoneAreDismissibleButRetryStillShowsOngoingCount() {
        val n = IngestNotice(true, IngestNoticeCounts(3, 1, 1), state = "waiting", reason = "WIFI_REQUIRED")
        assertTrue(n.ongoing)
        assertEquals("照片 2/3 已同步", n.content(Locale.US).title)
        assertTrue(n.content(Locale.US).expanded.contains("Wi-Fi"))
        assertFalse(n.copy(state = "paused", reason = "").ongoing)
        assertTrue(n.copy(state = "paused", reason = "").content(Locale.US).collapsed.startsWith("已暂停"))
        assertFalse(n.copy(state = "finished", reason = "").ongoing)
    }

    @Test fun storageStatIsNotSilentlyCountedAsSuccessful() {
        val n = IngestNotice(true, IngestNoticeCounts(47, 9, 13, 25), state = "finished")
        assertEquals("照片 22/47 已同步", n.content(Locale.US).title)
        assertTrue(n.content(Locale.US).expanded.contains("25 张照片"))
    }
}
