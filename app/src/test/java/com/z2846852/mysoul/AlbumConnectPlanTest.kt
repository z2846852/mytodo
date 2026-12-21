package com.z2846852.mysoul

import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class AlbumConnectPlanTest {
    private fun address(last: Int) =
        AlbumAddress(InetAddress.getByAddress(byteArrayOf(10, 81, 17, last.toByte())) as Inet4Address, 44321)
    private val old = address(2)
    private val selected = address(3)

    @Test fun oneClickTriesRememberedAddressFirstAndDoesNotScanWhenItWorks() {
        val attempts = mutableListOf<AlbumAddress?>()
        assertEquals(old, AlbumConnectPlan.open(null, old, false) { target, diagnose ->
            assertFalse(diagnose); attempts.add(target); target
        })
        assertEquals(listOf(old), attempts)
    }

    @Test fun oneClickFallsBackToDiscoveryIfRememberedAddressChangesButReportsFirstFailureIfNoPC() {
        val failure = ConnectException("ECONNREFUSED")
        val attempts = mutableListOf<AlbumAddress?>()
        assertEquals(selected, AlbumConnectPlan.open(null, old, false) { target, _ ->
            attempts.add(target); if (target == old) throw failure else selected
        })
        assertEquals(listOf(old, null), attempts)
        assertSame(failure, assertThrows(ConnectException::class.java) {
            AlbumConnectPlan.open(null, old, false) { target, _ ->
                if (target == old) throw failure else throw AlbumNotFound()
            }
        })
    }

    @Test fun failedExplicitQrIsNeverReplacedByAnotherPc() {
        val attempts = mutableListOf<AlbumAddress?>()
        assertThrows(AlbumOffLink::class.java) {
            AlbumConnectPlan.open(selected, old, false) { target, _ ->
                attempts.add(target); throw AlbumOffLink()
            }
        }
        assertEquals(listOf(selected), attempts)
    }

    @Test fun diagnosticsUseSelectedThenRememberedWithoutSilentRetry() {
        val attempts = mutableListOf<Pair<AlbumAddress?,Boolean>>()
        AlbumConnectPlan.open(null, old, true) { target, diagnose ->
            attempts.add(target to diagnose)
        }
        AlbumConnectPlan.open(selected, old, true) { target, diagnose ->
            attempts.add(target to diagnose)
        }
        assertEquals(listOf(old to true, selected to true), attempts)
    }

    @Test fun userInterruptDoesNotContinueDiscovery() {
        var attempts = 0
        assertThrows(InterruptedException::class.java) {
            AlbumConnectPlan.open(null, old, false) { _, _ -> attempts++; throw InterruptedException() }
        }
        assertEquals(1, attempts)
    }

    @Test fun ingestFallbackRequiresSamePhysicalWifiAndPinnedPc() {
        val denied = ConnectException("EACCES")
        assertTrue(AlbumConnectPlan.defaultRouteRetry(denied, true, null, "paired", true))
        assertTrue(AlbumConnectPlan.defaultRouteRetry(denied, true, "paired", "paired", true))
        assertFalse(AlbumConnectPlan.defaultRouteRetry(denied, true, null, "paired", false))
        assertFalse(AlbumConnectPlan.defaultRouteRetry(denied, true, null, null, true))
        assertFalse(AlbumConnectPlan.defaultRouteRetry(denied, true, "other", "paired", true))
        assertFalse(AlbumConnectPlan.defaultRouteRetry(ConnectException("ECONNREFUSED"), true, null, "paired", true))
        assertFalse(AlbumConnectPlan.defaultRouteRetry(AlbumPinError(), false, null, "paired", true))
    }

    @Test fun provisionalDiscoveredEndpointCanUseSameWifiButNotVpnRouteOrOverrideOldPair() {
        val denied = ConnectException("EACCES")
        assertTrue(AlbumConnectPlan.defaultRouteRetry(denied, false, "advertised", null, true))
        assertFalse(AlbumConnectPlan.defaultRouteRetry(denied, false, "advertised", null, false))
        assertFalse(AlbumConnectPlan.defaultRouteRetry(denied, false, "advertised", "paired", true))
        // Preserve the already validated explicit-address system-route fallback for browsing only.
        assertTrue(AlbumConnectPlan.defaultRouteRetry(denied, false, null, null, false))
    }

    @Test fun backupVpnFallbackRequiresPinnedRememberedPeerAndWifiOnlyBearer() {
        val denied = ConnectException("EACCES")
        fun retry(vpn: Boolean = true, wifi: Boolean = true, cellular: Boolean = false,
                  saved: String? = "paired", advertised: String? = null, failure: Throwable = denied) =
            AlbumConnectPlan.defaultRouteRetry(failure, true, advertised, saved, false,
                pinnedVpnRoute = AlbumConnectPlan.allowsPinnedVpnDefault(vpn, wifi, cellular))
        assertTrue(retry())
        assertFalse(retry(vpn = false))
        assertFalse(retry(wifi = false))
        assertFalse(retry(wifi = false, cellular = true))
        assertFalse(retry(cellular = true))
        assertFalse(retry(saved = null))
        assertFalse(retry(advertised = "paired"))
        assertFalse(retry(failure = AlbumPinError()))
    }

    @Test fun trialOnlyAcceptsLimitedDistinctSelectionsAndNeverSupersedesUnfinishedWork() {
        assertTrue(AlbumTrial.acceptsSelection(listOf("one")))
        assertTrue(AlbumTrial.acceptsSelection((1..5).toList()))
        assertFalse(AlbumTrial.acceptsSelection((1..6).toList()))
        assertFalse(AlbumTrial.acceptsSelection(emptyList<String>()))
        assertFalse(AlbumTrial.acceptsSelection(listOf("one", "one")))
        assertFalse(AlbumTrial.acceptsSelection(listOf("one", null)))
        assertTrue(AlbumTrial.mayStart(null))
        assertTrue(AlbumTrial.mayStart("finished"))
        for (state in listOf("queued","scanning","paused","waiting","blocked","running","future")) {
            assertFalse(state, AlbumTrial.mayStart(state))
        }
    }

    @Test fun trialRecordContainsOnlyChosenPhotoAndPortableLocalReportName() {
        val uri = "content://test.synthetic/1"
        val row = AlbumTrial.item(uri, "", "image/png", 0)
        assertEquals(uri, row.uri)
        assertEquals("trial-1.png", row.name)
        assertEquals("手动试传/trial-1.png", row.source)
        assertTrue(row.image)
        assertThrows(IllegalArgumentException::class.java) { AlbumTrial.item(uri, "", "video/mp4", 0) }
        assertThrows(IllegalArgumentException::class.java) { AlbumTrial.item("file:///local.png", "", "image/png", 0) }
    }
    @Test fun realAlbumPathIsKeptSeparateFromPickerTrialPath() {
        assertEquals("DCIM/Camera/Trip/fixture.png",
            IngestBytes.source("DCIM/Camera/Trip/", "fixture.png"))
        assertEquals("手动试传/fixture.png",
            AlbumTrial.item("content://test.synthetic/5", "fixture.png", "image/png", 0).source)
    }

}
