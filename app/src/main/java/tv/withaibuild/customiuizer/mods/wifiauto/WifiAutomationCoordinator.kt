package tv.withaibuild.customiuizer.mods.wifiauto

import tv.withaibuild.customiuizer.mods.vpn.VpnAutoSwitchCoordinator
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.KEEP
import tv.withaibuild.customiuizer.utils.WifiAutomaticSettings.Rule
import tv.withaibuild.customiuizer.utils.VpnAutoSwitchSettings.Target

/** Single-handler state; only ownership is shared. Each native control keeps its own implementation. */
internal class WifiAutomationCoordinator(private val backend: Backend) {
    enum class Property { DND, RINGER, ROTATION }
    interface Backend {
        fun read(property: Property): Int?
        fun write(property: Property, value: Int): Int?
        fun vpn(): VpnAutoSwitchCoordinator.Backend?
        fun vpnBusy(): Boolean
        fun vpnTarget(): Target
    }
    private val leases = Array(Property.entries.size) { WifiSettingLease() }
    private val vpn = WifiVpnLease()
    private var selected: Rule? = null
    private var known = false
    val pendingRestoration get() = leases.any { it.owned }

    private fun target(property: Property): Int? {
        val scene = selected ?: return null
        if (leases[property.ordinal].overridden) return null
        return when (property) {
            Property.DND -> scene.dnd
            Property.RINGER -> scene.ringer
            Property.ROTATION -> scene.rotation
        }.takeUnless { it == KEEP }
    }

    private fun watches(property: Property) = leases[property.ordinal].tracked || target(property) != null
    val watchesAudio get() = watches(Property.DND) || watches(Property.RINGER)
    val watchesRotation get() = watches(Property.ROTATION)

    fun network(scene: Rule?, reliable: Boolean, vpnChanged: Boolean = false) {
        if (known == reliable && selected == scene) {
            if (reliable && vpnChanged) syncVpn(observeOnly = true)
            return
        }
        known = reliable
        selected = scene
        if (reliable) sync()
    }

    fun sync(propertiesOnly: Boolean = false) {
        if (!known) return
        if (watchesAudio || watchesRotation) syncProperties()
        if (!propertiesOnly) syncVpn()
        if (selected == null) {
            leases.forEach { it.finishSession() }
            vpn.end()
        }
    }

    private fun syncProperties() {
        // Observe both audio properties before either write, so a native DND side effect isn't mistaken for manual input.
        val current = arrayOfNulls<Int>(leases.size)
        for (i in leases.indices) {
            val property = Property.entries[i]
            if (!watches(property)) continue
            val lease = leases[i]
            val value = backend.read(property)
            current[i] = value
            lease.observe(value)
            if (target(property) != null) lease.prepare(value)
        }
        var priorWrite = false
        var dndConfirmed = false
        for (i in leases.indices) {
            val property = Property.entries[i]
            val lease = leases[i]
            val target = target(property)
            if (target == null && !lease.tracked) continue
            val value = if (priorWrite) backend.read(property) else current[i]
            if (property == Property.RINGER && dndConfirmed) lease.nativeSideEffect(value)
            val changed = lease.apply(target, value) { requested ->
                val result = backend.write(property, requested)
                if (property == Property.DND) dndConfirmed = result == requested
                result
            }
            priorWrite = priorWrite || changed
        }
    }

    private fun syncVpn(observeOnly: Boolean = false) =
        vpn.reconcile(selected?.vpn?.takeIf { it != KEEP }, backend, observeOnly)

    fun statesChanged(commandsAllowed: Boolean, propertiesOnly: Boolean = false) {
        if (known && commandsAllowed) sync(propertiesOnly)
        else for (i in leases.indices) {
            val lease = leases[i]
            if (lease.tracked) lease.observe(backend.read(Property.entries[i]))
        }
    }

    fun close(restore: Boolean) {
        selected = null
        known = restore
        if (restore) {
            sync()
            known = pendingRestoration
        } else {
            leases.forEach { it.end() }
            vpn.end()
        }
    }
}
