package tv.withaibuild.customiuizer.mods

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowNfcAdapter
import org.robolectric.shadows.ShadowProcess

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [CardNfcSessionTest.Radio::class])
class CardNfcSessionTest {
    @Implements(NfcAdapter::class)
    class Radio : ShadowNfcAdapter() {
        var state = NfcAdapter.STATE_OFF
        var accept = true
        var enables = 0
        var disables = 0

        @Implementation fun getAdapterState() = state
        @Implementation override fun enable(): Boolean { enables++; return accept }
        @Implementation override fun disable(): Boolean { disables++; return true }
    }

    private lateinit var app: Application
    private lateinit var radio: Radio
    private lateinit var session: CardNfcSession

    @Before fun setup() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_NFC, true)
        radio = Shadow.extract(requireNotNull(NfcAdapter.getDefaultAdapter(app)))
        session = CardNfcSession(app, Handler(Looper.getMainLooper()))
    }

    private fun receivers() = shadowOf(app).registeredReceivers.filter {
        it.intentFilter.hasAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
    }

    @Test fun exportedActivityRequiresSystemPackageAndTrustedOrigin() {
        val appInfo = ApplicationInfo().apply { uid = 10120 }
        assertFalse(CardNfcHooks.trustedLaunch(appInfo, Process.SYSTEM_UID))
        appInfo.flags = ApplicationInfo.FLAG_SYSTEM
        assertTrue(CardNfcHooks.trustedLaunch(appInfo, Process.SYSTEM_UID))
        assertTrue(CardNfcHooks.trustedLaunch(appInfo, appInfo.uid))
        assertFalse(CardNfcHooks.trustedLaunch(appInfo, 10121))
    }

    @Test fun neverClaimsAnExistingOrChangingRadioAndReleasesRejectedRequests() {
        for (state in listOf(NfcAdapter.STATE_ON, NfcAdapter.STATE_TURNING_ON, NfcAdapter.STATE_TURNING_OFF)) {
            radio.state = state
            session.enter(Binder())
            session.leave()
        }
        assertEquals(0, radio.enables)
        radio.state = NfcAdapter.STATE_OFF
        radio.accept = false
        session.enter(Binder())
        session.leave()
        assertEquals(1, radio.enables)
        assertEquals(0, radio.disables)
        assertTrue(receivers().isEmpty())
    }

    @Test fun repeatedResumeReplacementAndEarlyExitBalanceOneEnable() {
        val first = Binder()
        val next = Binder()
        session.enter(first)
        session.enter(first)
        session.enter(next)
        session.leave(first)
        assertEquals(1, radio.enables)
        assertEquals(0, radio.disables)
        assertEquals(1, receivers().size)
        session.leave(next)
        session.leave()
        assertEquals(1, radio.disables)
        assertTrue(receivers().isEmpty())
    }

    @Test fun switchingUsersBeforeTheBroadcastCannotTurnOffAnotherUsersRadio() {
        val token = Binder()
        session.enter(token)
        val primary = Process.myUid()
        try {
            ShadowProcess.setUid(10 * 100000 + Process.FIRST_APPLICATION_UID)
            session.leave(token)
            assertEquals(0, radio.disables)
            session.enter(Binder())
            assertEquals(1, radio.enables)
            assertTrue(receivers().isEmpty())
        } finally { ShadowProcess.setUid(primary) }
    }

    @Test fun failedInitializationRollsBackTheSavedSwitchUnlessTheUserAlreadyEnabledIt() {
        for (live in listOf(NfcAdapter.STATE_OFF, NfcAdapter.STATE_ON)) {
            val expected = radio.disables + if (live == NfcAdapter.STATE_OFF) 1 else 0
            radio.state = NfcAdapter.STATE_OFF
            val token = Binder()
            session.enter(token)
            val receiver = receivers().single().broadcastReceiver
            fun deliver(state: Int) = receiver.onReceive(app, Intent(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
                .putExtra(NfcAdapter.EXTRA_ADAPTER_STATE, state))
            deliver(NfcAdapter.STATE_TURNING_ON)
            radio.state = live
            deliver(NfcAdapter.STATE_OFF)
            assertEquals(expected, radio.disables)
            assertTrue(receivers().isEmpty())
            session.leave(token)
            assertEquals(expected, radio.disables)
        }
    }

    @Test fun manualOffAndBackOnIsNotUndoneAndOldBroadcastCannotEndNewRequest() {
        val first = Binder()
        session.enter(first)
        val old = receivers().single().broadcastReceiver
        val off = Intent(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            .putExtra(NfcAdapter.EXTRA_ADAPTER_STATE, NfcAdapter.STATE_TURNING_OFF)
        old.onReceive(app, off)
        assertTrue(receivers().isEmpty())
        session.enter(first)
        assertEquals(1, radio.enables)
        radio.state = NfcAdapter.STATE_ON
        session.leave(first)
        assertEquals(0, radio.disables)
        radio.state = NfcAdapter.STATE_OFF
        session.enter(Binder())
        old.onReceive(app, off)
        session.leave()
        assertEquals(1, radio.disables)
        assertTrue(receivers().isEmpty())
    }
}
