package tv.withaibuild.customiuizer.mods.recents

import android.content.Context
import android.graphics.RectF
import com.miui.home.recents.views.RecentsContainer
import com.miui.home.recents.views.TaskStackView
import com.miui.home.recents.views.TaskStackViewsAlgorithmHorizontal
import com.miui.home.recents.views.TaskView
import org.junit.After
import org.robolectric.RuntimeEnvironment
import org.robolectric.util.ReflectionHelpers.setField

abstract class DeckOwnerTestBase {
    private val owners=mutableListOf<DeckOwner>()

    internal class Fixture(context: Context,profile: DeckLauncherProfile,val boundary: DeckGestureBoundary,
        val algorithm: TaskStackViewsAlgorithmHorizontal) {
        val container=RecentsContainer(context)
        val stack=TaskStackView(context,algorithm)
        val handler=stack.mTouchHandler
        val owner=DeckOwner(stack,DeckNativeApi(javaClass.classLoader!!,profile),DeckHeaderConfig(0,0),null,container,boundary)

        fun bind(view: TaskView,index: Int=0,scale: Float=1f): DeckOwner.Card {
            if(view.parent==null) stack.addView(view)
            return requireNotNull(owner.card(view,DeckFrame(owner,RectF(),index,scale,true,1f,1f)))
        }
    }

    internal fun fixture(profile: DeckLauncherProfile=DeckLauncherProfile.LEGACY,
        boundary: DeckGestureBoundary=DeckGestureBoundary(),
        algorithm: TaskStackViewsAlgorithmHorizontal=TaskStackViewsAlgorithmHorizontal(),
        context: Context=RuntimeEnvironment.getApplication()): Fixture {
        val f=Fixture(context,profile,boundary,algorithm)
        owners.add(f.owner)
        // Detached Robolectric views lack a hardware-accelerated display.
        setField(f.owner,"baseAllowed",true)
        check(f.owner.beginTransition(true)==1L)
        return f
    }

    @After fun closeDeckOwners() {
        owners.forEach { it.close() }
    }
}
