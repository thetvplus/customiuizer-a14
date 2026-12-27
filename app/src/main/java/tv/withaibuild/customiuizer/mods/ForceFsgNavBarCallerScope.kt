package tv.withaibuild.customiuizer.mods

import java.lang.reflect.Method
import java.lang.reflect.Modifier

private const val SHOW_BACK_STUB_LAMBDA_PREFIX = "lambda\$showBackStubWindow\$"
private const val UPDATE_FSG_VISIBILITY_LAMBDA_PREFIX =
    "lambda\$updateFsgWindowVisibilityState\$"
private const val BASE_RECENTS_LAMBDA_SUFFIX = "\$BaseRecentsImpl"

/** Only side-window visibility reads are overridden. A navigation update keeps the ROM value. */
internal class ForceFsgNavBarCallerScope {
    private val caller = ThreadLocal<Any>()

    fun isActive(): Boolean = caller.get() === this
    fun updating(owner: Any): Boolean = caller.get() === owner

    inline fun <T> call(updateOwner: Any? = null, block: () -> T): T {
        val previous = caller.get()
        caller.set(updateOwner ?: this)
        return try {
            block()
        } finally {
            if (previous == null) caller.remove() else caller.set(previous)
        }
    }
}

internal fun resolveForceFsgNavBarCallerMethods(baseRecentsClass: Class<*>): List<Method> {
    val methods = baseRecentsClass.declaredMethods.filter { method ->
        !Modifier.isStatic(method.modifiers) && method.returnType == Void.TYPE && when {
            method.name == "updateFsgWindowState" -> method.parameterTypes.isEmpty()
            method.name.startsWith(SHOW_BACK_STUB_LAMBDA_PREFIX) &&
                method.name.endsWith(BASE_RECENTS_LAMBDA_SUFFIX) ->
                method.parameterTypes.contentEquals(arrayOf(Boolean::class.javaPrimitiveType!!))
            method.name.startsWith(UPDATE_FSG_VISIBILITY_LAMBDA_PREFIX) &&
                method.name.endsWith(BASE_RECENTS_LAMBDA_SUFFIX) ->
                method.parameterTypes.contentEquals(
                    arrayOf(Boolean::class.javaPrimitiveType!!, String::class.java)
                )
            else -> false
        }
    }

    if (methods.count { it.name == "updateFsgWindowState" } != 1 ||
        methods.count { it.name.startsWith(SHOW_BACK_STUB_LAMBDA_PREFIX) } != 1 ||
        methods.count { it.name.startsWith(UPDATE_FSG_VISIBILITY_LAMBDA_PREFIX) } != 1
    ) return emptyList()
    return methods.sortedBy { it.name }
}
