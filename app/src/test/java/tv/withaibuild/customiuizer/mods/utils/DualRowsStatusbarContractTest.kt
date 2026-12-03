package tv.withaibuild.customiuizer.mods.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import tv.withaibuild.customiuizer.mods.DualStatusBarHeight
import tv.withaibuild.customiuizer.utils.PrefMap

class DualRowsStatusbarContractTest {

    @Test
    fun totalResizesBothRowsAndKeepsTheGapWithinPhysicalLimits() {
        val rows = DualStatusBarHeight.Rows(35, 21, 4)
        assertEquals(DualStatusBarHeight.Rows(39, 25, 4), rows.withTotal(68, 35))
        assertEquals(DualStatusBarHeight.Rows(35, 16, 4), rows.withTotal(55, 35))
        assertEquals(DualStatusBarHeight.Rows(100, 80, 4), rows.withTotal(184, 35))
        val tallCutout = DualStatusBarHeight.Rows(112, 21, 4)
        assertEquals(DualStatusBarHeight.Rows(112, 34, 4), tallCutout.withTotal(150, 112))
    }

    @Test
    fun atomicDimensionsWinOverLegacyOffsetsAndRespectCutoutFloor() {
        val prefs = PrefMap().apply {
            put(StatusBarHeightConfig.PREF_KEY, 80)
            put(DualStatusBarHeight.COMMON_PREF, 24)
            put(DualStatusBarHeight.LOWER_PREF, 24)
            put(DualStatusBarHeight.DIMENSIONS_PREF, DualStatusBarHeight.Dimensions(30, 24, 3).encode())
        }
        val density = 2.86875f
        val config = DualStatusBarHeight.read(prefs)
        val rows = config.resolve(100, density, 100)
        assertEquals(DualStatusBarHeight.Rows(100, 69, 9), rows)
        assertEquals(DualStatusBarHeight.Rows(64, 69, 9), config.split(rows.total - 36, density, 36, 64))
    }

    @Test
    fun rowsUseNativeHeightAndOwnTheirIndividualSpace() {
        val config = DualStatusBarHeight(common = 2, upper = 3, lower = -1, gap = 4)
        val rows = config.resolve(native = 100, density = 2f, safeTop = 90)
        assertEquals(162, rows.total)
        assertEquals(DualStatusBarHeight.Rows(110, 44, 8), rows)
        assertEquals(DualStatusBarHeight.Rows(96, 44, 8), config.split(148, 2f, 14, 76))
    }

    @Test
    fun defaultLowerRowDoesNotRepeatTheUpperCutoutBudget() {
        val config = DualStatusBarHeight(0, 0, 0, 0)
        val rows = config.resolve(native = 100, density = 2.86875f, safeTop = 100)
        assertEquals(DualStatusBarHeight.Rows(100, 60, 0), rows)
        assertEquals(DualStatusBarHeight.Rows(64, 60, 0), config.split(124, 2.86875f, 36, 64))
    }

    @Test
    fun theLowerRowStartsBelowTheCutoutAtMinimumHeights() {
        val config = DualStatusBarHeight(common = -12, upper = -12, lower = -12, gap = 3)
        val rows = config.resolve(native = 80, density = 2f, safeTop = 72)
        assertEquals(DualStatusBarHeight.Rows(72, 32, 6), rows)
        val actual = config.split(rows.total - 12, 2f, 12, 60)
        assertEquals(60, actual.upper)
        assertEquals(32, actual.lower)
    }

    @Test
    fun contentGeometryStaysOnViewLayer() {
        val source = source("app/src/main/java/tv/withaibuild/customiuizer/mods/StatusBarContentGeometryHooks.kt")
        assertTrue(source.contains("status_bar_contents"))
        assertTrue(source.contains("contents.translationY"))
        assertTrue(source.contains("StatusBarSafeGeometry"))
        assertFalse(source.contains("SafeContentHost"))
        assertFalse(source.contains("import tv.withaibuild.customiuizer.mods.SystemStatusBarInsetsHooks"))
        assertFalse(source.contains("collectVisualBounds"))
        assertFalse(source.contains("isOpticalLeaf"))
        assertFalse(source.contains("statusBarView.translationY"))
        assertFalse(source.contains("setFrame"))
        assertFalse(source.contains("InsetsSourceControl"))
    }

    private fun source(relativePath: String): String {
        var directory = File(System.getProperty("user.dir").orEmpty()).absoluteFile
        while (true) {
            val candidate = File(directory, relativePath)
            if (candidate.exists()) return candidate.readText()
            val parent = directory.parentFile
            if (parent == null || parent == directory) break
            directory = parent
        }
        throw IllegalStateException("Could not find $relativePath")
    }

}
