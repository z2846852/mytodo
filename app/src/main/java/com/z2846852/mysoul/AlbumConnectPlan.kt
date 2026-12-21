package com.z2846852.mysoul

/** An explicit QR/manual address is intentional: never substitute a different PC in that attempt. */
internal object AlbumConnectPlan {
    fun <T> open(explicit: AlbumAddress?, remembered: AlbumAddress?, diagnose: Boolean,
                 onAddressChanged: (Exception) -> Unit = {}, find: (AlbumAddress?, Boolean) -> T): T {
        if (diagnose || explicit != null) return find(explicit ?: remembered, diagnose)
        if (remembered == null) return find(null, false)
        return try {
            find(remembered, false)
        } catch (failure: Exception) {
            if (failure is InterruptedException || Thread.currentThread().isInterrupted) throw failure
            onAddressChanged(failure)
            // Only verified discovery can replace a stale shortcut; preserve the useful original error if none is found.
            try { find(null, false) } catch (_: AlbumNotFound) { throw failure }
        }
    }

    fun allowsPinnedVpnDefault(vpn: Boolean, wifi: Boolean, cellular: Boolean) =
        vpn && wifi && !cellular

    /** Non-Wi-Fi default retry is allowed only for a saved, pinned PC on the current Wi-Fi-backed VPN. */
    fun defaultRouteRetry(error: Throwable, strictWifi: Boolean, advertised: String?, saved: String?,
                          samePhysicalDefault: Boolean, pinnedVpnRoute: Boolean = false): Boolean {
        if (!AlbumDiagnostics.bindingDenied(error)) return false
        if (advertised != null && (!samePhysicalDefault || (saved != null && advertised != saved))) return false
        return !strictWifi || (saved != null && (samePhysicalDefault || (advertised == null && pinnedVpnRoute)))
    }
}
