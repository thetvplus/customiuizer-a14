package com.miui.home.recents.util

import android.animation.Animator
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import com.android.systemui.shared.recents.system.RemoteAnimationTargetCompat as Target
import com.android.systemui.shared.recents.system.SyncRtSurfaceTransactionApplierCompat.SurfaceParams

class RemoteAnimationTargetSet
class MultiAnimationEndDetector

class ClipAnimationHelper {
    class TransformParams
    class TransformTimes
    val mSourceStackBounds=Rect()
    val mCurrentRectWithInsets=RectF()
    fun calculateSurfaceParams(app: Target,wallpaper: Target,other: Target,targets: RemoteAnimationTargetSet,
        mode: Int,from: TransformParams,to: TransformParams,index: Int,times: TransformTimes,opening: Boolean): SurfaceParams =
        error("Surface composition belongs to Launcher")
}

class RectFSpringAnim {
    enum class AnimType { OPEN_FROM_RECENTS,CLOSE_TO_RECENTS,CLOSE_TO_DRAG,CLOSE_TO_HOME }
    class RectFSpringAnimListener
    val start=RectF(100f,200f,700f,1400f)
    var reads=0
    fun getStartRect(): RectF { reads++;return start }
    fun startInGestureThread()=Unit
    fun startInMainThread()=Unit
    fun addAnimatorListener(listener: Animator.AnimatorListener)=Unit
    fun removeAnimatorListener(listener: Animator.AnimatorListener)=Unit
    fun isRunning()=false
    fun reset(from: RectF,to: RectF,x: Float,y: Float,startRadius: Float,endRadius: Float)=Unit
}

class SpringAnimationImpl(view: View) {
    private val x=SpringAnimation(view,DynamicAnimation.TRANSLATION_X)
    private val y=SpringAnimation(view,DynamicAnimation.TRANSLATION_Y)
    private val sx=SpringAnimation(view,DynamicAnimation.SCALE_X)
    private val sy=SpringAnimation(view,DynamicAnimation.SCALE_Y)
    private val alpha=SpringAnimation(view,DynamicAnimation.ALPHA)
    fun getTranslationXSpringAnim()=x
    fun getTranslationYSpringAnim()=y
    fun getScaleXSpringAnim()=sx
    fun getScaleYSpringAnim()=sy
    private val all by lazy { listOf(x,y,sx,sy,alpha) }
    fun getAllSpringAnim()=all
}
