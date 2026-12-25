package tv.withaibuild.customiuizer.mods

import android.content.ContentValues
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.provider.MediaStore
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.R
import tv.withaibuild.customiuizer.mods.utils.HookDiagnostics
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.FatalErrors
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.CustomMethodUnhooker
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.StatusBarContentGeometry
import tv.withaibuild.customiuizer.mods.utils.StatusBarHeightConfig
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.lang.reflect.Method
import java.util.ArrayList
import java.util.HashSet
import tv.withaibuild.customiuizer.utils.HookUtils

object System {

    internal data class SystemMiscSnapshot(
        val forceCloseApps: Set<String> = emptySet(),
        val screenshotEnabled: Boolean = false,
        val screenshotFormat: Int = 2,
        val screenshotPath: Int = 1,
        val screenshotMyPath: String = "",
        val screenshotQuality: Int = 100,
        val toastTime: Int = 0,
        val blockToasts: Int = 1,
        val blockToastsApps: Set<String> = emptySet(),
    )

    @Volatile
    internal var systemMiscConfig = SystemMiscSnapshot()

    private var systemMiscObserverRegistered = false

    private val SYSTEM_MISC_KEYS = setOf(
        "system_forceclose_apps",
        "system_screenshot",
        "system_screenshot_format",
        "system_screenshot_path",
        "system_screenshot_mypath",
        "system_screenshot_quality",
        "system_toasttime",
        "system_blocktoasts",
        "system_blocktoasts_apps",
    )

    internal fun refreshSystemMiscSnapshot() {
        val prefs = MainModule.mPrefs
        systemMiscConfig = SystemMiscSnapshot(
            forceCloseApps = HashSet(prefs.getStringSet("system_forceclose_apps")),
            screenshotEnabled = prefs.getBoolean("system_screenshot"),
            screenshotFormat = prefs.getStringAsInt("system_screenshot_format", 2),
            screenshotPath = prefs.getStringAsInt("system_screenshot_path", 1),
            screenshotMyPath = prefs.getString("system_screenshot_mypath", ""),
            screenshotQuality = prefs.getInt("system_screenshot_quality", 100).coerceIn(0, 100),
            toastTime = prefs.getInt("system_toasttime", 0),
            blockToasts = prefs.getStringAsInt("system_blocktoasts", 1),
            blockToastsApps = HashSet(prefs.getStringSet("system_blocktoasts_apps")),
        )
    }

    @JvmStatic
    internal fun installSystemMiscSnapshot() {
        refreshSystemMiscSnapshot()
        if (systemMiscObserverRegistered) return
        systemMiscObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null || key in SYSTEM_MISC_KEYS) refreshSystemMiscSnapshot()
            }
        })
    }

    @JvmStatic
    fun ViewWifiPasswordHook(lpparam: PackageReadyParam) {
        SettingsEntryHooks.observe()
        val titleId = MainModule.getResourceHooks().addFakeResource("system_wifipassword_btn_title", R.string.system_wifipassword_btn_title, "string")
        val dlgTitleId = MainModule.getResourceHooks().addFakeResource("system_wifi_password_dlgtitle", R.string.system_wifi_password_dlgtitle, "string")
        ModuleHelper.hookAllMethods("com.android.settings.wifi.SavedAccessPointPreference", lpparam.classLoader, "onBindViewHolder", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (!SettingsEntryHooks.showWifiPassword || callback.getThrowable() != null) return
                ModuleHelper.guarded {
                    val owner = callback.getThisObject() ?: return@guarded
                    val view = XposedHelpers.getObjectField(owner, "mView") as? View ?: return@guarded
                    val btnId = HookUtils.getResId(view.resources, "btn_delete", "id", "com.android.settings")
                    view.findViewById<Button>(btnId)?.setText(titleId)
                }
            }
        })
        // Settings builds and shows this dialog synchronously on the main thread.
        var wifiSharedKey: String? = null
        var passwordTitle: String? = null
        var builder: Any? = null
        fun active() = SettingsEntryHooks.showWifiPassword && Looper.myLooper() === Looper.getMainLooper() &&
            wifiSharedKey != null
        ModuleHelper.findAndHookMethod("miuix.appcompat.app.AlertDialog\$Builder", lpparam.classLoader, "setTitle", Int::class.javaPrimitiveType!!, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!active() || builder != null) return chain.proceed()
                builder = chain.thisObject
                val args = XposedHelpers.getArgsArray(chain)
                args[0] = dlgTitleId
                return chain.proceed(args)
            }
        })

        ModuleHelper.findAndHookMethod("miuix.appcompat.app.AlertDialog\$Builder", lpparam.classLoader, "setMessage", CharSequence::class.java, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!active() || builder !== chain.thisObject) return chain.proceed()
                val message = chain.getArg(0) as? CharSequence ?: return chain.proceed()
                val args = XposedHelpers.getArgsArray(chain)
                args[0] = "$message\n$passwordTitle: $wifiSharedKey"
                return chain.proceed(args)
            }
        })
        ModuleHelper.hookAllMethods("miuix.appcompat.app.AlertDialog", lpparam.classLoader, "onCreate", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                if (!active() || builder == null || callback.getThrowable() != null) return
                ModuleHelper.guarded {
                    val dialog = callback.getThisObject() ?: return@guarded
                    (XposedHelpers.callMethod(dialog, "getMessageView") as? TextView)?.setTextIsSelectable(true)
                }
            }
        })
        ModuleHelper.hookAllMethods("com.android.settings.wifi.MiuiSavedAccessPointsWifiSettings", lpparam.classLoader, "showDeleteDialog", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                if (!SettingsEntryHooks.showWifiPassword || Looper.myLooper() !== Looper.getMainLooper() ||
                    wifiSharedKey != null) return chain.proceed()
                val thisObject = chain.thisObject
                ModuleHelper.guarded {
                    val wifiEntry = chain.getArg(0)
                    val canShare = XposedHelpers.callMethod(wifiEntry, "canShare") as Boolean
                    if (canShare) {
                        if (passwordTitle == null) {
                            val modRes = ModuleHelper.getModuleRes(XposedHelpers.callMethod(thisObject, "getContext") as Context)
                            passwordTitle = modRes.getString(R.string.system_wifi_password_label)
                        }
                        val mWifiManager = XposedHelpers.getObjectField(thisObject, "mWifiManager")
                        val wifiConfiguration = XposedHelpers.callMethod(wifiEntry, "getWifiConfiguration")
                        val WifiDppUtilsClass = XposedHelpers.findClass("com.android.settings.wifi.dpp.WifiDppUtils", lpparam.classLoader)
                        var sharedKey = XposedHelpers.callStaticMethod(WifiDppUtilsClass, "getPresharedKey", mWifiManager, wifiConfiguration) as String
                        sharedKey = XposedHelpers.callStaticMethod(WifiDppUtilsClass, "removeFirstAndLastDoubleQuotes", sharedKey) as String
                        wifiSharedKey = sharedKey
                    }
                }
                return try {
                    chain.proceed()
                } finally {
                    builder = null
                    wifiSharedKey = null
                }
            }
        })
    }




    @JvmStatic
    fun StatusBarHeightHook(lpparam: PackageReadyParam) {
        if (MainModule.mPrefs.getBoolean(StatusBarContentGeometry.DUAL_ROWS_PREF)) {
            installLauncherStatusBarHeight(lpparam.classLoader)
            return
        }
        val resources = ModuleHelper.findContext(lpparam)?.resources ?: Resources.getSystem()
        StatusBarHeightConfig.configure(MainModule.mPrefs, resources)

        val heightDp = StatusBarHeightConfig.configuredDp
        val pkgName = lpparam.packageName
        ModuleHelper.replacePkgAndFrameworkValue(pkgName, "dimen", "status_bar_height_default", heightDp)
        ModuleHelper.replacePkgAndFrameworkValue(pkgName, "dimen", "status_bar_height", heightDp)
        ModuleHelper.replacePkgAndFrameworkValue(pkgName, "dimen", "status_bar_height_portrait", heightDp)
        ModuleHelper.replacePkgAndFrameworkValue(pkgName, "dimen", "status_bar_height_landscape", heightDp)
    }

    private fun installLauncherStatusBarHeight(loader: ClassLoader) {
        ModuleHelper.findAndHookMethod(
            "com.miui.home.launcher.DeviceConfig", loader, "getWorkspacePaddingTop",
            Context::class.java, object : MethodHook() {
                override fun after(callback: AfterHookCallback) {
                    val nativeTop = callback.getResult() as? Float ?: return
                    if (nativeTop <= 0f) return
                    val context = callback.getArg(0) as Context
                    val resources = context.resources
                    val frameworkId = resources.getIdentifier("status_bar_height", "dimen", "android")
                    val workspaceId = resources.getIdentifier("status_bar_height", "dimen", context.packageName)
                    if (frameworkId == 0 || workspaceId == 0) return
                    // Keep the native foldable adjustment and native zero-padding modes.
                    callback.setResult(nativeTop - resources.getDimension(workspaceId) +
                        resources.getDimensionPixelSize(frameworkId))
                }
            },
        )
    }

    @JvmStatic
    fun HideMemoryCleanHook(lpparam: PackageReadyParam, isInLauncher: Boolean) {
        val raClass = if (isInLauncher) "com.miui.home.recents.views.RecentsContainer" else "com.android.systemui.recents.RecentsActivity"
        if (isInLauncher && XposedHelpers.findClassIfExists(raClass, lpparam.classLoader) == null) return
        ModuleHelper.findAndHookMethod(raClass, lpparam.classLoader, "setupVisible", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.thisObject

                    val mMemoryAndClearContainer = XposedHelpers.getObjectField(thisObject, "mMemoryAndClearContainer") as ViewGroup?
                    if (mMemoryAndClearContainer != null) mMemoryAndClearContainer.visibility = View.GONE

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }



    private fun checkToast(pkgName: String): Boolean {
        try {
            val cfg = systemMiscConfig
            val isSelected = pkgName in cfg.blockToastsApps
            return (cfg.blockToasts == 2 && !isSelected) || (cfg.blockToasts == 3 && isSelected)
        } catch (t: Throwable) {
            XposedHelpers.log(t)
            return false
        }
    }

    @JvmStatic
    fun SelectiveToastsHook(lpparam: SystemServerStartingParam) {
        installSystemMiscSnapshot()
        ModuleHelper.hookAllMethods("com.android.server.notification.NotificationManagerService", lpparam.classLoader, "tryShowToast", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var skipped = false
                var result: Any? = null
                var throwable: Throwable? = null
                try {

                    val pkgName = XposedHelpers.getObjectField(chain.getArg(0), "pkg") as String?
                    if (pkgName == null) { return XposedHelpers.proceedOrThrow(chain, throwable) }
                    if (checkToast(pkgName)) { skipped = true; result = false; throwable = null }

                    if (skipped) { return XposedHelpers.throwOrReturn(throwable, result) }
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }





    @JvmStatic
    fun ForceCloseHook(lpparam: SystemServerStartingParam) {
        installSystemMiscSnapshot()
        ModuleHelper.hookAllConstructors("com.android.server.policy.BaseMiuiPhoneWindowManager", lpparam.classLoader, object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.thisObject

                    val mSystemKeyPackages = XposedHelpers.getObjectField(thisObject, "mSystemKeyPackages") as HashSet<String>
                    mSystemKeyPackages.remove("com.miui.securitycenter")
                    mSystemKeyPackages.remove("com.miui.securityadd")
                    mSystemKeyPackages.remove("com.android.phone")
                    mSystemKeyPackages.remove("com.android.mms")
                    mSystemKeyPackages.remove("com.android.contacts")
                    mSystemKeyPackages.remove("com.miui.home")
                    mSystemKeyPackages.remove("com.jeejen.family.miui")
                    mSystemKeyPackages.remove("com.miui.backup")
                    mSystemKeyPackages.remove("com.xiaomi.mihomemanager")
                    mSystemKeyPackages.addAll(systemMiscConfig.forceCloseApps)

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun HideProximityWarningHook(lpparam: SystemServerStartingParam) {
        ModuleHelper.findAndHookMethod("com.android.server.policy.MiuiScreenOnProximityLock", lpparam.classLoader, "showHint", HookerClassHelper.DO_NOTHING)
        ModuleHelper.findAndHookMethod("com.android.server.policy.MiuiScreenOnProximityLock", lpparam.classLoader, "prepareHintWindow", HookerClassHelper.DO_NOTHING)
    }

    @JvmStatic
    fun ScreenshotConfigHook(lpparam: PackageReadyParam): FeatureInstallResult {
        installSystemMiscSnapshot()
        val bridge = XposedHelpers.bridge
        if (bridge == null) {
            HookDiagnostics.recordDexKit("com.miui.screenshot", "saveBitmapToUri", exceptionType = "bridge-null")
            return FeatureInstallResult.FAILED_TRANSIENT
        }
        return installScreenshotHooks(lpparam.classLoader, resolveSave = {
            val candidates = bridge.findMethod(FindMethod.create()
                .excludePackages("android", "androidx", "com.xiaomi", "com.google.json", "kotlin", "kotlinx.coroutines", "miuix")
                .matcher(MethodMatcher.create().usingStrings("saveBitmapToUri: external storage")))
            val compatible = candidates.filter { candidate ->
                candidate.paramCount >= 7 && candidate.paramTypeNames.let {
                    it[1] == Bitmap::class.java.name && it[4] == Bitmap.CompressFormat::class.java.name
                }
            }
            compatible.singleOrNull()?.getMethodInstance(lpparam.classLoader)
        })
    }

    internal fun installScreenshotHooks(
        loader: ClassLoader,
        resolveSave: () -> Method?,
        installHook: (Method, MethodHook) -> CustomMethodUnhooker? = ModuleHelper::hookMethod,
    ): FeatureInstallResult {
        val entries = try {
            // Every exposed format is dynamic: prepare its saver on the existing cold bridge.
            val save = resolveSave()
            val params = save?.parameterTypes
            if (params == null || params.size < 7 || params[1] != Bitmap::class.java || params[4] != Bitmap.CompressFormat::class.java) {
                HookDiagnostics.recordDexKit("com.miui.screenshot", "saveBitmapToUri", noMatch = true)
                return FeatureInstallResult.FAILED_PERMANENT
            }
            val resolver = XposedHelpers.findClass("android.content.ContentResolver", loader)
            val bitmap = XposedHelpers.findClass("android.graphics.Bitmap", loader)
            val update = XposedHelpers.findMethodExact(resolver, "update", Uri::class.java, ContentValues::class.java,
                String::class.java, Array<String>::class.java)
            val compress = XposedHelpers.findMethodExact(bitmap, "compress", Bitmap.CompressFormat::class.java,
                Int::class.javaPrimitiveType!!, OutputStream::class.java)
            val insert = XposedHelpers.findMethodExact(resolver, "insert", Uri::class.java, ContentValues::class.java)
            val encoder = ScreenshotEncoder()
            listOf(update to screenshotUpdateHook(), insert to screenshotInsertHook(),
                save to encoder.save, compress to encoder.compress)
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            HookDiagnostics.recordDexKit("com.miui.screenshot", "saveBitmapToUri", exceptionType = t.javaClass.name)
            return FeatureInstallResult.FAILED_TRANSIENT
        }
        return PreparedHookBatch(installHook).install(entries)
    }

    private enum class ScreenshotImage(val extension: String, val mime: String) {
        JPEG(".jpg", "image/jpeg"), PNG(".png", "image/png"), WEBP(".webp", "image/webp");

        fun rename(values: ContentValues, name: String): String {
            val base = when (name.substringAfterLast('.', "").lowercase()) {
                "png", "jpg", "jpeg", "webp" -> name.substringBeforeLast('.')
                else -> name
            }
            val result = base + extension
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, result)
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
            return result
        }
    }

    private val SystemMiscSnapshot.image: ScreenshotImage
        get() = when (screenshotFormat) {
            3 -> ScreenshotImage.PNG
            4 -> ScreenshotImage.WEBP
            else -> ScreenshotImage.JPEG
        }

    internal fun screenshotUpdateHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val config = systemMiscConfig
            if (!config.screenshotEnabled) return chain.proceed()
            val prepared = ModuleHelper.guarded<Array<Any?>?>(null) {
                val values = chain.getArg(1) as? ContentValues ?: return@guarded null
                val name = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: return@guarded null
                if (!name.contains("Screenshot")) return@guarded null
                val uri = chain.getArg(0) as? Uri ?: return@guarded null
                if (uri.host != MediaStore.AUTHORITY) return@guarded null
                val path = uri.pathSegments
                if (path.size < 3 || path[1] != "images" || path[2] != "media") return@guarded null
                val updated = ContentValues(values)
                config.image.rename(updated, name)
                val args = XposedHelpers.getArgsArray(chain)
                args[1] = updated
                args
            }
            return if (prepared == null) chain.proceed() else chain.proceed(prepared)
        }
    }

    internal fun screenshotInsertHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            val config = systemMiscConfig
            if (!config.screenshotEnabled) return chain.proceed()
            val prepared = ModuleHelper.guarded<Array<Any?>?>(null) {
                val uri = chain.getArg(0) as? Uri ?: return@guarded null
                if (uri != MediaStore.Images.Media.EXTERNAL_CONTENT_URI) return@guarded null
                val values = chain.getArg(1) as? ContentValues ?: return@guarded null
                val name = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: return@guarded null
                if (!name.contains("Screenshot")) return@guarded null
                val updated = ContentValues(values)
                val displayName = config.image.rename(updated, name)
                var destination = uri
                if (config.screenshotPath > 1) {
                    val directory = if (config.screenshotPath == 4) config.screenshotMyPath else
                        File(Environment.getExternalStoragePublicDirectory(if (config.screenshotPath == 2) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DCIM), "Screenshots").path
                    val context = XposedHelpers.getObjectField(chain.thisObject, "mContext") as Context
                    val location = tv.withaibuild.customiuizer.utils.GetPathUtils.imageLocation(context, directory)
                    if (location != null) {
                        destination = location.first
                        updated.put(MediaStore.MediaColumns.RELATIVE_PATH, location.second)
                        // Never add DATA to an insertion which only uses scoped storage.
                        if (values.containsKey(MediaStore.MediaColumns.DATA)) updated.put(MediaStore.MediaColumns.DATA, File(directory, displayName).path)
                    }
                }
                arrayOf(destination, updated)
            }
            return if (prepared == null) chain.proceed() else chain.proceed(prepared)
        }
    }

    internal class ScreenshotEncoder {
        // The native saver compresses this bitmap synchronously at 100. Only a custom
        // quality needs an override. Other images in the process retain their encoder.
        private val active = ThreadLocal<Pair<Bitmap, Int>>()

        val save = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val config = systemMiscConfig
                if (!config.screenshotEnabled) return chain.proceed()
                val bitmap = chain.getArg(1) as? Bitmap ?: return chain.proceed()
                val image = config.image
                val quality = if (image == ScreenshotImage.PNG) 100 else config.screenshotQuality
                val format = when (image) {
                    ScreenshotImage.JPEG -> Bitmap.CompressFormat.JPEG
                    ScreenshotImage.PNG -> Bitmap.CompressFormat.PNG
                    ScreenshotImage.WEBP -> if (quality == 100) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY
                }
                val args = if (chain.getArg(4) == format) null else XposedHelpers.getArgsArray(chain).also { args ->
                    args[4] = format
                }
                val previous = active.get()
                if (quality != 100) active.set(bitmap to quality) else if (previous != null) active.remove()
                try {
                    return if (args == null) chain.proceed() else chain.proceed(args)
                } finally {
                    if (previous != null) active.set(previous) else if (quality != 100) active.remove()
                }
            }
        }

        val compress = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val current = active.get() ?: return chain.proceed()
                if (chain.thisObject !== current.first || chain.getArg(1) != 100 ||
                    chain.getArg(2) is ByteArrayOutputStream) return chain.proceed()
                val args = XposedHelpers.getArgsArray(chain)
                args[1] = current.second
                return chain.proceed(args)
            }
        }
    }

    @JvmStatic
    fun ToastTimeHook(lpparam: SystemServerStartingParam) {
        installSystemMiscSnapshot()
        ModuleHelper.findAndHookMethod("com.android.server.notification.NotificationManagerService", lpparam.classLoader, "showNextToastLocked", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any?
                var throwable: Throwable? = null
                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {
                    val thisObject = chain.thisObject

                    val mContext = XposedHelpers.callMethod(thisObject, "getContext") as Context?
                    val mHandler = XposedHelpers.getObjectField(thisObject, "mHandler") as Handler?
                    val mToastQueue = XposedHelpers.getObjectField(thisObject, "mToastQueue") as ArrayList<*>?
                    if (mContext == null || mHandler == null || mToastQueue == null || mToastQueue.size == 0) { return XposedHelpers.throwOrReturn(throwable, result) }
                    val mod = (systemMiscConfig.toastTime - 4) * 1000
                    for (record in mToastQueue)
                        if (mHandler.hasMessages(2, record)) {
                            mHandler.removeCallbacksAndMessages(record)
                            val duration = XposedHelpers.getIntField(record, "duration")
                            val delay = Math.max(1000, (if (duration == 1) 3500 else 2000) + mod)
                            mHandler.sendMessageDelayed(Message.obtain(mHandler, 2, record), delay.toLong())
                        }

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })

        val windowClass = "com.android.server.wm.DisplayPolicy"
        ModuleHelper.hookAllMethods(windowClass, lpparam.classLoader, "adjustWindowParamsLw", object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                var result: Any? = null
                var throwable: Throwable? = null
                val args = chain.args
                val thisObject = chain.thisObject
                try {

                    val lp = if (args.size == 1) args[0] else args[1]
                    XposedHelpers.setAdditionalInstanceField(thisObject, "mPrevHideTimeout", XposedHelpers.getLongField(lp, "hideTimeoutMilliseconds"))

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }

                try {
                    result = chain.proceed()
                } catch (t: Throwable) {
                    throwable = t
                    result = null
                }
                try {

                    val lp = if (args.size == 1) args[0] else args[1]
                    val mPrevHideTimeout = XposedHelpers.getAdditionalInstanceField(thisObject, "mPrevHideTimeout") as Long
                    val mHideTimeout = XposedHelpers.getLongField(lp, "hideTimeoutMilliseconds")
                    if (mPrevHideTimeout == -1L || mHideTimeout == -1L) { return XposedHelpers.throwOrReturn(throwable, result) }

                    var dur = 0L
                    if (mPrevHideTimeout == 1000L || mPrevHideTimeout == 4000L || mPrevHideTimeout == 5000L || mPrevHideTimeout == 7000L || mPrevHideTimeout != mHideTimeout)
                        dur = Math.max(1000, 3500 + (systemMiscConfig.toastTime - 4) * 1000).toLong()
                    if (dur != 0L) XposedHelpers.setLongField(lp, "hideTimeoutMilliseconds", dur)

                } catch (t: Throwable) {
                    XposedHelpers.log(t)
                }
                return XposedHelpers.throwOrReturn(throwable, result)
            }
        })
    }

    @JvmStatic
    fun ClearAllTasksHook(lpparam: SystemServerStartingParam) {
        val wpuClass = "com.android.server.wm.WindowProcessUtils"
        ModuleHelper.hookAllMethods(wpuClass, lpparam.classLoader, "getPerceptibleRecentAppList", clearAllPerceptibleResultHook())
    }

    internal fun clearAllPerceptibleResultHook() = object : MethodHook() {
        override fun intercept(chain: XposedInterface.Chain): Any? {
            chain.proceed()
            return null
        }
    }

    @JvmStatic
    fun GalleryScreenshotPathHook(lpparam: PackageReadyParam) {
        val MIUIStorageConstants = XposedHelpers.findClass("com.miui.gallery.storage.constants.MIUIStorageConstants", lpparam.classLoader)
        val folder = MainModule.mPrefs.getStringAsInt("system_gallery_screenshots_path", 1)
        var ssPath = ""
        if (folder == 2) {
            ssPath = Environment.DIRECTORY_PICTURES + File.separator + "Screenshots"
        } else if (folder == 3) {
            ssPath = Environment.DIRECTORY_DCIM + File.separator + "Screenshots"
        }
        if (folder > 1) {
            XposedHelpers.setStaticObjectField(MIUIStorageConstants, "DIRECTORY_SCREENSHOT_PATH", ssPath)
        }
    }

    @JvmStatic
    fun NetworkIndicatorWifi(lpparam: PackageReadyParam) = StatusBarWifiHooks.install(lpparam.classLoader,false)

}
