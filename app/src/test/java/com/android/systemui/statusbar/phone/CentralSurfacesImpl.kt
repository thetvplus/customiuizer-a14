package com.android.systemui.statusbar.phone

import android.content.Context
import java.util.concurrent.Executor

class CentralSurfacesImpl(@JvmField val mContext: Context, @JvmField val mUiBgExecutor: Executor) {
    class State { @JvmField var mIsFullscreen = false }
    class Listener {
        fun onFullscreenStateChanged(fullscreen: Boolean) = Unit
        fun onFullscreenStateChanged() = Unit
    }
    @JvmField val mStatusBarStateController = State()
    @JvmField val mStateListener = Listener()
    fun start() = Unit
}
