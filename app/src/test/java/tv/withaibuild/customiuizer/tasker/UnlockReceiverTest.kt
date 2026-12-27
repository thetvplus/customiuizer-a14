package tv.withaibuild.customiuizer.tasker

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import tv.withaibuild.customiuizer.ActionSenderBoundaryTest.Sender

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UnlockReceiverTest {

    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun unrelatedActionsAndUnidentifiedSendersNeverUnparcelExtras() {
        for (action in listOf(null, "unrelated", Constants.ACTION_FIRE_SETTING)) {
            val intent = object : Intent(action) {
                var reads = 0
                override fun getBundleExtra(name: String): Bundle? {
                    reads++
                    throw IllegalArgumentException("untrusted extras")
                }
            }
            UnlockReceiver().onReceive(context, intent)
            assertEquals(0, intent.reads)
        }
    }

    @Test
    fun ordinaryMalformedIntentIsIsolated() {
        UnlockReceiver().onReceive(context, failingIntent(IllegalArgumentException("fixture")))
    }

    @Test
    fun fatalErrorsEscapeTheReceiverBoundary() {
        for (failure in listOf(OutOfMemoryError("fixture"), ThreadDeath(), InternalError("fixture"))) {
            val actual = assertThrows(failure.javaClass) {
                UnlockReceiver().onReceive(context, failingIntent(failure))
            }
            assertSame(failure, actual)
        }
    }

    @Test @Config(shadows = [Sender::class])
    fun onlyConfirmedHostStateReachesSystemUi() {
        val host = "test.automation.host"
        val provider = UnlockTokenProvider()
        val original = Signature(byteArrayOf(1))
        val rotated = Signature(byteArrayOf(2))
        fun install(signer: Signature, vararg history: Signature): UnlockTokenProvider.HostInfo {
            shadowOf(context.packageManager).installPackage(PackageInfo().apply {
                packageName = host
                signingInfo = SigningInfo().also {
                    shadowOf(it).setSignatures(arrayOf(signer))
                    if (history.isNotEmpty()) shadowOf(it).setPastSigningCertificates(history)
                }
            })
            return requireNotNull(provider.getHostInfo(context, host))
        }
        val first = install(original)
        val binding = requireNotNull(provider.bind(context, first))
        val extras = Bundle().apply {
            putString(UnlockTokenProvider.BUNDLE_KEY_HOST_PACKAGE, host)
            putString(UnlockTokenProvider.BUNDLE_KEY_TOKEN, binding.token)
            putString("unrelated", "ignored")
        }
        val receiver = UnlockReceiver()
        val action = "tv.withaibuild.customiuizer.mods.action.UnlockSetForced"
        fun fire(): List<Intent> {
            shadowOf(context).clearBroadcastIntents()
            receiver.onReceive(context, Intent(Constants.ACTION_FIRE_SETTING).putExtra(Constants.EXTRA_BUNDLE, extras))
            return shadowOf(context).broadcastIntents.filter { it.action == action }
        }
        val key = "system_noscreenlock_force"
        try {
            Sender.identity = host
            assertTrue(fire().isEmpty())
            extras.putString(key, "1")
            assertTrue(fire().isEmpty())
            extras.putInt(key, 2)
            assertTrue(fire().isEmpty())
            for (state in -1..1) {
                extras.putInt(key, state)
                val result = fire().single()
                assertEquals("com.android.systemui", result.`package`)
                assertEquals(setOf(key), result.extras?.keySet())
                assertEquals(state, result.getIntExtra(key, 2))
            }
            Sender.identity = "test.unrelated"
            assertTrue(fire().isEmpty())
            Sender.identity = host
            val current = install(rotated, original, rotated)
            assertNotEquals(first.currentFingerprint, current.currentFingerprint)
            assertEquals(1, fire().size)
            install(Signature(byteArrayOf(3)))
            assertTrue(fire().isEmpty())
            assertNull(provider.bind(context, first))
            install(original)
            assertEquals(1, fire().size)
            val prefs = context.getSharedPreferences(UnlockTokenProvider.PREFS_NAME, 0)
            prefs.edit().putInt("host_certs_$host", 0).apply()
            assertSame(UnlockTokenProvider.HostBindingStatus.Mismatch, provider.prepare(context, first))
            assertNull(provider.bind(context, first))
            assertTrue(fire().isEmpty())
        } finally {
            Sender.identity = null
        }
    }

    private fun failingIntent(failure: Throwable): Intent = object : Intent() {
        override fun getAction(): String? = throw failure
    }
}
