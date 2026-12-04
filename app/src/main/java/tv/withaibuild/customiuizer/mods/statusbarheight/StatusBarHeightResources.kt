package tv.withaibuild.customiuizer.mods.statusbarheight

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.hardware.display.DisplayManager
import android.os.Handler
import android.view.Display
import android.net.Uri
import android.util.TypedValue
import io.github.libxposed.api.XposedInterface
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.PrefsProvider
import tv.withaibuild.customiuizer.mods.DualStatusBarHeight
import tv.withaibuild.customiuizer.mods.SystemStatusBarInsetsHooks
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.StatusBarHeightConfig
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import tv.withaibuild.customiuizer.utils.Helpers
import java.lang.ref.WeakReference
import java.io.File
import kotlin.math.roundToInt

/** One platform-owned definition. Desired enabled is ALWAYS false, including on disk.
 * Native updateState validates target/idmap before this module changes only runtime state 2 -> 3.
 * Without the module, native boot registration recalculates state 2 before applying asset paths.
 * No root helper, app injection, polling, per-height names or boot script is involved.
 */
internal object StatusBarHeightResources {
    internal val overlayName = Helpers.modulePkg.replace('.', '_') + "_statusbar_height"
    internal val dimensions = listOf("status_bar_height", "status_bar_height_default",
        "status_bar_height_portrait", "status_bar_height_landscape")
    private var controller: Controller? = null
    @Volatile private var ready = false
    @Volatile private var published: Heights? = null

    private data class Heights(val portraitDp: Float, val landscapeDp: Float, val dualRows: Boolean)

    fun dualHeightPx(landscape: Boolean, density: Float): Int? = published?.takeIf { it.dualRows }?.let {
        ((if (landscape) it.landscapeDp else it.portraitDp) * density).roundToInt()
    }

    /** Called only after the existing invalidation receiver authenticates the module sender.
     * A failed IPC retains the last known geometry.
     */
    fun committedPreference(context: Context): Map<String, Any> {
        val current = controller ?: return emptyMap()
        val token = android.os.Binder.clearCallingIdentity()
        try {
            ModuleHelper.guarded {
                val result = context.contentResolver.call(Uri.parse("content://" + PrefsProvider.AUTHORITY),
                    PrefsProvider.COMMITTED_HEIGHT, null, null)
                val value = result?.takeIf { it.containsKey(PrefsProvider.HEIGHT_DP) }?.getInt(PrefsProvider.HEIGHT_DP)
                if (value != null && value in StatusBarHeightConfig.DEFAULT_SENTINEL..80) current.committedHeight = value
                result?.getString(PrefsProvider.DUAL_HEIGHT_DIMENSIONS)?.let {
                    current.committedDualDimensions = DualStatusBarHeight.Dimensions.decode(it)?.encode().orEmpty()
                }
            }
        } finally { android.os.Binder.restoreCallingIdentity(token) }
        return mapOf(
            "pref_key_" + StatusBarHeightConfig.PREF_KEY to current.committedHeight,
            "pref_key_" + DualStatusBarHeight.DIMENSIONS_PREF to current.committedDualDimensions,
        )
    }

    fun install(loader: ClassLoader) = ModuleHelper.guarded {
        val abi = Access(loader)
        check(ModuleHelper.hookMethod(abi.updateState, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val info = chain.getArg(0) ?: return chain.proceed()
                val id = ModuleHelper.guarded<Any?>(null) { abi.identifier.invoke(info) }
                if (id == null || !ModuleHelper.guarded(false) { abi.isOurs(id) }) return chain.proceed()
                val settings = ModuleHelper.guarded<Any?>(null) { abi.implSettings.get(chain.thisObject) }
                    ?: return chain.proceed()
                val user = chain.getArg(1) as Int
                return updateState(clearDesired = { abi.setEnabled.invoke(settings, id, user, false) == true },
                    proceed = { chain.proceed() }, enabled = { ready && hasActiveHeight() && !removed },
                    readState = { abi.getState.invoke(settings, id, user) as Int },
                    enableRuntime = { abi.setState.invoke(settings, id, user, 3) == true })
            }
        }) != null)
        // Theme changes can move another android overlay above ours. Reorder only this ID,
        // while OMS already owns its lock, before native persistence and PM asset updates.
        check(ModuleHelper.hookMethod(abi.updateTargets, object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                if (!hasActiveHeight() || removed) return
                val owner = callback.getThisObject() ?: return
                val settings = abi.settings.get(owner)
                val targets = callback.getArg(0) as? Set<*> ?: return
                for (target in targets) if (target != null && abi.targetPackage.get(target) == "android") {
                    val user = abi.targetUser.getInt(target)
                    if (abi.getNullableInfo.invoke(settings, abi.id, user) != null)
                        abi.highest.invoke(settings, abi.id, user)
                }
            }
        }) != null)
        check(ModuleHelper.hookMethod(abi.onStart, object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (callback.getThrowable() == null) callback.getThisObject()?.let { attach(it, abi) }
            }
        }) != null)
        ready = true
        // Preference bootstrap may finish after OMS.onStart. ServiceManager is local in SS.
        val binder = XposedHelpers.callStaticMethod(abi.serviceManager, "getService", "overlay")
        if (binder != null) ModuleHelper.guarded {
            attach(XposedHelpers.getObjectField(binder, "this\$0"), abi)
        }
    }

    @Volatile private var removed = false
    internal fun updateState(clearDesired: () -> Boolean, proceed: () -> Any?, enabled: () -> Boolean,
        readState: () -> Int, enableRuntime: () -> Boolean): Any? {
        val cleared = ModuleHelper.guarded(false, clearDesired)
        val original = proceed() // Exactly once, outside our safety boundary: native exceptions remain native.
        return ModuleHelper.guarded(original) {
            val changed = if (enabled() && readState() == 2) enableRuntime() else false
            original == true || cleared || changed
        }
    }

    internal fun retireOwnedPath(path: String, referenced: Set<*>, removeIdmap: () -> Boolean,
        idmapExists: () -> Boolean, delete: () -> Boolean, exists: () -> Boolean): Boolean {
        if (!path.startsWith("/data/resource-cache/android-$overlayName-") || !path.endsWith(".frro") ||
            path in referenced) return true
        if (!removeIdmap() && idmapExists()) return false
        return delete() || !exists()
    }
    private fun hasActiveHeight(): Boolean = SystemStatusBarInsetsHooks.dualRowsWindow ||
        StatusBarHeightConfig.isEnabled(MainModule.mPrefs)

    private fun resolveHeights(context: Context, abi: Access): Heights? {
        val prefs = MainModule.mPrefs
        val manual = prefs.getInt(StatusBarHeightConfig.PREF_KEY, StatusBarHeightConfig.DEFAULT_SENTINEL)
            .takeIf { it > StatusBarHeightConfig.DEFAULT_SENTINEL }
        if (!SystemStatusBarInsetsHooks.dualRowsWindow) {
            return manual?.toFloat()?.let { Heights(it, it, false) }
        }

        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        val resources = (display?.let(context::createDisplayContext) ?: context).resources
        val density = resources.displayMetrics.density
        val cutout = display?.cutout
        val vertical = if (cutout == null) 0 else maxOf(cutout.safeInsetTop, cutout.safeInsetBottom)
        val horizontal = if (cutout == null) 0 else maxOf(cutout.safeInsetLeft, cutout.safeInsetRight)
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val portraitSafeTop = if (landscape) horizontal else vertical
        val landscapeSafeTop = if (landscape) vertical else horizontal
        val rows = DualStatusBarHeight.read(prefs)
        val (portraitNative, landscapeNative) = abi.stockHeights(resources)
        return Heights(
            rows.resolve(maxOf(portraitNative, portraitSafeTop), density, portraitSafeTop).total / density,
            rows.resolve(maxOf(landscapeNative, landscapeSafeTop), density, landscapeSafeTop).total / density,
            true,
        )
    }

    private fun attach(owner: Any, abi: Access) {
        if (controller?.owns(owner) == true) return
        controller?.close()
        controller = Controller(owner, abi).also { it.start() }
    }

    private class Controller(serviceOwner: Any, private val abi: Access) : AutoCloseable {
        @Volatile var committedHeight = MainModule.mPrefs.getInt(StatusBarHeightConfig.PREF_KEY,
            StatusBarHeightConfig.DEFAULT_SENTINEL)
        @Volatile var committedDualDimensions = MainModule.mPrefs.getString(DualStatusBarHeight.DIMENSIONS_PREF, "")
        private val owner = WeakReference(serviceOwner)
        private val context = XposedHelpers.callMethod(serviceOwner, "getContext") as Context
        private val handler = XposedHelpers.callStaticMethod(abi.ioThread, "getHandler") as Handler
        private var closed = false
        private var registered = false
        private var applied: Heights? = null
        // Normally one old record + one active definition. Revocation may retire both records.
        private val retired = ArrayList<Any>(2)
        private var creationFailed = false
        private val observer = object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) {
                val dual = SystemStatusBarInsetsHooks.dualRowsWindow
                if (key == null || if (dual) DualStatusBarHeight.isHeightPreference(key)
                    else key == StatusBarHeightConfig.PREF_KEY) schedule()
            }
        }
        private val uninstall = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = ModuleHelper.guarded {
                if (intent.action == Intent.ACTION_CONFIGURATION_CHANGED) {
                    if (SystemStatusBarInsetsHooks.dualRowsWindow) schedule()
                } else if (intent.action == Intent.ACTION_PACKAGE_FULLY_REMOVED &&
                    intent.data?.schemeSpecificPart == Helpers.modulePkg &&
                    intent.getIntExtra(Intent.EXTRA_UID, -1).let { it in 0..99999 } &&
                    !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                    removed = true
                    schedule()
                }
            }
        }
        private val reconcile = Runnable { ModuleHelper.guarded {
            if (closed) return@guarded
            val service = owner.get() ?: return@guarded
            val height = if (removed) null else resolveHeights(context, abi)
            val hadDualRows = applied?.dualRows == true
            if (applied == height && registered && retired.isEmpty()) return@guarded
            val token = android.os.Binder.clearCallingIdentity()
            try {
                synchronized(requireNotNull(abi.lock.get(service))) {
                    val impl = requireNotNull(abi.impl.get(service))
                    val settings = requireNotNull(abi.settings.get(service))
                    // Failed native retirement must not let preference changes accumulate files.
                    val iterator = retired.iterator()
                    while (iterator.hasNext()) {
                        val old = iterator.next()
                        if (ModuleHelper.guarded(false) { abi.retire(impl, settings, old) }) iterator.remove()
                    }
                    if (height != null && retired.isNotEmpty()) return@guarded
                    if (applied == height && registered) return@guarded
                    if (height != null && creationFailed) return@guarded
                    val previous = abi.getNullableInfo.invoke(settings, abi.id, 0)
                    val targets = if (height != null) try {
                        abi.register.invoke(impl, abi.fabricate(height))
                    } catch (error: Throwable) {
                        creationFailed = true // No unbounded retries/orphans after an uncertain native failure.
                        throw error
                    } else abi.unregister.invoke(impl, abi.id)
                    val previousHeight = published
                    published = height
                    try { abi.updateTargets.invoke(service, targets) }
                    catch (error: Throwable) {
                        published = previousHeight
                        creationFailed = true
                        throw error
                    }
                    applied = height
                    registered = true
                    if (previous != null) {
                        check(retired.size < 2)
                        retired.add(previous)
                    }
                    val cleanup = retired.iterator()
                    while (cleanup.hasNext()) {
                        val old = cleanup.next()
                        if (ModuleHelper.guarded(false) { abi.retire(impl, settings, old) }) cleanup.remove()
                    }
                }
                if (hadDualRows || height?.dualRows == true) SystemStatusBarInsetsHooks.requestStatusBarTraversal(force = true)
                XposedHelpers.log("[StatusBarResources] heights=$height desiredEnabled=false")
            } finally { android.os.Binder.restoreCallingIdentity(token) }
        } }
        fun owns(value: Any) = owner.get() === value
        fun start() {
            try {
                ModuleHelper.observePreferenceChange(observer, this)
                context.registerReceiver(uninstall, IntentFilter(Intent.ACTION_PACKAGE_FULLY_REMOVED).apply {
                    addDataScheme("package")
                }, null, handler, Context.RECEIVER_EXPORTED)
                context.registerReceiver(uninstall, IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),
                    null, handler, Context.RECEIVER_NOT_EXPORTED)
                schedule()
            } catch (error: Throwable) { close(); throw error }
        }
        private fun schedule() { handler.removeCallbacks(reconcile); handler.post(reconcile) }
        override fun close() {
            closed = true
            handler.removeCallbacks(reconcile)
            ModuleHelper.unregisterPreferenceObserver(this)
            ModuleHelper.guarded { context.unregisterReceiver(uninstall) }
        }
    }

    /** Cold, exact HyperOS 1/A14 ABI; no reflection discovery in window/frame callbacks. */
    private class Access(private val loader: ClassLoader) {
        private fun type(name: String) = XposedHelpers.findClass(name, loader)
        private fun method(owner: Class<*>, name: String, vararg parameters: Class<*>) =
            owner.getDeclaredMethod(name, *parameters).apply { isAccessible = true }
        private val int = Int::class.javaPrimitiveType!!
        private val bool = Boolean::class.javaPrimitiveType!!
        private val service = type("com.android.server.om.OverlayManagerService")
        private val implementation = type("com.android.server.om.OverlayManagerServiceImpl")
        private val settingType = type("com.android.server.om.OverlayManagerSettings")
        private val infoType = type("android.content.om.OverlayInfo")
        private val idmaps = type("com.android.server.om.IdmapManager")
        private val identifierType = type("android.content.om.OverlayIdentifier")
        private val critical = type("android.content.om.CriticalOverlayInfo")
        private val internal = type("android.os.FabricatedOverlayInternal")
        private val entry = type("android.os.FabricatedOverlayInternalEntry")
        private val builder = type("android.content.om.FabricatedOverlay\$Builder")
        private val overlay = type("android.content.om.FabricatedOverlay")
        val serviceManager = type("android.os.ServiceManager")
        val ioThread = type("com.android.server.IoThread")
        val id = identifierType.getConstructor(String::class.java, String::class.java).newInstance("android", overlayName)
        private val packageName = method(identifierType, "getPackageName")
        private val name = method(identifierType, "getOverlayName")
        val identifier = method(critical, "getOverlayIdentifier")
        val impl = XposedHelpers.findField(service, "mImpl")
        val settings = XposedHelpers.findField(service, "mSettings")
        val implSettings = XposedHelpers.findField(implementation, "mSettings")
        private val idmapManager = XposedHelpers.findField(implementation, "mIdmapManager")
        private val basePath = XposedHelpers.findField(infoType, "baseCodePath")
        private val removeIdmap = method(idmaps, "removeIdmap", infoType, int)
        private val idmapExists = method(idmaps, "idmapExists", infoType)
        private val deleteFabricated = method(idmaps, "deleteFabricatedOverlay", String::class.java)
        private val usedPaths = method(settingType, "getAllBaseCodePaths")
        val lock = XposedHelpers.findField(service, "mLock")
        val updateState = method(implementation, "updateState", critical, int, int)
        val onStart = method(service, "onStart")
        val updateTargets = method(service, "updateTargetPackagesLocked", Set::class.java)
        val register = method(implementation, "registerFabricatedOverlay", internal)
        val unregister = method(implementation, "unregisterFabricatedOverlay", identifierType)
        val getNullableInfo = method(settingType, "getNullableOverlayInfo", identifierType, int)
        val setEnabled = method(settingType, "setEnabled", identifierType, int, bool)
        val getState = method(settingType, "getState", identifierType, int)
        val setState = method(settingType, "setState", identifierType, int, int)
        val highest = method(settingType, "setHighestPriority", identifierType, int)
        private val userPackage = type("android.content.pm.UserPackage")
        val targetPackage = XposedHelpers.findField(userPackage, "packageName")
        val targetUser = XposedHelpers.findField(userPackage, "userId")
        private val constructor = builder.getConstructor(String::class.java, String::class.java, String::class.java)
        private val setValue = method(builder, "setResourceValue", String::class.java, int, int, String::class.java)
        private val asset = type("android.content.res.ApkAssets")
        private val assetBuilder = type("android.content.res.AssetManager\$Builder")
        private val createAssets = assetBuilder.getDeclaredConstructor()
        private val addAsset = method(assetBuilder, "addApkAssets", asset)
        private val buildAssets = method(assetBuilder, "build")
        private val assetPath = method(asset, "getAssetPath")
        private val activeAssets = method(AssetManager::class.java, "getApkAssets")
        private val encodeDimension = method(TypedValue::class.java, "createComplexDimension",
            Float::class.javaPrimitiveType!!, int)
        private val build = method(builder, "build")
        private val contents = overlay.declaredFields.single { it.type == internal }.apply { isAccessible = true }
        private val entries = XposedHelpers.findField(internal, "entries")
        private val dataType = XposedHelpers.findField(entry, "dataType")

        fun isOurs(value: Any) = packageName.invoke(value) == "android" && name.invoke(value) == overlayName
        fun retire(impl: Any, settings: Any, previous: Any): Boolean {
            val path = basePath.get(previous) as String
            // Mirror native stale-cache retirement, restricted to this definition's old path.
            // Never remove a referenced path, another overlay, or a caller-supplied filename.
            val manager = idmapManager.get(impl)
            return retireOwnedPath(path, usedPaths.invoke(settings) as Set<*>,
                removeIdmap = { removeIdmap.invoke(manager, previous, 0) == true },
                idmapExists = { idmapExists.invoke(manager, previous) == true },
                delete = { deleteFabricated.invoke(manager, path) == true }, exists = { File(path).exists() })
        }
        @Suppress("DEPRECATION")
        fun stockHeights(resources: Resources): Pair<Int, Int> {
            val builder = createAssets.newInstance()
            for (asset in activeAssets.invoke(resources.assets) as Array<*>) {
                val path = assetPath.invoke(asset) as String
                // Keep the ROM's assets and theme overlays. Drop only our own published value
                // so recomputing after configuration changes cannot feed the total back in.
                if (path.contains("/android-$overlayName-") || path.contains("@android-$overlayName-")) continue
                addAsset.invoke(builder, asset)
            }
            return (buildAssets.invoke(builder) as AssetManager).use { assets ->
                val config = Configuration(resources.configuration).apply { orientation = Configuration.ORIENTATION_PORTRAIT }
                val stock = Resources(assets, resources.displayMetrics, config)
                val id = stock.getIdentifier("status_bar_height_default", "dimen", "android")
                require(id != 0)
                val portrait = stock.getDimensionPixelSize(id)
                config.orientation = Configuration.ORIENTATION_LANDSCAPE
                stock.updateConfiguration(config, resources.displayMetrics)
                portrait to stock.getDimensionPixelSize(id)
            }
        }

        fun fabricate(height: Heights): Any {
            val instance = constructor.newInstance("android", overlayName, "android")
            fun set(dimension: String, value: Float, configuration: String?) {
                val complex = encodeDimension.invoke(null, value, TypedValue.COMPLEX_UNIT_DIP) as Int
                setValue.invoke(instance, "android:dimen/$dimension", TypedValue.TYPE_INT_DEC, complex, configuration)
            }
            for (dimension in dimensions) {
                when (dimension) {
                    "status_bar_height_portrait" -> set(dimension, height.portraitDp, null)
                    "status_bar_height_landscape" -> set(dimension, height.landscapeDp, null)
                    else -> {
                        set(dimension, height.portraitDp, null)
                        if (height.landscapeDp != height.portraitDp) set(dimension, height.landscapeDp, "land")
                    }
                }
            }
            // The A14 builder accepts integers only. Change the newly fabricated entries
            // to the dimension wire type before publishing the overlay.
            val result = requireNotNull(contents.get(build.invoke(instance)))
            for (value in entries.get(result) as List<*>) dataType.setInt(value, TypedValue.TYPE_DIMENSION)
            return result
        }
    }
}
