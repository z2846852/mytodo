package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumReceiverSampleTest {
    @Test fun freshRunnerRetainsDurableCountsWithoutClaimingCurrentConnection() {
        val text = AlbumReceiverSample().text(15_000, true, false, 42, 6)
        assertTrue(text.contains("尚未收到"))
        assertTrue(text.contains("42 个已收"))
        assertTrue(text.contains("6 个重复跳过"))
    }
    @Test fun zeroByteStagingOnlyShowsContactAndPositiveOrTerminalReceiptShowsProgress() {
        val staged = AlbumReceiverSample().contact(10, confirmedOffset = 0)
        assertTrue(staged.text(11, true, false, 0, 0).contains("等文件回执"))
        assertNull(staged.lastReplyMs)
        val chunk = staged.contact(20, confirmedOffset = 4)
        assertEquals(20L, chunk.lastReplyMs)
        assertEquals(20L, chunk.contact(21, confirmedOffset = 0).lastReplyMs)
        assertEquals(30L, staged.contact(30, terminal = true).lastReplyMs)
    }

    @Test fun staleReplyAndExplicitPauseCannotLookLikeActiveTransfer() {
        val sample = AlbumReceiverSample(2_000, "上传或续传文件")
        assertTrue(sample.text(12_000, true, false, 4, 1).contains("刚刚有回执"))
        assertTrue(sample.text(12_001, true, false, 4, 1).contains("暂无新回执"))
        assertFalse(sample.text(2_100, false, true, 4, 1).contains("刚刚有回执"))
        assertTrue(sample.text(2_100, false, true, 4, 1).contains("已暂停"))
    }
}
