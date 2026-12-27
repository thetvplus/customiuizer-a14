package tv.withaibuild.customiuizer.mods.utils

import java.lang.ref.WeakReference
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

internal fun awaitOwnerGc(description: String, observed: () -> Boolean) {
    val start = TimeSource.Monotonic.markNow()
    do {
        System.gc()
        if (observed()) return
        Thread.sleep(20)
    } while (start.elapsedNow() < 5.seconds)
    throw AssertionError(description)
}

internal fun <T> afterOwnerCollection(register: (Any) -> T): T {
    val (reference, result) = Any().let { WeakReference(it) to register(it) }
    awaitOwnerGc("A registration still retains its owner") { reference.refersTo(null) }
    return result
}
