package tv.withaibuild.customiuizer

import tv.withaibuild.customiuizer.testsupport.repositorySource as source

import org.junit.Assert.assertTrue
import org.junit.Test

class MainModuleSystemServerLoadMarkerTest {

    @Test
    fun systemServerLoadMarkerIsLoggedBeforeAnyHookInstallation() {
        val main = source("app/src/main/java/tv/withaibuild/customiuizer/MainModule.java").replace("\r\n", "\n")
        val method = main.section(
            "public void onSystemServerStarting(final SystemServerStartingParam lpparam) {",
            "    public void onPackageReady"
        )

        val marker = "XposedHelpers.log(\"CustoMIUIzer \" + BuildConfig.VERSION_NAME + \" (\" + BuildConfig.VERSION_CODE\n" +
            "                    + \") [\" + BuildConfig.BUILD_REVISION + \"] loaded in \" + processName);"
        assertTrue("Missing system_server load marker", method.contains(marker))

        val markerIndex = method.indexOf(marker)
        val firstHookIndex = method.indexOf("SystemServerInstaller.install(lpparam,")
        assertTrue(
            "Load marker must appear before the first hook installation",
            markerIndex in 0 until firstHookIndex
        )

        val guard = "if (!mSystemServerLoadMarkerLogged)"
        assertTrue("Missing once-per-lifecycle guard", method.contains(guard))
    }

    @Test
    fun everyProcessLoadMarkerIncludesBuildRevision() {
        val main = source("app/src/main/java/tv/withaibuild/customiuizer/MainModule.java")
        val revisionMarker = "[\" + BuildConfig.BUILD_REVISION + \"] loaded in \" + processName"

        assertTrue(
            "Both module load paths must log the exact build revision",
            main.windowed(revisionMarker.length).count { it == revisionMarker } == 2
        )
    }

    @Test
    fun onSystemServerStartingHookSummaryStageIsPreserved() {
        val main = source("app/src/main/java/tv/withaibuild/customiuizer/MainModule.java")
        assertTrue(
            "HookSummary stage name must not be renamed",
            main.contains("HookDiagnostics.printSummaryForStage(\"onSystemServerStarting\");")
        )
    }

    private fun String.section(start: String, end: String): String {
        val startIndex = indexOf(start)
        val endIndex = indexOf(end, startIndex + start.length)
        check(startIndex >= 0 && endIndex > startIndex) {
            "Could not extract source section between '$start' and '$end'"
        }
        return substring(startIndex, endIndex)
    }
}
