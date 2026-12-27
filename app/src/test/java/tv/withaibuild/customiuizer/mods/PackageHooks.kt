package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import org.junit.Assert.assertTrue
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.lang.reflect.Executable
import java.lang.reflect.Proxy

internal fun withPackageHooks(
    loader: ClassLoader,
    install: (PackageReadyParam) -> Unit,
    block: (Map<Executable, XposedInterface.Hooker>) -> Unit,
) {
    val previous = XposedHelpers.moduleInst
    val installed = LinkedHashMap<Executable, XposedInterface.Hooker>()
    val duplicates = mutableListOf<Executable>()
    try {
        XposedHelpers.moduleInst = Proxy.newProxyInstance(loader, arrayOf(XposedInterface::class.java)) { _, call, args ->
            if (call.name != "hook") return@newProxyInstance null
            val target = args!![0] as Executable
            object : XposedInterface.HookBuilder {
                override fun setPriority(priority: Int): XposedInterface.HookBuilder = this
                override fun setExceptionMode(mode: XposedInterface.ExceptionMode): XposedInterface.HookBuilder = this
                override fun setId(id: String?): XposedInterface.HookBuilder = error("No new ID")
                override fun intercept(hooker: XposedInterface.Hooker): XposedInterface.HookHandle {
                    if (installed.putIfAbsent(target, hooker) != null) duplicates.add(target)
                    return Proxy.newProxyInstance(loader, arrayOf(XposedInterface.HookHandle::class.java)) { _, method, _ ->
                        if (method.name == "unhook") installed.remove(target, hooker)
                        null
                    } as XposedInterface.HookHandle
                }
            }
        } as XposedInterface
        val param = Proxy.newProxyInstance(loader, arrayOf(PackageReadyParam::class.java)) { _, call, _ ->
            if (call.name == "getClassLoader") loader else null
        } as PackageReadyParam
        install(param)
        // Assertions inside the proxy can be caught by the production installation boundary.
        assertTrue("Duplicate hooks: $duplicates", duplicates.isEmpty())
        block(installed)
    } finally { XposedHelpers.moduleInst = previous }
}
