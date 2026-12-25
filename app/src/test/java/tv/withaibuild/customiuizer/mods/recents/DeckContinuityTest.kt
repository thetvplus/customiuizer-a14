package tv.withaibuild.customiuizer.mods.recents

import android.graphics.RectF
import android.graphics.Matrix
import android.graphics.Point
import android.graphics.Rect
import android.view.View
import android.view.Surface
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers.setField
import org.robolectric.util.ReflectionHelpers.getField
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.IdentityHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class DeckContinuityTest {
    class Transform {
        @JvmField var rect=RectF()
        @JvmField var scale=1f
        @JvmField var visible=false
        @JvmField var z=0f
    }
    class Key(@JvmField var id: Int=7, @JvmField var windowingMode: Int=1)
    class Task(@JvmField val key: Key=Key()) {
        var grouped=false
        fun hasMultipleTasks()=grouped
    }
    class Header : FrameLayout(RuntimeEnvironment.getApplication()) {
        @JvmField val icon=View(context)
        @JvmField val title=TextView(context)
        @JvmField val badge=View(context)
    }
    class Thumbnail : View(RuntimeEnvironment.getApplication()) { @JvmField var radius=22 }
    class RootSprings(view: View) {
        private val x=androidx.dynamicanimation.animation.SpringAnimation(view,androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_X)
        private val y=androidx.dynamicanimation.animation.SpringAnimation(view,androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y)
        private val sx=androidx.dynamicanimation.animation.SpringAnimation(view,androidx.dynamicanimation.animation.DynamicAnimation.SCALE_X)
        private val sy=androidx.dynamicanimation.animation.SpringAnimation(view,androidx.dynamicanimation.animation.DynamicAnimation.SCALE_Y)
        private val alpha=androidx.dynamicanimation.animation.SpringAnimation(view,androidx.dynamicanimation.animation.DynamicAnimation.ALPHA)
        fun getTranslationXSpringAnim()=x
        fun getTranslationYSpringAnim()=y
        fun getScaleXSpringAnim()=sx
        fun getScaleYSpringAnim()=sy
        private val all by lazy { listOf(x,y,sx,sy,alpha) }
        fun getAllSpringAnim()=all
    }
    class TaskView : FrameLayout(RuntimeEnvironment.getApplication()) {
        val task=Task()
        @JvmField var mFullscreenProgress=0f
        val header=Header()
        val thumbnail=Thumbnail()
        private val springs by lazy { RootSprings(this) }
        var headerReads=0
        fun getHeaderView(): View { headerReads++; return header }
        fun getThumbnailView(): View=thumbnail
        fun getSpringAnimationImpl()=springs
    }
    class NativeStack : FrameLayout(RuntimeEnvironment.getApplication()) {
        var globalTransformCalls=0
        override fun transformMatrixToGlobal(matrix: Matrix) {
            globalTransformCalls++
            super.transformMatrixToGlobal(matrix)
        }
        fun nativeUpdate(view: TaskView,out: Transform,ignoredTiming: Any) {
            view.layout(out.rect.left.toInt(),out.rect.top.toInt(),out.rect.right.toInt(),out.rect.bottom.toInt())
        }
    }
    class RebaseAlgorithm : DeckOrientationTest.Algorithm() {
        internal lateinit var scope: DeckOwner.Scope
        fun nativeTransform(task: Task,q: Float,out: Transform): Transform {
            scope.write(task.key.id,q,out);return out
        }
    }
    class Handler {
        @JvmField val tasks=ArrayList<Any>()
        @JvmField val start=ArrayList<Transform>()
        @JvmField val end=ArrayList<Transform>()
    }
    class Visual { fun isLandscapeVisually()=true }
    class Scroller { @JvmField var scroll=0f }
    class Gesture {
        @JvmField var progress=.3f
        @JvmField var windowMode=2
        fun quickSwitch()=false
        fun pose()=Unit
    }
    class OpeningSpring {
        val start=RectF(100f,200f,700f,1400f)
        var reads=0
        fun getStartRect(): RectF { reads++;return start }
        fun startInGestureThread()=Unit
    }
    class Recents : FrameLayout(RuntimeEnvironment.getApplication()) {
        @JvmField var overview=true
        @JvmField var split=false
    }
    private fun <T> unconstructed(type: Class<T>): T {
        val field=Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible=true }
        return requireNotNull(type.cast(field.type.getMethod("allocateInstance",Class::class.java).invoke(field.get(null),type)))
    }
    private class Fixture(val owner: DeckOwner,val handler: Handler,val stack: FrameLayout,val cards: LinkedHashMap<View,DeckOwner.Card>)
    private class Chain(private val method: Method,private val receiver: Any?,private val args: List<Any?>,
        private val native: ()->Any?): XposedInterface.Chain {
        val reads=IntArray(args.size)
        override fun getExecutable()=method
        override fun getThisObject()=receiver
        override fun getArg(index: Int): Any? { reads[index]++;return args[index] }
        override fun getArgs(): List<Any?> = throw AssertionError("Argument list requested")
        override fun proceed()=native()
        override fun proceed(args: Array<Any?>): Any?=throw AssertionError("Native arguments changed")
        override fun proceedWith(receiver: Any): Any?=throw AssertionError("Native receiver changed")
        override fun proceedWith(receiver: Any,args: Array<Any?>): Any?=throw AssertionError("Native receiver or arguments changed")
    }
    private fun prepareCardScope(f: Fixture) {
        setField(f.owner.api, "visualLandscape", Visual::class.java.getMethod("isLandscapeVisually"))
        setField(f.owner, "current", f.owner.Scope(Visual()))
    }

    private fun Fixture.layoutScope(algorithm: DeckOrientationTest.Algorithm): DeckOwner.Scope {
        val type=algorithm.javaClass
        for((target,source) in mapOf("window" to "window","visualInsets" to "insets","base" to "base",
            "padding" to "padding","count" to "count","gap" to "gap","headerHeight" to "header","minimum" to "minimum"))
            setField(owner.api,target,type.getField(source))
        setField(owner.api,"visualLandscape",type.getMethod("isLandscapeVisually"))
        setField(owner.api,"minimumScroll",type.getMethod("calculateMinScrollP"))
        setField(owner,"headerConfig",DeckHeaderConfig(0,0))
        val scope=owner.Scope(algorithm)
        setField(owner,"current",scope)
        return scope
    }

    private fun fixture(): Fixture {
        val api=unconstructed(DeckNativeApi::class.java)
        setField(api,"recents",Recents::class.java)
        setField(api,"overview",Recents::class.java.getField("overview"))
        setField(api,"split",Recents::class.java.getField("split"))
        for(name in listOf("rect","scale","visible","z")) setField(api,name,Transform::class.java.getField(name))
        setField(api,"getTask",TaskView::class.java.getMethod("getTask"))
        setField(api,"getHeader",TaskView::class.java.getMethod("getHeaderView"))
        setField(api,"fullscreenProgress",TaskView::class.java.getField("mFullscreenProgress"))
        setField(api,"thumbnailRadius",Thumbnail::class.java.getField("radius"))
        for((target,source) in mapOf("currentTasks" to "tasks","startTransforms" to "start","endTransforms" to "end"))
            setField(api,target,Handler::class.java.getField(source))
        val owner=unconstructed(DeckOwner::class.java)
        setField(owner,"gestureBoundary",DeckGestureBoundary())
        val handler=Handler()
        val stack=NativeStack()
        val cards=LinkedHashMap<View,DeckOwner.Card>()
        for((name,value) in mapOf("api" to api,"handler" to handler,"stack" to stack,"cards" to cards,
            "drawCards" to ArrayList<DeckOwner.Card>(),"pairs" to IdentityHashMap<Any,Any>(),
            "depthOrder" to DeckDepthOrder(stack),"global" to Matrix(),"local" to Matrix(),"openingSurface" to Matrix(),
            "gestureReference" to RectF(),"gestureTarget" to RectF(),"occludingBounds" to RectF(),
            "depthIndices" to android.util.SparseIntArray(),"frozen" to HashMap<Any,Any>(),
            "linkedSprings" to ArrayList<Any>(),"router" to DeckTouchRouter { false },
            "ticketTimeout" to Runnable {})) setField(owner,name,value)
        setField(owner,"baseAllowed",true);setField(owner,"tasksAllowed",true)
        setField(owner,"geometryReady",true);setField(owner,"transition",1L)
        return Fixture(owner,handler,stack,cards)
    }
    @Test fun freeformKeepsSingleTaskCardsStackedAndOtherWindowModesStillFallBack() {
        val f=fixture()
        val api=f.owner.api
        val recents=Recents().apply { addView(f.stack) }
        setField(f.owner,"transition",0L)
        setField(api,"key",Task::class.java.getField("key"))
        setField(api,"id",Key::class.java.getField("id"))
        setField(api,"windowMode",Key::class.java.getField("windowingMode"))
        setField(api,"multiple",Task::class.java.getMethod("hasMultipleTasks"))
        val floating=Task(Key(8))
        val tasks=listOf(Task(),floating,Task(Key(9,0)))
        f.rotationContainer().mRecentsContainerRotation=Surface.ROTATION_0
        setField(f.owner,"rotation",Surface.ROTATION_0)
        val algorithm=DeckOrientationTest.Algorithm().apply {
            visual=false;count=tasks.size
            window.set(0,0,1080,2400);insets.setEmpty();base.set(0f,0f,588f,1280f)
        }
        val scope=f.layoutScope(algorithm)
        val front=Transform();val back=Transform()
        fun assertStacked() {
            f.owner.tasksChanged(tasks)
            assertTrue(scope.write(0,0f,front));assertTrue(scope.write(1,0f,back))
            assertTrue(front.visible && back.visible && front.z>back.z)
            assertTrue(back.rect.left<front.rect.left && RectF.intersects(front.rect,back.rect))
        }
        assertStacked()
        floating.key.windowingMode=5
        assertStacked()
        assertEquals("Reuse the native scroll calculation on repeated measures",0,algorithm.minimumCalls)
        recents.split=true
        assertFalse(f.owner.allowed)
        recents.split=false
        floating.grouped=true
        f.owner.tasksChanged(tasks);assertFalse(f.owner.allowed)
        assertEquals("Restore the native scroll limit on fallback",1,algorithm.minimumCalls)
        floating.grouped=false
        for(mode in listOf(2,3,4,6,99)) {
            floating.key.windowingMode=mode
            f.owner.tasksChanged(tasks);assertFalse(scope.write(0,0f,front))
        }
        floating.key.windowingMode=1
        assertStacked()
        assertEquals(2,algorithm.minimumCalls)
        f.owner.tasksChanged(null);assertFalse(f.owner.allowed)
        assertStacked()
    }
    private fun Fixture.rotationContainer(): DeckOrientationTest.Container {
        val container=DeckOrientationTest.Container(stack.context)
        setField(owner,"container",container)
        setField(owner,"rotation",Surface.ROTATION_90)
        setField(owner.api,"recentsRotation",container.javaClass.getField("mRecentsContainerRotation"))
        return container
    }
    @Test fun boundsArrivingBeforeRotationCannotReviveAnOldFrameOrWindow() {
        val f=fixture()
        val owner=f.owner
        f.rotationContainer()
        val algorithm=DeckOrientationTest.Algorithm()
        val scope=f.layoutScope(algorithm)
        val old=Transform()
        assertTrue(scope.write(0,0f,old))
        val receipt=IosRecentsDeckHooks.WindowReceipt(owner,owner.transition)
        algorithm.window.set(0,0,1080,2400)
        owner.refreshGeometry()
        assertFalse(owner.allowed)
        assertFalse(scope.contentAt(0,0f,RectF()))
        assertEquals(0L,owner.transition)
        assertTrue(DeckFrame.isRetired(old))
        // A cancelled rotation may return to the same dimensions and rotation.
        algorithm.window.set(0,0,2400,1080)
        owner.refreshGeometry()
        assertFalse(receipt.matches(owner))
        assertTrue(DeckFrame.isRetired(old))
    }
    @Test fun gestureOwnsOnlyItsFirstPreparedViewportInEitherDirection() {
        val f=fixture()
        val owner=f.owner
        val container=f.rotationContainer()
        val algorithm=DeckOrientationTest.Algorithm()
        val scope=f.layoutScope(algorithm)
        val transform=Transform()
        val content=RectF()
        setField(owner,"sequence",1L)
        for(turn in intArrayOf(Surface.ROTATION_0,Surface.ROTATION_270,Surface.ROTATION_0,Surface.ROTATION_90)) {
            val old=IosRecentsDeckHooks.WindowReceipt(owner,owner.transition)
            // performAppToRecents can start on either side of updateRotation.
            if(turn==Surface.ROTATION_0) owner.beginGestureEntry()
            owner.rotationChanged(turn)
            container.mRecentsContainerRotation=turn
            if(turn!=Surface.ROTATION_0) owner.beginGestureEntry()
            val ticket=owner.transition
            assertNotEquals(0L,ticket)
            algorithm.visual=turn!=Surface.ROTATION_0
            owner.refreshGeometry()
            assertFalse(owner.allowed)
            assertEquals(0L,owner.beginTransition())
            assertFalse(scope.contentAt(0,0f,content))
            if(algorithm.visual) {
                algorithm.window.set(0,0,2400,1080)
                algorithm.base.set(0f,0f,1100f,600f)
            } else {
                algorithm.window.set(0,0,1080,2400)
                algorithm.base.set(0f,0f,588f,1280f)
            }
            owner.refreshGeometry()
            assertFalse(old.matches(owner))
            assertTrue(scope.write(0,0f,transform))
            val endpoint=RectF(transform.rect).apply { top+=algorithm.header }
            scope.content(0,0f,endpoint)
            assertTrue(scope.contentAt(0,0f,content))
            assertEquals(content,endpoint)
            assertEquals(ticket,owner.finishGestureEntry(false))
        }
        owner.beginGestureEntry()
        assertEquals(0L,owner.finishGestureEntry(true))
        assertEquals(0L,owner.transition)
        owner.beginGestureEntry()
        val replacement=owner.beginTransition(true)
        assertNotEquals(0L,replacement)
        assertEquals(0L,owner.finishGestureEntry(false))
        assertEquals(replacement,owner.transition)
        owner.endTransition(replacement)
        owner.beginGestureEntry()
        algorithm.window.setEmpty()
        assertFalse(scope.write(0,0f,transform))
        assertFalse(scope.contentAt(0,0f,content))
        assertEquals(0L,owner.finishGestureEntry(false))
        assertEquals(0L,owner.transition)
    }
    @Test fun onlyMisalignedLandscapeOwnsTheVisibleStatusBarUntilExit() {
        val bars=WindowInsets.Type.statusBars()
        for(rotation in intArrayOf(Surface.ROTATION_90,Surface.ROTATION_270)) {
            val f=fixture()
            val owner=f.owner
            f.layoutScope(DeckOrientationTest.Algorithm())
            val requests=mutableListOf<Pair<String,Int>>()
            val controller=Proxy.newProxyInstance(javaClass.classLoader,arrayOf(WindowInsetsController::class.java)) {
                _,method,args -> requests.add(method.name to args[0] as Int);null
            } as WindowInsetsController
            val root=object: FrameLayout(owner.stack.context) {
                var shown=true
                override fun getWindowInsetsController()=controller
                override fun getRootWindowInsets()=WindowInsets.Builder().setVisible(bars,shown).build()
            }
            val container=f.rotationContainer()
            root.addView(container)
            setField(owner,"rotation",Surface.ROTATION_0)
            root.layout(0,0,1080,2400)
            owner.hideMisalignedStatusBar()
            setField(owner,"rotation",rotation)
            container.mRecentsContainerRotation=rotation
            root.layout(0,0,2400,1080)
            owner.hideMisalignedStatusBar()
            root.layout(0,0,1080,2400)
            root.shown=false
            owner.hideMisalignedStatusBar()
            owner.restoreStatusBar()
            assertTrue(requests.isEmpty())
            root.shown=true
            repeat(2) { owner.hideMisalignedStatusBar() }
            assertEquals(listOf("hide" to bars),requests)
            owner.refreshGeometry()
            assertEquals(1,requests.size)
            // The host window can catch up without a second visual rotation.
            root.layout(0,0,2400,1080)
            owner.refreshGeometry()
            assertEquals(listOf("hide" to bars,"show" to bars),requests)
            repeat(2) { owner.restoreStatusBar() }
            assertEquals(listOf("hide" to bars,"show" to bars),requests)
        }
    }
    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun legacyOpeningHandsTheSettlingCardSpringsOverOnceBeforeCapturingTheirPose() {
        val f=fixture();val api=f.owner.api
        setField(api,"profile",DeckLauncherProfile.LEGACY);setField(api,"cardSprings",DeckCardSpring(TaskView::class.java))
        setField(api,"springStart",OpeningSpring::class.java.getMethod("getStartRect"))
        prepareCardScope(f)
        val view=TaskView();f.stack.addView(view);view.layout(100,200,700,1400)
        val header=DeckHeaderOwner(view.header,view.header.icon,view.header.title,view.header.badge,DeckHeaderConfig(0,0))
        val geometry=DeckCardGeometry(view,f.stack).apply { apply(.8f) }
        val card=DeckOwner.Card(f.owner,geometry,view.task,7,0,header,1f,DeckCardShadow(view,view.thumbnail))
        f.cards[view]=card;setField(f.owner,"drawCards",arrayListOf(card))
        XposedHelpers.setAdditionalInstanceField(view,DeckOwner.CARD,card)
        val moving=view.getSpringAnimationImpl().getAllSpringAnim()
        val spring=OpeningSpring();val params=Any()
        var calls=0
        val callback=object: io.github.libxposed.api.XposedInterface.Chain {
            override fun getExecutable()=OpeningSpring::class.java.getMethod("startInGestureThread")
            override fun getThisObject()=spring
            override fun getArg(index: Int): Any?=throw AssertionError("No native start arguments")
            override fun getArgs(): List<Any?> = throw AssertionError("No argument array")
            override fun proceed(): Any? { calls++;return null }
            override fun proceed(updated: Array<Any?>): Any?=throw AssertionError("No remarshal")
            override fun proceedWith(receiver: Any): Any?=throw AssertionError("Native receiver changed")
            override fun proceedWith(receiver: Any,updated: Array<Any?>): Any?=throw AssertionError("Native receiver changed")
        }
        try {
            for(spring in moving) { spring.spring=androidx.dynamicanimation.animation.SpringForce(1f);spring.start() }
            IosRecentsDeckHooks.legacyOpeningCreated(card,params,spring,skip=true)
            IosRecentsDeckHooks.legacySpringStartHook(api).intercept(callback)
            assertTrue("Native skipViewChanges cannot acquire the card pose",moving.all { it.isRunning })
            assertEquals(0,spring.reads)
            IosRecentsDeckHooks.legacyOpeningCreated(card,params,spring,skip=false)
            assertEquals("Creation precedes native BreakableAnimManager's start rewrite",0,spring.reads)
            spring.start.set(80f,130f,720f,1510f)
            IosRecentsDeckHooks.legacySpringStartHook(api).intercept(callback)
            val alignment=getField<DeckOpenAlignment>(f.owner,"opening")
            assertEquals("Capture uses the final native continuation pose",spring.start,getField<RectF>(alignment,"start"))
            assertEquals(1,spring.reads)
            assertTrue("The old card clock cannot overwrite opening alignment",moving.none { it.isRunning })
            moving[0].start()
            IosRecentsDeckHooks.legacySpringStartHook(api).intercept(callback)
            assertTrue("Preparing another frame does not repeatedly cancel native work",moving[0].isRunning)
            assertEquals(1,spring.reads);assertEquals(3,calls)
        } finally {
            moving.forEach { it.cancel() }
            org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(f.owner,"clearOpening")
            card.release()
            XposedHelpers.removeAdditionalInstanceField(view,DeckOwner.CARD)
        }
    }
    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun aRunningNativeSpringCannotWriteItsOldCoordinatesBackOnTheFirstFrameAfterRebase() {
        val f=fixture();val api=f.owner.api
        val algorithm=RebaseAlgorithm()
        val scope=f.layoutScope(algorithm);algorithm.scope=scope
        setField(api,"scroll",Scroller::class.java.getField("scroll"));val scroller=Scroller()
        setField(f.owner,"scroller",scroller)
        setField(api,"taskTransform",algorithm.javaClass.getMethod("nativeTransform",Task::class.java,Float::class.javaPrimitiveType,Transform::class.java))
        setField(api,"updateView",NativeStack::class.java.getMethod("nativeUpdate",TaskView::class.java,Transform::class.java,Any::class.java))
        setField(api,"immediate",Any());setField(f.owner,"restoreTransform",Transform())
        setField(api,"cardSprings",DeckCardSpring(TaskView::class.java))
        val transform=Transform();assertTrue(scope.write(0,0f,transform))
        val view=TaskView();view.task.key.id=0;f.stack.addView(view)
        view.layout(transform.rect.left.toInt(),transform.rect.top.toInt(),transform.rect.right.toInt(),transform.rect.bottom.toInt())
        view.header.layout(0,0,view.width,52)
        val header=DeckHeaderOwner(view.header,view.header.icon,view.header.title,view.header.badge,DeckHeaderConfig(0,0))
        val geometry=DeckCardGeometry(view,f.stack).apply { apply(transform.scale) }
        val shadow=DeckCardShadow(view,view.thumbnail)
        val card=DeckOwner.Card(f.owner,geometry,view.task,0,0,header,1f,shadow)
        f.cards[view]=card;setField(f.owner,"drawCards",arrayListOf(card))
        XposedHelpers.setAdditionalInstanceField(f.stack,DeckOwner.OWNER,f.owner)
        val springs=view.getSpringAnimationImpl()
        val moving=listOf(springs.getScaleXSpringAnim(),springs.getScaleYSpringAnim(),springs.getTranslationYSpringAnim())
        val starts=floatArrayOf(.61f,.67f,-132f);val speeds=floatArrayOf(-.7f,-.9f,-30f)
        val before=RectF();val after=RectF()
        try {
            for(i in moving.indices) {
                moving[i].spring=androidx.dynamicanimation.animation.SpringForce(if(i==2) -200f else .55f)
                moving[i].setStartValue(starts[i]);moving[i].setStartVelocity(speeds[i]);moving[i].start()
                moving[i].doAnimationFrame(1000L)
            }
            geometry.localContent(before,52f)
            val oldMatrixScale=geometry.scale
            assertTrue(f.owner.prepareScrollRebase())
            scroller.scroll=-scope.gap;view.translationX-=615f // original native rebase
            f.owner.finishScrollRebase(f.owner.transition,f.owner.geometryGeneration)
            geometry.localContent(after,52f)
            assertEquals(before.left,after.left,.003f);assertEquals(before.top,after.top,.003f)
            val startX=view.scaleX;val startY=view.scaleY
            assertEquals(speeds[0]*startX/starts[0],getField<Float>(moving[0],"mVelocity"),.00001f)
            assertEquals(speeds[1]*startY/starts[1],getField<Float>(moving[1],"mVelocity"),.00001f)
            assertEquals(speeds[2]*oldMatrixScale/geometry.scale,getField<Float>(moving[2],"mVelocity"),.0001f)
            // Native resetTaskView retargets running axes without restarting them.
            for(i in moving.indices) {
                moving[i].spring!!.finalPosition=if(i==2) 0f else 1f
                moving[i].doAnimationFrame(1000L) // first native frame, no elapsed time
                assertTrue(moving[i].isRunning)
            }
            geometry.localContent(after,52f)
            assertEquals("Native spring cache must use the rebased X scale",startX,view.scaleX,.00001f)
            assertEquals("Native spring cache must use the rebased Y scale",startY,view.scaleY,.00001f)
            assertEquals(before.top,after.top,.003f);assertEquals(before.right,after.right,.003f)
        } finally {
            moving.forEach { it.cancel() };XposedHelpers.removeAdditionalInstanceField(f.stack,DeckOwner.OWNER);card.release()
        }
    }
    @Test fun scrollRebasePreservesNativeFailureIdentityAndRejectsARetiredGeometry() {
        for(failed in listOf(false,true)) {
            val f=fixture();val view=TaskView();f.stack.addView(view);view.layout(0,0,600,1200)
            val geometry=DeckCardGeometry(view,f.stack)
            prepareCardScope(f)
            val header = DeckHeaderOwner(view.header, view.header.icon, view.header.title, view.header.badge, DeckHeaderConfig(0, 0))
            val card = DeckOwner.Card(f.owner, geometry, view.task, view.task.key.id, 0, header, 1f, DeckCardShadow(view, view.thumbnail))
            getField<MutableList<DeckOwner.Card>>(f.owner, "drawCards").add(card)
            XposedHelpers.setAdditionalInstanceField(f.stack,DeckOwner.OWNER,f.owner)
            val failure=IllegalStateException("native rebase failed");val result=Any();var calls=0
            val callback=object: io.github.libxposed.api.XposedInterface.Chain {
                override fun getExecutable()=Gesture::class.java.getMethod("pose")
                override fun getThisObject()=f.stack
                override fun getArg(index: Int): Any?=throw AssertionError("No input rewrite")
                override fun getArgs(): List<Any?> = throw AssertionError("No input remarshal")
                override fun proceed(): Any { calls++;if(failed)throw failure;setField(f.owner,"geometryGeneration",1L);return result }
                override fun proceed(args: Array<Any?>): Any=throw AssertionError("No input remarshal")
                override fun proceedWith(receiver: Any): Any=throw AssertionError("Native receiver changed")
                override fun proceedWith(receiver: Any,args: Array<Any?>): Any=throw AssertionError("Native receiver changed")
            }
            try {
                val observed=runCatching { IosRecentsDeckHooks.scrollRebaseHook().intercept(callback) }
                if(failed) assertSame(failure,observed.exceptionOrNull()) else assertSame(result,observed.getOrThrow())
                assertEquals(1,calls)
                assertEquals(0f,view.translationX,0f);assertEquals(1f,view.scaleX,0f)
            } finally { XposedHelpers.removeAdditionalInstanceField(f.stack,DeckOwner.OWNER);card.release() }
        }
    }
    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun aNewlyVisibleCardStartsAtItsDeckScaleBeforeTheFirstNativeComposition() {
        val f=fixture();val api=f.owner.api
        setField(api,"getThumbnail",TaskView::class.java.getMethod("getThumbnailView"))
        setField(api,"key",Task::class.java.getField("key"));setField(api,"id",Key::class.java.getField("id"))
        for((target,source) in mapOf("headerIcon" to "icon","headerTitle" to "title","headerBadge" to "badge"))
            setField(api,target,Header::class.java.getField(source))
        prepareCardScope(f)
        setField(f.owner,"headerConfig",DeckHeaderConfig(0,0))
        val view=TaskView();f.stack.addView(view);view.layout(0,0,800,1400)
        val transform=Transform();f.owner.putFrame(transform,3,.72f,true,.25f,1f)
        val frame=XposedHelpers.getAdditionalInstanceField(transform,DeckOwner.FRAME) as DeckFrame
        val card=requireNotNull(f.owner.card(view,frame))
        try {
            assertEquals("A refill card has no previous full-size Deck pose to animate from",.72f,card.geometry.scale,0f)
            assertNotNull(view.animationMatrix)
            assertNull(card.animation)
        } finally { f.owner.remove(view) }
    }
    @Test fun releasePoseKeepsTheNativeSpringFlagAndLeavesTheHiddenSnapshotUnshadowed() {
        verifyGesturePose(reference=0, windowMode=2, admitted=true)
    }

    @Test fun homeGestureUsesTheDeckPoseForTheVirtualPage() {
        verifyGesturePose(reference=-1, windowMode=1, admitted=true)
    }

    @Test fun missingRunningTaskInAnAppGestureKeepsTheNativePose() {
        verifyGesturePose(reference=-1, windowMode=2, admitted=false)
    }

    private fun verifyGesturePose(reference: Int, windowMode: Int, admitted: Boolean) {
        for(profile in DeckLauncherProfile.entries) for(animate in listOf(false,true)) for(index in 0..1) {
            val f=fixture();val api=f.owner.api
            val algorithm=DeckOrientationTest.Algorithm()
            val scope=f.layoutScope(algorithm)
            setField(api,"profile",profile)
            setField(api,"gestureProgress",Gesture::class.java.getField("progress"))
            setField(api,"gestureQuickSwitch",Gesture::class.java.getMethod("quickSwitch"))
            setField(api,"navWindowMode",Gesture::class.java.getField("windowMode"))
            setField(api,"scroll",Scroller::class.java.getField("scroll"))
            setField(f.owner,"scroller",Scroller())
            assertTrue(scope.write(0,0f,Transform()))
            f.stack.clipChildren=false
            val view=TaskView();f.stack.addView(view);view.layout(500,200,1600,800)
            view.addView(view.thumbnail);view.thumbnail.layout(0,52,1100,600);view.thumbnail.alpha=0f
            val geometry=DeckCardGeometry(view,f.stack).apply { apply(.8f) }
            val shadow=DeckCardShadow(view,view.thumbnail)
            val header = DeckHeaderOwner(view.header, view.header.icon, view.header.title, view.header.badge, DeckHeaderConfig(0, 0))
            val card = DeckOwner.Card(f.owner, geometry, view.task, view.task.key.id, index, header, 1f, shadow)
            XposedHelpers.setAdditionalInstanceField(view,DeckOwner.CARD,card)
            val completion=Runnable {}
            val endpoint=RectF().also { assertTrue(scope.contentAt(index,0f,it)) }
            val nativeWindow=RectF().apply {
                assertTrue(scope.contentAt(0,0f,this))
                if(reference==-1) offset(width()+25f,0f)
            }
            val originalWindow=RectF(nativeWindow)
            val args=arrayOf<Any?>(view,index,nativeWindow,reference,0,25f,1f,animate,.9f,.5f,completion,0f,0f,false,0,.3f,windowMode,android.graphics.Rect())
            val gesture=Gesture().apply { this.windowMode=windowMode }
            var calls=0
            val callback=object: io.github.libxposed.api.XposedInterface.Chain {
                override fun getExecutable()=Gesture::class.java.getMethod("pose")
                override fun getThisObject()=gesture
                override fun getArg(index: Int)=args[index]
                override fun getArgs(): List<Any?> = args.toList()
                override fun proceed(): Any? { calls++;return null }
                override fun proceed(updated: Array<Any?>): Any? { updated.copyInto(args);return proceed() }
                override fun proceedWith(receiver: Any): Any?=throw AssertionError("Native receiver changed")
                override fun proceedWith(receiver: Any,updated: Array<Any?>): Any?=throw AssertionError("Native receiver changed")
            }
            try {
                IosRecentsDeckHooks.gesturePoseHook(api).intercept(callback)
                assertEquals(1,calls)
                if(admitted) {
                    assertNotSame("The native pose must consume the Deck input for $profile",nativeWindow,args[2])
                    val input=args[2] as RectF
                    val nativeCenterX=input.centerX()+(reference-index)*(input.width()+25f)
                    val nativeCenterY=input.top+300f*.3f*.3f*.3f+(view.height-algorithm.header)*input.width()/view.width*.5f
                    val frameCenterX=view.left+view.width*.5f
                    val frameCenterY=view.top+view.height*.5f
                    assertEquals(endpoint.centerX(),frameCenterX+(nativeCenterX-frameCenterX)*geometry.scale,.001f)
                    assertEquals(endpoint.centerY(),frameCenterY+(nativeCenterY-frameCenterY)*geometry.scale,.001f)
                    assertEquals(endpoint.width(),input.width()*geometry.scale,.001f)
                    assertSame(shadow, view.outlineProvider)
                    val outline=android.graphics.Outline()
                    shadow.getOutline(view,outline)
                    assertTrue("An app leash alone cannot cast a shadow from the hidden card",outline.isEmpty)
                } else assertSame(nativeWindow,args[2])
                assertEquals("Release must start the native card spring instead of snapping its endpoint",animate,args[7])
                assertSame(completion,args[10])
                assertEquals(originalWindow,nativeWindow)
            } finally { XposedHelpers.removeAdditionalInstanceField(view,DeckOwner.CARD);card.release() }
        }
    }
    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun theOpeningGetterUsesTheClickedCardsRenderedContentBeforeNativeRotation() {
        for(rotation in intArrayOf(0,1,3)) {
            val f=fixture()
            val root=FrameLayout(f.stack.context)
            val container=FrameLayout(f.stack.context)
            val recents=Recents()
            root.addView(container);container.addView(recents);recents.addView(f.stack)
            root.layout(0,0,1080,2400)
            container.layout(0,0,if(rotation==0) 1080 else 2400,if(rotation==0) 2400 else 1080)
            container.pivotX=0f;container.pivotY=0f;container.rotation=rotation*90f
            container.translationX=if(rotation==1) 1080f else 0f
            container.translationY=if(rotation==3) 2400f else 0f
            recents.layout(0,0,container.width,container.height);f.stack.layout(36,48,1000,1030)
            setField(f.owner,"container",container)
            setField(f.owner,"depthObserver",f.stack.viewTreeObserver)
            prepareCardScope(f)
            val view=TaskView();f.stack.addView(view);view.layout(120,190,920,790)
            view.header.layout(0,0,800,50)
            view.pivotX=140f;view.pivotY=110f
            view.scaleX=.9f;view.scaleY=.85f;view.translationX=90f;view.translationY=-36f
            val header=DeckHeaderOwner(view.header,view.header.icon,view.header.title,view.header.badge,DeckHeaderConfig(0,0))
            val geometry=DeckCardGeometry(view,f.stack).apply { apply(.72f) }
            val card=DeckOwner.Card(f.owner,geometry,view.task,7,0,header,1f,DeckCardShadow(view,view.thumbnail))
            f.cards[view]=card
            XposedHelpers.setAdditionalInstanceField(f.stack,DeckOwner.OWNER,f.owner)
            try {
                val native=RectF(1f,2f,3f,4f)
                var calls=0
                val hook=IosRecentsDeckHooks.openingContentHook()
                val method=TaskView::class.java.getMethod("getTask")
                fun query(task: Any)=hook.intercept(Chain(method,f.stack,listOf(task)) { calls++;RectF(native) }) as RectF
                assertEquals(native,query(view.task)) // Existing entry ticket is insufficient.
                f.owner.beginOpening(card)
                assertEquals(native,query(Task()))
                for(translation in floatArrayOf(90f,24f)) {
                    view.translationX=translation
                    val result=query(view.task)
                    val expected=RectF();geometry.screenContent(expected,50f)
                    val toScreen=Matrix();container.transformMatrixToGlobal(toScreen);toScreen.mapRect(result)
                    for((edge,actual) in listOf(expected.left to result.left,expected.top to result.top,
                        expected.right to result.right,expected.bottom to result.bottom))
                        assertEquals("Native rotation $rotation must land on the rendered card",edge,actual,.003f)
                }
                f.owner.endTransition(f.owner.transition,cancelled=true)
                assertEquals(native,query(view.task))
                assertEquals(5,calls)
            } finally {
                XposedHelpers.removeAdditionalInstanceField(f.stack,DeckOwner.OWNER)
                card.release()
            }
        }
    }
    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun fixedPortraitWindowKeepsOpeningAndOcclusionInTheVisualTaskSpaceInBothLandscapeDirections() {
        for(rotation in intArrayOf(1,3)) for(selectedIndex in 0..1) for(profile in DeckLauncherProfile.entries) {
            val f=fixture()
            val root=FrameLayout(f.stack.context)
            val container=FrameLayout(f.stack.context)
            root.addView(container);container.addView(f.stack)
            root.layout(0,0,1080,2400);container.layout(0,0,2400,1080);f.stack.layout(0,0,2400,1080)
            container.pivotX=0f;container.pivotY=0f;container.rotation=rotation*90f
            container.translationX=if(rotation==1) 1080f else 0f
            container.translationY=if(rotation==3) 2400f else 0f
            setField(f.owner,"container",container)
            setField(f.owner,"rotation",rotation)
            val api=f.owner.api
            setField(api,"profile",profile)
            if(profile==DeckLauncherProfile.LEGACY) {
                setField(api,"cardSprings",DeckCardSpring(TaskView::class.java))
                setField(api,"surfaceOcclusion",unconstructed(DeckSurfaceOcclusion::class.java))
            }
            prepareCardScope(f)
            val cards=(0..1).map { index ->
                val view=TaskView();f.stack.addView(view)
                val left=400-index*200
                view.layout(left,200,left+800,800)
                view.addView(view.header);view.header.layout(0,0,800,50)
                val icon=View(view.context);val title=TextView(view.context);val badge=View(view.context)
                for(child in arrayOf(icon,title,badge)) view.header.addView(child)
                val header=DeckHeaderOwner(view.header,icon,title,badge,DeckHeaderConfig(0,0))
                val geometry=DeckCardGeometry(view,f.stack).apply { apply(.8f) }
                val shadow=DeckCardShadow(view,view.thumbnail)
                DeckOwner.Card(f.owner,geometry,view.task,index,index,header,1f,shadow).also { f.cards[view]=it }
            }
            setField(f.owner,"drawCards",ArrayList(cards))
            try {
                val selected=cards[selectedIndex]
                val neighbor=cards[1-selectedIndex]
                val start=RectF();selected.geometry.screenContent(start,0f)
                XposedHelpers.setAdditionalInstanceField(selected.view,DeckOwner.CARD,selected)
                try {
                    if(profile==DeckLauncherProfile.LEGACY) {
                        // The first Legacy frame can already fade its neighbors.
                        val method=DeckContinuityTest::class.java.getDeclaredMethod("fixedPortraitWindowKeepsOpeningAndOcclusionInTheVisualTaskSpaceInBothLandscapeDirections")
                        val chain=Chain(method,null,listOf(selected.view,0f,true,3,Any(),start,start)) { neighbor.view.alpha=.4f;null }
                        IosRecentsDeckHooks.legacyOpeningHook().intercept(chain)
                        assertEquals("The first native fade cannot seed the Deck presentation",1f,neighbor.view.alpha,0f)
                        if(selectedIndex==1) {
                            val shown=RectF();selected.geometry.localContent(shown,0f)
                            val front=RectF();neighbor.geometry.localContent(front,0f)
                            val surface=requireNotNull(f.owner.openingSurface())
                            surface.update(start,0f)
                            assertEquals("Legacy projects the front card to the visual Surface X axis",
                                front.left,surface.boundary(shown),.003f)
                        }
                    } else {
                        verifyWindowElementCrop(selected,neighbor,start,rotation,selectedIndex==1)
                    }
                } finally { XposedHelpers.removeAdditionalInstanceField(selected.view,DeckOwner.CARD) }
                for(progress in floatArrayOf(.5f,0f,1f)) {
                    val end=RectF(0f,0f,1080f,2400f)
                    val current=RectF(start.left+(end.left-start.left)*progress,
                        start.top+(end.top-start.top)*progress,start.right+(end.right-start.right)*progress,
                        start.bottom+(end.bottom-start.bottom)*progress)
                    f.owner.alignOpening(selected,start,current,progress,1f-progress)
                }
                val shown=RectF();neighbor.geometry.localContent(shown,0f)
                if(selectedIndex==0) assertTrue("The back card unfolds out of the visible window: r=$rotation, rect=$shown",shown.right<=-24.99f)
                else assertTrue("The front card clears the opening app: r=$rotation, rect=$shown",shown.left>=2424.99f)
                assertEquals("Window alignment reuses the bound header",0,(neighbor.view as TaskView).headerReads)
            } finally {
                org.robolectric.util.ReflectionHelpers.callInstanceMethod<Unit>(f.owner,"clearOpening")
                cards.forEach { it.release() };f.cards.clear()
                f.owner.endTransition(f.owner.transition)
            }
        }
    }
    private fun verifyWindowElementCrop(selected: DeckOwner.Card,neighbor: DeckOwner.Card,start: RectF,rotation: Int,behind: Boolean) {
        val owner=selected.owner
        val stack=owner.stack as NativeStack
        setField(owner.current,"fullWidth",stack.width.toFloat())
        setField(owner.current,"fullHeight",stack.height.toFloat())
        val window=DeckWindowApiTest.windowApi()
        val element=DeckWindowApiTest.Element()
        element.mAnim.start.set(start)
        val type=DeckWindowApiTest.Type.OPEN_FROM_RECENTS
        // A synchronous frame uses the pending receipt but native current rotation.
        val pending=DeckWindowApiTest.params(type,view=selected.view)
        element.animTo(DeckWindowApiTest.params(type,rotation=rotation))
        XposedHelpers.setAdditionalInstanceField(element,"a14.recents.deck.window.pending",pending)
        XposedHelpers.setAdditionalInstanceField(pending,"a14.recents.deck.window.receipt",IosRecentsDeckHooks.WindowReceipt(owner,owner.transition))
        val scopes=ThreadLocal<ArrayList<DeckOwner.Card?>>()
        val align=IosRecentsDeckHooks.openingAlignmentHook(scopes)
        val update=IosRecentsDeckHooks.windowUpdateHook(window,scopes)
        val surface=DeckSurfaceOcclusionTest.api()
        val crop=IosRecentsDeckHooks.surfaceOcclusionHook(surface,scopes)
        val shown=RectF();selected.geometry.localContent(shown,0f)
        val front=RectF();neighbor.geometry.localContent(front,0f)
        val bounds=Rect(0,0,stack.width,stack.height)
        val helper=DeckSurfaceOcclusionTest.Helper().apply { mSourceStackBounds.set(bounds);mCurrentRectWithInsets.set(shown) }
        val target=DeckSurfaceOcclusionTest.Remote(selected.taskId,0,bounds,Point())
        fun cropFrame(shouldClip: Boolean) {
            val result=DeckSurfaceOcclusionTest.params(Rect().also(shown::round))
            val originalRight=result.windowCrop.right
            val chain=Chain(surface.calculate,helper,listOf(target,null,null,null,0,Any(),null,0,null,false)) { result }
            assertSame(result,crop.intercept(chain))
            assertEquals(if(shouldClip) 1 else 0,chain.reads[0])
            assertEquals(if(shouldClip) front.left.toInt() else originalRight,result.windowCrop.right)
        }
        fun updateFrame(surfaceRect: RectF,shouldClip: Boolean) {
            val transforms=stack.globalTransformCalls
            val chain=Chain(window.update,element,listOf(0f,start,0f,0f,false,Rect(),surfaceRect)) {
                val nested=Chain(window.update,element,listOf(selected.view,start,start,0f,1f)) {
                    error("Deck owns alignment for this card")
                }
                align.intercept(nested)
                assertEquals("The same frame must not read or transform its neighbor geometry twice",0,nested.reads[1])
                cropFrame(shouldClip)
                null
            }
            update.intercept(chain)
            assertEquals("Use the same stack transform throughout a native frame",1,stack.globalTransformCalls-transforms)
            assertEquals("Only a card with a predecessor reads Surface geometry",if(behind) 1 else 0,chain.reads[6])
        }
        updateFrame(shown,behind)
        cropFrame(false) // Once the native update returns, its crop scope is gone.
        if(behind) updateFrame(start,false) // Incompatible axes cannot reuse the earlier projection.
    }
    @Test fun anUnpreparedViewportCannotStartAWindowHandoff() {
        val f=fixture()
        setField(f.owner,"geometryReady",false);setField(f.owner,"transition",0L)
        setField(f.owner,"linkedSprings",ArrayList<Any>())
        setField(f.owner,"frozen",HashMap<Any,Any>())
        setField(f.owner,"router",DeckTouchRouter { false })
        setField(f.owner,"ticketTimeout",Runnable {})
        val ticket=f.owner.beginTransition()
        try { assertEquals("No window ticket before its viewport is ready",0L,ticket) }
        finally { f.owner.endTransition(ticket) }
    }
    @Test fun backgroundGeometryQueriesCannotCreateADeckWindowIntent() {
        val f=fixture()
        setField(f.owner,"transition",0L)
        Recents().addView(f.stack)
        // The audited Launcher initializes mInOverviewState to true even while
        // its shared task container is used by other window consumers.
        assertTrue(f.owner.allowed)
        repeat(8) {
            assertEquals("A shared task-rectangle query is not a Deck entry",0L,f.owner.beginTransition())
            assertEquals(0L,f.owner.transition)
        }
        val ticket=f.owner.beginTransition(true)
        try { assertTrue("An explicit app-to-Deck intent can still start",ticket!=0L) }
        finally { f.owner.endTransition(ticket) }
    }
    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun quickSwitchRetiresDeckPresentationAndBlocksReplacementOwnersUntilTheNextDeckIntent() {
        val f=fixture();val replacement=fixture()
        setField(f.owner,"sequence",1L)
        val boundary=DeckGestureBoundary()
        setField(f.owner,"gestureBoundary",boundary);setField(replacement.owner,"gestureBoundary",boundary)
        Recents().addView(f.stack);Recents().addView(replacement.stack)
        setField(f.owner,"callbacks",android.os.Handler(android.os.Looper.getMainLooper()))
        f.layoutScope(DeckOrientationTest.Algorithm())
        val view=TaskView();f.stack.addView(view);view.layout(0,0,800,1500)
        view.addView(view.header)
        val icon=View(view.context);val title=TextView(view.context);val badge=View(view.context)
        for(child in arrayOf(icon,title,badge)) view.header.addView(child)
        val header=DeckHeaderOwner(view.header,icon,title,badge,DeckHeaderConfig(0,0))
        val geometry=DeckCardGeometry(view,f.stack).apply { apply(.75f) }
        assertNotNull("The old Deck matrix is present before quick-switch admission changes",view.animationMatrix)
        val shadow=DeckCardShadow(view,view.thumbnail)
        // The pool may already have rebound this View. Native properties belong
        // to the new task and must survive release of the old Deck matrix.
        val card=DeckOwner.Card(f.owner,geometry,Any(),0,0,header,1f,shadow)
        f.cards[view]=card
        val old=IosRecentsDeckHooks.WindowReceipt(f.owner,1L)
        view.scaleX=.93f;view.scaleY=.91f;view.translationX=37f
        try {
            boundary.quickSwitching=true
            assertFalse(f.owner.allowed);assertFalse(replacement.owner.allowed)
            assertEquals(0L,f.owner.beginTransition(true));assertEquals(0L,replacement.owner.beginTransition(true))
            assertFalse(old.matches(f.owner))
            f.owner.gestureChanged()
            assertEquals(0L,f.owner.transition);assertTrue(f.cards.isEmpty())
            assertNull(view.animationMatrix)
            assertEquals(.93f,view.scaleX,0f);assertEquals(.91f,view.scaleY,0f);assertEquals(37f,view.translationX,0f)
            assertEquals(1L,f.owner.geometryGeneration)
            repeat(4) { assertEquals(0L,f.owner.beginTransition()) }
            boundary.quickSwitching=false
            setField(f.owner,"geometryReady",true)
            val next=f.owner.beginTransition(true)
            assertTrue(next!=0L);assertTrue(f.owner.allowed)
            assertFalse("A quick-switch completion cannot revive the previous receipt",old.matches(f.owner))
        } finally {
            setField(f.owner,"closed",true);f.owner.endTransition(f.owner.transition)
            card.release();f.cards.clear()
        }
    }
    @Test fun repeatedOpeningGeometryQueriesKeepOneTicketAndTheCurrentPresentation() {
        val f=fixture()
        val host=Robolectric.buildActivity(android.app.Activity::class.java).setup().visible()
        host.get().setContentView(f.stack)
        setField(f.owner,"sequence",1L)
        setField(f.owner,"linkedSprings",ArrayList<Any>())
        val frozen=hashMapOf(0 to Any())
        setField(f.owner,"frozen",frozen)
        setField(f.owner,"router",DeckTouchRouter { false })
        setField(f.owner,"ticketTimeout",Runnable {})
        val opening=DeckOpenAlignment(1,RectF(0f,0f,400f,800f))
        setField(f.owner,"opening",opening)
        val receipt=IosRecentsDeckHooks.WindowReceipt(f.owner,1L)
        try {
            repeat(8) {
                assertEquals("Read-only start-rect queries reuse the click's transition",1L,f.owner.beginTransition())
                assertSame(opening,getField<DeckOpenAlignment>(f.owner,"opening"))
                assertEquals(1,frozen.size)
                assertTrue(receipt.matches(f.owner))
            }
            assertEquals("A new deliberate intent still replaces the transition",2L,f.owner.beginTransition(true))
            assertFalse(receipt.matches(f.owner))
            assertTrue(frozen.isEmpty())
            assertNull(getField<DeckOpenAlignment?>(f.owner,"opening"))
        } finally {
            setField(f.owner,"closed",true)
            f.owner.endTransition(f.owner.transition)
            host.pause().stop().destroy()
        }
    }
    @Test fun queuedGestureBoundaryCannotRetireAClosedStack() {
        val f=fixture()
        setField(f.owner,"gestureBoundary",DeckGestureBoundary().apply { quickSwitching=true })
        setField(f.owner,"callbacks",android.os.Handler(android.os.Looper.getMainLooper()))
        val thread=Thread { f.owner.gestureChanged() };thread.start();thread.join()
        setField(f.owner,"closed",true)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(0L,f.owner.geometryGeneration)
        assertEquals(1L,f.owner.transition)
    }
    @Test fun rightNeighborEntersContinuouslyWhenTheOldestCardIsDismissedAtTheScrollEdge() {
        val f=fixture(); val view=TaskView()
        val model=IosDeckGeometry(1080f,864f,3f)
        fun endpoint(cursor: Float,visible: Boolean)=Transform().also {
            val left=model.left(5,cursor,0f)
            it.rect.set(left,100f,left+864f,1700f)
            f.owner.putFrame(it,5,model.scale(5,cursor),visible,.16f,1f)
        }
        val a=endpoint(7f,false);val b=endpoint(6f,true)
        assertTrue(a.rect.left>1350f);assertTrue(b.rect.left<1080f)
        f.handler.tasks.add(view.task);f.handler.start.add(a);f.handler.end.add(b)
        // Native updateTaskViewTransforms copies the start, then evaluates LTRB.
        // Include reverse progress: cancellation must retrace the same geometry.
        for(progress in floatArrayOf(0f,.1f,.5f,1f,.5f,0f)) {
            val out=Transform()
            val left=a.rect.left+(b.rect.left-a.rect.left)*progress
            out.rect.set(left,100f,left+864f,1700f)
            f.owner.interpolate(progress)
            f.owner.applyInterpolation(view,out)
            f.owner.interpolate(null)
            assertEquals("Refill must start outside the right edge and follow native progress",left,out.rect.left,.001f)
            assertEquals(a.scale+(b.scale-a.scale)*progress,out.scale,.0001f)
            assertTrue(out.visible)
        }
    }
    @Test fun oldNativeTransformCopiesCannotAcquireANewOrientationGeneration() {
        val f=fixture();val source=Transform();val target=Transform()
        f.owner.putFrame(source,2,.8f,true,.3f,1f)
        val old=XposedHelpers.getAdditionalInstanceField(source,DeckOwner.FRAME) as DeckFrame
        repeat(8) {
            setField(f.owner,"geometryGeneration",f.owner.geometryGeneration+1)
            assertFalse("Native copy must not revalidate a retired orientation",old.copyTo(target))
            assertTrue("Reject the stale native rectangle as well as its Deck scale",DeckFrame.isRetired(target))
            val next=Transform()
            DeckFrame.copy(target,next)
            assertTrue("A second native copy must retain rejection",DeckFrame.isRetired(next))
            f.owner.putFrame(next,2,.7f,true,.3f,1f)
            assertFalse("Freshly computed current geometry can take over",DeckFrame.isRetired(next))
        }
    }
    @Test fun windowFramesCannotCrossTicketsOwnersOrRepeatedOrientationChanges() {
        val f=fixture();val other=fixture()
        val original=IosRecentsDeckHooks.WindowReceipt(f.owner,1L)
        assertTrue(original.matches(f.owner));assertFalse(original.matches(other.owner))
        repeat(8) {
            val ticket=f.owner.transition
            val receipt=IosRecentsDeckHooks.WindowReceipt(f.owner,ticket)
            assertTrue(receipt.matches(f.owner))
            setField(f.owner,"geometryGeneration",f.owner.geometryGeneration+1)
            assertFalse(receipt.matches(f.owner))
            setField(f.owner,"transition",ticket+1)
            assertFalse(receipt.matches(f.owner))
        }
        val current=IosRecentsDeckHooks.WindowReceipt(f.owner,f.owner.transition)
        setField(f.owner,"closed",true)
        assertFalse(current.matches(f.owner));assertFalse(original.matches(f.owner))
    }
    @Test fun entryAlphaWritesAfterTheFirstFrameAreCorrectedBeforeDrawingWithoutTouch() {
        val f=fixture();val view=TaskView();f.stack.addView(view)
        val header=FrameLayout(view.context);val icon=View(view.context);val title=TextView(view.context);val badge=View(view.context)
        for(child in arrayOf(icon,title,badge)) header.addView(child)
        val headerOwner=DeckHeaderOwner(header,icon,title,badge,DeckHeaderConfig(0,0))
        prepareCardScope(f)
        val shadow = DeckCardShadow(view, view.thumbnail)
        val geometry = DeckCardGeometry(view, f.stack)
        val card = DeckOwner.Card(f.owner, geometry, view.task, view.task.key.id, 3, headerOwner, 1f, shadow)
        f.cards[view] = card
        getField<MutableList<DeckOwner.Card>>(f.owner, "drawCards").add(card)
        headerOwner.pose(.8f,3,-.35f)
        try {
            f.owner.onPreDraw() // The first frame cannot be the only reconciliation.
            for(alpha in floatArrayOf(.2f,.6f,1f)) {
                header.alpha=alpha // Native ViewPropertyAnimator bypasses TaskView setters.
                title.alpha=1f
                f.owner.onPreDraw()
                assertEquals(alpha*.7075f,header.alpha,.001f)
                assertEquals(0f,title.alpha,0f)
            }
        } finally { card.release() }
        assertEquals(1f,header.alpha,0f)
    }
}
