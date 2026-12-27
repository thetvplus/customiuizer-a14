package com.android.systemui.shared.recents.utilities

import android.animation.ValueAnimator

class AnimationProps {
    companion object { @JvmField val IMMEDIATE=AnimationProps() }
    fun isImmediate()=this===IMMEDIATE
    fun apply(property: Int, animator: ValueAnimator)=animator
}
