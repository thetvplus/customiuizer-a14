package tv.withaibuild.customiuizer.mods.recents

import android.graphics.RectF
import android.view.View
import com.miui.home.recents.views.TaskView
import io.github.libxposed.api.XposedInterface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers.setField

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class DeckLegacyOpeningTest : DeckOwnerTestBase() {
    private inner class Opening(bind: Boolean=true) {
        val host=fixture()
        val owner=host.owner
        val context=host.stack.context
        val selected=TaskView()
        val card=if(bind) host.bind(selected) else null
    }
    private class Chain(f: Opening,val values: Array<Any?>,val native: (Array<Any?>)->Any?): XposedInterface.Chain {
        var proceeds=0
        var argumentCopies=0
        private val method=requireNotNull(f.owner.api.legacyOpeningFrame)
        override fun getExecutable()=method
        override fun getThisObject(): Any?=null
        override fun getArg(index: Int)=values[index]
        override fun getArgs(): List<Any?> { argumentCopies++;return values.toList() }
        override fun proceed(): Any? { proceeds++;return native(values) }
        override fun proceed(args: Array<Any?>): Any? { proceeds++;return native(args) }
        override fun proceedWith(receiver: Any): Any?=throw AssertionError("receiver changed")
        override fun proceedWith(receiver: Any,args: Array<Any?>): Any?=throw AssertionError("receiver changed")
    }
    @Test fun everyLegacyClipModeUnfoldsVisibleNeighborsFromTheFirstSampleAndCanReverse() {
        for(horizontal in listOf(false,true)) for(mode in 0..3) {
            val f=Opening()
            val neighbor=View(f.context).apply { layout(450,200,1050,1400) }
            val header=View(f.context)
            val start=RectF(100f,200f,700f,1400f)
            val alignment=DeckOpenAlignment(7,start)
            alignment.add(neighbor,header,RectF(450f,200f,1050f,1400f),1)
            setField(f.owner,"opening",alignment)
            try {
                for(progress in floatArrayOf(0f,.1f,.25f,.5f,1f,.35f,0f)) {
                    val current=RectF(100f*(1f-progress),200f*(1f-progress),700f+200f*progress,1400f+400f*progress)
                    val chain=Chain(f,arrayOf(f.selected,progress,horizontal,mode,Any(),start,current)) { args ->
                        // External ROM UI callback's verified branch. Surface clipping
                        // has already consumed its own original mode and is untouched.
                        assertSame(start,args[5]);assertSame(current,args[6])
                        assertEquals(progress,args[1])
                        if(args[2]==true && args[3]==1)
                            alignment.apply(args[6] as RectF,args[1] as Float,(1f-progress/.4f).coerceIn(0f,1f))
                        else if(args[2]==true) neighbor.alpha=(1f-2f*progress).coerceIn(0f,1f)
                        null
                    }
                    IosRecentsDeckHooks.legacyOpeningHook().intercept(chain)
                    assertEquals(1,chain.proceeds)
                    assertEquals("Neighbor remains visible while moving",1f,neighbor.alpha,0f)
                    assertEquals("The foreground card retains its scale in every clip mode",1f,neighbor.scaleX,.0001f)
                    if(progress==0f) assertEquals(0f,neighbor.translationX,.0001f)
                    else assertTrue("No late fade-only gap",neighbor.translationX>0f)
                    assertEquals("No per-frame argument array or remarshal",0,chain.argumentCopies)
                    assertEquals("Caller mode is retained for Surface code",mode,chain.values[3])
                }
            } finally {
                f.owner.remove(f.selected)
            }
        }
    }
    @Test fun missingOwnershipRetiredTransitionAndQuickSwitchKeepTheNativeBranch() {
        for(reason in 0..4) {
            val f=Opening(bind=reason!=0)
            when(reason) {
                1 -> setField(f.owner,"transition",0L)
                2 -> f.owner.close()
                3 -> f.host.boundary.quickSwitching = true
                4 -> requireNotNull(f.card).geometry.release()
            }
            val args=arrayOf<Any?>(f.selected,.2f,false,3,Any(),RectF(),RectF())
            val result=Any()
            val chain=Chain(f,args) { actual -> assertSame(args,actual);result }
            try {
                assertSame(result,IosRecentsDeckHooks.legacyOpeningHook().intercept(chain))
                assertEquals(1,chain.proceeds);assertEquals(0,chain.argumentCopies)
            } finally {
                f.owner.remove(f.selected)
            }
        }
    }
    @Test fun adaptingTheUiBranchPreservesNativeFailureIdentityAndDoesNotRetry() {
        val f=Opening()
        val failure=IllegalStateException("native callback")
        val chain=Chain(f,arrayOf(f.selected,.2f,true,3,Any(),RectF(),RectF())) { throw failure }
        try {
            assertSame(failure,runCatching { IosRecentsDeckHooks.legacyOpeningHook().intercept(chain) }.exceptionOrNull())
            assertEquals(1,chain.proceeds)
        } finally {
            f.owner.remove(f.selected)
        }
    }
}
