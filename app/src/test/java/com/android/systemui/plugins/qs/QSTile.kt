package com.android.systemui.plugins.qs

interface QSTile {
    open class State(@JvmField var state: Int) {
        @JvmField var isTransient = false
        @JvmField var disabledByPolicy = false
    }

    class BooleanState(state: Int) : State(state) {
        @JvmField var value = state == 2
    }
}
