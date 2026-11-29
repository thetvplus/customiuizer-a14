package tv.withaibuild.customiuizer.mods.utils

import tv.withaibuild.customiuizer.testsupport.repositorySource as source

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.withaibuild.customiuizer.mods.animationscale.AnimationScale
import tv.withaibuild.customiuizer.mods.GlobalActions

class AnimationScaleBridgeContractTest {
    @Test
    fun typeMappingIsExactAndBounded() {
        assertEquals(Settings.Global.WINDOW_ANIMATION_SCALE, AnimationScale.fromWireId(0)?.setting)
        assertEquals(Settings.Global.TRANSITION_ANIMATION_SCALE, AnimationScale.fromWireId(1)?.setting)
        assertEquals(Settings.Global.ANIMATOR_DURATION_SCALE, AnimationScale.fromWireId(2)?.setting)
        assertNull(AnimationScale.fromWireId(-1))
        assertNull(AnimationScale.fromWireId(3))
    }

    @Test
    fun bridgeIsAlwaysInstalledAndSignatureProtected() {
        val catalog = source("app/src/main/java/tv/withaibuild/customiuizer/mods/utils/feature/SystemServerFeatures.kt")
        val bridge = source("app/src/main/java/tv/withaibuild/customiuizer/mods/GlobalActionSystemServerHooks.kt")
        val screen = source("app/src/main/java/tv/withaibuild/customiuizer/subs/System.kt")
        assertTrue(catalog.contains("enabled = { true }"))
        assertTrue(catalog.contains("AnimationScaleBridgeFeature(lpparam)"))
        assertTrue(bridge.contains("GlobalActions.BROADCAST_PERMISSION"))
        assertTrue(bridge.contains("ModuleHelper.isTrustedBroadcast"))
        assertTrue(screen.contains("sendOrderedBroadcastWithIdentity"))
        assertTrue(screen.contains("GlobalActions.ACTION_UNHANDLED"))
        assertEquals(
            "tv.withaibuild.customiuizer.mods.action.SetAnimationScale",
            GlobalActions.SET_ANIMATION_SCALE_ACTION
        )
    }

}
