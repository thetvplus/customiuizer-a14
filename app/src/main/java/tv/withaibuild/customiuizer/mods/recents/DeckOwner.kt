package tv.withaibuild.customiuizer.mods.recents

import android.animation.ValueAnimator
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Matrix
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.util.SparseIntArray
import android.view.accessibility.AccessibilityManager
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.mods.utils.CleanupActions
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import java.util.IdentityHashMap
import java.lang.ref.WeakReference
import android.os.Handler
import android.os.Looper

internal class DeckFrame(val owner: DeckOwner,val rect: RectF,var index: Int,var scale: Float,var visible: Boolean,var z: Float,var depthScale: Float) {
    companion object {
        private val retired=Any()
        fun copy(source: Any,out: Any) {
            when(val value=XposedHelpers.getAdditionalInstanceField(source,DeckOwner.FRAME)) {
                is DeckFrame -> value.copyTo(out)
                retired -> XposedHelpers.setAdditionalInstanceField(out,DeckOwner.FRAME,retired)
                else -> XposedHelpers.removeAdditionalInstanceField(out,DeckOwner.FRAME)
            }
        }
        // A native transform without Deck metadata must still reach the launcher.
        inline fun current(transform: Any?,onRetired: () -> Unit = {}): DeckFrame? {
            val value=XposedHelpers.getAdditionalInstanceField(transform ?: return null,DeckOwner.FRAME)
            if(value is DeckFrame && !value.isRetired) return value
            if(value===retired || value is DeckFrame) onRetired()
            return null
        }
    }
    var generation=owner.geometryGeneration
    private val isRetired get()=owner.closed || generation!=owner.geometryGeneration
    fun copyTo(out: Any): Boolean {
        if(isRetired) {
            // Keep a marker without retaining the old owner: dropping metadata
            // alone lets native apply the stale LTRB with the new card matrix.
            XposedHelpers.setAdditionalInstanceField(out,DeckOwner.FRAME,retired)
            return false
        }
        if(!owner.allowed) { XposedHelpers.removeAdditionalInstanceField(out,DeckOwner.FRAME); return false }
        owner.putFrame(out,index,scale,visible,z,depthScale)
        return true
    }
}

/** One native gesture boundary shared by replacement stack owners, without holding Views. */
internal class DeckGestureBoundary { @Volatile var quickSwitching=false }

/** Native stack lifetime, algorithms, visible cards and finite transition ticket. */
internal class DeckOwner(val stack: ViewGroup,val api: DeckNativeApi,private val headerConfig: DeckHeaderConfig,
    private val radiusHandoff: DeckRadiusHandoff?,val container: View,
    private val gestureBoundary: DeckGestureBoundary) : View.OnLayoutChangeListener,ViewTreeObserver.OnPreDrawListener {
    companion object {
        const val OWNER="a14.recents.deck.owner"
        const val SCOPE="a14.recents.deck.scope"
        const val FRAME="a14.recents.deck.frame"
        const val CARD="a14.recents.deck.card"
        private const val WINDOWING_MODE_FREEFORM=5
    }
    class Card(val owner: DeckOwner,val geometry: DeckCardGeometry,val task: Any,val taskId: Int,var index: Int,val header: DeckHeaderOwner,var depthScale: Float,val shadow: DeckCardShadow) {
        val view get()=geometry.view
        val depth=owner.depthOrder.add(view,owner.depthIndex(taskId,index))
        init {
            geometry.onScaleChanged={ value -> header.pose(value,index,(value*depthScale-1f)/.12f,owner.current.landscape) }
            // Native entry can defer the first scale sample until after layout.
            geometry.onScaleChanged?.invoke(geometry.scale)
        }
        var animation: ValueAnimator?=null
        val windowInput=RectF()
        fun release() {
            val cleanup=CleanupActions()
            val previous=animation; animation=null
            cleanup.run { previous?.cancel() }
            cleanup.run { header.close() }
            cleanup.run { geometry.release() }
            cleanup.run { shadow.close() }
            cleanup.run { owner.depthOrder.remove(depth) }
            cleanup.finish()
        }
    }
    inner class Scope(val algorithm: Any) {
        val owner get()=this@DeckOwner
        var landscape=api.visualLandscape.invoke(algorithm) as Boolean
            private set
        fun refreshOrientation() {
            val next=api.visualLandscape.invoke(algorithm) as Boolean
            if(landscape==next) return
            landscape=next
            retireGeometry()
        }
        private var metrics: IosDeckGeometry?=null
        fun invalidateGeometry() { metrics=null }
        private var screenWidth=0f
        private var cardWidth=0f
        private var safeHeight=0f
        private var cardHeight=0f
        private var layoutLeft=0f
        private var layoutTop=0f
        private var layoutGap=1f
        private var layoutCount=0
        var contentHeader=0f
            private set
        var fullWidth=0f
            private set
        var fullHeight=0f
            private set
        val base get()=api.base.get(algorithm) as RectF
        val count get()=api.count.getInt(algorithm)
        val gap: Float get()=normalizedGap(base.width())
        private fun normalizedGap(width: Float): Float = 1f+api.gap.getFloat(algorithm)/width.coerceAtLeast(1f)
        fun geometryValid(): Boolean {
            val window=api.window.get(algorithm) as Rect
            val insets=api.visualInsets.get(algorithm) as Rect
            return !base.isEmpty && !window.isEmpty && window.width()>insets.left+insets.right &&
                window.height()>insets.top+insets.bottom && landscape==(window.width()>window.height())
        }
        fun write(index: Int,q: Float,out: Any): Boolean {
            val taskCount=count
            val deckAllowed=allowed
            if(!deckAllowed || index !in 0 until taskCount || !q.isFinite()) {
                XposedHelpers.removeAdditionalInstanceField(out,FRAME)
                if(!deckAllowed && geometryReady && !suspended) restoreCards()
                return false
            }
            val bounds=base
            val window=api.window.get(algorithm) as Rect
            val insets=api.visualInsets.get(algorithm) as Rect
            val usableWidth=(window.width()-insets.left-insets.right).toFloat()
            val usableHeight=(window.height()-insets.top-insets.bottom).toFloat()
            // Launcher may keep its physical window portrait and rotate the
            // RecentsContainer. All rectangles/insets here use native visual axes.
            if(bounds.isEmpty || window.isEmpty || usableWidth<=0f || usableHeight<=0f ||
                landscape!=(window.width()>window.height())) {
                XposedHelpers.removeAdditionalInstanceField(out,FRAME)
                retireGeometry()
                return false
            }
            if(metrics==null || screenWidth!=usableWidth || cardWidth!=bounds.width() || safeHeight!=usableHeight || cardHeight!=bounds.height()) {
                screenWidth=usableWidth; cardWidth=bounds.width(); safeHeight=usableHeight; cardHeight=bounds.height()
                metrics=IosDeckGeometry(screenWidth,cardWidth,stack.resources.displayMetrics.density,
                    DeckViewport.pageScale(screenWidth,safeHeight,cardWidth,cardHeight,headerConfig.cardPercent))
                contentHeader=api.headerHeight.getInt(algorithm).toFloat()
            }
            val model=metrics!!
            layoutGap=normalizedGap(bounds.width())
            layoutCount=taskCount
            val requested=-q/layoutGap
            val candidate=model.candidate(index,taskCount,requested)
            val presentation=model.presentationCursor(index,requested)
            val rect=api.rect.get(out) as RectF
            val nativeTop=(api.padding.get(algorithm) as Rect).top+window.top.toFloat()
            val top=DeckViewport.top(nativeTop,(window.top+insets.top).toFloat(),safeHeight,cardHeight,landscape)
            val left=model.left(index,presentation,(window.left+insets.left).toFloat())
            layoutLeft=(window.left+insets.left).toFloat(); layoutTop=top;fullWidth=window.width().toFloat();fullHeight=window.height().toFloat()
            rect.set(left,top,left+bounds.width(),top+bounds.height())
            val scale=model.scale(index,presentation)
            val visible=candidate && left+(bounds.width()*(1f+scale))*.5f>window.left-screenWidth*.25f &&
                left+(bounds.width()*(1f-scale))*.5f<window.right+screenWidth*.25f
            putFrame(out,index,scale,visible,1f/(index+1),model.baseWidth/(model.pageScale*model.width))
            return true
        }
        fun contentAt(index: Int,q: Float,out: RectF): Boolean {
            val model=metrics ?: return false
            if(index !in 0 until layoutCount || !q.isFinite()) return false
            val cursor=model.presentationCursor(index,-q/layoutGap)
            val left=model.left(index,cursor,layoutLeft)
            out.set(left,layoutTop,left+cardWidth,layoutTop+cardHeight)
            model.content(out,model.scale(index,cursor),contentHeader)
            return true
        }
        fun foregroundExit(index: Int,selected: Int,out: RectF): Boolean =
            contentAt(index,-selected*layoutGap,out)
        fun content(index: Int,q: Float,rect: RectF) {
            if(!allowed) return
            frozen[index]?.takeIf { transition!=0L && it.scroll==q }?.let {
                rect.set(it.rect); radiusHandoff?.capture(this@DeckOwner,transition,rect,it.scale); return
            }
            val model=metrics ?: return
            // Native getter already removed its header from the raw frame.
            val header=api.headerHeight.getInt(algorithm).toFloat()
            rect.top-=header
            // NavStubView queries its future q before changing the current scroll.
            // The raw rectangle and its depth scale must describe that same q.
            val scale=model.scale(index,model.presentationCursor(index,-q/gap))
            model.content(rect,scale,header)
            if(transition!=0L) {
                frozen[index]=FrozenContent(RectF(rect),scale,q)
                radiusHandoff?.capture(this@DeckOwner,transition,rect,scale)
            }
        }
        fun updateMinimum() {
            if(base.width()>0f) api.minimum.setFloat(algorithm,api.minimumScroll.invoke(algorithm) as Float)
        }
    }
    // NavStubView prepares only the active algorithm before querying the target.
    // The launcher's stable measurement bounds can still describe the last turn.
    val current=Scope(requireNotNull(api.current.get(stack)))
    val handler=api.touch.get(stack)
    private val scroller=api.scroller.get(stack)
    var flingVelocity=0
    val scroll get()=api.scroll.getFloat(scroller)
    private val cards=LinkedHashMap<View,Card>()
    private val drawCards=ArrayList<Card>(8)
    private var dragging: Card?=null
    fun trackSwipe(card: Card,raw: Float,delta: Float) {
        if(dragging!==card) { dragging?.geometry?.finishSwipe(); dragging=card }
        card.geometry.nativeAlphaWritten(card.view.alpha)
        if(!card.geometry.trackSwipe(raw,delta)) suspend(true)
    }
    fun finishSwipe(card: Card) {
        card.geometry.finishSwipe()
        if(dragging===card) dragging=null
    }
    private val depthOrder=DeckDepthOrder(stack)
    private val depthIndices=SparseIntArray()
    private var depthObserver: ViewTreeObserver?=null
    private val accessibility=stack.context.getSystemService(AccessibilityManager::class.java)
    private val accessibilityChanged=AccessibilityManager.TouchExplorationStateChangeListener { ModuleHelper.guarded { refresh() } }
    private var baseAllowed=false
    private var tasksAllowed=true
    private var geometryReady=true
    private var rotation=api.recentsRotation.getInt(container)
    private var hiddenStatusBar: WindowInsetsController?=null
    private var suspended=false
    var closed=false
        private set
    var transition=0L
        private set
    private var sequence=0L
    private var enteringGesture=0L
    var geometryGeneration=0L
        private set
    private val ticketTimeout=Runnable { ModuleHelper.guarded { endTransition(transition,cancelled=true) } }
    private class LinkedSpring(spring: Any,val ticket: Long) {
        val spring=WeakReference(spring)
        lateinit var listener: DeckSpringEndListener
    }
    private val linkedSprings=ArrayList<LinkedSpring>(2)
    private val callbacks=Handler(Looper.getMainLooper())
    private class FrozenContent(val rect: RectF,val scale: Float,val scroll: Float)
    private val frozen=HashMap<Int,FrozenContent>(2)
    private var clickedCard: Card?=null
    private var opening: DeckOpenAlignment?=null
    private var openingIndex=-1
    private val occludingBounds=RectF()
    private val gestureReference=RectF()
    private val gestureTarget=RectF()
    private val shadowWindow=RectF()
    private var entryShadow: Card?=null
    private var entryShadowProgress=0f
    private var entryShadowSettled=false
    private val global=Matrix()
    private val local=Matrix()
    private val openingSurface=Matrix()
    var openingSurfaceReady=false
        private set
    val openingTaskId: Int get()=opening?.selectedId ?: -1
    private val pairs=IdentityHashMap<Any,Pair<DeckFrame,DeckFrame>>()
    private var interpolation: Float?=null
    private val restoreTransform=api.transform.getDeclaredConstructor().newInstance()
    val router=DeckTouchRouter { api.nativeIntercept.invoke(handler,it) as Boolean }
    val allowed: Boolean get() = !closed && !suspended && !gestureBoundary.quickSwitching && baseAllowed && tasksAllowed && geometryReady &&
        ValueAnimator.areAnimatorsEnabled() && (transition!=0L ||
            (stack.parent?.let { api.recents.isInstance(it) && api.overview.getBoolean(it) && !api.split.getBoolean(it) }==true))

    init {
        try {
            XposedHelpers.setAdditionalInstanceField(stack,OWNER,this)
            XposedHelpers.setAdditionalInstanceField(current.algorithm,SCOPE,current)
            XposedHelpers.setAdditionalInstanceField(handler,OWNER,this)
            XposedHelpers.setAdditionalInstanceField(scroller,OWNER,this)
            stack.addOnLayoutChangeListener(this)
            accessibility?.addTouchExplorationStateChangeListener(accessibilityChanged)
            refresh()
        } catch(error: Throwable) {
            val cleanup=CleanupActions(error); cleanup.run { close() }; cleanup.finish()
        }
    }
    fun refresh(requestLayout: Boolean=true) {
        if(closed) return
        val config=stack.resources.configuration
        baseAllowed=stack.isHardwareAccelerated && stack.display?.displayId==0 &&
            config.smallestScreenWidthDp<600 && stack.layoutDirection==View.LAYOUT_DIRECTION_LTR &&
            accessibility?.isTouchExplorationEnabled!=true
        refreshGeometry()
        if(geometryReady) {
            if(allowed) observeDepth() else restoreCards()
            current.updateMinimum()
        }
        if(requestLayout) stack.requestLayout()
    }
    private fun retireGeometry() {
        // Container rotation, visual orientation and bounds may arrive separately.
        if(!geometryReady) return
        geometryGeneration++
        geometryReady=false
        current.invalidateGeometry()
        // A visual 90 -> 270 turn keeps the landscape boolean and dimensions,
        // but its old frames, window receipts and springs still own different axes.
        val cancelWindow=transition!=0L && (transition!=enteringGesture || frozen.isNotEmpty() || linkedSprings.isNotEmpty())
        val cleanup=CleanupActions()
        cleanup.run { invalidateLayout() }
        if(cancelWindow) cleanup.run { endTransition(transition,cancelled=true) }
        else cleanup.run { restoreCards() }
        cleanup.run { current.updateMinimum() }
        cleanup.finish()
    }
    // The launcher can rotate the overview inside a portrait window. Leave its
    // layout insets, navigation gestures and any pre-existing fullscreen request alone.
    private fun misaligned(root: View)=current.landscape && (rotation==Surface.ROTATION_90 || rotation==Surface.ROTATION_270) &&
        root.width>0 && root.width<root.height
    fun hideMisalignedStatusBar() {
        if(hiddenStatusBar!=null || !allowed) return
        val root=container.rootView
        if(!misaligned(root)) return
        val bars=WindowInsets.Type.statusBars()
        if(root.rootWindowInsets?.isVisible(bars)!=true) return
        val controller=root.windowInsetsController ?: return
        controller.hide(bars)
        hiddenStatusBar=controller
    }
    fun restoreStatusBar() {
        val controller=hiddenStatusBar ?: return
        hiddenStatusBar=null
        ModuleHelper.guarded { controller.show(WindowInsets.Type.statusBars()) }
    }
    fun rotationChanged(rotation: Int) {
        if(this.rotation!=rotation) {
            this.rotation=rotation
            if(rotation!=Surface.ROTATION_90 && rotation!=Surface.ROTATION_270) restoreStatusBar()
            retireGeometry()
        }
    }
    fun refreshGeometry() {
        rotationChanged(api.recentsRotation.getInt(container))
        current.refreshOrientation()
        if(hiddenStatusBar!=null && !misaligned(container.rootView)) restoreStatusBar()
        if(current.geometryValid()) geometryReady=true else retireGeometry()
    }
    fun invalidateLayout() { frozen.clear(); pairs.clear(); interpolation=null; clearOpening() }
    private fun indexTasks(tasks: List<*>?): Boolean {
        depthIndices.clear()
        if(tasks==null) return false
        for(i in tasks.indices) {
            val task=tasks[i] ?: return false
            val key=api.key.get(task) ?: return false
            // MIUI lays out a single freeform task as a normal card. The launcher
            // handles the floating window itself, including its launch mode.
            val mode=api.windowMode.getInt(key)
            if(mode !in 0..1 && mode!=WINDOWING_MODE_FREEFORM) return false
            if(api.multiple.invoke(task) as Boolean) return false
            depthIndices.put(api.id.getInt(key),i)
        }
        return true
    }
    fun tasksChanged(tasks: List<*>?) {
        // Native update has already written the scroll limit using the previous
        // admission. Recalculate only if this pass changes who owns that limit.
        val previous=geometryReady && tasksAllowed
        val generation=geometryGeneration
        refreshGeometry()
        tasksAllowed=indexTasks(tasks)
        if(!geometryReady) return
        // The real task list includes the pending dismissal. The layout map
        // temporarily ignores it, which would otherwise give two cards rank 0.
        if(!allowed) restoreCards()
        else for(card in cards.values) card.depth.index=depthIndex(card.taskId,card.depth.index)
        if(previous!=tasksAllowed || generation!=geometryGeneration) current.updateMinimum()
    }
    fun putFrame(out: Any,index: Int,scale: Float,visible: Boolean,z: Float,depthScale: Float) {
        val old=XposedHelpers.getAdditionalInstanceField(out,FRAME) as? DeckFrame
        if(old?.owner===this) { old.index=index; old.scale=scale; old.visible=visible; old.z=z; old.depthScale=depthScale; old.generation=geometryGeneration }
        else XposedHelpers.setAdditionalInstanceField(out,FRAME,DeckFrame(this,api.rect.get(out) as RectF,index,scale,visible,z,depthScale))
        api.scale.setFloat(out,scale); api.visible.setBoolean(out,visible); api.z.setFloat(out,z)
    }
    fun card(view: View,frame: DeckFrame): Card? {
        if(!allowed || frame.generation!=geometryGeneration || !frame.visible || view.parent!==stack) return null
        val task=api.getTask.invoke(view) ?: return null
        cards[view]?.takeIf { it.task===task }?.let {
            if(it.index!=frame.index || it.depthScale!=frame.depthScale)
                it.header.pose(it.geometry.scale,frame.index,(it.geometry.scale*frame.depthScale-1f)/.12f,current.landscape)
            it.index=frame.index; it.depthScale=frame.depthScale; return it
        }
        remove(view)
        if(cards.size>=24 || view.animation!=null) return null
        val geometry=DeckCardGeometry(view,stack)
        if(!geometry.owned) { suspend(true); return null }
        var header: DeckHeaderOwner?=null
        var shadow: DeckCardShadow?=null
        try {
            // A newly bound card has no previous Deck pose. Prepare its real
            // scale before native layout/animation can compose its first frame.
            geometry.apply(frame.scale)
            val headerView=api.getHeader.invoke(view)
            header=DeckHeaderOwner(headerView as View,api.headerIcon.get(headerView) as View,
                api.headerTitle.get(headerView) as android.widget.TextView,api.headerBadge.get(headerView) as View,headerConfig)
            val taskId=api.id.getInt(api.key.get(task))
            val thumbnail=api.getThumbnail.invoke(view) as View
            shadow=DeckCardShadow(view,thumbnail)
            return Card(this,geometry,task,taskId,frame.index,header,frame.depthScale,shadow).also {
                cards[view]=it; XposedHelpers.setAdditionalInstanceField(view,CARD,it)
                drawCards.add(it)
                observeDepth()
            }
        } catch(error: Throwable) {
            val cleanup=CleanupActions(error)
            if(cards.containsKey(view)) cleanup.run { remove(view) }
            else {
                cleanup.run { shadow?.close() }; cleanup.run { header?.close() }; cleanup.run { geometry.release() }
            }
            cleanup.finish(); return null
        }
    }
    fun hit(x: Float,y: Float): Card? {
        var best: Card?=null
        for(card in cards.values) if(card.view.visibility==View.VISIBLE && card.view.alpha>.01f &&
            card.view.hasOnClickListeners() && !(api.ignored.invoke(stack,card.task) as Boolean) && card.geometry.contains(x,y)) {
            if(best==null || card.view.z>best.view.z) best=card
        }
        return best
    }
    fun remove(view: View) {
        val card=cards.remove(view) ?: return
        if(clickedCard===card) clickedCard=null
        drawCards.remove(card)
        if(entryShadow===card) clearEntryShadow()
        if(dragging===card) dragging=null
        val cleanup=CleanupActions()
        cleanup.run { clearOpening() }
        cleanup.run { router.cancel() }
        cleanup.run { card.release() }
        cleanup.run { XposedHelpers.removeAdditionalInstanceField(view,CARD) }
        cleanup.run { if(cards.isEmpty()) stopObservingDepth() }
        cleanup.finish()
    }
    private fun depthIndex(taskId: Int,fallback: Int) =
        depthIndices.get(taskId,fallback)
    fun reapplyDepth() = depthOrder.apply()
    fun prepareScrollRebase(): Boolean {
        if(!allowed || transition==0L || dragging!=null) return false
        for(i in 0 until drawCards.size) {
            val card=drawCards[i]
            card.geometry.localContent(card.windowInput,card.header.view.height.toFloat())
        }
        return true
    }
    fun finishScrollRebase(ticket: Long,generation: Long) {
        if(!allowed || transition!=ticket || geometryGeneration!=generation) return
        for(i in 0 until drawCards.size) {
            val card=drawCards[i]
            if(!card.geometry.owned || card.windowInput.isEmpty) continue
            val view=card.view
            val oldScale=card.geometry.scale
            val oldX=view.scaleX;val oldY=view.scaleY
            val oldPivotX=view.pivotX;val oldPivotY=view.pivotY
            val oldHeader=card.header.view.height.toFloat()
            // Native rebasing assumes linear pages. Commit the actual Deck
            // frame before its spring captures a start pose in the new space.
            api.taskTransform.invoke(current.algorithm,card.task,scroll,restoreTransform)
            api.updateView.invoke(stack,card.view,restoreTransform,api.immediate)
            card.geometry.apply(api.scale.getFloat(restoreTransform))
            val header=card.header.view.height.toFloat()
            if(card.geometry.rebaseContent(card.windowInput,header,gestureTarget)) {
                val translation=oldScale/card.geometry.scale
                val x=view.scaleX/oldX;val y=view.scaleY/oldY
                api.cardSprings.rebase(view,x,y,translation,
                    view.pivotX*x-translation*oldPivotX,
                    translation*(oldHeader-oldPivotY)-(header-view.pivotY)*y)
            }
        }
    }
    fun snap(predicted: Float): Float? = if(allowed && flingVelocity!=0)
        IosDeckSnap.target(predicted,scroll,current.gap,current.count,flingVelocity) else null
    fun gestureInput(card: Card,window: RectF,reference: Int,gap: Float,bend: Float): RectF? {
        val q=scroll
        val anchor=if(reference==-1) 0 else reference
        if(!allowed || !current.contentAt(anchor,q,gestureReference)) return null
        if(card.index==anchor) gestureTarget.set(gestureReference)
        else if(!current.contentAt(card.index,q,gestureTarget)) return null
        if(reference==-1) {
            // Home uses a virtual page one slot to the right of the first task.
            // Derive its endpoint from the real Deck, retaining the native slot offset.
            gestureReference.offset(gestureReference.width()+gap,0f)
        }
        val slots=reference-card.index
        val input=card.windowInput
        if(!bend.isFinite() || !card.geometry.windowPose(window,gestureReference,gestureTarget,slots,
                gap,current.fullWidth,current.contentHeader,input)) return null
        if(reference==card.index) followEntryShadow(card,window,gestureReference)
        // updateTaskView adds its own page offset and vertical bend. Encode
        // its input here. Closing alignment consumes the same pose directly.
        input.offset(-slots*(input.width()+gap),-bend)
        return input
    }

    fun followEntryWindow(card: Card,window: RectF,target: RectF) {
        if(!prepareLocalSpace()) return
        local.mapRect(shadowWindow,window)
        local.mapRect(gestureTarget,target)
        followEntryShadow(card,shadowWindow,gestureTarget)
    }

    private fun followEntryShadow(card: Card,window: RectF,target: RectF) {
        if(transition==0L || opening!=null || !card.shadow.owned || window.isEmpty || target.isEmpty) return
        val range=current.fullWidth-target.width()
        val traveled=current.fullWidth-window.width()
        if(range<=0f || !range.isFinite() || !traveled.isFinite()) return
        entryShadow=card
        entryShadowProgress=(traveled/range).coerceIn(0f,1f)
        entryShadowSettled=kotlin.math.abs(traveled-range)<=1f
    }

    private fun clearEntryShadow() {
        entryShadow=null
        entryShadowProgress=0f
        entryShadowSettled=false
    }

    fun alignClosing(selected: Card,window: RectF,reference: RectF,alpha: Float) {
        // Native references come from the visual layout. The moving Window is
        // in Home space; the legacy final reconciliation passes one local Rect
        // as both arguments and must not be transformed a second time.
        if(window===reference) gestureReference.set(window)
        else {
            if(!prepareLocalSpace()) return
            local.mapRect(gestureReference,window)
        }
        if(api.profile==DeckLauncherProfile.LEGACY) followEntryShadow(selected,gestureReference,reference)
        val header=current.contentHeader
        val q=scroll
        for(i in 0 until drawCards.size) {
            val card=drawCards[i]
            if(card===selected || !current.contentAt(card.index,q,gestureTarget)) continue
            val slots=selected.index-card.index
            if(card.geometry.windowPose(gestureReference,reference,gestureTarget,slots,25f,current.fullWidth,header,card.windowInput)) {
                card.geometry.alignClosing(card.windowInput,header)
                card.header.view.alpha=alpha
            }
        }
    }
    private fun observeDepth() {
        if(depthObserver!=null || cards.isEmpty() || !allowed) return
        depthObserver=stack.viewTreeObserver.also { it.addOnPreDrawListener(this) }
    }
    private fun stopObservingDepth() {
        depthObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        depthObserver=null
    }
    override fun onPreDraw(): Boolean {
        ModuleHelper.guarded {
            if(allowed) {
                // Native entry/header animators can write alpha after the first
                // layout and bypass TaskView's setters. Reconcile on this draw.
                for(i in 0 until drawCards.size) {
                    val card=drawCards[i]
                    if(card.shadow.owned) {
                        val fullscreen=api.fullscreenProgress.getFloat(card.view)
                        if(card===entryShadow && transition==0L &&
                            (card.shadow.content.visibility!=View.VISIBLE ||
                                fullscreen<=0f && card.shadow.content.alpha>=1f)) clearEntryShadow()
                        card.shadow.sync(fullscreen,api.thumbnailRadius.getInt(card.shadow.content),
                            current.contentHeader.toInt(),if(card===entryShadow) entryShadowProgress else 0f)
                    }
                    card.header.beforeDraw()
                }
                if(dragging?.geometry?.updateSwipe()==false) suspend(true)
                if(allowed) reapplyDepth()
            } else restoreCards()
        }
        return true
    }
    fun interpolate(fraction: Float?) {
        interpolation=fraction
        if(fraction==null || pairs.isNotEmpty()) return
        val tasks=api.currentTasks.get(handler) as? List<*> ?: return
        val start=api.startTransforms.get(handler) as? List<*> ?: return
        val end=api.endTransforms.get(handler) as? List<*> ?: return
        for(i in 0 until minOf(tasks.size,start.size,end.size)) {
            val task=tasks[i] ?: continue
            val a=XposedHelpers.getAdditionalInstanceField(start[i] ?: continue,FRAME) as? DeckFrame ?: continue
            val b=XposedHelpers.getAdditionalInstanceField(end[i] ?: continue,FRAME) as? DeckFrame ?: continue
            if(a.owner===this && b.owner===this && a.generation==geometryGeneration && b.generation==geometryGeneration) pairs[task]=a to b
        }
    }
    fun applyInterpolation(view: View,out: Any) {
        if(!allowed) return
        val fraction=interpolation ?: return
        val pair=pairs[api.getTask.invoke(view)] ?: return
        val (a,b)=pair
        // Native LTRB already interpolates the two real endpoints. The bounded
        // Deck tail preserves an offscreen card's exit/entry side, so newly
        // visible neighbors must follow that same progress rather than jump in.
        putFrame(out,b.index,a.scale+(b.scale-a.scale)*fraction,a.visible||b.visible,a.z+(b.z-a.z)*fraction,b.depthScale)
    }
    fun resetInterpolation() { pairs.clear() }
    fun cardAt(index: Int): Card? = cards.values.firstOrNull { it.index==index }
    fun endpointScale(index: Int): Float? = frozen[index]?.scale
    private fun prepareLocalSpace(): Boolean {
        global.reset()
        stack.transformMatrixToGlobal(global)
        return global.invert(local)
    }

    fun beginOpening(selected: Card) {
        if(allowed && beginTransition(true)!=0L) clickedCard=selected
    }

    private fun stackToVisualSpace(out: Matrix): Boolean {
        out.reset()
        var child: View=stack
        while(child!==container) {
            val parent=child.parent as? View ?: return false
            out.postConcat(child.matrix)
            out.postTranslate((child.left-parent.scrollX).toFloat(),(child.top-parent.scrollY).toFloat())
            child=parent
        }
        return true
    }

    fun openingContent(task: Any, rect: RectF) {
        val selected=clickedCard ?: return
        if(!allowed || selected.task!==task || cards[selected.view]!==selected ||
            selected.view.parent!==stack || !selected.geometry.owned || selected.view.visibility!=View.VISIBLE ||
            !stackToVisualSpace(local)) return
        // Native expects the unrotated coordinates of the visual Recents
        // container. Include offsets within it and leave its rotation to native.
        selected.geometry.localContent(gestureReference,selected.header.view.height.toFloat())
        if(gestureReference.isEmpty || !local.mapRect(gestureReference) ||
            !gestureReference.left.isFinite() || !gestureReference.top.isFinite() ||
            !gestureReference.right.isFinite() || !gestureReference.bottom.isFinite()) return
        rect.set(gestureReference)
    }

    /** Capture before Legacy's UI callback can fade the same native neighbors. */
    fun prepareOpening(selected: Card,start: RectF,forFrame: Boolean=false): Boolean {
        if(!allowed || transition==0L || start.isEmpty) return false
        if(opening?.selectedId==selected.taskId) return !forFrame || prepareLocalSpace()
        if(!prepareLocalSpace()) return false
        clearOpening()
        // WindowElement already performs this native handoff before opening.
        // Legacy leaves its settling card springs alive until animation end.
        val legacy=api.profile==DeckLauncherProfile.LEGACY
        if(legacy)
            for(i in 0 until drawCards.size) api.cardSprings.cancel(drawCards[i].view)
        local.mapRect(gestureReference,start)
        val alignment=DeckOpenAlignment(selected.taskId,RectF(gestureReference))
        val bounds=RectF()
        for(card in cards.values) if(card!==selected && card.geometry.owned) {
            card.geometry.localContent(bounds,card.header.view.height.toFloat())
            val slots=selected.depth.index-card.depth.index
            val exitLeft=if(slots>0 && current.foregroundExit(card.index,selected.index,gestureTarget))
                minOf(gestureTarget.left,bounds.left+current.fullWidth) else gestureReference.right
            alignment.add(card.view,card.header.view,bounds,slots,card.geometry.scale,exitLeft)
        }
        opening=alignment
        openingIndex=selected.depth.index
        // Legacy crop admits only zero-origin Surface bounds matching the visual
        // viewport. Prepare the stack projection once before leaving Main.
        if(legacy && api.surfaceOcclusion!=null &&
            stackToVisualSpace(openingSurface))
            alignment.prepareSurface(local,openingSurface,current.fullWidth,current.fullHeight)
        // Legacy spring cancellation can run native callbacks during capture.
        return !forFrame || !legacy || prepareLocalSpace()
    }
    fun openingSurface()=opening?.surface
    val openingHasPredecessor get() = openingIndex > 0
    fun isOpening(card: Card) = opening?.selectedId == card.taskId

    /** Move the neighbors once per window frame, whether or not another card can cover it. */
    fun alignOpening(selected: Card,start: RectF,current: RectF,progress: Float,headerAlpha: Float,
        nativeFaded: Boolean=false): Boolean {
        openingSurfaceReady=false
        if(!prepareOpening(selected,start,forFrame=true)) return false
        local.mapRect(gestureTarget,current)
        opening?.apply(gestureTarget,progress,headerAlpha,nativeFaded)
        return true
    }
    fun prepareOpeningSurface(rotation: Int,window: RectF,surface: RectF) {
        if(window.isEmpty || surface.isEmpty) return
        // WindowElement sends both rectangles from the same native frame. Its
        // actual quarter turn can differ from the Launcher View's dimensions.
        openingSurface.setRotate(when(rotation) {
            0 -> 0f
            1 -> -90f
            3 -> 90f
            else -> return
        })
        openingSurface.mapRect(occludingBounds,window)
        if(!(kotlin.math.abs(surface.width()-occludingBounds.width())<=.01f &&
            kotlin.math.abs(surface.height()-occludingBounds.height())<=.01f)) return
        openingSurface.postTranslate(surface.centerX()-occludingBounds.centerX(),
            surface.centerY()-occludingBounds.centerY())
        openingSurface.preConcat(global)
        openingSurfaceReady=true
    }

    fun openingBoundary(surface: RectF): Float? {
        if(!openingSurfaceReady) return null
        var edge=Float.POSITIVE_INFINITY
        for(i in 0 until drawCards.size) {
            val card=drawCards[i]
            if(card.depth.index<openingIndex && card.geometry.owned &&
                card.view.visibility==View.VISIBLE && card.view.alpha>.01f) {
                card.geometry.localContent(occludingBounds,card.header.view.height.toFloat())
                openingSurface.mapRect(occludingBounds)
                if(RectF.intersects(surface,occludingBounds)) edge=minOf(edge,occludingBounds.left)
            }
        }
        return edge.takeIf { it.isFinite() }
    }
    private fun clearOpening() {
        val previous=opening; opening=null; openingIndex=-1
        openingSurfaceReady=false
        previous?.release()
    }
    // performAppToRecents updates rotation inside the gesture. Reserve its intent
    // across that call, but geometry must be ready before it can supply a target.
    fun beginGestureEntry() { enteringGesture=startTransition() }
    fun finishGestureEntry(failed: Boolean): Long {
        val ticket=enteringGesture
        enteringGesture=0L
        if(ticket==0L || ticket!=transition) return 0L
        if(!failed && allowed) return ticket
        endTransition(ticket,cancelled=true)
        return 0L
    }
    fun beginTransition(force: Boolean=false): Long {
        if(!geometryReady) return 0L
        // Read-only queries may only reuse a live transition.
        return if(force) startTransition() else if(transition!=0L && allowed) transition else 0L
    }
    private fun startTransition(): Long {
        if(closed || !baseAllowed || !tasksAllowed || suspended || gestureBoundary.quickSwitching || !ValueAnimator.areAnimatorsEnabled()) return 0L
        clickedCard=null
        clearEntryShadow()
        val cleanup=CleanupActions()
        for(link in linkedSprings.toList()) cleanup.run { releaseSpring(link) }
        linkedSprings.clear()
        cleanup.run { clearOpening() }; cleanup.run { router.cancel() }; cleanup.finish()
        transition=++sequence; frozen.clear()
        observeDepth()
        stack.removeCallbacks(ticketTimeout); stack.postDelayed(ticketTimeout,transitionTimeout(2000L))
        return transition
    }
    fun linkSpring(spring: Any?,ticket: Long) {
        if(ticket==0L || ticket!=transition) return
        if(spring==null) { endTransition(ticket); return }
        if(linkedSprings.any { it.spring.get()===spring && it.ticket==ticket }) return
        val iterator=linkedSprings.iterator()
        while(iterator.hasNext()) {
            val old=iterator.next()
            if(old.spring.get()==null || old.spring.get()===spring) { releaseSpring(old); iterator.remove() }
        }
        val link=LinkedSpring(spring,ticket)
        // Open springs are returned before start. Keep the finite pending ticket
        // until the native start callback, then let native end/cancel release it.
        link.listener=DeckSpringEndListener({ onUi { springStarted(ticket) } }) { cancelled ->
            onUi { if(!closed && linkedSprings.remove(link)) {
                val cleanup=CleanupActions(); cleanup.run { releaseSpring(link) }
                cleanup.run { endTransition(ticket,cancelled) }; cleanup.finish()
            } }
        }
        linkedSprings.add(link)
        api.listen.invoke(spring,link.listener)
        if(api.running.invoke(spring) as Boolean) springStarted(ticket)
    }
    private fun onUi(block: ()->Unit) {
        if(Looper.myLooper()==callbacks.looper) ModuleHelper.guarded(block)
        else callbacks.post { ModuleHelper.guarded(block) }
    }
    fun gestureChanged() {
        val ticket=transition
        onUi {
            if(closed) return@onUi
            // A queued native boundary must never end a newer deliberate entry.
            if(ticket!=transition) return@onUi
            endTransition(ticket,cancelled=true)
            clearEntryShadow()
            if(gestureBoundary.quickSwitching) {
                restoreStatusBar()
                retireGeometry()
            } else refresh(false)
        }
    }
    private fun releaseSpring(link: LinkedSpring) {
        link.spring.get()?.let { spring ->
            try { api.unlisten.invoke(spring,link.listener) }
            finally { DeckMotion.clear(spring,this,link.ticket) }
        }
    }
    private fun transitionTimeout(base: Long): Long =
        (base * ValueAnimator.getDurationScale().coerceAtLeast(1f).toDouble()).toLong()
    private fun springStarted(ticket: Long) {
        if(ticket==transition && ticket!=0L) {
            stack.removeCallbacks(ticketTimeout)
            // Native end/cancel normally owns completion. A missing callback
            // still cannot retain the presentation owner indefinitely.
            stack.postDelayed(ticketTimeout,transitionTimeout(10000L))
        }
    }
    fun endTransition(ticket: Long,cancelled: Boolean=false) {
        if(ticket==0L || ticket!=transition) return
        // A settled window can precede the last native thumbnail write.
        // Keep its projection until that thumbnail takes over.
        if(cancelled || !entryShadowSettled) clearEntryShadow()
        transition=0; clickedCard=null; frozen.clear(); stack.removeCallbacks(ticketTimeout)
        val cleanup=CleanupActions()
        val iterator=linkedSprings.iterator()
        while(iterator.hasNext()) {
            val link=iterator.next()
            if(link.ticket==ticket) { iterator.remove(); cleanup.run { releaseSpring(link) } }
        }
        cleanup.run { clearOpening() }
        cleanup.run { if(!allowed) restoreCards() }
        cleanup.finish()
    }
    fun suspend(value: Boolean) {
        suspended=value
        val cleanup=CleanupActions()
        if(value) {
            restoreStatusBar()
            transition=0; clickedCard=null; frozen.clear(); stack.removeCallbacks(ticketTimeout)
            for(link in linkedSprings.toList()) cleanup.run { releaseSpring(link) }
            linkedSprings.clear()
            cleanup.run { restoreCards() }
        }
        cleanup.run { refresh() }
        cleanup.finish()
    }
    private fun restoreCards() {
        clickedCard=null
        dragging=null
        clearEntryShadow()
        drawCards.clear()
        if(cards.isEmpty() && opening==null && depthObserver==null) { router.cancel(); return }
        val cleanup=CleanupActions()
        cleanup.run { clearOpening() }
        cleanup.run { stopObservingDepth() }
        cleanup.run { router.cancel() }
        val previous=suspended; suspended=true
        try {
            val iterator=cards.values.iterator()
            while(iterator.hasNext()) {
                val card=iterator.next(); iterator.remove()
                cleanup.run { card.release() }
                cleanup.run { XposedHelpers.removeAdditionalInstanceField(card.view,CARD) }
                cleanup.run {
                    // A pooled view may already represent a different task.
                    if(api.getTask.invoke(card.view)===card.task) {
                        api.taskTransform.invoke(current.algorithm,card.task,scroll,restoreTransform)
                        api.updateView.invoke(stack,card.view,restoreTransform,api.immediate)
                    }
                }
            }
        } finally { suspended=previous }
        cleanup.finish()
    }
    fun close() {
        if(closed) return
        closed=true; transition=0; flingVelocity=0; pairs.clear(); frozen.clear()
        restoreStatusBar()
        val cleanup=CleanupActions()
        cleanup.run { stack.removeCallbacks(ticketTimeout) }
        for(link in linkedSprings.toList()) cleanup.run { releaseSpring(link) }
        linkedSprings.clear()
        cleanup.run { restoreCards() }
        cleanup.run { stack.removeOnLayoutChangeListener(this) }
        cleanup.run { accessibility?.removeTouchExplorationStateChangeListener(accessibilityChanged) }
        for(value in listOf(stack,handler,scroller)) cleanup.run {
            if(XposedHelpers.getAdditionalInstanceField(value,OWNER)===this)
                XposedHelpers.removeAdditionalInstanceField(value,OWNER)
        }
        cleanup.run {
            if(XposedHelpers.getAdditionalInstanceField(current.algorithm,SCOPE)===current)
                XposedHelpers.removeAdditionalInstanceField(current.algorithm,SCOPE)
        }
        cleanup.finish()
    }
    override fun onLayoutChange(v: View,l: Int,t: Int,r: Int,b: Int,ol: Int,ot: Int,or: Int,ob: Int) = ModuleHelper.guarded {
        if(r-l!=or-ol || b-t!=ob-ot || !baseAllowed || !geometryReady) refresh(false)
    }
}
