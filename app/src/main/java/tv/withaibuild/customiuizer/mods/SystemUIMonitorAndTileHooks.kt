package tv.withaibuild.customiuizer.mods

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.provider.Settings
import android.view.View
import android.widget.Switch
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import miui.telephony.TelephonyManager
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.DeviceInfoMonitor
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.ReceiverRegistry
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.PrefMap
import java.lang.ref.WeakReference

@Suppress("MemberVisibilityCanBePrivate")
object SystemUIMonitorAndTileHooks {

    @JvmStatic
    fun MonitorDeviceInfoHook(lpparam: PackageReadyParam, mPrefs: PrefMap) {
        DeviceInfoMonitor.hook(lpparam, mPrefs)
    }

    private const val FIVE_G = "custom_5G"
    private const val FPS = "custom_FPS"
    private const val FLOATING_TIME = "custom_floatingtime"
    private const val TIME_SETTING = "miui_time_floating_window"
    private const val STOCK = "miui_quick_settings_tiles_stock"
    private const val SPEC = "a14.tileSpec"
    private const val OBSERVER = "a14.tileObserver"
    private const val FLINGER = "a14.surfaceFlinger"

    private class TileSpec(val name: String, private val labelRes: Int, iconName: String, drawable: Int) {
        // Keep the host's distinct state IDs, sharing one vector for the two tints.
        val onIcon = MainModule.getResourceHooks().addFakeResource(iconName + "_on", drawable, "drawable")
        val offIcon = MainModule.getResourceHooks().addFakeResource(iconName + "_off", drawable, "drawable")

        fun label(tile: Any): String = ModuleHelper.getModuleRes(context(tile)).getString(labelRes)
    }

    private fun context(tile: Any) = XposedHelpers.getObjectField(tile, "mContext") as Context

    private fun spec(tile: Any?) = XposedHelpers.getAdditionalInstanceField(tile, SPEC) as TileSpec?

    @SuppressLint("DiscouragedApi")
    internal fun installCustomTiles(param: PackageReadyParam, prefs: PrefMap): FeatureInstallResult {
        val tiles = LinkedHashMap<String, TileSpec>(4)
        if (prefs.getBoolean("system_fivegtile")) {
            tiles[FIVE_G] = TileSpec(FIVE_G, R.string.qs_toggle_5g, "ic_qs_m5g", R.drawable.ic_qs_5g)
        }
        if (prefs.getBoolean("system_cc_fpstile")) {
            tiles[FPS] = TileSpec(FPS, R.string.qs_toggle_fps, "ic_qs_mfps", R.drawable.ic_qs_fps)
        }
        if (prefs.getBoolean("system_cc_floatingtimetile")) {
            tiles[FLOATING_TIME] = TileSpec(FLOATING_TIME, R.string.qs_toggle_floatingtime, "ic_qs_mfloatingtime", R.drawable.ic_qs_second)
        }
        if (tiles.isEmpty()) return FeatureInstallResult.SKIPPED

        return ModuleHelper.guarded(FeatureInstallResult.FAILED_PERMANENT) {
            val loader = param.classLoader
            val app = loader.loadClass("com.android.systemui.SystemUIApplication")
            val factory = loader.loadClass("com.android.systemui.qs.tileimpl.MiuiQSFactory")
            val nfc = loader.loadClass("com.android.systemui.qs.tiles.MiuiNfcTile")
            val state = loader.loadClass("com.android.systemui.plugins.qs.QSTile\$State")
            val icon = loader.loadClass("com.android.systemui.qs.tileimpl.QSTileImpl\$ResourceIcon")
                .getDeclaredMethod("get", Int::class.javaPrimitiveType)
            val provider = XposedHelpers.findField(factory, "nfcTileProvider")
            // Publish the factory and its overrides together. A partial NFC proxy could toggle real NFC.
            PreparedHookBatch().install(listOf(
                app.getDeclaredMethod("onCreate") to object : MethodHook() {
                    override fun after(callback: AfterHookCallback) {
                        val context = callback.getThisObject() as Context
                        val id = context.resources.getIdentifier(STOCK, "string", "com.android.systemui")
                        if (id == 0) return
                        val stock = context.getString(id)
                        val names = stock.split(',')
                        val updated = buildString {
                            append(stock)
                            for (name in tiles.keys) if (name !in names) {
                                if (isNotEmpty()) append(',')
                                append(name)
                            }
                        }
                        if (updated != stock) MainModule.getResourceHooks()
                            .setObjectReplacement("com.android.systemui", "string", STOCK, updated)
                    }
                },
                factory.getDeclaredMethod("createTile", String::class.java) to object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        val definition = tiles[callback.getArg(0) as? String ?: return] ?: return
                        val tile = XposedHelpers.callMethod(provider.get(callback.getThisObject()), "get") ?: return
                        if (!nfc.isInstance(tile) || spec(tile) != null) return
                        XposedHelpers.setAdditionalInstanceField(tile, SPEC, definition)
                        try {
                            XposedHelpers.callMethod(tile, "handleInitialize")
                            XposedHelpers.callMethod(tile, "handleStale")
                        } catch (failure: Throwable) {
                            XposedHelpers.removeAdditionalInstanceField(tile, SPEC)
                            setListening(tile, definition.name, false)
                            ModuleHelper.guarded { XposedHelpers.callMethod(tile, "destroy") }
                            throw failure
                        }
                        callback.returnAndSkip(tile)
                    }
                },
                nfc.getDeclaredMethod("isAvailable") to object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        if (spec(callback.getThisObject()) != null) callback.returnAndSkip(true)
                    }
                },
                nfc.getDeclaredMethod("getTileLabel") to object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        val tile = callback.getThisObject() ?: return
                        val definition = spec(tile) ?: return
                        callback.returnAndSkip(definition.label(tile))
                    }
                },
                nfc.getDeclaredMethod("handleSetListening", Boolean::class.javaPrimitiveType) to object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        val tile = callback.getThisObject() ?: return
                        val definition = spec(tile) ?: return
                        callback.returnAndSkip(null)
                        setListening(tile, definition.name, callback.getArg(0) as Boolean)
                    }
                },
                nfc.getDeclaredMethod("handleShowStateMessage") to object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        if (spec(callback.getThisObject()) != null) callback.returnAndSkip(null)
                    }
                },
                nfc.getDeclaredMethod("getLongClickIntent") to object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        val definition = spec(callback.getThisObject()) ?: return
                        callback.returnAndSkip(if (definition.name == FIVE_G) Intent(Intent.ACTION_MAIN).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                            component = ComponentName("com.android.phone", "com.android.phone.settings.MiuiFiveGNetworkSetting")
                        } else null)
                    }
                },
                nfc.getDeclaredMethod("handleClick", View::class.java) to object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        val tile = callback.getThisObject() ?: return
                        val definition = spec(tile) ?: return
                        callback.returnAndSkip(null)
                        when (definition.name) {
                            FIVE_G -> TelephonyManager.getDefault().run { setUserFiveGEnabled(!isUserFiveGEnabled()) }
                            FPS -> {
                                val current = XposedHelpers.getObjectField(tile, "mState")
                                val enabled = XposedHelpers.getBooleanField(current, "value")
                                if (frameRate(tile, if (enabled) 0 else 1)) XposedHelpers.callMethod(tile, "refreshState")
                            }
                            FLOATING_TIME -> XposedHelpers.callStaticMethod(Settings.System::class.java, "putIntForUser",
                                context(tile).contentResolver, TIME_SETTING, if (floatingTime(tile)) 0 else 1, -2)
                        }
                    }
                },
                nfc.getDeclaredMethod("handleUpdateState", state, Any::class.java) to object : MethodHook() {
                    override fun before(callback: BeforeHookCallback) {
                        val tile = callback.getThisObject() ?: return
                        val definition = spec(tile) ?: return
                        callback.returnAndSkip(null)
                        val enabled = when (definition.name) {
                            FIVE_G -> TelephonyManager.getDefault().isUserFiveGEnabled()
                            FPS -> frameRate(tile, 2)
                            else -> floatingTime(tile)
                        }
                        val target = callback.getArg(0)
                        val label = definition.label(tile)
                        XposedHelpers.setBooleanField(target, "value", enabled)
                        XposedHelpers.setIntField(target, "state", if (enabled) 2 else 1)
                        XposedHelpers.setObjectField(target, "label", label)
                        XposedHelpers.setObjectField(target, "contentDescription", label)
                        XposedHelpers.setObjectField(target, "expandedAccessibilityClassName", Switch::class.java.name)
                        XposedHelpers.setObjectField(target, "icon", icon.invoke(null, if (enabled) definition.onIcon else definition.offIcon))
                    }
                }
            ))
        }
    }

    private fun floatingTime(tile: Any) = (XposedHelpers.callStaticMethod(Settings.System::class.java,
        "getIntForUser", context(tile).contentResolver, TIME_SETTING, 0, -2) as Int) != 0

    // QSTileImpl serializes listening changes and sends false on destruction.
    internal fun setListening(tile: Any, name: String, listening: Boolean) {
        if (name == FPS) {
            if (!listening) XposedHelpers.removeAdditionalInstanceField(tile, FLINGER)
            else if (XposedHelpers.getAdditionalInstanceField(tile, FLINGER) == null) {
                val manager = XposedHelpers.findClass("android.os.ServiceManager", tile.javaClass.classLoader)
                val service = XposedHelpers.callStaticMethod(manager, "getService", "SurfaceFlinger")
                XposedHelpers.setAdditionalInstanceField(tile, FLINGER, service)
            }
            return
        }

        if (!listening) {
            val old = XposedHelpers.removeAdditionalInstanceField(tile, OBSERVER) as? TileObserver ?: return
            old.release(name)
            return
        }
        if (XposedHelpers.getAdditionalInstanceField(tile, OBSERVER) != null) return
        val observer = TileObserver(tile)
        XposedHelpers.setAdditionalInstanceField(tile, OBSERVER, observer)
        try {
            observer.register(name)
        } catch (failure: Throwable) {
            XposedHelpers.removeAdditionalInstanceField(tile, OBSERVER)
            observer.release(name)
            throw failure
        }
    }

    private class TileObserver(tile: Any) : ContentObserver(Handler(Looper.myLooper() ?: Looper.getMainLooper())) {
        private val owner = WeakReference(tile)
        private val resolver = context(tile).contentResolver

        override fun onChange(selfChange: Boolean) = ModuleHelper.guarded {
            val tile = owner.get() ?: return@guarded
            XposedHelpers.callMethod(tile, "refreshState")
        }

        fun register(name: String) {
            if (name == FIVE_G) {
                resolver.registerContentObserver(Settings.Global.getUriFor("fiveg_user_enable"), false, this)
                resolver.registerContentObserver(Settings.Global.getUriFor("dual_nr_enabled"), false, this)
            } else {
                resolver.registerContentObserver(Settings.System.getUriFor(TIME_SETTING), false, this)
            }
        }

        fun release(name: String) {
            owner.clear() // Invalidate queued notifications before the unregister IPC, including retries.
            ReceiverRegistry.releaseOwnedRegistration(name) { resolver.unregisterContentObserver(this) }
        }
    }

    private fun frameRate(tile: Any, command: Int): Boolean {
        val service = XposedHelpers.getAdditionalInstanceField(tile, FLINGER) as? IBinder ?: return false
        val data = Parcel.obtain(service)
        val reply = if (command == 2) Parcel.obtain() else null
        return try {
            data.writeInterfaceToken("android.ui.ISurfaceComposer")
            data.writeInt(command)
            service.transact(1034, data, reply, 0) && (reply?.readBoolean() ?: true)
        } finally {
            reply?.recycle()
            data.recycle()
        }
    }
}
