package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumBackupLaunchPolicyTest {
    private val p = AlbumBackupLaunchPolicy

    @Test fun longFullUsesUidtOnAndroid14PlusButTrialAndLegacyKeepForeground() {
        assertEquals(AlbumRunnerLane.UIDT, p.initialLane(34, false))
        assertEquals(AlbumRunnerLane.UIDT, p.initialLane(37, false))
        assertEquals(AlbumRunnerLane.FOREGROUND, p.initialLane(33, false))
        assertEquals(AlbumRunnerLane.FOREGROUND, p.initialLane(37, true))
    }

    @Test fun upgradeCannotStartStaleJobOrAnOlderTapAfterPauseAndResume() {
        assertFalse(p.acceptsJob(0x5750, "old", "old"))
        assertFalse(p.acceptsJob(0x5751, "old", "old"))
        assertFalse(p.acceptsJob(0x5752, "old", "old"))
        assertFalse(p.acceptsJob(p.LONG_JOB_ID, null, "tap2"))
        assertFalse(p.acceptsJob(p.LONG_JOB_ID, "tap1", null))
        assertFalse(p.acceptsJob(p.LONG_JOB_ID, "tap1", "tap2"))
        assertTrue(p.acceptsJob(p.LONG_JOB_ID, "tap2", "tap2"))
    }

    @Test fun exactlyOneOwnerExceptTheStopBeforeStartUpgradeOfTheSameBatch() {
        assertTrue(p.canClaim("full", AlbumRunnerLane.UIDT, null, null))
        assertTrue(p.canClaim("full", AlbumRunnerLane.UIDT, "full", AlbumRunnerLane.TEMPORARY))
        assertFalse(p.canClaim("full", AlbumRunnerLane.TEMPORARY, "full", AlbumRunnerLane.UIDT))
        assertFalse(p.canClaim("full", AlbumRunnerLane.UIDT, "trial", AlbumRunnerLane.FOREGROUND))
        assertFalse(p.canClaim("full", AlbumRunnerLane.UIDT, "other", AlbumRunnerLane.TEMPORARY))
        assertFalse(p.canClaim("full", AlbumRunnerLane.UIDT, "full", AlbumRunnerLane.UIDT))
    }

    @Test fun shortBridgeNeedsAVisibleTapValidWifiAndEnoughWaitingNotAnotherRunner() {
        fun can(time: Long = p.BRIDGE_DELAY_MS, wifi: AlbumWifiEvidence = AlbumWifiEvidence.READY,
                why: AlbumQueueReason = AlbumQueueReason.CONNECTIVITY, visible: Boolean = true,
                tried: Boolean = false, executing: Boolean = false) =
            p.bridgeAllowed(time, wifi, why, visible, tried, executing)
        assertFalse(can(time = p.BRIDGE_DELAY_MS - 1))
        assertFalse(can(visible = false))
        assertFalse(can(tried = true))
        assertFalse(can(executing = true))
        assertFalse(can(why = AlbumQueueReason.SYSTEM))
        assertFalse(can(why = AlbumQueueReason.EXECUTING))
        assertTrue(can(why = AlbumQueueReason.UNDEFINED))
        for (wifi in AlbumWifiEvidence.entries.filter { it != AlbumWifiEvidence.READY }) assertFalse(can(wifi = wifi))
        assertTrue(can())
        assertEquals(600_000L, p.BRIDGE_LIMIT_MS)
    }

    @Test fun waitingDoesNotClaimUploadAndDistinguishesMissingWifiFromSystemPause() {
        val missing = p.waitingText(AlbumWifiEvidence.MISSING, AlbumQueueReason.CONNECTIVITY, false)
        val other = p.waitingText(AlbumWifiEvidence.NOT_ON_LINK, AlbumQueueReason.UNDEFINED, false)
        val system = p.waitingText(AlbumWifiEvidence.READY, AlbumQueueReason.SYSTEM, false)
        assertTrue(missing.contains("移动数据"))
        assertTrue(other.contains("不在当前"))
        assertTrue(system.contains("尚未开始上传"))
        assertTrue(ingestState("blocked", "TEMP_BACKUP_LIMIT").contains("进度保留"))
    }
    @Test fun realTemporaryAndUidtThreadsSerializeBatchAcknowledgementsBeforeResuming() {
        val lock = AlbumCheckpointSerial()
        val temporaryEntered = java.util.concurrent.CountDownLatch(1)
        val incomingReady = java.util.concurrent.CountDownLatch(1)
        val mayCommit = java.util.concurrent.CountDownLatch(1)
        val uidtEntered = java.util.concurrent.CountDownLatch(1)
        val fault = java.util.concurrent.atomic.AtomicReference<Throwable?>()
        val checkpoint = java.util.concurrent.atomic.AtomicLong()
        val batch = "a".repeat(32)
        val payload = ByteArray(12) { it.toByte() }
        val photo = IngestMedia("b".repeat(32), "content://synthetic/test/1", "trial.jpg",
            "DCIM/Camera/trial.jpg", true, 0)
        val digest = IngestBytes.hash(java.io.ByteArrayInputStream(payload), 1024) {}
        val output = java.io.ByteArrayOutputStream()
        val requests = mutableListOf<Long>()
        var finalized = 0
        val receiver = object : IngestRemote {
            override fun item(batch: String, media: IngestMedia, hash: IngestHash): IngestReceipt =
                error("valid preflight must not negotiate every item again")
            override fun chunk(batch: String, id: String, offset: Long, data: ByteArray): IngestReceipt {
                assertEquals(output.size().toLong(), offset)
                requests.add(offset)
                output.write(data)
                return IngestReceipt("pending", output.size().toLong())
            }
            override fun complete(batch: String, id: String): IngestReceipt {
                assertArrayEquals(payload, output.toByteArray())
                finalized++
                return IngestReceipt("uploaded", output.size().toLong())
            }
        }
        fun transfer(start: Long, progress: (Long) -> Unit) =
            IngestPreflightTransfer.send(batch, photo, digest, 4, receiver, IngestReceipt("pending", start),
                { java.io.ByteArrayInputStream(payload) }, {}, progress = progress)
        val temporary = Thread {
            runCatching {
                lock.own {
                    try {
                        transfer(0) { acknowledged ->
                            if (acknowledged == 4L) {
                                temporaryEntered.countDown()
                                check(mayCommit.await(3, java.util.concurrent.TimeUnit.SECONDS))
                                checkpoint.set(acknowledged)
                                throw java.io.InterruptedIOException()
                            }
                        }
                        error("temporary transfer did not stop")
                    } catch (_: java.io.InterruptedIOException) { }
                }
            }.onFailure { fault.set(it) }
        }
        val uidt = Thread {
            runCatching {
                incomingReady.countDown()
                lock.own {
                    assertEquals(4L, checkpoint.get())
                    uidtEntered.countDown()
                    assertEquals("uploaded", transfer(checkpoint.get(), checkpoint::set).status)
                }
            }.onFailure { fault.set(it) }
        }
        temporary.start()
        assertTrue(temporaryEntered.await(3, java.util.concurrent.TimeUnit.SECONDS))
        uidt.start()
        assertTrue(incomingReady.await(3, java.util.concurrent.TimeUnit.SECONDS))
        assertFalse(uidtEntered.await(100, java.util.concurrent.TimeUnit.MILLISECONDS))
        mayCommit.countDown()
        temporary.join(3_000); uidt.join(3_000)
        assertNull(fault.get())
        assertEquals(0L, uidtEntered.count)
        assertEquals(listOf(0L, 4L, 8L), requests)
        assertEquals(1, finalized)
        assertEquals(12L, checkpoint.get())
    }

    @Test fun aLateForegroundStartOnlyAcknowledgesAndroidWithoutStealingTheOngoingNotice() {
        assertEquals(AlbumServiceStart.START, p.serviceStart(allowed = true, runningService = false))
        assertEquals(AlbumServiceStart.KEEP_EXISTING, p.serviceStart(allowed = false, runningService = true))
        assertEquals(AlbumServiceStart.ACK_AND_REMOVE, p.serviceStart(allowed = false, runningService = false))
    }

    @Test fun aPausedWaitingOwnerCanBeInterruptedWithoutRunningOrPoisoningNextContinue() {
        val serial = AlbumCheckpointSerial()
        val entered = java.util.concurrent.CountDownLatch(1)
        val aborted = java.util.concurrent.CountDownLatch(1)
        val ran = java.util.concurrent.atomic.AtomicBoolean()
        val waiting = Thread {
            entered.countDown()
            try { serial.own { ran.set(true) } }
            catch (_: InterruptedException) { aborted.countDown() }
        }
        serial.own {
            waiting.start()
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            waiting.interrupt()
            assertTrue(aborted.await(2, java.util.concurrent.TimeUnit.SECONDS))
        }
        waiting.join(2_000)
        assertFalse(ran.get())
        assertEquals("resumed", serial.own { "resumed" })
    }
}
