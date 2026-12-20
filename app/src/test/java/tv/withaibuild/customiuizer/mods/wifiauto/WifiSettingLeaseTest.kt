package tv.withaibuild.customiuizer.mods.wifiauto

import org.junit.Assert.*
import org.junit.Test

class WifiSettingLeaseTest {
    @Test fun aRejectedSceneHandoffDoesNotEraseConfirmedOwnership() {
        val lease = WifiSettingLease(); lease.apply(2, 1) { it }
        lease.apply(4, 2) { null }
        assertTrue(lease.owned); assertEquals(1, lease.original); assertEquals(2, lease.last)
        lease.apply(null, 2) { it }; assertFalse(lease.tracked)
    }
    @Test fun unsuccessfulRestoreReadbackKeepsOneAnchorUntilConfirmed() {
        val lease = WifiSettingLease()
        lease.apply(2, 1) { it }
        lease.apply(null, 2) { 2 }
        lease.finishSession()
        assertTrue(lease.owned); assertEquals(1, lease.original); assertEquals(2, lease.last)
        lease.apply(null, 2) { it }; lease.finishSession()
        assertFalse(lease.tracked); assertFalse(lease.owned)
    }
    @Test fun unknownReadsNeverImpersonateManualInputOrAuthorizeWrites() {
        val lease = WifiSettingLease(); lease.apply(2, 1) { it }
        lease.observe(null)
        assertFalse(lease.overridden)
        lease.apply(null, null) { error("unknown state must not write") }
        assertTrue(lease.owned)
    }
    @Test fun manualOverwriteCancelsPendingRecoveryAndCannotBeReclaimedInTheSameScene() {
        val lease = WifiSettingLease(); lease.apply(2, 1) { it }
        lease.apply(null, 2) { null }
        lease.apply(4, 3) { error("manual input wins") }
        assertTrue(lease.overridden); assertFalse(lease.tracked)
        lease.end(); assertFalse(lease.overridden)
    }
}
