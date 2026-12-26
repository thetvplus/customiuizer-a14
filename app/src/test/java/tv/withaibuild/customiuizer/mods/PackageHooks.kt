package tv.withaibuild.customiuizer.mods

import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import org.junit.Assert.assertNull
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
    try {
        XposedHelpers.moduleInst = Proxy.newProxyInstance(loader, arrayOf(XposedInterface::class.java)) { _, call, args ->
            if (call.name != "hook") return@newProxyInstance null
            val target = args!![0] as Executable
            object : XposedInterface.HookBuilder {
                override fun setPriority(priority: Int): XposedInterface.HookBuilder = this
                override fun setExceptionMode(mode: XposedInterface.ExceptionMode): XposedInterface.HookBuilder = this
                override fun setId(id: String?): XposedInterface.HookBuilder = error("No new ID")
                override fun intercept(hooker: XposedInterface.Hooker): XposedInterface.HookHandle {
                    assertNull("A target must install once", installed.put(target, hooker))
                    return Proxy.newProxyInstance(loader, arrayOf(XposedInterface.HookHandle::class.java)) { _, _, _ -> null } as XposedInterface.HookHandle
                }
            }
        } as XposedInterface
        val param = Proxy.newProxyInstance(loader, arrayOf(PackageReadyParam::class.java)) { _, call, _ ->
            if (call.name == "getClassLoader") loader else null
        } as PackageReadyParam
        install(param)
        block(installed)
    } finally { XposedHelpers.moduleInst = previous }
}
