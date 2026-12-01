package tv.withaibuild.customiuizer.mods.island

import tv.withaibuild.customiuizer.testsupport.repositoryFile
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DynamicIslandShellContractTest {
    @Test fun everyIslandActivityUsesTheModuleWindowAndNativeForeheadHasNoAdapter() {
        val controllerFile = repositoryFile("app/src/main/java/tv/withaibuild/customiuizer/mods/island/IslandActivityController.kt")
        val island = checkNotNull(controllerFile.parentFile)
        val base = checkNotNull(island.parentFile)
        val controller = controllerFile.readText()
        assertTrue(controller.contains("IslandActivityView(context)"))
        assertTrue(controller.contains("window!!.addView(touchWindow, params)"))
        for (name in listOf("IslandNativeLayout.kt", "IslandNativeMotion.kt", "IslandNativeModeFeedback.kt")) {
            assertFalse(File(base, name).exists())
            assertFalse(File(island, name).exists())
        }
        val hooks = File(base, "SystemUIStrongToastHooks.kt").readText()
        assertFalse(hooks.contains("setValue"))
        assertFalse(hooks.contains("AnimatorSet"))
        assertFalse(hooks.contains("DynamicIslandStatusBarFade.acquire("))
    }
}
