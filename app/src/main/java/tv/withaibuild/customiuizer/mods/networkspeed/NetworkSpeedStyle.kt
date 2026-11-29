package tv.withaibuild.customiuizer.mods.networkspeed

import android.content.res.Resources
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.ResourceHooks
import tv.withaibuild.customiuizer.mods.utils.StatusBarTextFit
import tv.withaibuild.customiuizer.mods.utils.StatusbarViewMaths
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

internal fun resolveNetSpeedLineSpacing(
    fontSize: Int,
    adjustmentPercent: Int
): Float {
    val baseSpacing =
        if (fontSize > 17) 0.85f
        else 0.90f

    val adjustment = adjustmentPercent.coerceIn(70, 130)

    return baseSpacing * adjustment / 100f
}

internal fun resolveNetSpeedTypefaceStyle(baseStyle: Int, bold: Boolean): Int =
    if (bold) baseStyle or Typeface.BOLD else baseStyle and Typeface.BOLD.inv()

/** Converts [dp] to physical pixels using the current [Resources] display metrics. */
private fun Resources.dp2px(dp: Float): Float =
    dp * getDisplayMetrics().density

internal object NetworkSpeedStyle {
    private val viewInitedTag = ResourceHooks.getFakeResId("view_inited_tag")

    /** Additional instance field key for the last full [NetSpeedTextStyleSnapshot] id applied to a view. */
    private const val NETSPEED_LAST_FULL_STYLE_SNAPSHOT_ID = "netspeed_last_full_style_snapshot_id"

    private object ViewTags {
        val numberViewTag = ResourceHooks.getFakeResId("netspeed_number_view")
        val unitViewTag = ResourceHooks.getFakeResId("netspeed_unit_view")
        val typefaceStateTag = ResourceHooks.getFakeResId("netspeed_typeface_state")
        val originalStyleStateTag = ResourceHooks.getFakeResId("netspeed_original_style_state")
    }

    internal class NetSpeedTypefaceState(var base: Typeface? = null, var target: Typeface? = null)

    /**
     * Immutable snapshot of the original, system-provided style state of a
     * NetworkSpeedView and its number/unit TextViews. It deliberately holds no
     * strong references to any View, Context, Resources, controller, parent or
     * LayoutParams instance; only the primitive/value fields required to restore
     * the original appearance are kept.
     */
    internal data class NetSpeedOriginalStyleState(
        val parentTranslationY: Float,
        val parentPaddingStart: Int,
        val parentPaddingTop: Int,
        val parentPaddingEnd: Int,
        val parentPaddingBottom: Int,
        val numberTextSizePx: Float,
        val numberGravity: Int,
        val numberTextAlignment: Int,
        val numberSingleLine: Boolean,
        val numberMaxLines: Int,
        val numberLineSpacingExtra: Float,
        val numberLineSpacingMultiplier: Float,
        val numberLpWidth: Int,
        val numberLpHeight: Int,
        val numberLpWeight: Float,
        val numberLpGravity: Int,
        val numberLpLeftMargin: Int,
        val numberLpRightMargin: Int,
        val numberLpTopMargin: Int,
        val numberLpBottomMargin: Int,
        val numberLpMarginStart: Int,
        val numberLpMarginEnd: Int,
        val unitVisibility: Int,
        val unitTextSizePx: Float,
        val unitTextAlignment: Int,
    ) {
        companion object {
            fun capture(speedView: LinearLayout, numberText: TextView, unitText: TextView?): NetSpeedOriginalStyleState {
                val numberLp = numberText.layoutParams as? LinearLayout.LayoutParams
                return NetSpeedOriginalStyleState(
                    parentTranslationY = speedView.translationY,
                    parentPaddingStart = speedView.paddingStart,
                    parentPaddingTop = speedView.paddingTop,
                    parentPaddingEnd = speedView.paddingEnd,
                    parentPaddingBottom = speedView.paddingBottom,
                    numberTextSizePx = numberText.textSize,
                    numberGravity = numberText.gravity,
                    numberTextAlignment = numberText.textAlignment,
                    numberSingleLine = numberText.isSingleLine,
                    numberMaxLines = numberText.maxLines,
                    numberLineSpacingExtra = numberText.lineSpacingExtra,
                    numberLineSpacingMultiplier = numberText.lineSpacingMultiplier,
                    numberLpWidth = numberLp?.width ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                    numberLpHeight = numberLp?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                    numberLpWeight = numberLp?.weight ?: 0f,
                    numberLpGravity = numberLp?.gravity ?: 0,
                    numberLpLeftMargin = numberLp?.leftMargin ?: 0,
                    numberLpRightMargin = numberLp?.rightMargin ?: 0,
                    numberLpTopMargin = numberLp?.topMargin ?: 0,
                    numberLpBottomMargin = numberLp?.bottomMargin ?: 0,
                    numberLpMarginStart = numberLp?.marginStart ?: 0,
                    numberLpMarginEnd = numberLp?.marginEnd ?: 0,
                    unitVisibility = unitText?.visibility ?: View.GONE,
                    unitTextSizePx = unitText?.textSize ?: 0f,
                    unitTextAlignment = unitText?.textAlignment ?: View.TEXT_ALIGNMENT_GRAVITY,
                )
            }
        }
    }

    private fun getNetSpeedOriginalStyleState(
        speedView: LinearLayout,
        numberText: TextView,
        unitText: TextView?,
    ): NetSpeedOriginalStyleState {
        check(NetworkSpeedPreferences.styleEnabled) { "Net speed style state not installed" }
        val existing = speedView.getTag(ViewTags.originalStyleStateTag) as? NetSpeedOriginalStyleState
        if (existing != null) return existing
        val state = NetSpeedOriginalStyleState.capture(speedView, numberText, unitText)
        speedView.setTag(ViewTags.originalStyleStateTag, state)
        return state
    }

    private fun getNetSpeedNumberView(speedView: LinearLayout): TextView? {
        if (!NetworkSpeedPreferences.styleEnabled) return null
        val cached = speedView.getTag(ViewTags.numberViewTag) as? TextView
        if (cached != null) return cached
        val numberText = XposedHelpers.getObjectField(speedView, "mNetworkSpeedNumberText") as? TextView ?: return null
        speedView.setTag(ViewTags.numberViewTag, numberText)
        return numberText
    }

    private fun getNetSpeedUnitView(speedView: LinearLayout): TextView? {
        if (!NetworkSpeedPreferences.styleEnabled) return null
        val cached = speedView.getTag(ViewTags.unitViewTag) as? TextView
        if (cached != null) return cached
        val unitText = XposedHelpers.getObjectField(speedView, "mNetworkSpeedUnitText") as? TextView ?: return null
        speedView.setTag(ViewTags.unitViewTag, unitText)
        return unitText
    }

    private fun TextView.applyTextStyle(snapshot: NetSpeedTextStyleSnapshot, originalSizePx: Float, originalAlignment: Int) {
        if (snapshot.fontSize > DEFAULT_NETWORK_SPEED_FONT_SIZE) {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, snapshot.fontSize * 0.5f)
        } else {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, originalSizePx)
        }
        textAlignment = when {
            snapshot.align <= 1 -> originalAlignment
            snapshot.align == 3 -> View.TEXT_ALIGNMENT_CENTER
            snapshot.align == 4 -> View.TEXT_ALIGNMENT_TEXT_END
            else -> View.TEXT_ALIGNMENT_TEXT_START
        }
    }

    private fun ensureNetSpeedTypeface(textView: TextView, bold: Boolean) {
        if (!NetworkSpeedPreferences.styleEnabled) return
        val state = textView.getTag(ViewTags.typefaceStateTag) as? NetSpeedTypefaceState
            ?: NetSpeedTypefaceState().also { textView.setTag(ViewTags.typefaceStateTag, it) }

        val current = textView.typeface
        if (state.target != null && current === state.target && textView.paint.isFakeBoldText == bold) return

        if (state.target != null && current !== state.target) {
            state.base = current
            state.target = null
        }

        if (state.base == null) state.base = current

        val base = state.base
        val targetStyle = resolveNetSpeedTypefaceStyle(base?.style ?: 0, bold)
        val target = Typeface.create(base, targetStyle)
        textView.typeface = target
        textView.paint.isFakeBoldText = bold
        state.target = target
    }

    /**
     * Applies the network-speed text style to [speedView].
     *
     * The native baseline is captured once per view. A failed apply leaves the snapshot
     * incomplete so the next native update can retry. Steady text updates with the same
     * snapshot return before reading the children or calling setters.
     */
    internal fun applyNetSpeedTextStyle(speedView: LinearLayout, snapshot: NetSpeedTextStyleSnapshot) {
        if (speedView.tag as? String == "slot_text_icon") return

        val lastFullId = XposedHelpers.getAdditionalInstanceField(speedView, NETSPEED_LAST_FULL_STYLE_SNAPSHOT_ID) as? Long
        if (lastFullId == snapshot.id) return

        val numberText = getNetSpeedNumberView(speedView) ?: return
        val unitText = getNetSpeedUnitView(speedView)
        val speedStyle = snapshot.speedStyle
        val bold = snapshot.bold

        // Guard: the original baseline cannot be captured before the framework has attached a real
        // LinearLayout.LayoutParams to the number view.  Creating a guessed LP here would poison
        // the per-view baseline and prevent correct custom->default reversibility.
        if (numberText.layoutParams == null) return

        val resources = speedView.resources
        val original = getNetSpeedOriginalStyleState(speedView, numberText, unitText)
        val fontSize = snapshot.fontSize
        val fixedWidth = snapshot.fixedWidth
        val singleOrDual = speedStyle == NetworkSpeedMode.UPLOAD_AND_DOWNLOAD || speedStyle == NetworkSpeedMode.SINGLE_ROW
        var layoutParamsReady = true

        try {
            // Parent (speedView)
            val translationY = if (snapshot.verticalOffset == 8) {
                original.parentTranslationY
            } else {
                resources.dp2px((snapshot.verticalOffset - 8) * 0.5f)
            }
            speedView.translationY = translationY

            val start = if (snapshot.leftMargin != 0) {
                resources.dp2px(snapshot.leftMargin * 0.5f).toInt()
            } else {
                original.parentPaddingStart
            }
            val end = if (snapshot.rightMargin != 0) {
                resources.dp2px(snapshot.rightMargin * 0.5f).toInt()
            } else {
                original.parentPaddingEnd
            }
            speedView.setPaddingRelative(start, original.parentPaddingTop, end, original.parentPaddingBottom)

            // Number TextView
            numberText.applyTextStyle(snapshot, original.numberTextSizePx, original.numberTextAlignment)

            numberText.gravity = if (singleOrDual) {
                Gravity.CENTER_VERTICAL or Gravity.START
            } else {
                original.numberGravity
            }

            when (speedStyle) {
                NetworkSpeedMode.UPLOAD_AND_DOWNLOAD -> {
                    numberText.setSingleLine(false)
                    numberText.maxLines = 2
                    numberText.setLineSpacing(0f, resolveNetSpeedLineSpacing(fontSize, snapshot.adjustment))
                }
                else -> {
                    numberText.setSingleLine(original.numberSingleLine)
                    numberText.maxLines = original.numberMaxLines
                    numberText.setLineSpacing(original.numberLineSpacingExtra, original.numberLineSpacingMultiplier)
                }
            }

            // Number LayoutParams
            val currentNumberLp = numberText.layoutParams
            val lpRequired = singleOrDual || fixedWidth > 10
            val canSetLp = currentNumberLp == null || currentNumberLp is LinearLayout.LayoutParams
            if (canSetLp) {
                val numberLp = LinearLayout.LayoutParams(
                    if (fixedWidth > 10) numberText.resources.dp2px(fixedWidth.toFloat()).toInt() else original.numberLpWidth,
                    if (singleOrDual) ViewGroup.LayoutParams.MATCH_PARENT else original.numberLpHeight
                )
                // Explicitly set width/height in case the stub LayoutParams constructor is a no-op
                // in unit tests; the real Android constructor also sets them, so this is harmless.
                numberLp.width = if (fixedWidth > 10) numberText.resources.dp2px(fixedWidth.toFloat()).toInt() else original.numberLpWidth
                numberLp.height = if (singleOrDual) ViewGroup.LayoutParams.MATCH_PARENT else original.numberLpHeight
                numberLp.weight = original.numberLpWeight
                numberLp.gravity = original.numberLpGravity
                numberLp.leftMargin = original.numberLpLeftMargin
                numberLp.rightMargin = original.numberLpRightMargin
                numberLp.topMargin = if (singleOrDual) 0 else original.numberLpTopMargin
                numberLp.bottomMargin = if (singleOrDual) 0 else original.numberLpBottomMargin
                numberLp.marginStart = original.numberLpMarginStart
                numberLp.marginEnd = original.numberLpMarginEnd
                numberText.layoutParams = numberLp
            } else if (lpRequired) {
                layoutParamsReady = false
            }

            // Unit TextView
            unitText?.let { unit ->
                if (speedStyle == NetworkSpeedMode.NATIVE) {
                    unit.visibility = original.unitVisibility
                    unit.applyTextStyle(snapshot, original.unitTextSizePx, original.unitTextAlignment)
                } else {
                    unit.visibility = View.GONE
                }
            }

            ensureNetSpeedTypeface(numberText, bold)
            if (speedStyle == NetworkSpeedMode.NATIVE) {
                unitText?.let { ensureNetSpeedTypeface(it, bold) }
            }

            if (speedView.height > 0) {
                val netSpeedLines = if (speedStyle == NetworkSpeedMode.UPLOAD_AND_DOWNLOAD) 2 else 1
                StatusBarTextFit.enableShrinkToFit(
                    numberText,
                    netSpeedLines,
                    numberText.lineSpacingMultiplier,
                )
                val clamped = StatusbarViewMaths.clampVerticalOffsetPx(
                    speedView.translationY,
                    speedView.height,
                    numberText.height,
                )
                if (clamped != speedView.translationY) {
                    speedView.translationY = clamped
                }
            }

            if (layoutParamsReady) {
                speedView.setTag(viewInitedTag, true)
                XposedHelpers.setAdditionalInstanceField(speedView, NETSPEED_LAST_FULL_STYLE_SNAPSHOT_ID, snapshot.id)
            }
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            XposedHelpers.log("applyNetSpeedTextStyle", "Non-fatal error applying snapshot ${snapshot.id}: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    /**
     * Handles `NetworkSpeedView.setNetworkSpeed` per tick. Always requests a full style apply;
     * [applyNetSpeedTextStyle] short-circuits when the same snapshot is already applied, so the
     * common per-second path performs zero full-style setters and never touches the text content.
     */
    private fun onNetworkSpeedValueSet(speedView: LinearLayout) {
        if (speedView.tag as? String == "slot_text_icon") return
        val snapshot = NetworkSpeedPreferences.styleSnapshot()
        applyNetSpeedTextStyle(speedView, snapshot)
    }

    /**
     * Reconciles the typeface after the native font/density update or the clock style is applied.
     *
     * Records the new base typeface, restores the network-speed typeface and fake-bold state,
     * and invalidates the cached full-style snapshot id on the parent.  The original style
     * baseline is intentionally left in place: it was captured once for this NetworkSpeedView
     * and must survive for the lifetime of the view.  This ensures the next full apply re-applies
     * the custom NetworkSpeed style while still being able to restore the true stock baseline.
     */
    internal fun onNetworkSpeedTextAppearanceChanged(
        textView: TextView,
        parentLayout: LinearLayout? = textView.parent as? LinearLayout,
    ) {
        if (!NetworkSpeedPreferences.styleEnabled) return
        val state = textView.getTag(ViewTags.typefaceStateTag) as? NetSpeedTypefaceState ?: return
        val parent = parentLayout ?: return

        state.base = textView.typeface
        state.target = null
        val snapshot = NetworkSpeedPreferences.styleSnapshot()
        ensureNetSpeedTypeface(textView, snapshot.bold)

        XposedHelpers.removeAdditionalInstanceField(parent, NETSPEED_LAST_FULL_STYLE_SNAPSHOT_ID)
    }

    /**
     * Handles `NetworkSpeedView.onFinishInflate`. Creates the typeface state tags and either
     * applies the full custom style directly or first applies a system clock-style text appearance
     * and reconciles the typeface. In the useClockStyle path the full
     * NetworkSpeed custom style is still applied afterwards, so the captured baseline is the
     * clock-styled appearance while the final visible state is the custom NetworkSpeed style.
     */
    internal fun onNetworkSpeedViewInflated(speedView: LinearLayout) {
        if (speedView.tag as? String == "slot_text_icon") return
        if (speedView.getTag(viewInitedTag) != null) return

        if (!NetworkSpeedPreferences.styleEnabled) return
        val numberText = getNetSpeedNumberView(speedView) ?: return
        val unitText = getNetSpeedUnitView(speedView)

        numberText.getTag(ViewTags.typefaceStateTag) as? NetSpeedTypefaceState
            ?: NetSpeedTypefaceState().also { numberText.setTag(ViewTags.typefaceStateTag, it) }
        unitText?.let { view ->
            view.getTag(ViewTags.typefaceStateTag) as? NetSpeedTypefaceState
                ?: NetSpeedTypefaceState().also { view.setTag(ViewTags.typefaceStateTag, it) }
        }

        val snapshot = NetworkSpeedPreferences.styleSnapshot()
        val useClockStyle = MainModule.mPrefs.getBoolean("system_netspeed_use_clock_style")
        if (useClockStyle) {
            val styleId = speedView.resources.getIdentifier("TextAppearance.StatusBar.Clock", "style", "com.android.systemui")
            if (styleId != 0) {
                numberText.setTextAppearance(styleId)
                onNetworkSpeedTextAppearanceChanged(numberText, speedView)
                if (snapshot.speedStyle == NetworkSpeedMode.NATIVE && unitText != null) {
                    unitText.setTextAppearance(styleId)
                    onNetworkSpeedTextAppearanceChanged(unitText, speedView)
                }
            }
        }

        applyNetSpeedTextStyle(speedView, snapshot)
    }

    internal fun onNetworkSpeedDensityChanged(speedView: LinearLayout) {
        if (!NetworkSpeedPreferences.styleEnabled) return
        // The tagged children were prepared during inflation. Other NetworkSpeedView uses
        // (including the synthetic status icons) have no style state to restore.
        (speedView.getTag(ViewTags.numberViewTag) as? TextView)?.let {
            onNetworkSpeedTextAppearanceChanged(it, speedView)
        }
        (speedView.getTag(ViewTags.unitViewTag) as? TextView)?.let {
            onNetworkSpeedTextAppearanceChanged(it, speedView)
        }
    }

    fun install(lpparam: PackageReadyParam) {
        NetworkSpeedPreferences.installStyle()

        val viewClass = "com.android.systemui.statusbar.views.NetworkSpeedView"
        ModuleHelper.findAndHookMethod(viewClass, lpparam.classLoader, "onDensityOrFontScaleChanged", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() != null) return
                val networkLayout = callback.getThisObject() as LinearLayout
                onNetworkSpeedDensityChanged(networkLayout)
            }
        })

        ModuleHelper.findAndHookMethod(viewClass, lpparam.classLoader, "setNetworkSpeed",
            String::class.java, String::class.java, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val networkLayout = callback.getThisObject() as? LinearLayout ?: return
                onNetworkSpeedValueSet(networkLayout)
            }
        })

        ModuleHelper.findAndHookMethod(viewClass, lpparam.classLoader, "onFinishInflate", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                val networkLayout = callback.getThisObject() as? LinearLayout ?: return
                onNetworkSpeedViewInflated(networkLayout)
            }
        })
    }
}
