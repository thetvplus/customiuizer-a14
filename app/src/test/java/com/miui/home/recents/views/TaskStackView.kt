package com.miui.home.recents.views

import android.animation.ObjectAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.util.ArraySet
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.android.systemui.shared.recents.model.Task
import com.android.systemui.shared.recents.model.TaskStack
import com.android.systemui.shared.recents.utilities.AnimationProps
import com.miui.home.recents.util.SpringAnimationImpl
import org.robolectric.RuntimeEnvironment

// These test-only host names let both Deck profiles resolve their full hook tables.
// Only calls exercised by a test model behavior. There is no launcher or hook loop.
class RecentsContainer(context: Context): FrameLayout(context) {
    var mRecentsContainerRotation=1
    fun updateRotation(rotation: Int) { mRecentsContainerRotation=rotation }
}

class RecentsView : FrameLayout(RuntimeEnvironment.getApplication()) {
    var mInOverviewState=true
    var mIsInSplitSelectState=false
    lateinit var mTaskStackView: TaskStackView
    fun setInOverviewState(active: Boolean) { mInOverviewState=active }
    fun initiateSplitSelect(task: Task,position: Int) { mIsInSplitSelectState=true }
    fun resetInitiatedSelect() { mIsInSplitSelectState=false }
    fun alignTaskViewWhenTaskLaunch(view: TaskView,from: RectF,to: RectF,progress: Float,alpha: Float)=Unit
    fun alignTaskViewWhenAppToRecent(view: TaskView,from: RectF,to: RectF,progress: Float,alpha: Float)=Unit
}

class TaskStackView(context: Context,val mLayoutAlgorithm: TaskStackLayoutAlgorithm) : FrameLayout(context) {
    val mTouchHandler=TaskStackViewTouchHandler()
    val mStackScroller: TaskStackViewScroller=TaskStackViewHorizontalScroller()
    var globalTransformCalls=0
    override fun transformMatrixToGlobal(matrix: Matrix) {
        globalTransformCalls++
        super.transformMatrixToGlobal(matrix)
    }
    fun updateTaskViewToTransform(view: TaskView,out: TaskViewTransform,timing: AnimationProps) {
        check(timing.isImmediate())
        with(out.rect) { view.layout(left.toInt(),top.toInt(),right.toInt(),bottom.toInt()) }
    }
    override fun onAttachedToWindow()=super.onAttachedToWindow()
    override fun onDetachedFromWindow()=super.onDetachedFromWindow()
    override fun onConfigurationChanged(config: Configuration)=super.onConfigurationChanged(config)
    override fun onInterceptTouchEvent(event: MotionEvent)=super.onInterceptTouchEvent(event)
    override fun onTouchEvent(event: MotionEvent)=super.onTouchEvent(event)
    fun isTouchPointInView(x: Float,y: Float,view: TaskView)=false
    fun isIgnoredTask(task: Task)=false
    fun updateLayoutStyle()=Unit
    fun changeTaskStackViewScrollAndTaskViewTranslation(delta: Float)=Unit
    fun getTaskViewWithoutHeaderRectF(task: Task): RectF=error("No native task bounds")
    fun onReturnViewToPool(view: TaskView)=Unit
    fun onPickUpViewFromPool(view: TaskView,task: Task,reused: Boolean)=Unit
}

open class TaskStackLayoutAlgorithm {
    var visual=true
    val mWindowRect=Rect(0,0,2400,1080)
    val mVisualRotationSystemInsets=Rect(90,0,30,40)
    val mTaskViewRectF=RectF(0f,0f,1100f,600f)
    val mTaskStackViewPaddingRect=Rect()
    var mNumStackTasks=4
    var mHorizontalGap=30f
    var mMinScrollP=-99f
    var mRecentsTaskViewHeaderHeight=52
    fun isLandscapeVisually()=visual
    fun update(stack: TaskStack,ignored: ArraySet<*>)=Unit
    fun getTaskViewWithoutHeaderRectF(index: Int,q: Float): RectF=error("No native task bounds")
    open fun getTaskViewTransform(task: Task,q: Float,out: TaskViewTransform): TaskViewTransform {
        out.rect.set(mTaskViewRectF)
        return out
    }
}

open class TaskStackViewsAlgorithmHorizontal : TaskStackLayoutAlgorithm() {
    var minimumCalls=0
    fun calculateMinScrollP(): Float { minimumCalls++; return -7f }
    fun getTaskViewTransform(index: Int,q: Float,out: TaskViewTransform)=Unit
}

class TaskViewTransform {
    val rect=RectF()
    var scale=1f
    var visible=false
    var translationZ=0f
    fun applyToTaskView(view: TaskView,animations: ArrayList<*>,props: AnimationProps,immediate: Boolean)=Unit
    fun copyFrom(other: TaskViewTransform)=Unit
    fun fillIn(view: TaskView)=Unit
    fun reset()=Unit
}

class TaskViewHeader : FrameLayout(RuntimeEnvironment.getApplication()) {
    val mIconView=ImageView(context)
    val mTitleView=TextView(context)
    val mLockedImageView=ImageView(context)
    init {
        addView(mIconView)
        addView(mTitleView)
        addView(mLockedImageView)
    }
}
class TaskViewThumbnail : View(RuntimeEnvironment.getApplication()) { var mCornerRadius=22 }
class TaskView : FrameLayout(RuntimeEnvironment.getApplication()) {
    var task=Task()
    var mFullscreenProgress=0f
    val header=TaskViewHeader()
    val thumbnail=TaskViewThumbnail()
    private val springs by lazy { SpringAnimationImpl(this) }
    var headerReads=0
    fun getHeaderView(): TaskViewHeader { headerReads++;return header }
    fun getThumbnailView()=thumbnail
    fun getSpringAnimationImpl()=springs
    fun setHeaderTranslationAndAlpha(x: Float,y: Float,alpha: Float)=Unit
    fun setChildrenViewAlpha(alpha: Float)=Unit
    fun onClick(view: View)=Unit
}

open class TaskStackViewScroller { var mStackScrollP=0f }
class TaskStackViewHorizontalScroller : TaskStackViewScroller() {
    fun fling(x: Float,y: Float,q: Float,a: Int,b: Int,c: Int,d: Int,e: Int,f: Int,g: Int,h: Int,i: Int)=Unit
    fun getNearestMotionlessScrollP(q: Float)=q
}

class TaskStackViewTouchHandler {
    val mCurrentTasks=ArrayList<Task>()
    val mCurrentTaskTransforms=ArrayList<TaskViewTransform>()
    val mFinalTaskTransforms=ArrayList<TaskViewTransform>()
    fun onInterceptTouchEvent(event: MotionEvent)=false
    fun findViewAtPoint(x: Float,y: Float): TaskView?=null
    fun updateTaskViewTransforms(progress: Float)=Unit
    fun onDragEnd(view: View)=Unit
    fun onChildSnappedBack(view: View,velocity: Float)=Unit
}

class VerticalSwipe { fun calculate(delta: Float)=Unit }
open class SwipeHelperForRecents {
    var mSwipeDirection=0
    val mVerticalSwipe=VerticalSwipe()
    fun getViewTranslationAnimator(view: View,distance: Float): ObjectAnimator=error("No swipe animation")
    fun onTouchEvent(event: MotionEvent)=false
    fun snapChild(view: View,velocity: Float)=Unit
}
class `TaskStackViewTouchHandler$1` : SwipeHelperForRecents() {
    fun onMoveUpdate(view: View,delta: Float,alpha: Float)=Unit
    fun prepareSnapBackAnimation(view: View,animator: Any)=Unit
}
