package com.android.incallui

import android.content.Context
import org.junit.Assert.assertFalse

@Suppress("unused", "UNUSED_PARAMETER")
class InCallPresenter(@JvmField val mContext: Context) {
    enum class InCallState { INCOMING, OUTGOING }
    class Notifier {
        var cancels = 0
        fun cancelInCall() { cancels++ }
    }

    @JvmField val mStatusBarNotifier = Notifier()
    var shows = 0
    fun startUi(state: InCallState) = true
    fun startUi(unrelated: String) = false
    fun showInCall(a: Boolean, b: Boolean) {
        assertFalse(a)
        assertFalse(b)
        shows++
    }
}
