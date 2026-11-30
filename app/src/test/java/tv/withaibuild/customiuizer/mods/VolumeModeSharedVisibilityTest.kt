package tv.withaibuild.customiuizer.mods

import tv.withaibuild.customiuizer.mods.volume.VolumeModeButtons
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeModeSharedVisibilityTest {

    @Test
    fun neitherHiddenKeepsSharedViewsUnchanged() {
        assertFalse(VolumeModeButtons.shouldHideVolumeModeDivider(false, false))
        assertFalse(VolumeModeButtons.shouldHideVolumeModeContainer(false, false))

        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)
        val divider = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        val layoutResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(false, false),
            View.VISIBLE
        )
        val dividerResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(false, false),
            View.VISIBLE
        )

        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, layoutResult)
        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, dividerResult)
        assertFalse(layout.customHidden)
        assertFalse(divider.customHidden)
    }

    @Test
    fun singleHiddenHidesDividerButKeepsContainer() {
        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)
        val divider = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        // Mute hidden, DND visible
        val layoutResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(true, false),
            View.VISIBLE
        )
        val dividerResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(true, false),
            View.VISIBLE
        )

        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, layoutResult)
        assertEquals(View.GONE, dividerResult)
        assertFalse(layout.customHidden)
        assertTrue(divider.customHidden)
        assertEquals(View.VISIBLE, divider.romVisibility)
    }

    @Test
    fun otherSingleHiddenHidesDividerButKeepsContainer() {
        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)
        val divider = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        val layoutResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(false, true),
            View.VISIBLE
        )
        val dividerResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(false, true),
            View.VISIBLE
        )

        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, layoutResult)
        assertEquals(View.GONE, dividerResult)
        assertFalse(layout.customHidden)
        assertTrue(divider.customHidden)
    }

    @Test
    fun bothHiddenHidesContainerAndDivider() {
        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)
        val divider = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        val layoutResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(true, true),
            View.VISIBLE
        )
        val dividerResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(true, true),
            View.VISIBLE
        )

        assertEquals(View.GONE, layoutResult)
        assertEquals(View.GONE, dividerResult)
        assertTrue(layout.customHidden)
        assertTrue(divider.customHidden)
        assertEquals(View.VISIBLE, layout.romVisibility)
        assertEquals(View.VISIBLE, divider.romVisibility)
    }

    @Test
    fun singleHiddenToBothVisibleRestoresDividerOnly() {
        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)
        val divider = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        // Start: Mute hidden
        VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(true, false),
            View.VISIBLE
        )

        // End: both visible
        val layoutResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(false, false),
            View.VISIBLE
        )
        val dividerResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(false, false),
            View.GONE
        )

        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, layoutResult)
        assertEquals(View.VISIBLE, dividerResult)
        assertFalse(divider.customHidden)
    }

    @Test
    fun bothHiddenToOneEnabledRestoresContainerDividerStaysHidden() {
        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)
        val divider = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        // Start: both hidden
        VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(true, true),
            View.VISIBLE
        )
        VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(true, true),
            View.VISIBLE
        )

        // End: only DND hidden
        val layoutResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(false, true),
            View.GONE
        )
        val dividerResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(false, true),
            View.GONE
        )

        assertEquals(View.VISIBLE, layoutResult)
        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, dividerResult)
        assertFalse(layout.customHidden)
        assertTrue(divider.customHidden)
    }

    @Test
    fun bothHiddenToBothEnabledRestoresExactBaseline() {
        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)
        val divider = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        // Start: both hidden
        VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(true, true),
            View.VISIBLE
        )
        VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(true, true),
            View.VISIBLE
        )

        // End: both visible
        val layoutResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(false, false),
            View.GONE
        )
        val dividerResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(false, false),
            View.GONE
        )

        assertEquals(View.VISIBLE, layoutResult)
        assertEquals(View.VISIBLE, dividerResult)
        assertFalse(layout.customHidden)
        assertFalse(divider.customHidden)
    }

    @Test
    fun romAlreadyGoneIsNotClaimed() {
        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.GONE)
        val divider = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.GONE)

        val layoutResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(true, true),
            View.GONE
        )
        val dividerResult = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(true, true),
            View.GONE
        )

        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, layoutResult)
        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, dividerResult)
        assertFalse(layout.customHidden)
        assertFalse(divider.customHidden)
    }

    @Test
    fun externalVisibilityChangeWhileHiddenAdoptedAsBaseline() {
        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        // Module hides container
        VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(true, true),
            View.VISIBLE
        )

        // ROM/external changes container to INVISIBLE while still module-hidden
        val keepHidden = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(true, true),
            View.INVISIBLE
        )
        assertEquals(View.GONE, keepHidden)
        assertEquals(View.INVISIBLE, layout.romVisibility)

        // Unhide: restore the newer baseline, not VISIBLE
        val restore = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(false, false),
            View.GONE
        )
        assertEquals(View.INVISIBLE, restore)
    }

    @Test
    fun externalVisibilityChangeBeforeUnhideWins() {
        val divider = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        // Module hides divider
        VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(true, false),
            View.VISIBLE
        )

        // External restores divider before module disables hide
        val noWrite = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            divider,
            VolumeModeButtons.shouldHideVolumeModeDivider(false, false),
            View.INVISIBLE
        )
        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, noWrite)
        assertEquals(View.INVISIBLE, divider.romVisibility)
        assertFalse(divider.customHidden)
    }

    @Test
    fun twoHelperCallbacksAreIdempotent() {
        val layout = VolumeModeButtons.VolumeModeButtonVisibilityOwnership(View.VISIBLE)

        val first = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(true, true),
            View.VISIBLE
        )
        assertEquals(View.GONE, first)

        val second = VolumeModeButtons.reconcileVolumeModeButtonVisibility(
            layout,
            VolumeModeButtons.shouldHideVolumeModeContainer(true, true),
            View.GONE
        )
        assertEquals(VolumeModeButtons.NO_VISIBILITY_WRITE, second)
        assertTrue(layout.customHidden)
    }

    @Test
    fun policiesMatchExpectedMatrix() {
        assertFalse(VolumeModeButtons.shouldHideVolumeModeDivider(false, false))
        assertTrue(VolumeModeButtons.shouldHideVolumeModeDivider(true, false))
        assertTrue(VolumeModeButtons.shouldHideVolumeModeDivider(false, true))
        assertTrue(VolumeModeButtons.shouldHideVolumeModeDivider(true, true))

        assertFalse(VolumeModeButtons.shouldHideVolumeModeContainer(false, false))
        assertFalse(VolumeModeButtons.shouldHideVolumeModeContainer(true, false))
        assertFalse(VolumeModeButtons.shouldHideVolumeModeContainer(false, true))
        assertTrue(VolumeModeButtons.shouldHideVolumeModeContainer(true, true))
    }
}
