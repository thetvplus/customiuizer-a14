package tv.withaibuild.customiuizer.mods.wifiauto

import org.junit.Assert.*
import org.junit.Test
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchCoordinator
import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchPolicy.*
import tv.withaibuild.customiuizer.mods.wifiauto.WifiAutomationCoordinator.Property
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings.Target
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Rule

class WifiAutomationCoordinatorTest {
    private class Backend : WifiAutomationCoordinator.Backend, VpnAutoSwitchCoordinator.Backend {
        val values = mutableMapOf<Property, Int?>(Property.DND to 1, Property.RINGER to 2, Property.ROTATION to 0)
        val reads = mutableListOf<Property>()
        val writes = mutableListOf<Pair<Property, Int>>()
        var state = Snapshot(true)
        var starts = 0; var stops = 0; var vpnReads = 0; var vpnInterfaces = 0
        var busy = false; var fail = false; var nativeDndRinger = false
        var duringWrite: ((Property) -> Unit)? = null
        var afterStart: (() -> Unit)? = null
        var target = Target("system", "profile")
        override fun read(property: Property): Int? { reads.add(property); return values[property] }
        override fun write(property: Property, value: Int): Int? {
            writes.add(property to value)
            if (fail || values[property] == null) return null
            values[property] = value
            if (nativeDndRinger && property == Property.DND) values[Property.RINGER] = if (value == 1) 2 else 0
            duringWrite?.invoke(property)
            return values[property]
        }
        override fun vpn(): VpnAutoSwitchCoordinator.Backend { vpnInterfaces++; return this }
        override fun vpnBusy() = busy
        override fun vpnTarget() = target
        override fun snapshot(): Snapshot { vpnReads++; return state }
        override fun start(target: Target): Snapshot {
            starts++
            state = Snapshot(true, session = Session(target, Any()))
            return state.also { afterStart?.invoke() }
        }
        override fun stop(expected: Session): Boolean {
            stops++
            if (!expected.same(state.session)) return false
            state = Snapshot(true); return true
        }
    }
    private val home = Rule("home", "Home", "home", dnd = 2)

    @Test fun manualRotationDuringAnAudioWriteIsRevalidatedBeforeRestore() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home.copy(rotation = 1), true)
        b.duringWrite = { if (it == Property.DND) b.values[Property.ROTATION] = 0 }
        c.network(home.copy(id = "office", dnd = 4, rotation = 1), true)
        assertEquals(0, b.values[Property.ROTATION])
        assertEquals(1, b.writes.count { it.first == Property.ROTATION })
    }
    @Test fun manualHistoryDuringUnknownIdentityRemainsVetoedAfterIdentityReturns() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true); c.network(null, false)
        b.values[Property.DND] = 1; c.statesChanged(false)
        b.values[Property.DND] = 2; c.statesChanged(false)
        c.network(home.copy(dnd = 4), true); c.network(null, true)
        assertEquals(listOf(Property.DND to 2), b.writes)
    }
    @Test fun preexistingAppVpnAndAlwaysOnAreNotChangedByUnsupportedCommands() {
        for (action in 0..1) {
            val b = Backend().apply { target = Target("app", "client"); state = Snapshot(true, session = Session(target, Any())) }
            val c = WifiAutomationCoordinator(b)
            c.network(home.copy(vpn = action), true); c.network(null, true)
            assertEquals(0, b.starts); assertEquals(0, b.stops)
        }
        val b = Backend().apply { state = Snapshot(true, protected = true) }
        WifiAutomationCoordinator(b).network(home.copy(vpn = 1), true)
        assertEquals(0, b.starts)
    }

    @Test fun homeEntersAndLeavesRestoringOnlyWhatWasChanged() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true)
        assertEquals(listOf(Property.DND to 2), b.writes)
        c.network(null, true)
        assertEquals(listOf(Property.DND to 2, Property.DND to 1), b.writes)
        assertEquals(0, b.vpnInterfaces)
        assertFalse(b.reads.contains(Property.ROTATION))
    }
    @Test fun scenesHandoffDirectlyWithoutRestoringBetweenTargets() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true)
        c.network(home.copy(id = "office", dnd = 4), true)
        c.network(null, true)
        assertEquals(listOf(2, 4, 1), b.writes.map { it.second })
    }
    @Test fun identicalTargetsRoamingAndDuplicateCallbacksDoNotWriteAgain() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true)
        val count = b.reads.size
        repeat(1000) { c.network(home, true) }
        assertEquals(count, b.reads.size)
        c.network(home.copy(id = "office"), true)
        assertEquals(1, b.writes.size)
    }
    @Test fun manualDndOffIsNeverTurnedBackOnOnExitOrHandoff() {
        val b = Backend().apply { values[Property.DND] = 4 }; val c = WifiAutomationCoordinator(b)
        c.network(home, true)
        b.values[Property.DND] = 1
        c.sync()
        c.network(home.copy(id = "office", dnd = 3), true)
        c.network(null, true)
        assertEquals(listOf(Property.DND to 2), b.writes)
        assertEquals(1, b.values[Property.DND])
    }

    @Test fun manualOverrideStopsReadsUntilAllMatchingNetworksAreLeft() {
        val b = Backend()
        val c = WifiAutomationCoordinator(b)
        c.network(home, true)
        b.values[Property.DND] = 1
        c.statesChanged(true)
        b.reads.clear()
        repeat(10) { c.statesChanged(true) }
        c.network(home.copy(id = "office", dnd = 4, rotation = 1), true)
        c.network(null, true)
        assertFalse(Property.DND in b.reads)
        assertEquals(listOf(2, 1, 0), b.writes.map { it.second })
        c.network(home, true)
        assertEquals(2, b.values[Property.DND])
    }

    @Test fun propertyNotificationsCannotStartVpnOrRecheckAnUnrelatedNetwork() {
        val b = Backend().apply { state = Snapshot(false) }
        val c = WifiAutomationCoordinator(b)
        c.network(home.copy(dnd = -1, rotation = 1, vpn = 1), true)
        assertFalse(c.watchesAudio)
        assertTrue(c.watchesRotation)
        val reads = b.vpnReads
        b.state = Snapshot(true)
        b.values[Property.ROTATION] = 0
        c.statesChanged(true, propertiesOnly = true)
        assertFalse(c.watchesRotation)
        assertEquals(reads, b.vpnReads)
        assertEquals(0, b.starts)
        c.statesChanged(true)
        assertEquals(1, b.starts)
        c.network(null, true)
        assertFalse(c.watchesAudio || c.watchesRotation)
    }
    @Test fun alreadyMatchingStateIsObservedButNeverClaimedForRestore() {
        val b = Backend().apply { values[Property.DND] = 2 }; val c = WifiAutomationCoordinator(b)
        c.network(home, true)
        b.values[Property.DND] = 1
        c.sync(); c.network(null, true)
        assertTrue(b.writes.isEmpty())
    }
    @Test fun newSceneNotManagingAPropertyRestoresItsOriginalState() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home.copy(rotation = 1), true)
        c.network(home.copy(id = "office", rotation = -1), true)
        assertEquals(0, b.values[Property.ROTATION])
        assertEquals(2, b.values[Property.DND])
    }
    @Test fun unknownIdentityDoesNotApplyOrRestoreButConfirmedDisconnectDoes() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true)
        c.network(null, false); c.sync()
        assertEquals(1, b.writes.size)
        c.network(null, true)
        assertEquals(2, b.writes.size)
    }
    @Test fun permissionRevocationOrFailedWriteNeverCreatesAnUnprovenLease() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true)
        b.values[Property.DND] = null
        c.sync(); c.network(null, true)
        assertEquals(1, b.writes.size)
        val broken = Backend().apply { fail = true }; val other = WifiAutomationCoordinator(broken)
        other.network(home, true); repeat(50) { other.sync() }; other.network(null, true)
        assertEquals(1, broken.writes.size)
    }

    @Test fun permissionRefreshOnTheSameNetworkPreservesOtherManualOverrides() {
        val b = Backend().apply { values[Property.DND] = null }
        val c = WifiAutomationCoordinator(b)
        val rule = home.copy(rotation = 1)
        c.network(rule, true)
        b.values[Property.ROTATION] = 0
        b.values[Property.DND] = 1
        c.network(null, false)
        c.statesChanged(false)
        c.network(rule, true)
        assertEquals(listOf(Property.ROTATION to 1, Property.DND to 2), b.writes)
    }
    @Test fun rebootStartsFreshAndNeverUsesThePreviousProcessSnapshot() {
        val b = Backend(); WifiAutomationCoordinator(b).network(home, true)
        val rebuilt = WifiAutomationCoordinator(b)
        rebuilt.network(home, true); rebuilt.network(null, true)
        assertEquals(2, b.values[Property.DND]) // No stale pre-reboot origin may be invented.
        assertEquals(1, b.writes.size)
    }
    @Test fun disabledCloseRestoresOnceAndLateCallsDoNotReapply() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home.copy(rotation = 1), true); c.close(true); c.sync()
        assertEquals(1, b.values[Property.DND]); assertEquals(0, b.values[Property.ROTATION])
        assertEquals(4, b.writes.size)
    }
    @Test fun nativeDndRingerEchoDoesNotBecomeAFalseManualOverride() {
        val b = Backend().apply { nativeDndRinger = true }; val c = WifiAutomationCoordinator(b)
        c.network(home.copy(ringer = 0), true)
        c.network(home.copy(id = "office", dnd = 1, ringer = 2), true)
        c.network(null, true)
        assertEquals(2, b.values[Property.RINGER]); assertEquals(1, b.values[Property.DND])
    }
    @Test fun unavailableFirstVpnReadWaitsForARealStateChangeBeforeConnecting() {
        val b = Backend().apply { state = Snapshot(false) }
        val c = WifiAutomationCoordinator(b)
        val scene = home.copy(vpn = 1)
        c.network(scene, true)
        b.state = Snapshot(true)
        c.network(scene, true)
        c.statesChanged(false)
        assertEquals(0, b.starts)
        c.statesChanged(true)
        assertEquals(1, b.starts)
        c.network(null, true)
        assertEquals(1, b.stops)
    }
    @Test fun unavailableReadNeverDefersAStopAgainstALaterManualSession() {
        val b = Backend().apply { state = Snapshot(false) }
        val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 0), true)
        val manual = Session(b.target, Any())
        b.state = Snapshot(true, session = manual)
        c.statesChanged(true)
        c.network(null, true)
        assertSame(manual, b.state.session)
        assertEquals(0, b.stops)
    }
    @Test fun vpnLossOnTheSameWifiRechecksOnlyVpnAfterSettling() {
        val b = Backend()
        val c = WifiAutomationCoordinator(b)
        val scene = home.copy(vpn = 1)
        val tracker = WifiNetworkTracker()
        tracker.initialReadComplete()
        c.network(scene, true)
        c.network(scene, true, tracker.vpn("vpn"))
        val reads = b.reads.size
        val vpnReads = b.vpnReads
        c.network(scene, true, tracker.vpn("vpn"))
        assertEquals(vpnReads, b.vpnReads)
        b.state = Snapshot(true)
        c.network(scene, true, tracker.lost("vpn"))
        assertEquals(vpnReads + 1, b.vpnReads)
        assertEquals(reads, b.reads.size)
        c.network(scene, true, vpnChanged = true)
        c.network(null, true)
        assertEquals(vpnReads + 1, b.vpnReads)
        assertEquals(1, b.starts)
        assertEquals(0, b.stops)
    }
    @Test fun vpnOnlyEventCannotTurnAnUnknownFirstReadIntoAnAutomaticReconnect() {
        val b = Backend().apply { state = Snapshot(false) }
        val c = WifiAutomationCoordinator(b)
        val scene = home.copy(vpn = 1)
        c.network(scene, true)
        b.state = Snapshot(true)
        c.network(scene, true, vpnChanged = true)
        c.statesChanged(true)
        assertEquals(0, b.starts)
    }
    @Test fun manualVpnDisconnectEndsReadsAndCommandsUntilTheSceneEnds() {
        val b = Backend()
        val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 1), true)
        b.state = Snapshot(true)
        c.statesChanged(true)
        val reads = b.vpnReads
        val interfaces = b.vpnInterfaces
        c.statesChanged(true)
        c.network(null, true)
        assertEquals(reads, b.vpnReads)
        assertEquals(interfaces, b.vpnInterfaces)
        assertEquals(1, b.starts)
        assertEquals(0, b.stops)
        c.network(home.copy(vpn = 1), true)
        assertEquals(2, b.starts)
    }
    @Test fun applicationPriorityDoesNotResolveWifiVpnBackend() {
        val b = Backend().apply { busy = true }
        val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 1), true)
        b.busy = false
        c.statesChanged(true)
        c.network(null, true)
        assertEquals(0, b.vpnInterfaces)
        assertEquals(0, b.starts)
        assertEquals(0, b.stops)
    }
    @Test fun failedPreexistingRunnerIsNotStoppedAndReconnectedOnWifiExit() {
        val b = Backend().apply { state = Snapshot(true, session = Session(target, Any()), connection = Connection.FAILED) }
        val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 0), true)
        c.network(null, true)
        assertEquals(0, b.stops)
        assertEquals(0, b.starts)
    }
    @Test fun previousFailureWithNoSessionDoesNotBlockANewWifiTrigger() {
        val b = Backend().apply { state = Snapshot(true, connection = Connection.FAILED) }
        val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 1), true)
        assertEquals(1, b.starts)
        c.network(null, true)
        assertEquals(1, b.stops)
    }
    @Test fun vpnAlreadyOnIsNotStartedOrStoppedWhenLeaving() {
        val b = Backend().apply { state = Snapshot(true, session = Session(target, Any())) }; val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 1), true); c.sync(); c.network(null, true)
        assertEquals(0, b.starts); assertEquals(0, b.stops)
    }
    @Test fun vpnOwnedStartDirectlyHandsOffToOffAndRestoresOriginalOff() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 1), true)
        c.network(home.copy(id = "office", vpn = 0), true)
        c.network(null, true)
        assertEquals(1, b.starts); assertEquals(1, b.stops)
    }

    @Test fun changingVpnTargetCannotOrphanTheWifiConnectionOnDisable() {
        for (replacement in listOf(Target("system", "other"), Target("app", "client"), Target("system", ""))) {
            val b = Backend()
            val c = WifiAutomationCoordinator(b)
            c.network(home.copy(vpn = 1), true)
            b.target = replacement
            c.statesChanged(true)
            c.statesChanged(true)
            c.close(true)
            assertNull(b.state.session)
            assertEquals(1, b.starts)
            assertEquals(1, b.stops)
        }
    }

    @Test fun targetEditAndDisableRespectAManualReconnectToTheSameProfile() {
        val b = Backend()
        val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 1), true)
        val manual = Session(b.target, Any())
        b.state = Snapshot(true, session = manual)
        b.target = Target("system", "other")
        c.statesChanged(true)
        c.close(true)
        assertSame(manual, b.state.session)
        assertEquals(0, b.stops)
    }

    @Test fun reconnectImmediatelyAfterSystemStartCannotBeClaimedOnTheNextRead() {
        val b = Backend()
        val manual = Session(b.target, Any())
        b.afterStart = { b.state = Snapshot(true, session = manual) }
        val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 1), true)
        c.close(true)
        assertSame(manual, b.state.session)
        assertEquals(0, b.stops)
    }

    @Test fun failedWifiRunnerIsReleasedOnceWithoutReconnectingOnSettingChanges() {
        val b = Backend()
        val c = WifiAutomationCoordinator(b)
        val scene = home.copy(vpn = 1)
        c.network(scene, true)
        b.state = b.state.copy(connection = Connection.FAILED)
        c.network(scene, true, vpnChanged = true)
        c.statesChanged(true)
        assertNull(b.state.session)
        repeat(3) { c.statesChanged(true) }
        c.network(null, true)
        assertEquals(1, b.starts)
        assertEquals(1, b.stops)
        c.network(scene, true)
        assertEquals(2, b.starts)
    }
    @Test fun vpnOffRestoresOnlyItsVerifiedOriginalSystemProfile() {
        val b = Backend().apply { state = Snapshot(true, session = Session(target, Any())) }; val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 0), true); c.network(null, true)
        assertEquals(1, b.starts); assertEquals(1, b.stops)
    }

    @Test fun leavingAReplacementProfileRestoresTheOneTurnedOffOnEntry() {
        val b = Backend()
        val original = b.target
        b.state = Snapshot(true, session = Session(original, Any()))
        val c = WifiAutomationCoordinator(b)
        c.network(home.copy(vpn = 0), true)
        b.target = Target("system", "other")
        c.network(home.copy(id = "office", vpn = 1), true)
        assertEquals(b.target, b.state.session?.target)
        c.close(true)
        assertEquals(original, b.state.session?.target)
        assertEquals(2, b.stops)
        assertEquals(2, b.starts)
    }
    @Test fun manualReplacementProtectedVpnAndApplicationAutomationAreUntouched() {
        for (mode in 0..2) {
            val b = Backend(); val c = WifiAutomationCoordinator(b)
            c.network(home.copy(vpn = 1), true)
            when (mode) {
                0 -> b.state = Snapshot(true, session = Session(Target("app", "other"), Any()))
                1 -> b.state = b.state.copy(protected = true)
                2 -> b.busy = true
            }
            c.sync(); c.network(null, true)
            assertEquals(0, b.stops)
            assertEquals(1, b.starts)
        }
    }
    @Test fun userSwitchAbandonsWithoutWritingAnotherUsersState() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true); c.close(false)
        assertEquals(1, b.writes.size)
    }
    @Test fun noRuleDoesNotReadOrWriteAnyPropertyOrVpnInterface() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(null, true); repeat(100) { c.sync() }
        assertTrue(b.reads.isEmpty()); assertTrue(b.writes.isEmpty()); assertEquals(0, b.vpnInterfaces)
    }
    @Test fun failedExitRestorationWaitsForAnExplicitStateOpportunity() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true); b.fail = true; c.network(null, true)
        assertEquals(2, b.values[Property.DND]); assertTrue(c.pendingRestoration)
        val attempts = b.writes.size
        repeat(100) { c.network(null, true) }
        assertEquals(attempts, b.writes.size)
        b.fail = false; c.statesChanged(true)
        assertEquals(1, b.values[Property.DND]); assertFalse(c.pendingRestoration)
    }
    @Test fun unavailableReadbackRetainsAnchorAndManualChangeRevokesIt() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true); b.values[Property.DND] = null; c.network(null, true)
        assertTrue(c.pendingRestoration)
        b.values[Property.DND] = 4; c.statesChanged(true)
        assertFalse(c.pendingRestoration); assertEquals(listOf(Property.DND to 2), b.writes)
        assertEquals(4, b.values[Property.DND])
    }
    @Test fun disabledRecoveryIsBoundedAndUserSwitchDropsItsAuthority() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true); b.fail = true; c.close(true)
        assertTrue(c.pendingRestoration)
        c.close(false); assertFalse(c.pendingRestoration)
        b.fail = false; c.statesChanged(true)
        assertEquals(2, b.values[Property.DND])
    }
    @Test fun disableThenReenableKeepsOneOriginalAcrossSceneHandoff() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true); b.fail = true; c.close(true)
        b.fail = false; c.network(home.copy(id = "office", dnd = 4), true)
        c.network(null, true)
        assertEquals(1, b.values[Property.DND]); assertFalse(c.pendingRestoration)
    }
    @Test fun failedReadbackCanLaterConfirmTheOriginalWithoutAnotherWrite() {
        val b = Backend(); val c = WifiAutomationCoordinator(b)
        c.network(home, true)
        b.duringWrite = { if (it == Property.DND) b.values[it] = null }
        c.network(null, true); assertTrue(c.pendingRestoration)
        b.values[Property.DND] = 1; b.duringWrite = null
        val count = b.writes.size; c.statesChanged(true)
        assertFalse(c.pendingRestoration); assertEquals(count, b.writes.size)
    }

}
