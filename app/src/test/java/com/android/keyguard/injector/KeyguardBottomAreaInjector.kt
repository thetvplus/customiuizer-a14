package com.android.keyguard.injector

import android.content.Context
import android.graphics.drawable.Drawable
import android.widget.FrameLayout
import android.widget.ImageView
import org.robolectric.RuntimeEnvironment

/** The panel sets click listeners when binding the layout. updateIcons does not recreate them. */
class KeyguardBottomAreaInjector {
    @JvmField val mContext: Context = RuntimeEnvironment.getApplication()
    @JvmField var mLeftButton: ImageView? = Button(mContext)
    @JvmField var mRightButton: ImageView? = Button(mContext)
    @JvmField var mBottomIconRectIsDeep = false
    var iconRefreshes = 0
    var leftRefreshes = 0
    var onRefresh: () -> Unit = {}

    init {
        val layout = FrameLayout(mContext)
        layout.addView(mLeftButton)
        layout.addView(mRightButton)
    }

    fun updateIcons() {
        iconRefreshes++
        onRefresh()
    }

    fun updateLeftIcon() { leftRefreshes++ }
    fun updateRightIcon() = Unit
    fun updateRightAffordanceViewLayoutVisibility() = Unit

    class Button(context: Context) : ImageView(context) {
        var radius = 0f
        fun setImageDrawable(image: Drawable, animate: Boolean) {
            check(!animate)
            setImageDrawable(image)
        }
        fun getCircleRadius() = radius
        fun setCircleRadiusWithoutAnimation(value: Float) { radius = value }
    }
}
