package com.android.systemui.qs.tileimpl

import android.view.View
import com.android.systemui.plugins.qs.QSTile.BooleanState
import org.robolectric.RuntimeEnvironment

/** Selected A14 tile contract; the real queue/renderer remains a device check. */
class QSTileImpl(private val spec: String = "night", state: Int = 2) {
    class Host {
        var collapses=0
        var failure: RuntimeException?=null
        var collapsing: (()->Unit)?=null
        fun collapsePanels() { failure?.let { throw it };collapses++;collapsing?.invoke() }
    }
    @JvmField val mHost=Host()
    @JvmField var mPendingShowStateMessage=false
    @JvmField var mClickEventId=0
    var stateFailure: RuntimeException?=null
    @JvmField val mContext = RuntimeEnvironment.getApplication()
    private val current = BooleanState(state)
    var nativeClicks=0
    var headerMessages=0
    fun getState(): BooleanState { stateFailure?.let { throw it };return current }
    fun getTileLabel(): CharSequence = "Night mode"
    fun handleRefreshState(arg: Any?) { if (arg is Boolean) current.value = arg }
    fun getTileSpec()=spec
    fun click(view: View?) { nativeClicks++;mClickEventId++;mPendingShowStateMessage=true }
    var stateCallbacks=0
    var accessibilityCallbacks=0
    fun refresh(state: Int) {
        if(current.state==state) return
        current.state=state;stateCallbacks++;accessibilityCallbacks++
        if(mPendingShowStateMessage) { showStateMessage("State changed");mPendingShowStateMessage=false }
    }
    fun destroy() { mPendingShowStateMessage=false }
    fun showStateMessage(message: CharSequence?) { headerMessages++ }
}
