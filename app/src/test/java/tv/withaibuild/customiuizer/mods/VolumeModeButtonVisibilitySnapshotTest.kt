package tv.withaibuild.customiuizer.mods

import tv.withaibuild.customiuizer.mods.volume.VolumeModeButtonPreferences
import tv.withaibuild.customiuizer.mods.volume.VolumeModeButtonVisibilitySnapshot
import tv.withaibuild.customiuizer.mods.volume.VolumeModeButtons
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.PreferenceObserverRegistry
import java.util.concurrent.atomic.AtomicReference

class VolumeModeButtonVisibilitySnapshotTest {

    private val hideMuteKey = "system_volume_hide_mute_shortcut"
    private val hideDndKey = "system_volume_hide_dnd_shortcut"
    private var savedPrefs: Map<String, Any> = emptyMap()

    @Before
    fun setUp() {
        savedPrefs = MainModule.mPrefs.getAll()
        MainModule.mPrefs.clear()
        PreferenceObserverRegistry.observers.clear()
        PreferenceObserverRegistry.observerOwners.clear()
        VolumeModeButtonPreferences.onChange(null)
    }

    @After
    fun tearDown() {
        MainModule.mPrefs.clear()
        if (savedPrefs.isNotEmpty()) {
            MainModule.mPrefs.replaceSnapshot(savedPrefs)
        } else {
            MainModule.mPrefs.clear()
        }
        PreferenceObserverRegistry.observers.clear()
        PreferenceObserverRegistry.observerOwners.clear()
        VolumeModeButtonPreferences.onChange(null)
    }

    @Test
    fun defaultSnapshotMatchesPreferenceDefaults() {
        val snapshot = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))
        assertFalse(snapshot.hideMute)
        assertFalse(snapshot.hideDnd)
    }

    @Test
    fun installedClassicHudUsesNativeExpandedButtonsWithoutChangingSavedChoices() {
        MainModule.mPrefs.put(hideMuteKey, true)
        MainModule.mPrefs.put(hideDndKey, true)
        VolumeModeButtonPreferences.onChange(null)
        val classic = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = true))
        assertFalse(classic.hideMute || classic.hideDnd)
        assertTrue(MainModule.mPrefs.getBoolean(hideMuteKey))
        assertTrue(MainModule.mPrefs.getBoolean(hideDndKey))
        val side = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))
        assertTrue(side.hideMute && side.hideDnd)
    }

    @Test
    fun hideMuteLiveRefreshUpdatesSnapshot() {
        MainModule.mPrefs.put(hideMuteKey, true)
        MainModule.mPrefs.put(hideDndKey, false)
        VolumeModeButtonPreferences.onChange(hideMuteKey)

        val snapshot = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))
        assertTrue(snapshot.hideMute)
        assertFalse(snapshot.hideDnd)
    }

    @Test
    fun hideDndLiveRefreshUpdatesSnapshot() {
        MainModule.mPrefs.put(hideMuteKey, false)
        MainModule.mPrefs.put(hideDndKey, true)
        VolumeModeButtonPreferences.onChange(hideDndKey)

        val snapshot = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))
        assertFalse(snapshot.hideMute)
        assertTrue(snapshot.hideDnd)
    }

    @Test
    fun enabledBothLiveRefreshUpdatesSnapshot() {
        MainModule.mPrefs.put(hideMuteKey, true)
        MainModule.mPrefs.put(hideDndKey, true)
        VolumeModeButtonPreferences.onChange(hideMuteKey)

        val snapshot = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))
        assertTrue(snapshot.hideMute)
        assertTrue(snapshot.hideDnd)
    }

    @Test
    fun nullKeyRefreshesAll() {
        MainModule.mPrefs.put(hideMuteKey, true)
        MainModule.mPrefs.put(hideDndKey, true)
        VolumeModeButtonPreferences.onChange(null)

        val snapshot = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))
        assertTrue(snapshot.hideMute)
        assertTrue(snapshot.hideDnd)
    }

    @Test
    fun unrelatedKeyDoesNotRefreshSnapshot() {
        MainModule.mPrefs.put(hideMuteKey, true)
        MainModule.mPrefs.put(hideDndKey, false)
        VolumeModeButtonPreferences.onChange(hideMuteKey)

        MainModule.mPrefs.put(hideMuteKey, false)
        MainModule.mPrefs.put(hideDndKey, true)
        VolumeModeButtonPreferences.onChange("system_some_other_key")

        val snapshot = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))
        assertTrue(snapshot.hideMute)
        assertFalse(snapshot.hideDnd)
    }

    @Test
    fun snapshotIsVisibleAcrossThreads() {
        MainModule.mPrefs.put(hideMuteKey, true)
        MainModule.mPrefs.put(hideDndKey, false)

        val observed = AtomicReference<VolumeModeButtonVisibilitySnapshot>()
        val thread = Thread {
            VolumeModeButtonPreferences.onChange(null)
            observed.set(requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false)))
        }
        thread.start()
        thread.join()

        val snapshot = observed.get()
        assertTrue(snapshot.hideMute)
        assertFalse(snapshot.hideDnd)
    }

    @Test
    fun callbackReadsAllFieldsFromOneSnapshot() {
        MainModule.mPrefs.put(hideMuteKey, true)
        MainModule.mPrefs.put(hideDndKey, true)
        VolumeModeButtonPreferences.onChange(null)

        val snapshot = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))
        val hideMuteRead = snapshot.hideMute
        val hideDndRead = snapshot.hideDnd

        assertTrue(hideMuteRead)
        assertTrue(hideDndRead)
        assertSame(hideMuteRead, snapshot.hideMute)
        assertSame(hideDndRead, snapshot.hideDnd)
    }

    @Test
    fun refreshReplacesSnapshot() {
        MainModule.mPrefs.put(hideMuteKey, false)
        MainModule.mPrefs.put(hideDndKey, false)
        VolumeModeButtonPreferences.onChange(null)

        val first = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))

        MainModule.mPrefs.put(hideMuteKey, true)
        MainModule.mPrefs.put(hideDndKey, true)
        VolumeModeButtonPreferences.onChange(null)

        val second = requireNotNull(VolumeModeButtonPreferences.visibilitySnapshot(classicVolumeInstalled = false))
        assertNotSame(first, second)
        assertTrue(second.hideMute)
        assertTrue(second.hideDnd)
    }

    @Test
    fun installVolumeModeButtonVisibilitySnapshotRegistersObserverOnce() {
        val before = PreferenceObserverRegistry.observers.size

        VolumeModeButtonPreferences.install()
        val afterFirst = PreferenceObserverRegistry.observers.size
        assertEquals("observer must be registered exactly once", before + 1, afterFirst)

        VolumeModeButtonPreferences.install()
        val afterSecond = PreferenceObserverRegistry.observers.size
        assertEquals("second install must not register another observer", before + 1, afterSecond)
    }

    @Test
    fun roleFromIsZenFalseIsMute() {
        assertEquals(
            VolumeModeButtons.VolumeModeButtonRole.MUTE,
            VolumeModeButtons.volumeModeButtonRoleFromIsZen(false)
        )
    }

    @Test
    fun roleFromIsZenTrueIsDnd() {
        assertEquals(
            VolumeModeButtons.VolumeModeButtonRole.DND,
            VolumeModeButtons.volumeModeButtonRoleFromIsZen(true)
        )
    }

    @Test
    fun roleFromMissingIsZenIsUnknown() {
        assertEquals(
            VolumeModeButtons.VolumeModeButtonRole.UNKNOWN,
            VolumeModeButtons.volumeModeButtonRoleFromIsZen(null)
        )
    }
}
