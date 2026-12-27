package com.android.systemui.shared.recents.system

import android.graphics.Matrix
import android.graphics.Rect

// Opaque surface handles are identity tokens. No compositor is involved.
class RemoteAnimationTargetCompat(val taskId: Int,val mode: Int,val sourceContainerBounds: Rect,val position: android.graphics.Point)

class SyncRtSurfaceTransactionApplierCompat {
    class SurfaceParams(val surface: Any,val flags: Int,val alpha: Float,val matrix: Matrix,val windowCrop: Rect,
        val layer: Int,val relativeTo: Any,val relativeLayer: Int,val homeSurface: Any,val cornerRadius: Float,
        val backgroundBlurRadius: Int,val visible: Boolean,val shadowRadius: Float,val isShow: Boolean)
}
