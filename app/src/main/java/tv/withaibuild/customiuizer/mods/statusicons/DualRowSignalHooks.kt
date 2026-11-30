package tv.withaibuild.customiuizer.mods.statusicons

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Color
import android.telephony.SubscriptionManager.INVALID_SUBSCRIPTION_ID
import android.util.SparseIntArray
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.ResourceHooks
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.Helpers
import tv.withaibuild.customiuizer.utils.HookUtils

internal object DualRowSignalHooks {
    private const val SIGNAL_LEVEL_COUNT = 6
    private const val LIGHT = 0
    private const val DARK = 1
    private const val TINT = 2
    private const val PRIMARY_ROW = 0
    private const val SECONDARY_ROW = 1
    private const val DEFAULT_ICON_SCALE = 10
    private const val DEFAULT_VERTICAL_OFFSET = 8
    private val layoutInitializedTag = ResourceHooks.getFakeResId("dual_signal_layout_initialized")

    private fun getSignalLevel(res: Resources, resId: Int, cache: SparseIntArray): Int {
        if (resId == 0) return 0
        val idx = cache.indexOfKey(resId)
        if (idx >= 0) return cache.valueAt(idx)
        var level = 0
        try {
            val name = res.getResourceName(resId)
            if (!name.contains("null")) {
                val marker = name.lastIndexOf("signal_")
                if (marker >= 0) {
                    val start = marker + "signal_".length
                    var end = start
                    while (end < name.length && Character.isDigit(name[end])) end++
                    level = name.substring(start, end).toIntOrNull()?.takeIf { it in 0 until SIGNAL_LEVEL_COUNT } ?: 0
                }
            }
        } catch (_: Resources.NotFoundException) {
        }
        cache.put(resId, level)
        return level
    }

    private val DUAL_SIGNAL_WHITE_TINT by lazy { ColorStateList.valueOf(Color.WHITE) }

    private val DUAL_SIGNAL_BLACK_TINT by lazy { ColorStateList.valueOf(Color.BLACK) }

    private val dualSignalLevelTag = ResourceHooks.getFakeResId("dual_signal_secondary_level")

    internal class DualRowSignalBinding(
        controllerClass: Class<*>,
        viewClass: Class<*>,
        stateClass: Class<*>,
        private val drawables: Array<Array<IntArray>>,
        private val hasTintAssets: Boolean,
    ) {
        private val context = XposedHelpers.findField(controllerClass, "mContext")
        private val currentState = XposedHelpers.findField(viewClass, "mState")
        private val primaryImage = XposedHelpers.findField(viewClass, "mMobile")
        private val secondaryImage = XposedHelpers.findField(viewClass, "mSmallRoaming")
        private val roamingImage = XposedHelpers.findField(viewClass, "mMobileRoaming")
        private val hdImage = XposedHelpers.findField(viewClass, "mSmallHd")
        private val light = XposedHelpers.findField(viewClass, "mLight")
        private val useTint = XposedHelpers.findField(viewClass, "mUseTint")
        private val strength = XposedHelpers.findField(stateClass, "strengthId")
        private val subId = XposedHelpers.findField(stateClass, "subId")
        private val visible = XposedHelpers.findField(stateClass, "visible")
        private val airplane = XposedHelpers.findField(stateClass, "airplane")
        private val dataIndicators = MobileDataIndicators(stateClass)
        private val levels = SparseIntArray()
        private var resources: Resources? = null
        private var primarySubId = INVALID_SUBSCRIPTION_ID
        private var secondaryLevel = 0

        val capturePair = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                val states = callback.getArg(1) as List<*>
                if (states.size != 2) {
                    primarySubId = INVALID_SUBSCRIPTION_ID
                    return
                }
                val res = resources ?: (context.get(callback.getThisObject()) as Context).resources.also { res ->
                    for (level in 0 until SIGNAL_LEVEL_COUNT) {
                        levels.put(res.getIdentifier("stat_sys_signal_$level", "drawable", "com.android.systemui"), level)
                    }
                    levels.put(res.getIdentifier("stat_sys_signal_null", "drawable", "com.android.systemui"), 0)
                    resources = res
                }
                val primary = requireNotNull(states[0])
                val secondary = requireNotNull(states[1])
                secondaryLevel = getSignalLevel(res, strength.getInt(secondary), levels)
                primarySubId = subId.getInt(primary)
                visible.setBoolean(secondary, false)
                dataIndicators.copyIfConnected(secondary, primary)
            }
        }

        val afterSubscriptionsChanged = object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (primarySubId == INVALID_SUBSCRIPTION_ID || callback.getThrowable() != null) return
                // setSubs may publish the old list before removing its views, then return without publishing another list.
                if ((callback.getArg(0) as List<*>).size != 2) primarySubId = INVALID_SUBSCRIPTION_ID
            }
        }

        private fun isPrimary(state: Any): Boolean =
            primarySubId != INVALID_SUBSCRIPTION_ID && subId.getInt(state) == primarySubId &&
                visible.getBoolean(state) && !airplane.getBoolean(state)

        private fun updateVisibility(view: Any?, state: Any) {
            if (!isPrimary(state)) return
            (hdImage.get(view) as ImageView?)?.visibility = View.GONE
            (secondaryImage.get(view) as ImageView?)?.visibility = View.VISIBLE
        }

        val stateUpdate = object : MethodHook() {
            private var initAction = false

            override fun before(callback: BeforeHookCallback) {
                if (callback.getMember().name != "updateState") {
                    initAction = primarySubId != INVALID_SUBSCRIPTION_ID && currentState.get(callback.getThisObject()) == null
                }
            }

            override fun after(callback: AfterHookCallback) {
                if (callback.getMember().name == "updateState") {
                    if (primarySubId == INVALID_SUBSCRIPTION_ID || callback.getThrowable() != null) return
                    val state = callback.getArg(0) ?: return
                    updateVisibility(callback.getThisObject(), state)
                    return
                }
                val wasInitializing = initAction
                initAction = false
                if (primarySubId == INVALID_SUBSCRIPTION_ID || callback.getThrowable() != null) return
                val view = callback.getThisObject() as View
                if (wasInitializing) {
                    val state = callback.getArg(0) ?: return
                    updateVisibility(view, state)
                } else {
                    refreshSecondary(view)
                }
            }
        }

        private fun colorMode(view: View, isLight: Boolean): Int = when {
            hasTintAssets && useTint.getBoolean(view) -> TINT
            isLight -> LIGHT
            else -> DARK
        }

        private fun refreshSecondary(view: View) {
            val displayed = view.getTag(dualSignalLevelTag) as? Int ?: return
            val level = secondaryLevel
            if (displayed == level) return
            val state = currentState.get(view) ?: return
            if (!isPrimary(state)) return
            val secondary = secondaryImage.get(view) as ImageView? ?: return
            val drawable = drawables[SECONDARY_ROW][level][colorMode(view, light.getBoolean(view))]
            if (drawable == 0) return
            // Equal primary states bypass native drawing. Replace only the changed lower row.
            secondary.setImageResource(drawable)
            view.setTag(dualSignalLevelTag, level)
        }

        // Preserve the final drawable write for paired SIMs when the dots style also hooks this method.
        val drawAfterDarkness = object : MethodHook(XposedInterface.PRIORITY_HIGHEST) {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val res = resources ?: return
                val view = callback.getThisObject() as View
                val state = currentState.get(view) ?: return
                if (!isPrimary(state)) return
                val primary = primaryImage.get(view) as ImageView? ?: return
                val secondary = secondaryImage.get(view) as ImageView? ?: return
                val isLight = light.getBoolean(view)
                val mode = colorMode(view, isLight)
                val primaryLevel = getSignalLevel(res, strength.getInt(state), levels)
                val level = secondaryLevel
                val primaryDrawable = drawables[PRIMARY_ROW][primaryLevel][mode]
                val secondaryDrawable = drawables[SECONDARY_ROW][level][mode]
                if (primaryDrawable == 0 || secondaryDrawable == 0) return
                primary.setImageResource(primaryDrawable)
                secondary.setImageResource(secondaryDrawable)
                val tint = (roamingImage.get(view) as ImageView?)?.imageTintList
                    ?: if (isLight) DUAL_SIGNAL_WHITE_TINT else DUAL_SIGNAL_BLACK_TINT
                primary.imageTintList = tint
                secondary.imageTintList = tint
                view.setTag(dualSignalLevelTag, level)
            }
        }
    }

    fun install(lpparam: PackageReadyParam) {
        val loader = lpparam.classLoader
        val mobileView = XposedHelpers.findClass(MOBILE_VIEW_CLASS, loader)
        val mobileState = XposedHelpers.findClass(MOBILE_ICON_STATE_CLASS, loader)
        val iconController = XposedHelpers.findClass("com.android.systemui.statusbar.phone.StatusBarIconControllerImpl", loader)
        val signalPolicy = XposedHelpers.findClass("com.android.systemui.statusbar.phone.MiuiStatusBarSignalPolicy", loader)
        val application = XposedHelpers.findClass("com.android.systemui.SystemUIApplication", loader)

        val colorModeList = arrayOf("", "dark", "tint")
        val dualSignalResIds = Array(2) { Array(SIGNAL_LEVEL_COUNT) { IntArray(colorModeList.size) } }
        val selectedIconStyle = MainModule.mPrefs.getString("system_statusbar_dualsimin2rows_style", "")
        val hasTintAssets = selectedIconStyle != "theme"
        val binding = DualRowSignalBinding(iconController, mobileView, mobileState, dualSignalResIds, hasTintAssets)

        val prepareAssets = object : MethodHook() {
            private var isHooked = false
            override fun after(callback: AfterHookCallback) {
                if (!isHooked && callback.getThrowable() == null) {
                    isHooked = true
                    val mContext = (callback.getThisObject() as Context).applicationContext
                    val modRes = ModuleHelper.getModuleRes(mContext)
                    for (slotIndex in dualSignalResIds.indices) {
                        val slot = slotIndex + 1
                        for (lvl in 0 until SIGNAL_LEVEL_COUNT) {
                            for ((colorModeIndex, colorMode) in colorModeList.withIndex()) {
                                if (hasTintAssets || colorMode != "tint") {
                                    val dualIconResName = "statusbar_signal_${slot}_${lvl}" + (if (colorMode.isNotEmpty()) "_$colorMode" else "") + (if (selectedIconStyle.isNotEmpty()) "_$selectedIconStyle" else "")
                                    val iconResId = modRes.getIdentifier(dualIconResName, "drawable", Helpers.modulePkg)
                                    dualSignalResIds[slotIndex][lvl][colorModeIndex] =
                                        MainModule.getResourceHooks().addFakeResource(dualIconResName, iconResId, "drawable")
                                }
                            }
                        }
                    }
                }
            }
        }

        val entries = mutableListOf(
            application.getDeclaredMethod("onCreate") to prepareAssets,
            iconController.getDeclaredMethod("setMobileIcons", String::class.java, List::class.java) to binding.capturePair,
            signalPolicy.getDeclaredMethod("setSubs", List::class.java) to binding.afterSubscriptionsChanged,
            mobileView.getDeclaredMethod("applyMobileState", mobileState) to binding.stateUpdate,
            mobileView.getDeclaredMethod("updateState", mobileState) to binding.stateUpdate,
            // The ROM's onDarkChanged ends here after writing the native tint and drawables.
            mobileView.getDeclaredMethod("applyDarknessInternal") to binding.drawAfterDarkness,
        )

        val rightMargin = MainModule.mPrefs.getInt("system_statusbar_dualsimin2rows_rightmargin", 0)
        val leftMargin = MainModule.mPrefs.getInt("system_statusbar_dualsimin2rows_leftmargin", 0)
        val iconScale = MainModule.mPrefs.getInt("system_statusbar_dualsimin2rows_scale", DEFAULT_ICON_SCALE)
        val verticalOffset = MainModule.mPrefs.getInt("system_statusbar_dualsimin2rows_verticaloffset", DEFAULT_VERTICAL_OFFSET)
        if (rightMargin > 0 || leftMargin > 0 || iconScale != DEFAULT_ICON_SCALE || verticalOffset != DEFAULT_VERTICAL_OFFSET) {
            val initHook = object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    val mobileView = callback.getThisObject() as LinearLayout
                    val inited = mobileView.getTag(layoutInitializedTag)
                    if (inited == null) {
                        mobileView.setTag(layoutInitializedTag, true)
                    } else {
                        return
                    }
                    val rightSpacing = HookUtils.dp2px(rightMargin * 0.5f).toInt()
                    val leftSpacing = HookUtils.dp2px(leftMargin * 0.5f).toInt()
                    mobileView.setPadding(leftSpacing, 0, rightSpacing, 0)
                    val mMobile = XposedHelpers.getObjectField(callback.getThisObject(), "mMobile") as View
                    if (verticalOffset != DEFAULT_VERTICAL_OFFSET) {
                        val marginTop = HookUtils.dp2px((verticalOffset - DEFAULT_VERTICAL_OFFSET) * 0.5f)
                        val mobileIcon = mMobile.parent as FrameLayout
                        mobileIcon.translationY = marginTop
                    }
                    if (iconScale != DEFAULT_ICON_SCALE) {
                        val mSmallRoaming = XposedHelpers.getObjectField(callback.getThisObject(), "mSmallRoaming") as View
                        val layoutParams = mMobile.layoutParams as FrameLayout.LayoutParams?
                            ?: FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, HookUtils.dp2px(2.0f * iconScale).toInt())
                        layoutParams.height = HookUtils.dp2px(2.0f * iconScale).toInt()
                        layoutParams.gravity = Gravity.CENTER
                        mMobile.layoutParams = layoutParams
                        mSmallRoaming.layoutParams = layoutParams
                    }
                }
            }
            entries += mobileView.getDeclaredMethod("setDripEnd", Boolean::class.javaPrimitiveType) to initHook
        }
        check(PreparedHookBatch().install(entries).isActive)

        if (!MainModule.mPrefs.getBoolean("system_statusbar_mobiletype_single")) {
            MainModule.getResourceHooks().setThemeValueReplacement("com.android.systemui", "dimen", "status_bar_mobile_type_half_to_top_distance", 3)
            MainModule.getResourceHooks().setThemeValueReplacement("com.android.systemui", "dimen", "status_bar_mobile_left_inout_over_strength", 0)
            MainModule.getResourceHooks().setThemeValueReplacement("com.android.systemui", "dimen", "status_bar_mobile_type_middle_to_strength_start", -0.4f)
        }
    }
}
