package tv.withaibuild.customiuizer.mods.appbehavior

import android.app.Application
import android.media.AudioAttributes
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

    private val context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(AudioManager::class.java)
    private val stream = AudioManager.STREAM_MUSIC
    private val speaker = 2
    private val bluetooth = 128
    private val service = AudioService(speaker)
    private val store = "customiuizer_a14_app_volume_v1"

    private fun withOwner(block: (Any, VolumeFocusSession.Owner) -> Unit) {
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
            block(runtime, owner)
        } finally {
            session.released(requester)
            session.configure(emptySet())
        }
    }

    @Test fun switchingToBluetoothDuringTheReadPreservesTheSavedSpeakerLevel() {
        withOwner { runtime, owner ->
            val remember = runtime.javaClass.getDeclaredMethod("remember", owner.javaClass, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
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
        }
    }

    @Test fun delayedFocusRestoreStaysOnTheOriginalOutput() = withOwner { runtime, owner ->
        Settings.Secure.putString(context.contentResolver, store, "player@2=3;player@128=6")
        val restore = runtime.javaClass.getDeclaredMethod("restore", owner.javaClass, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        for (output in listOf(bluetooth, speaker)) {
            service.route = speaker
            manager.setStreamVolume(stream, 4, 0)
            shadowOf(manager).setActivePlaybackConfigurationsFor(listOf(media))
            restore.invoke(runtime, owner, 0)
            assertEquals(4, manager.getStreamVolume(stream))
            service.route = output
            shadowOf(manager).setActivePlaybackConfigurationsFor(emptyList())
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))
            assertEquals(if (output == speaker) 3 else 4, manager.getStreamVolume(stream))
        }
    }
}
