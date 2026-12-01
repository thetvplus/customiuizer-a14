package tv.withaibuild.customiuizer.mods.appbehavior

import android.app.Application
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VolumeRouteHandoffTest {
    private class AudioService(var route: Int) {
        var afterQuery: (() -> Unit)? = null

        fun getDeviceForStream(stream: Int): Int {
            assertEquals(AudioManager.STREAM_MUSIC, stream)
            val observed = route
            val change = afterQuery
            afterQuery = null
            change?.invoke()
            return observed
        }
    }

    @Test fun switchingToBluetoothDuringTheReadPreservesTheSavedSpeakerLevel() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        val speaker = 2
        val bluetooth = 128
        val service = AudioService(speaker)
        val hooks = AppVolumeMemoryHooks::class.java
        val session = ReflectionHelpers.getStaticField<VolumeFocusSession>(hooks, "session")
        val requester = Any()
        session.configure(setOf("player"))
        try {
            val owner = checkNotNull(session.gained(requester, "player", 10001, true))
            val runtimeType = hooks.declaredClasses.single { it.simpleName == "VolumeRuntime" }
            val runtime = runtimeType.getDeclaredConstructor(ClassLoader::class.java, Class::class.java, Handler::class.java)
                .apply { isAccessible = true }.newInstance(hooks.classLoader, service.javaClass, Handler(Looper.getMainLooper()))
            ReflectionHelpers.setField(runtime, "context", context)
            ReflectionHelpers.setField(runtime, "audio", service)
            val remember = runtimeType.getDeclaredMethod("remember", VolumeFocusSession.Owner::class.java, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
            val store = "customiuizer_a14_app_volume_v1"
            manager.setStreamVolume(stream, 3, 0)
            remember.invoke(runtime, owner, speaker)
            service.afterQuery = {
                service.route = bluetooth
                manager.setStreamVolume(stream, 6, 0)
            }
            remember.invoke(runtime, owner, speaker)
            remember.invoke(runtime, owner, bluetooth)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

            val saved = VolumeMemory().apply { decode(Settings.Secure.getString(context.contentResolver, store).orEmpty()) }
            assertEquals(6, saved.get("player", bluetooth))
            assertEquals(3, saved.get("player", speaker))
        } finally {
            session.released(requester)
            session.configure(emptySet())
        }
    }
}
