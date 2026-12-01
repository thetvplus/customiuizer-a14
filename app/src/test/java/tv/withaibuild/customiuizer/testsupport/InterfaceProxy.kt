package tv.withaibuild.customiuizer.testsupport

import java.lang.reflect.Proxy

internal fun <T : Any> interfaceProxy(type: Class<T>, body: (Any, String, Array<out Any?>?) -> Any?): T =
    checkNotNull(type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
        body(self, method.name, args)
    }))

internal fun <T : Any> interfaceProxy(type: Class<T>, body: (String, Array<out Any?>?) -> Any?): T =
    interfaceProxy(type) { _, name, args -> body(name, args) }
