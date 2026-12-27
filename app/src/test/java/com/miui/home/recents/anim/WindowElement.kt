package com.miui.home.recents.anim

import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import com.android.systemui.shared.recents.system.RemoteAnimationTargetCompat as Target
import com.miui.home.launcher.Launcher
import com.miui.home.recents.util.ClipAnimationHelper
import com.miui.home.recents.util.RectFSpringAnim
import com.miui.home.recents.util.RemoteAnimationTargetSet
import com.miui.home.recents.views.TaskView

class RectFParams(val targetApps: RemoteAnimationTargetSet?,val startRect: RectF,val targetRect: RectF,
    val startRadius: Float,val endRadius: Float,val startAlpha: Float,val endAlpha: Float,
    val animType: RectFSpringAnim.AnimType,val ignoreIcon: Boolean,val showTask: Boolean,val isQuickSwitchMode: Boolean,
    val targetView: View?,val animListener: RectFSpringAnim.RectFSpringAnimListener?,val clipAnimationHelper: ClipAnimationHelper?,val clearLastListener: Boolean,
    val currentDisplayRotation: Int,val homeRotation: Int,val needFinishOnAnimEnd: Boolean,
    val currentTaskIndex: Int,val isSplitModeBack: Boolean,val isUseTranslucentAnim: Boolean)

class WindowElement {
    @JvmField var currentRectFParams: RectFParams?=null
    @JvmField val mAnim=RectFSpringAnim()
    fun animTo(value: Any) { currentRectFParams=value as RectFParams }
    fun updateElementValue(a: Float,b: RectF,c: Float,d: Float,e: Boolean,f: Rect,g: RectF) {}
}

class AllElementParams
class WindowAnimParamsProvider {
    fun getClosingWindowToRecentAnimParams(launcher: Launcher,apps: Array<Target>,others: Array<Target>): AllElementParams =
        error("Only the closing signature is used")
}

class TaskViewsElement {
    fun updateTaskView(view: TaskView,index: Int,rect: RectF,width: Int,height: Int,gap: Float,bend: Float,
        animate: Boolean,x: Float,y: Float,end: Runnable,scale: Float,progress: Float,quickSwitch: Boolean,
        rotation: Int,alpha: Float,mode: Int,insets: Rect)=Unit
}
