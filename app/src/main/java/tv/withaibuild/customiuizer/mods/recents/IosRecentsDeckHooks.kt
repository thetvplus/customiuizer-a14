package tv.withaibuild.customiuizer.mods.recents

import android.animation.Animator
import android.animation.ValueAnimator
import android.graphics.RectF
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicReference

/** Opt-in coherent Deck slice. Native task identity, pool, gesture business,
 * physical scroller, window springs, Surface updates and finish callbacks stay native. */
internal object IosRecentsDeckHooks {
    const val KEY="system_recents_ios18_deck"
    private const val WINDOW_RECEIPT="a14.recents.deck.window.receipt"
    private const val WINDOW_PENDING="a14.recents.deck.window.pending"
    private const val OPENING_SURFACE="a14.recents.deck.opening.surface"
    private const val OPENING_START="a14.recents.deck.opening.start"
    private class LegacyOpening(selected: DeckOwner.Card,params: Any) {
        val card=WeakReference(selected)
        val params=WeakReference(params)
        val ticket=selected.owner.transition
        val generation=selected.owner.geometryGeneration
    }
    internal class WindowReceipt(owner: DeckOwner,val ticket: Long) {
        val owner=WeakReference(owner)
        private val generation=owner.geometryGeneration
        fun matches(active: DeckOwner)=owner.get()===active && active.allowed &&
            active.transition==ticket && ticket!=0L && active.geometryGeneration==generation
    }
    private fun card(value: Any?)=value?.let { XposedHelpers.getAdditionalInstanceField(it,DeckOwner.CARD) as? DeckOwner.Card }

    fun install(param: PackageReadyParam,prefs: PrefMap): FeatureInstallResult {
        val entries=ArrayList<Pair<Method,MethodHook>>()
        // Select the native consumer family, then require its entire cold ABI.
        // A version number neither admits an incompatible ABI nor rejects a match.
        val profile=DeckLauncherProfile.resolve(param.classLoader)
        val api=DeckNativeApi(param.classLoader,profile)
        val headerConfig=DeckHeaderConfig.read(prefs)
        val motion=if(prefs.getBoolean(DeckMotion.KEY,true)) optionalMotion { DeckMotion.create(api) } else null
        val radius=if(profile==DeckLauncherProfile.LEGACY) DeckRadiusHandoff() else null
        // The active WindowElement frame owns card alignment and any Surface correction.
        // Reuse a bounded stack on its UI thread, including nested native calls;
        // afterAlways drops every owner reference on success and failure.
        val frames=ThreadLocal<ArrayList<DeckOwner.Card?>>()
        val latest=AtomicReference(WeakReference<DeckOwner>(null))
        val gesture=DeckGestureBoundary()
        fun quickSwitch(value: Boolean) {
            if(gesture.quickSwitching==value) return
            gesture.quickSwitching=value
            latest.get().get()?.gestureChanged()
        }
        fun owner(value: Any?)=value?.let { XposedHelpers.getAdditionalInstanceField(it,DeckOwner.OWNER) as? DeckOwner }
        fun frame(value: Any?)=value?.let { XposedHelpers.getAdditionalInstanceField(it,DeckOwner.FRAME) as? DeckFrame }
            ?.takeIf { !it.owner.closed && it.generation==it.owner.geometryGeneration }
        fun bind(view: ViewGroup,refreshExisting: Boolean=false) {
            val active=owner(view)
            if(active!=null) {
                if(refreshExisting) active.refresh()
                return
            }
            if(!view.isAttachedToWindow || !api.horizontal.isInstance(api.current.get(view))) return
            var parent=view.parent
            while(parent is View && !api.recentsContainer.isInstance(parent)) parent=parent.parent
            val container=parent as? View ?: return
            latest.set(WeakReference(DeckOwner(view,api,headerConfig,radius,container,gesture)))
        }
        fun after(method: Method,block: (AfterHookCallback)->Unit) = entries.add(method to object:MethodHook() {
            override fun after(callback: AfterHookCallback)=ModuleHelper.guarded {
                if(callback.getThrowable()==null) block(callback)
            }
        })
        fun before(method: Method,block: (BeforeHookCallback)->Unit) = entries.add(method to object:MethodHook() {
            override fun before(callback: BeforeHookCallback)=ModuleHelper.guarded { block(callback) }
        })
        fun around(method: Method,always: Boolean=false,before: (BeforeHookCallback)->Unit,after: (AfterHookCallback)->Unit) =
            entries.add(method to paired(before,after,always))
        if(motion!=null) {
            around(motion.configure,always=true,
                before={ motion.beforeConfigure(it.getThisObject()!!) },
                after={ motion.afterConfigure(it.getThisObject()!!,
                    (it.getArg(0) as? Enum<*>)?.name,it.getThrowable()!=null) })
            motion.initialize?.let { initialize ->
                around(initialize,always=true,
                    before={ motion.beforeInit(it.getThisObject()!!) },
                    after={ if(it.getThrowable()!=null) motion.failedInit(it.getThisObject()!!) })
            }
        }
        api.springReset?.let { reset -> before(reset) {
            val active=latest.get().get() ?: return@before
            if(!active.allowed || radius==null) return@before
            val original=it.getArg(3) as Float
            val corrected=radius.corrected(active,active.transition,it.getThisObject()!!,it.getArg(1) as RectF,original)
            if(corrected!=original) it.getArgs()[3]=corrected
        } }
        around(api.layout,
            before={ owner(it.getThisObject())?.close() },
            after={ bind(it.getThisObject() as ViewGroup) })
        after(api.attached) { bind(it.getThisObject() as ViewGroup,refreshExisting=true) }
        before(api.detached) { owner(it.getThisObject())?.close() }
        around(api.configuration,
            before={ owner(it.getThisObject())?.close() },
            after={ bind(it.getThisObject() as ViewGroup) })
        before(api.updateRotation) {
            val active=latest.get().get() ?: return@before
            if(active.container===it.getThisObject())
                active.rotationChanged(it.getArg(0) as Int)
        }
        around(api.update,
            before={
                // A reordered index must never reuse the previous layout's frozen endpoint.
                (XposedHelpers.getAdditionalInstanceField(it.getThisObject(),DeckOwner.SCOPE) as? DeckOwner.Scope)?.owner?.invalidateLayout()
            },
            after=after@ {
                val scope=XposedHelpers.getAdditionalInstanceField(it.getThisObject(),DeckOwner.SCOPE) as? DeckOwner.Scope ?: return@after
                // initLayoutAlgorithm may supply a new stack before the view exposes it.
                scope.owner.tasksChanged(api.getTasks.invoke(it.getArg(0)) as? List<*>)
            })
        around(api.fling,always=true,
            before={ owner(it.getThisObject())?.let { active ->
                active.flingVelocity=if(active.allowed) it.getArg(5) as Int else 0
            } },
            after={ owner(it.getThisObject())?.flingVelocity=0 })
        before(api.nearest) { owner(it.getThisObject())?.snap(it.getArg(0) as Float)?.let(it::returnAndSkip) }
        before(api.bounds) {
            val scope=XposedHelpers.getAdditionalInstanceField(it.getThisObject(),DeckOwner.SCOPE) as? DeckOwner.Scope
            if(scope?.write(it.getArg(0) as Int,it.getArg(1) as Float,it.getArg(2)!!)==true) it.returnAndSkip(null)
        }
        before(api.minimumScroll) {
            val scope=XposedHelpers.getAdditionalInstanceField(it.getThisObject(),DeckOwner.SCOPE) as? DeckOwner.Scope
            if(scope?.owner?.allowed==true) it.returnAndSkip(-((scope.count-1).coerceAtLeast(0))*scope.gap)
        }
        after(api.content) {
            val scope=XposedHelpers.getAdditionalInstanceField(it.getThisObject(),DeckOwner.SCOPE) as? DeckOwner.Scope
            val result=it.getResult() as? RectF
            if(scope!=null && result!=null) scope.content(it.getArg(0) as Int,it.getArg(1) as Float,result)
        }
        entries.add(api.openingContent to openingContentHook())
        after(api.copy) {
            DeckFrame.copy(it.getArg(0)!!,it.getThisObject()!!)
        }
        after(api.reset) { XposedHelpers.removeAdditionalInstanceField(it.getThisObject(),DeckOwner.FRAME) }
        after(api.fill) {
            val card=card(it.getArg(0)) ?: return@after
            card.owner.putFrame(it.getThisObject()!!,card.index,card.geometry.scale,true,1f/(card.index+1),card.depthScale)
        }
        before(api.updateView) {
            owner(it.getThisObject())?.applyInterpolation(it.getArg(0) as View,it.getArg(1)!!)
        }
        around(api.apply,always=true,
            before=before@ {
                if(DeckFrame.isRetired(it.getThisObject()!!)) { it.returnAndSkip(null); return@before }
                val frame=frame(it.getThisObject()) ?: return@before
                frame.owner.card(it.getArg(0) as View,frame) ?: return@before
                // Native ObjectAnimator Z would keep overwriting the owned order
                // after applyToTaskView returns. LTRB/timing/business remain native.
                if(it.getArg(3)==true) it.getArgs()[3]=false
            },
            after=afterAlways@ {
                if(it.getThrowable()!=null) {
                    val view=it.getArg(0) as View
                    card(view)?.owner?.remove(view)
                    return@afterAlways
                }
                val frame=frame(it.getThisObject()) ?: return@afterAlways
                val view=it.getArg(0) as View
                val card=frame.owner.card(view,frame) ?: return@afterAlways
                card.depth.apply()
                card.animation?.cancel(); card.animation=null
                val timing=it.getArg(2)!!
                if(api.isImmediate.invoke(timing) as Boolean || card.geometry.scale==frame.scale) {
                    if(!card.geometry.apply(frame.scale)) frame.owner.suspend(true)
                } else {
                    val target=frame.scale
                    val animation=ValueAnimator.ofFloat(card.geometry.scale,target).apply {
                        addUpdateListener { value -> ModuleHelper.guarded {
                            if(card.animation===value && !frame.owner.closed && card.geometry.owned && !card.geometry.apply(value.animatedValue as Float))
                                frame.owner.suspend(true)
                        } }
                    }
                    card.animation=animation
                    @Suppress("UNCHECKED_CAST")
                    (it.getArg(1) as MutableList<Animator>).add(api.applyTiming.invoke(timing,6,animation) as Animator)
                }
            })
        before(api.poolReturn) { owner(it.getThisObject())?.remove(it.getArg(0) as View) }
        before(api.poolPickup) { owner(it.getThisObject())?.remove(it.getArg(0) as View) }
        before(api.dragEnd) {
            card(it.getArg(0))?.geometry?.releaseSwipe()
            owner(it.getThisObject())?.resetInterpolation()
        }
        around(api.interpolate,always=true,
            before={ owner(it.getThisObject())?.interpolate(it.getArg(0) as Float) },
            after={ owner(it.getThisObject())?.interpolate(null) })
        before(api.prepareSnap) { card(it.getArg(0))?.geometry?.releaseSwipe() }
        before(api.snapChild) { card(it.getArg(0))?.geometry?.snapSwipe() }
        after(api.childSnapped) {
            card(it.getArg(0))?.let { selected -> selected.owner.finishSwipe(selected) }
            owner(it.getThisObject())?.reapplyDepth()
        }
        // calculate -> set native pose -> onMoveUpdate is synchronous on Main.
        // Consume the native raw delta without another touch listener or field query.
        val swipeInput=DeckSwipeInput()
        around(api.swipeTouch,always=true,
            before={
                val helper=it.getThisObject()!!
                swipeInput.begin(helper,api.verticalSwipe.get(helper))
            },
            after={ swipeInput.end() })
        before(api.verticalCalculate) { swipeInput.calculate(it.getThisObject()!!,it.getArg(0) as Float) }
        after(api.swipeMove) {
            val raw=swipeInput.consume(it.getThisObject()!!)
            val active=card(it.getArg(0)) ?: return@after
            if(active.owner.allowed && raw.isFinite()) active.owner.trackSwipe(active,raw,it.getArg(2) as Float)
        }
        after(api.dismissAnimator) {
            val view=it.getArg(0) as View
            val selected=card(view) ?: return@after
            val active=selected.owner
            if(active.allowed && DeckDismissMotion.admitted(api.swipeDirection.getInt(it.getThisObject()),it.getArg(1) as Float)) {
                selected.geometry.commitSwipe()
                val native=it.getResult() as android.animation.ObjectAnimator
                it.setResult(DeckDismissMotion.upward(selected.geometry,native))
            }
        }
        after(api.navVisible) {
            for(value in it.getArg(0) as List<*>) frame(value)?.let { f ->
                if(f.owner.allowed) api.visible.setBoolean(value,f.visible || f.owner.transition!=0L && api.visible.getBoolean(value))
            }
        }
        after(api.intercept) {
            val event=it.getArg(0) as MotionEvent
            if(event.actionMasked!=MotionEvent.ACTION_DOWN) return@after
            val active=owner(it.getThisObject()) ?: return@after
            if(active.allowed) {
                active.router.begin(event,it.getResult()==true,active.hit(event.x,event.y)?.geometry)
                it.setResult(true)
            }
        }
        before(api.onTouch) {
            owner(it.getThisObject())?.router?.touch(it.getArg(0) as MotionEvent)?.let(it::returnAndSkip)
        }
        before(api.find) {
            val active=owner(it.getThisObject()) ?: return@before
            if(active.allowed) it.returnAndSkip(active.hit(it.getArg(0) as Float,it.getArg(1) as Float)?.view)
        }
        before(api.hit) {
            val card=card(it.getArg(2)) ?: return@before
            if(card.owner.allowed) it.returnAndSkip(!(api.ignored.invoke(card.owner.stack,card.task) as Boolean) &&
                card.geometry.contains(it.getArg(0) as Float,it.getArg(1) as Float))
        }
        before(api.click) {
            if(it.getArg(0)===it.getThisObject()) card(it.getThisObject())?.let { selected -> selected.owner.beginOpening(selected) }
        }
        after(api.childrenAlpha) { card(it.getThisObject())?.header?.refreshOpacity(true) }
        after(api.headerTransform) { card(it.getThisObject())?.header?.refreshOpacity(true) }
        around(api.createSpring,
            before=before@ {
                val card=card(it.getArg(1)) ?: return@before
                if(card.owner.allowed) it.getArgs()[7]=(it.getArg(7) as Float)*card.geometry.scale*card.view.scaleX
            },
            after=after@ {
                val selected=card(it.getArg(1)) ?: return@after
                val active=selected.owner
                val spring=it.getResult() ?: return@after
                if(api.profile==DeckLauncherProfile.LEGACY)
                    legacyOpeningCreated(selected,it.getArg(2)!!,spring,it.getArg(9)==true)
                motion?.mark(spring,active,DeckSpringScene.OPEN)
                active.linkSpring(spring,active.transition)
            })
        api.legacyOpeningFrame?.let { entries.add(it to legacyOpeningHook()) }
        for(start in api.legacySpringStarts) entries.add(start to legacySpringStartHook(api))
        api.legacySurfaceFrame?.let { before(it) { frame ->
            if(frame.getArg(6)==true) return@before // Native explicitly skips task Views.
            @Suppress("UNCHECKED_CAST")
            val presentation=(XposedHelpers.getAdditionalInstanceField(frame.getArg(0),OPENING_SURFACE) as? WeakReference<DeckOpenAlignment.Surface>)?.get()
            presentation?.update(frame.getArg(12) as RectF,frame.getArg(13) as Float)
        } }
        entries.add(api.alignOpen to openingAlignmentHook(frames))
        before(api.alignClose) {
            val selected=card(it.getArg(0)) ?: return@before
            if(selected.owner.allowed) {
                selected.owner.alignClosing(selected,it.getArg(1) as RectF,it.getArg(2) as RectF,
                    it.getArg(4) as Float)
                it.returnAndSkip(null)
            }
        }
        api.closing?.let { closing ->
        around(closing,always=true,
            before={
                quickSwitch(false)
                val active=latest.get().get()
                try { active?.beginTransition(true) }
                finally {
                    radius?.enter(active,active?.transition ?: 0L)
                    motion?.enter(active,motion.closingScene(active))
                }
            },
            after={
                try { if(it.getThrowable()==null) latest.get().get()?.let { active ->
                    motion?.mark(it.getResult(),active,motion.closingScene(active))
                    active.linkSpring(it.getResult(),active.transition)
                } } finally { motion?.leave(); radius?.leave() }
            })
        }
        api.windowElement?.let { window ->
            entries.add(window.update to windowUpdateHook(window,frames))
            around(window.closing,always=true,
                before={ quickSwitch(false); latest.get().get()?.beginTransition(true) },
                after={
                    if(it.getThrowable()!=null || it.getResult()==null) latest.get().get()?.let { active -> active.endTransition(active.transition) }
                })
            around(window.animate,always=true,
                before=before@ {
                    val original=it.getArg(0) ?: return@before
                    XposedHelpers.setAdditionalInstanceField(it.getThisObject(),WINDOW_PENDING,original)
                    val opening=window.scene(original) ?: return@before
                    val target=window.view(original)
                    val selected=(if(target!=null) card(target) else latest.get().get()?.cardAt(window.index(original))) ?: return@before
                    val active=selected.owner
                    if(!active.allowed || !selected.geometry.owned) return@before
                    val ticket=active.beginTransition()
                    if(ticket==0L) return@before
                    val scale=if(opening) selected.geometry.scale else active.endpointScale(window.index(original)) ?: selected.geometry.scale
                    val copy=window.scaled(original,scale,opening,selected.view.scaleX)
                    XposedHelpers.setAdditionalInstanceField(copy,WINDOW_RECEIPT,WindowReceipt(active,ticket))
                    motion?.mark(window.spring(it.getThisObject()!!),active,
                        if(opening) DeckSpringScene.OPEN else motion.closingScene(active),ticket)
                    XposedHelpers.setAdditionalInstanceField(it.getThisObject(),WINDOW_PENDING,copy)
                    it.getArgs()[0]=copy
                },
                after=afterAlways@ {
                    XposedHelpers.removeAdditionalInstanceField(it.getThisObject(),WINDOW_PENDING)
                    val params=it.getArg(0) ?: return@afterAlways
                    // Keep the weak receipt with native currentRectFParams: later
                    // frames must still belong to this owner/ticket/orientation.
                    val receipt=XposedHelpers.getAdditionalInstanceField(params,WINDOW_RECEIPT) as? WindowReceipt ?: return@afterAlways
                    val active=receipt.owner.get() ?: return@afterAlways
                    if(it.getThrowable()==null && receipt.matches(active) && window.accepted(params,it.getThisObject()!!))
                        active.linkSpring(window.spring(it.getThisObject()!!),receipt.ticket)
                    else {
                        XposedHelpers.removeAdditionalInstanceField(params,WINDOW_RECEIPT)
                        window.spring(it.getThisObject()!!)?.let { spring -> DeckMotion.clear(spring,active,receipt.ticket) }
                        active.endTransition(receipt.ticket)
                    }
                })
        }
        api.surfaceOcclusion?.let { entries.add(it.calculate to surfaceOcclusionHook(it,frames)) }
        entries.add(api.gesturePose to gesturePoseHook(api))
        entries.add(api.rebaseScroll to scrollRebaseHook())
        around(api.navToRecents,always=true,
            before={
                quickSwitch(false)
                val active=latest.get().get()
                try { active?.beginGestureEntry() }
                finally {
                    val spring=api.navSpring?.get(it.getThisObject())
                    radius?.enter(active,active?.transition ?: 0L,spring)
                    motion?.enter(active,DeckSpringScene.GESTURE,spring)
                }
            },
            after={
                try { latest.get().get()?.let { active ->
                    val ticket=active.finishGestureEntry(it.getThrowable()!=null)
                    if(ticket!=0L && api.navSpring!=null) {
                        val spring=api.navSpring.get(it.getThisObject())
                        motion?.mark(spring,active,DeckSpringScene.GESTURE,ticket)
                        active.linkSpring(spring,ticket)
                    }
                } } finally { motion?.leave(); radius?.leave() }
            })
        // Native classifies DOWN before assigning mWindowMode and dispatching
        // its state machine. A new gesture retires only the previous ticket.
        after(api.gestureMode) {
            val mode=it.getResult() as Int
            // Both admitted A14 families use 5/15 for full/half quick switch.
            gesture.quickSwitching=mode==5 || mode==15
            latest.get().get()?.gestureChanged()
        }
        before(api.quickSwitch) { quickSwitch(true) }
        before(api.halfQuickSwitch) { quickSwitch(true) }
        // Native entry already reloads the stack and requests its layout in the
        // same call. Refresh admission before that traversal without requesting
        // another layout on repeated state notifications or on exit.
        after(api.setOverview) {
            val active=owner(api.recentsStack.get(it.getThisObject())) ?: return@after
            if(it.getArg(0)==false) active.restoreStatusBar()
            active.refresh(false)
        }
        before(api.splitStart) { latest.get().get()?.suspend(true) }
        after(api.splitEnd) { latest.get().get()?.suspend(false) }
        val result=PreparedHookBatch().install(entries)
        // Separate optional pair. An unfamiliar launcher must keep the complete card pipeline.
        if(result==FeatureInstallResult.INSTALLED && !prefs.getBoolean("system_recents_hide_statusbar")) {
            ModuleHelper.guarded {
                val type=api.recentsContainer
                val complete=XposedHelpers.findClass(
                    "com.miui.home.recents.messages.FsGestureEnterRecentsCompleteEvent",param.classLoader)
                val landscape=api.exact(type,"isInLandscapeOverview",Boolean::class.javaPrimitiveType!!)
                entries.clear()
                before(api.exact(type,"exitLandscapeOverview",Void.TYPE)) {
                    val active=latest.get().get() ?: return@before
                    if(active.container===it.getThisObject()) active.restoreStatusBar()
                }
                after(api.exact(type,"onMessageEvent",Void.TYPE,complete)) {
                    val active=latest.get().get() ?: return@after
                    if(active.container===it.getThisObject() && landscape.invoke(active.container)==true)
                        active.hideMisalignedStatusBar()
                }
                PreparedHookBatch().install(entries)
            }
        }
        return result
    }

    internal fun openingAlignmentHook(frames: ThreadLocal<ArrayList<DeckOwner.Card?>>): MethodHook = object : MethodHook() {
        override fun before(callback: BeforeHookCallback) = ModuleHelper.guarded {
            val selected = card(callback.getArg(0)) ?: return@guarded
            val owner = selected.owner
            if (!owner.allowed) return@guarded
            // WindowElement synchronously asks RecentsView to align this same card again.
            if (frames.get()?.lastOrNull() !== selected || !owner.isOpening(selected)) {
                owner.alignOpening(selected, callback.getArg(1) as RectF, callback.getArg(2) as RectF,
                    callback.getArg(3) as Float, callback.getArg(4) as Float)
            }
            callback.returnAndSkip(null)
        }
    }

    internal fun windowUpdateHook(window: DeckWindowApi,frames: ThreadLocal<ArrayList<DeckOwner.Card?>>): MethodHook = paired(
        beforeBlock=before@ {
            val scope=frames.get() ?: ArrayList<DeckOwner.Card?>(2).also(frames::set)
            scope.add(null)
            val element=it.getThisObject()!!
            // startInMainThread can synchronously draw before animTo stores
            // currentRectFParams. That first frame belongs to the new request.
            val pending=XposedHelpers.getAdditionalInstanceField(element,WINDOW_PENDING)
            val params=pending ?: window.current(element) ?: return@before
            val opening=window.scene(params) ?: return@before
            val receipt=XposedHelpers.getAdditionalInstanceField(params,WINDOW_RECEIPT) as? WindowReceipt ?: return@before
            val active=receipt.owner.get() ?: return@before
            if(!receipt.matches(active)) return@before
            val selected=card(window.view(params))
                ?: (if(!opening) active.cardAt(window.index(params)) else null) ?: return@before
            if(selected.owner!==active) return@before
            if(!opening) {
                active.followEntryWindow(selected,it.getArg(1) as RectF,window.target(params))
                return@before
            }
            val progress=it.getArg(3) as Float
            val current=it.getArg(1) as RectF
            if(!active.alignOpening(selected,window.start(element),current,progress,
                ((.4f-progress)/.4f).coerceIn(0f,1f))) return@before
            scope[scope.lastIndex]=selected
            if (!active.openingHasPredecessor) return@before
            // getRotationRect uses currentRectFParams even if the new
            // animation's first synchronous frame uses a pending receipt.
            val nativeParams=if(pending==null) params else window.current(element) ?: params
            active.prepareOpeningSurface(window.rotation(nativeParams),current,it.getArg(6) as RectF)
        },
        afterBlock={ frames.get()?.let { scope -> if(scope.isNotEmpty()) scope.removeAt(scope.lastIndex) } },
        always=true)

    internal fun surfaceOcclusionHook(surface: DeckSurfaceOcclusion,frames: ThreadLocal<ArrayList<DeckOwner.Card?>>): MethodHook =
        object: MethodHook() {
            override fun after(callback: AfterHookCallback)=ModuleHelper.guarded {
                if(callback.getThrowable()!=null) return@guarded
                val result=callback.getResult() ?: return@guarded
                val selected=frames.get()?.lastOrNull()
                val clipped=if(selected!=null) {
                    val active=selected.owner
                    if (!active.openingSurfaceReady || !active.isOpening(selected)) return@guarded
                    surface.apply(active,callback.getThisObject()!!,callback.getArg(0)!!,callback.getArg(4) as Int,result)
                } else {
                    @Suppress("UNCHECKED_CAST")
                    val presentation=(XposedHelpers.getAdditionalInstanceField(callback.getArg(5),OPENING_SURFACE) as? WeakReference<DeckOpenAlignment.Surface>)?.get()
                        ?: return@guarded
                    surface.apply(presentation,callback.getThisObject()!!,callback.getArg(0)!!,callback.getArg(4) as Int,result)
                }
                if(clipped!==result) callback.setResult(clipped)
            }
        }

    // Only TaskViewUtils's opening getter takes a Task. Its caller still
    // converts from the visual Recents container to the native window axes.
    internal fun openingContentHook(): MethodHook = object: MethodHook() {
        override fun after(callback: AfterHookCallback)=ModuleHelper.guarded {
            if(callback.getThrowable()!=null || Looper.myLooper()!=Looper.getMainLooper()) return@guarded
            val rect=callback.getResult() as? RectF ?: return@guarded
            val task=callback.getArg(0) ?: return@guarded
            val owner=XposedHelpers.getAdditionalInstanceField(callback.getThisObject(),DeckOwner.OWNER) as? DeckOwner
            owner?.openingContent(task,rect)
        }
    }

    internal fun legacyOpeningCreated(selected: DeckOwner.Card,params: Any,spring: Any,skip: Boolean) {
        if(!skip) XposedHelpers.setAdditionalInstanceField(spring,OPENING_START,LegacyOpening(selected,params))
    }

    internal fun legacySpringStartHook(api: DeckNativeApi): MethodHook = object: MethodHook() {
        override fun before(callback: BeforeHookCallback)=ModuleHelper.guarded {
            // Native click creation/start is posted by LauncherAnimationRunner's
            // Main Handler. BreakableAnimManager can replace its start after create.
            if(Looper.myLooper()!=Looper.getMainLooper()) return@guarded
            val spring=callback.getThisObject()!!
            val request=XposedHelpers.removeAdditionalInstanceField(spring,OPENING_START) as? LegacyOpening ?: return@guarded
            val selected=request.card.get() ?: return@guarded
            val active=selected.owner
            if(active.transition!=request.ticket || active.geometryGeneration!=request.generation ||
                !active.allowed || !selected.geometry.owned ||
                XposedHelpers.getAdditionalInstanceField(selected.view,DeckOwner.CARD)!==selected) return@guarded
            val params=request.params.get() ?: return@guarded
            if(active.prepareOpening(selected,api.springStart!!.invoke(spring) as RectF))
                active.openingSurface()?.let { XposedHelpers.setAdditionalInstanceField(params,OPENING_SURFACE,WeakReference(it)) }
        }
    }

    internal fun scrollRebaseHook(): MethodHook = object: MethodHook() {
        override fun intercept(chain: io.github.libxposed.api.XposedInterface.Chain): Any? {
            val active=XposedHelpers.getAdditionalInstanceField(chain.getThisObject(),DeckOwner.OWNER) as? DeckOwner
            val prepared=ModuleHelper.guarded(false) { active?.prepareScrollRebase()==true }
            if(!prepared || active==null) return chain.proceed()
            val ticket=active.transition;val generation=active.geometryGeneration
            val result=chain.proceed()
            ModuleHelper.guarded { active.finishScrollRebase(ticket,generation) }
            return result
        }
    }

    internal fun gesturePoseHook(api: DeckNativeApi): MethodHook = object: MethodHook() {
        override fun before(callback: BeforeHookCallback) = ModuleHelper.guarded {
            val selected=XposedHelpers.getAdditionalInstanceField(callback.getArg(0),DeckOwner.CARD) as? DeckOwner.Card ?: return@guarded
            val modern=api.profile==DeckLauncherProfile.WINDOW_ELEMENT
            if(if(modern) callback.getArg(13)==true else api.gestureQuickSwitch!!.invoke(callback.getThisObject())==true) return@guarded
            val reference=callback.getArg(3) as Int
            if(reference==-1) {
                val mode=if(modern) callback.getArg(16) as Int else api.navWindowMode!!.getInt(callback.getThisObject())
                if(mode!=1) return@guarded // Only a Home gesture uses -1 as a virtual page.
            }
            val bend=if(modern) callback.getArg(15) as Float else api.gestureProgress!!.getFloat(callback.getThisObject())
            selected.owner.gestureInput(selected,callback.getArg(2) as RectF,reference,
                callback.getArg(5) as Float,300f*bend*bend*bend)?.let { input ->
                // Preserve native immediate/spring selection and its current
                // pose, velocity and completion. Forcing its flag off snaps
                // neighbors to their endpoints and runs cancellation work mid-frame.
                callback.getArgs()[2]=input
            }
        }
    }

    internal fun legacyOpeningHook(): MethodHook = object: MethodHook() {
        override fun intercept(chain: io.github.libxposed.api.XposedInterface.Chain): Any? {
            val horizontal=chain.getArg(2)==true
            // The native mode-1 branch already enters the shared alignOpen Hook.
            if(horizontal && chain.getArg(3)==1) return chain.proceed()
            val selected=XposedHelpers.getAdditionalInstanceField(chain.getArg(0),DeckOwner.CARD) as? DeckOwner.Card
                ?: return chain.proceed()
            val active=selected.owner
            if(active.transition==0L || !active.allowed || !selected.geometry.owned) return chain.proceed()
            val ticket=active.transition
            var prepared=false
            ModuleHelper.guarded { prepared=active.prepareOpening(selected,chain.getArg(5) as RectF) }
            val result=chain.proceed()
            if(prepared) ModuleHelper.guarded {
                if(active.transition!=ticket || !active.allowed || !selected.geometry.owned) return@guarded
                val progress=chain.getArg(1) as Float
                active.alignOpening(selected,chain.getArg(5) as RectF,chain.getArg(6) as RectF,progress,
                    ((.4f-progress)/.4f).coerceIn(0f,1f),nativeFaded=horizontal)
            }
            return result
        }
    }

    // One native interceptor owns both phases. A locally skipped call never
    // reached the former inner after hook, so it must not acquire cleanup now.
    internal fun paired(beforeBlock: (BeforeHookCallback)->Unit,afterBlock: (AfterHookCallback)->Unit,
        always: Boolean=false): MethodHook = object: MethodHook() {
        override fun before(callback: BeforeHookCallback)=ModuleHelper.guarded { beforeBlock(callback) }
        override fun after(callback: AfterHookCallback)=ModuleHelper.guarded {
            if(!callback.isSkipped && (always || callback.getThrowable()==null)) afterBlock(callback)
        }
    }

    internal fun <T> optionalMotion(resolve: () -> T): T? = try { resolve() }
    catch (error: Throwable) {
        FatalErrors.unwrapAndRethrowIfFatal(error)
        XposedHelpers.log("Deck: native window timing retained; optional motion ABI unavailable", error)
        null
    }
}
