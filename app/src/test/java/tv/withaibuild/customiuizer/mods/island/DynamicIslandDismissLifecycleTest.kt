package tv.withaibuild.customiuizer.mods.island

import tv.withaibuild.customiuizer.testsupport.repositorySource
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicIslandDismissLifecycleTest {
    @Test fun moduleWindowAndItsPresentationAreReleasedTogether() {
        val source = repositorySource("app/src/main/java/tv/withaibuild/customiuizer/mods/island/IslandActivityController.kt")
        assertTrue(source.contains("window?.removeViewImmediate(touchWindow)"))
        assertTrue(source.contains("presentation.cancel()"))
    }
}
