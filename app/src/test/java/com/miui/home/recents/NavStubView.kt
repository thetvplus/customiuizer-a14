package com.miui.home.recents

import android.graphics.RectF
import android.view.MotionEvent
import com.android.systemui.shared.recents.system.RemoteAnimationTargetCompat as Target
import com.miui.home.recents.util.ClipAnimationHelper
import com.miui.home.recents.util.ClipAnimationHelper.TransformParams
import com.miui.home.recents.util.MultiAnimationEndDetector
import com.miui.home.recents.util.RectFSpringAnim
import com.miui.home.recents.util.RemoteAnimationTargetSet
import com.miui.home.recents.views.RecentsView
import com.miui.home.recents.views.TaskView

class NavStubView {
    var mPer=.3f
    var mWindowMode=2
    var mAppToRecentsAnim2: RectFSpringAnim?=null
    fun isQuickSwitchMode()=false
    fun modifyTransformVisible(tasks: ArrayList<*>)=Unit
    fun performAppToRecents(animate: Boolean)=Unit
    fun getCurrentWindowMode(event: MotionEvent,a: Boolean,b: Boolean,c: Boolean)=mWindowMode
    fun performAppToApp(index: Int)=Unit
    fun performHalfAppToHalfApp(index: Int)=Unit
    fun updateTaskView(view: TaskView,index: Int,rect: RectF,width: Int,height: Int,gap: Float,bend: Float,
        animate: Boolean,x: Float,y: Float,end: Runnable)=Unit
}

class QuickstepAppTransitionManagerImpl {
    fun startClosingWindowToRecentsAnimators(apps: Array<Target>,others: Array<Target>,end: MultiAnimationEndDetector): RectFSpringAnim =
        error("No window animation")
}

object TaskViewUtils {
    @JvmStatic fun createSpringAnim(recents: RecentsView,view: TaskView,params: TransformParams,clip: ClipAnimationHelper,
        targets: RemoteAnimationTargetSet,from: RectF,to: RectF,x: Float,y: Float,opening: Boolean,mode: Int): RectFSpringAnim =
        error("No window animation")
    @JvmStatic fun `lambda$createSpringAnim$0`(view: TaskView,progress: Float,horizontal: Boolean,mode: Int,
        recents: RecentsView,start: RectF,current: RectF)=Unit
    @JvmStatic fun `lambda$createSpringAnim$1`(params: TransformParams,clip: ClipAnimationHelper,targets: RemoteAnimationTargetSet,
        a: Boolean,b: Boolean,mode: Int,c: Boolean,view: TaskView,d: Boolean,recents: RecentsView,from: RectF,
        e: Boolean,to: RectF,progress: Float,x: Float,y: Float)=Unit
}
