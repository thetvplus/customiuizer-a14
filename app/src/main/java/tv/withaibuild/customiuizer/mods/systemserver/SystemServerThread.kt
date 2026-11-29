package tv.withaibuild.customiuizer.mods.systemserver

import android.os.Handler
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

internal fun systemBackgroundHandler(loader: ClassLoader): Handler {
    val thread = XposedHelpers.findClass("com.android.internal.os.BackgroundThread", loader)
    return XposedHelpers.callStaticMethod(thread, "getHandler") as Handler
}
