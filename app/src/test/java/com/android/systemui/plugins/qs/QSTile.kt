package com.android.systemui.plugins.qs

interface QSTile {
    class BooleanState(@JvmField var state: Int) {
        @JvmField var value = state == 2
        @JvmField var isTransient = false
    }
}
