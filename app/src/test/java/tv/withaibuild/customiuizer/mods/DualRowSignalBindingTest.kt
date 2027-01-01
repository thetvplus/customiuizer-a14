package tv.withaibuild.customiuizer.mods

import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.DisplayMetrics
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import io.github.libxposed.api.XposedInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager
import java.lang.reflect.Executable

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DualRowSignalBindingTest {
    @Test
    fun pairCaptureKeepsTheOriginalArgumentListAndDefersResourceReadsForSingleSim() {
        val resources = SignalResources()
        val controller = controller(resources)
        val binding = binding()
        val primary = IconState(subId = 7, strengthId = 4)
        val secondary = IconState(subId = 9, strengthId = 2).apply {
            showName = "5G"
            activityIn = true
            dataConnected = true
        }
        val single = arrayListOf(primary)
        val singleChain = Chain(controller, single) { assertSame(primary, single.single()) }
        binding.capturePair.intercept(singleChain)
        assertEquals(0, resources.nameLookups)
        assertEquals(1, singleChain.nativeCalls)

        val pair = arrayListOf(primary, secondary)
        val pairChain = Chain(controller, pair) {
            assertFalse(secondary.visible)
            assertEquals("5G", primary.showName)
            assertEquals(true, primary.activityIn)
            assertEquals(true, primary.dataConnected)
            pair.reverse() // The native controller consumes and reverses the original list.
        }
        binding.capturePair.intercept(pairChain)
        assertSame(secondary, pair[0])
        assertEquals(1, pairChain.nativeCalls)
        assertEquals(0, pairChain.argumentCopies)
        assertEquals(0, pairChain.argumentReplacements)
    }

    @Test
    fun nativeDarknessIsFollowedByOneWritePerRowUsingItsCurrentTint() {
        val binding = binding()
        val primary = publishPair(binding)
        val view = MobileView(primary).apply { mUseTint = true }
        val nativeTint = ColorStateList.valueOf(Color.GREEN)
        val chain = Chain(view) { view.mMobileRoaming.imageTintList = nativeTint }

        binding.drawAfterDarkness.intercept(chain)

        assertEquals(1, chain.nativeCalls)
        assertEquals(listOf(132), view.mMobile.resourceWrites)
        assertEquals(listOf(212), view.mSmallRoaming.resourceWrites)
        assertSame(nativeTint, view.mMobile.imageTintList)
        assertSame(nativeTint, view.mSmallRoaming.imageTintList)
    }

    @Test
    fun themedAssetsUseNativeLightModeAndZeroLevelForNoSignal() {
        val binding = binding(hasTintAssets = false)
        val view = MobileView(publishPair(binding, secondarySignalId = 0)).apply {
            mUseTint = true
            mLight = false
        }
        binding.drawAfterDarkness.intercept(Chain(view))
        assertEquals(listOf(131), view.mMobile.resourceWrites)
        assertEquals(listOf(201), view.mSmallRoaming.resourceWrites)
        assertEquals(Color.BLACK, view.mSmallRoaming.imageTintList!!.defaultColor)
    }

    @Test
    fun aSecondaryOnlyChangeRefreshesEachExistingViewWithoutRepaintingItsPrimaryRow() {
        val binding = binding()
        val primary = publishPair(binding)
        val views = List(2) {
            MobileView(null).also { view ->
                binding.stateUpdate.intercept(Chain(view, primary, applyMethod) {
                    view.mState = primary
                    binding.drawAfterDarkness.intercept(Chain(view))
                })
                assertEquals(View.VISIBLE, view.mSmallRoaming.visibility)
                assertEquals(View.GONE, view.mSmallHd.visibility)
            }
        }
        publishPair(binding, secondarySignalId = 5)
        for (view in views) {
            val chain = Chain(view, primary, applyMethod) // Equal native state skips darkness.
            binding.stateUpdate.intercept(chain)
            binding.stateUpdate.intercept(chain)
            assertEquals(2, chain.nativeCalls)
            assertEquals(listOf(130), view.mMobile.resourceWrites)
            assertEquals(listOf(210, 240), view.mSmallRoaming.resourceWrites)
        }
    }

    @Test
    fun aNativeRedrawAlreadyUsesTheNewSecondaryLevel() {
        val binding = binding()
        val primary = publishPair(binding)
        val view = MobileView(primary)
        binding.drawAfterDarkness.intercept(Chain(view))
        val next = IconState(7, 2)
        publishPair(binding, secondarySignalId = 3)

        binding.stateUpdate.intercept(Chain(view, next, applyMethod) {
            binding.stateUpdate.intercept(Chain(view, next, updateMethod) {
                view.mState = next
                binding.drawAfterDarkness.intercept(Chain(view))
            })
        })

        assertEquals(listOf(130, 110), view.mMobile.resourceWrites)
        assertEquals(listOf(210, 220), view.mSmallRoaming.resourceWrites)
    }

    @Test
    fun aNativeSubscriptionRebuildOrSingleSimPublishClearsThePairForReplacementViews() {
        for (rebuild in listOf(false, true)) {
            val binding = binding()
            val primary = publishPair(binding)
            if (rebuild) {
                binding.afterSubscriptionsChanged.intercept(Chain(Any(), listOf(primary), applyMethod) {
                    // setSubs can republish the previous pair before removing its icons.
                    publishPair(binding)
                })
            } else {
                binding.capturePair.intercept(Chain(controller(SignalResources()), listOf(primary)))
            }
            val replacement = MobileView(primary)
            binding.drawAfterDarkness.intercept(Chain(replacement))
            assertEquals(emptyList<Int>(), replacement.mMobile.resourceWrites)
            assertEquals(emptyList<Int>(), replacement.mSmallRoaming.resourceWrites)

            publishPair(binding)
            binding.drawAfterDarkness.intercept(Chain(replacement))
            assertEquals(listOf(130), replacement.mMobile.resourceWrites)
            assertEquals(listOf(210), replacement.mSmallRoaming.resourceWrites)
        }
    }

    @Test
    fun aHiddenUnusableOrUnpreparedPairLeavesBothNativeIconsAlone() {
        val binding = binding()
        for ((first, second) in listOf(
            IconState(7, 4).apply { visible = false } to IconState(9, 2),
            IconState(7, 4) to IconState(9, 2).apply { visible = false },
            IconState(7, 4) to IconState(9, 2).apply { airplane = true },
            IconState(7, 4) to IconState(7, 2),
            IconState(7, 4) to IconState(-1, 2)
        )) {
            publishPair(binding)
            val wasVisible = second.visible
            second.dataConnected = true
            binding.capturePair.intercept(Chain(controller(SignalResources()), listOf(first, second)))
            assertEquals(wasVisible, second.visible)
            assertFalse(first.dataConnected)
            val view = MobileView(IconState(7, 4))
            binding.drawAfterDarkness.intercept(Chain(view))
            assertEquals(emptyList<Int>(), view.mMobile.resourceWrites)
        }
        val missing = SystemUIStatusBarHooks.DualRowSignalBinding(
            IconController::class.java, MobileView::class.java, IconState::class.java,
            Array(2) { Array(6) { IntArray(3) } }, true
        )
        val other = IconState(9, 2)
        missing.capturePair.intercept(Chain(controller(SignalResources()), listOf(IconState(7, 4), other)))
        assertEquals(true, other.visible)
    }

    @Test
    fun nestedInitialViewBindingsKeepTheirOwnVisibility() {
        val binding = binding()
        val primary = publishPair(binding)
        val outer = MobileView(null)
        val inner = MobileView(null)
        binding.stateUpdate.intercept(Chain(outer, primary, applyMethod) {
            outer.mState = primary
            binding.drawAfterDarkness.intercept(Chain(outer))
            binding.stateUpdate.intercept(Chain(inner, primary, applyMethod) {
                inner.mState = primary
                binding.drawAfterDarkness.intercept(Chain(inner))
            })
        })
        for (view in listOf(outer, inner)) {
            assertEquals(View.VISIBLE, view.mSmallRoaming.visibility)
            assertEquals(View.GONE, view.mSmallHd.visibility)
            assertEquals(listOf(130), view.mMobile.resourceWrites)
            assertEquals(listOf(210), view.mSmallRoaming.resourceWrites)
        }
    }

    @Test
    fun equalPrimaryStateCanEnterAndLeaveThePairWithoutNativeDrawing() {
        val binding = binding()
        val primary = publishPair(binding)
        val view = MobileView(primary)
        val original = ColorDrawable(Color.RED)
        val roaming = ColorDrawable(Color.BLUE)
        val originalTint = ColorStateList.valueOf(Color.MAGENTA)
        view.mMobile.setImageDrawable(original)
        view.mMobile.imageTintList = originalTint
        view.mSmallRoaming.setImageDrawable(roaming)
        binding.stateUpdate.intercept(Chain(view, primary, applyMethod))
        assertEquals(listOf(130), view.mMobile.resourceWrites)
        assertEquals(listOf(210), view.mSmallRoaming.resourceWrites)
        assertEquals(View.VISIBLE, view.mSmallRoaming.visibility)
        binding.capturePair.intercept(Chain(controller(SignalResources()), listOf(primary)))
        binding.stateUpdate.intercept(Chain(view, primary, applyMethod))
        assertSame(original, view.mMobile.drawable)
        assertSame(originalTint, view.mMobile.imageTintList)
        assertSame(roaming, view.mSmallRoaming.drawable)
        assertEquals(null, view.mSmallRoaming.imageTintList)
        assertEquals(View.GONE, view.mSmallRoaming.visibility)
        assertEquals(View.VISIBLE, view.mSmallHd.visibility)
        publishPair(binding)
        binding.stateUpdate.intercept(Chain(view, primary, applyMethod))
        assertEquals(listOf(130, 130), view.mMobile.resourceWrites)
    }

    @Test
    fun leavingThePairRestoresTheLatestNativeImageAndPreservesAnotherWritersChanges() {
        val binding = binding()
        val view = MobileView(publishPair(binding))
        binding.stateUpdate.intercept(Chain(view, view.mState, applyMethod))
        val nativeIcon = ColorDrawable(Color.RED)
        val nativeTint = ColorStateList.valueOf(Color.YELLOW)
        val next = IconState(7, 2)
        binding.stateUpdate.intercept(Chain(view, next, updateMethod) {
            view.mState = next
            view.mMobile.setImageDrawable(nativeIcon)
            view.mMobile.imageTintList = nativeTint
            view.mSmallRoaming.visibility = View.GONE
            view.mSmallHd.visibility = View.INVISIBLE
            binding.drawAfterDarkness.intercept(Chain(view))
        })
        assertEquals(View.VISIBLE, view.mSmallRoaming.visibility)
        assertEquals(View.GONE, view.mSmallHd.visibility)
        val otherIcon = ColorDrawable(Color.BLUE)
        val otherTint = ColorStateList.valueOf(Color.CYAN)
        view.mSmallRoaming.setImageDrawable(otherIcon)
        view.mSmallRoaming.imageTintList = otherTint

        binding.capturePair.intercept(Chain(controller(SignalResources()), listOf(next)))
        binding.stateUpdate.intercept(Chain(view, next, applyMethod))
        assertSame(nativeIcon, view.mMobile.drawable)
        assertSame(nativeTint, view.mMobile.imageTintList)
        assertSame(otherIcon, view.mSmallRoaming.drawable)
        assertSame(otherTint, view.mSmallRoaming.imageTintList)
        assertEquals(View.GONE, view.mSmallRoaming.visibility)
        assertEquals(View.INVISIBLE, view.mSmallHd.visibility)
    }

    @Test
    fun removingTheIconCannotReapplyAPreviousViewState() {
        val binding = binding()
        val view = MobileView(publishPair(binding))
        binding.stateUpdate.intercept(Chain(view, view.mState, applyMethod))
        binding.stateUpdate.intercept(Chain(view, null, applyMethod))
        assertEquals(listOf(130), view.mMobile.resourceWrites)
        assertEquals(View.GONE, view.mSmallRoaming.visibility)
        assertEquals(View.VISIBLE, view.mSmallHd.visibility)
    }

    @Test
    fun replacementOfOnlyTheSecondSubscriptionInvalidatesTheOldPair() {
        val binding = binding()
        val primary = publishPair(binding)
        fun subscriptions(secondId: Int) = listOf(7, secondId).map {
            ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(it).buildSubscriptionInfo()
        }
        binding.afterSubscriptionsChanged.intercept(Chain(Any(), subscriptions(9), applyMethod))
        val first = MobileView(primary)
        binding.drawAfterDarkness.intercept(Chain(first))
        assertEquals(listOf(210), first.mSmallRoaming.resourceWrites)
        binding.afterSubscriptionsChanged.intercept(Chain(Any(), subscriptions(12), applyMethod))
        val replacement = MobileView(primary)
        binding.drawAfterDarkness.intercept(Chain(replacement))
        assertEquals(emptyList<Int>(), replacement.mSmallRoaming.resourceWrites)
    }

    @Test
    fun inactiveStatesAndFailedNativeDarknessDoNotDrawOverTheRom() {
        val binding = binding()
        val primary = publishPair(binding)
        for (state in listOf(null, IconState(9, 2), IconState(7, 2).apply { airplane = true },
            IconState(7, 2).apply { visible = false })) {
            val view = MobileView(state)
            val chain = Chain(view)
            binding.drawAfterDarkness.intercept(chain)
            assertEquals(1, chain.nativeCalls)
            assertEquals(emptyList<Int>(), view.mMobile.resourceWrites)
            assertEquals(emptyList<Int>(), view.mSmallRoaming.resourceWrites)
        }

        val view = MobileView(primary)
        val nativeFailure = IllegalStateException("native darkness")
        assertSame(nativeFailure, assertThrows(IllegalStateException::class.java) {
            binding.drawAfterDarkness.intercept(Chain(view) { throw nativeFailure })
        })
        assertEquals(emptyList<Int>(), view.mMobile.resourceWrites)
        assertEquals(emptyList<Int>(), view.mSmallRoaming.resourceWrites)
    }

    private fun binding(hasTintAssets: Boolean = true) = SystemUIStatusBarHooks.DualRowSignalBinding(
        IconController::class.java, MobileView::class.java, IconState::class.java,
        Array(2) { slot -> Array(6) { level -> IntArray(3) { mode -> (slot + 1) * 100 + level * 10 + mode } } },
        hasTintAssets,
    )

    private fun publishPair(binding: SystemUIStatusBarHooks.DualRowSignalBinding, secondarySignalId: Int = 2): IconState {
        val primary = IconState(7, 4)
        binding.capturePair.intercept(Chain(controller(SignalResources()), listOf(primary, IconState(9, secondarySignalId))))
        return primary
    }

    private fun controller(resources: Resources) = IconController(object : ContextWrapper(null) {
        override fun getResources(): Resources = resources
    })

    private class IconController(@JvmField val mContext: Context)

    private class IconState(@JvmField val subId: Int, @JvmField val strengthId: Int) {
        @JvmField var visible = true
        @JvmField var airplane = false
        @JvmField var dataConnected = false
        @JvmField var showName: String? = null
        @JvmField var activityIn = false
        @JvmField var activityOut = false
    }

    private class MobileView(@JvmField var mState: IconState?) : FrameLayout(RuntimeEnvironment.getApplication()) {
        @JvmField val mMobile = RecordingImage()
        @JvmField val mSmallRoaming = RecordingImage().apply { visibility = View.GONE }
        @JvmField val mSmallHd = ImageView(RuntimeEnvironment.getApplication())
        @JvmField val mMobileRoaming = ImageView(RuntimeEnvironment.getApplication())
        @JvmField var mLight = true
        @JvmField var mUseTint = false
    }

    private class MobileMethods {
        fun applyMobileState() = Unit
        fun updateState() = Unit
    }

    private val applyMethod = MobileMethods::class.java.getDeclaredMethod("applyMobileState")
    private val updateMethod = MobileMethods::class.java.getDeclaredMethod("updateState")

    private class RecordingImage : ImageView(RuntimeEnvironment.getApplication()) {
        val resourceWrites = mutableListOf<Int>()
        override fun setImageResource(resId: Int) {
            resourceWrites.add(resId)
            setImageDrawable(ColorDrawable(resId))
        }
    }

    @Suppress("DEPRECATION")
    private class SignalResources : Resources(RuntimeEnvironment.getApplication().assets, DisplayMetrics(), Configuration()) {
        var nameLookups = 0

        override fun getIdentifier(name: String, defType: String, defPackage: String): Int {
            nameLookups++
            return name.substringAfterLast('_').toIntOrNull()?.plus(1) ?: 7
        }
    }

    private class Chain(private val receiver: Any, private val argument: Any? = null,
        private val method: Executable? = null,
        private val native: () -> Unit = {}) : XposedInterface.Chain {
        var nativeCalls = 0
        var argumentCopies = 0
        var argumentReplacements = 0

        override fun getExecutable(): Executable = checkNotNull(method)
        override fun getThisObject(): Any = receiver
        override fun getArgs(): List<Any?> {
            argumentCopies++
            return if (receiver is IconController) listOf("mobile", argument) else listOf(argument)
        }
        override fun getArg(index: Int): Any? {
            check(index == if (receiver is IconController) 1 else 0)
            return argument
        }
        override fun proceed(): Any? {
            nativeCalls++
            native()
            return null
        }
        override fun proceed(args: Array<Any?>): Any? {
            argumentReplacements++
            return proceed()
        }
        override fun proceedWith(receiver: Any): Any? = error("unused")
        override fun proceedWith(receiver: Any, args: Array<Any>): Any? = error("unused")
    }
}
