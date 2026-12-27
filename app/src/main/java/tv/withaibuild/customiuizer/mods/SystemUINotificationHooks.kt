package tv.withaibuild.customiuizer.mods

import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import tv.withaibuild.customiuizer.mods.utils.FeatureInstallResult
import tv.withaibuild.customiuizer.mods.utils.PreparedHookBatch
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import tv.withaibuild.customiuizer.MainModule
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.AfterHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.BeforeHookCallback
import tv.withaibuild.customiuizer.mods.utils.HookerClassHelper.MethodHook
import tv.withaibuild.customiuizer.mods.utils.ModuleHelper
import tv.withaibuild.customiuizer.mods.utils.XposedHelpers

/**
 * Notification shade hooks that live in SystemUI rather than in the framework.
 * Dismiss view, access icon, empty-shade text, per-package limits, heads-up while
 * muted, and opening a notification in a floating window.
 */
object SystemUINotificationHooks {

    private data class FloatingSnapshot(val enabled: Boolean, val whitelist: Boolean, val apps: Set<String>)

    @Volatile
    private var floatingSnapshot = FloatingSnapshot(false, false, emptySet())

    private var openInFwObserverRegistered = false

    private fun refreshOpenInFwSnapshot() {
        val prefs = MainModule.mPrefs
        floatingSnapshot = FloatingSnapshot(prefs.getBoolean("system_notify_openinfw"),
            prefs.getBoolean("system_notify_openinfw_in_whitelist"),
            HashSet(prefs.getStringSet("system_notify_openinfw_apps")))
    }

    private fun installOpenInFwSnapshot() {
        refreshOpenInFwSnapshot()
        if (openInFwObserverRegistered) return
        openInFwObserverRegistered = true
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null || key == "system_notify_openinfw" || key == "system_notify_openinfw_in_whitelist" || key == "system_notify_openinfw_apps") {
                    refreshOpenInFwSnapshot()
                }
            }
        })
    }

    internal fun hiddenViewHook(owner: Class<*>, update: String, name: String): Pair<Method, MethodHook>? {
        val method = XposedHelpers.findMethodExactIfExists(owner, update) ?: return null
        val field = XposedHelpers.findFieldIfExists(owner, name) ?: return null
        if (method.returnType != Void.TYPE || Modifier.isStatic(method.modifiers) ||
            !View::class.java.isAssignableFrom(field.type) || Modifier.isStatic(field.modifiers)) return null
        return method to object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val hidden = ModuleHelper.guarded(false) {
                    val view = field.get(chain.thisObject) as? View ?: return@guarded false
                    if (view.visibility != View.GONE) view.visibility = View.GONE
                    true
                }
                return if (hidden) null else chain.proceed()
            }
        }
    }

    @JvmStatic
    fun HideDismissViewHook(lpparam: PackageReadyParam): FeatureInstallResult {
        val owner = XposedHelpers.findClassIfExists(
            "com.android.systemui.shade.MiuiNotificationPanelViewController", lpparam.classLoader
        ) ?: return FeatureInstallResult.FAILED_PERMANENT
        val entry = hiddenViewHook(owner, "updateDismissView", "mDismissView") ?: return FeatureInstallResult.FAILED_PERMANENT
        return PreparedHookBatch().install(listOf(entry))
    }

    @JvmStatic
    fun HideNotificationAccessIconHook(lpparam: PackageReadyParam): FeatureInstallResult {
        val entries = listOf("MiuiQSHeaderView", "MiuiNotificationHeaderView").mapNotNull { name ->
            val header = XposedHelpers.findClassIfExists("com.android.systemui.qs.$name", lpparam.classLoader)
                ?: return@mapNotNull null
            hiddenViewHook(header, "updateShortCutVisibility", "mShortCut") ?: return FeatureInstallResult.FAILED_PERMANENT
        }
        return PreparedHookBatch().install(entries)
    }

    @JvmStatic
    fun HideNoNotificationsHook(lpparam: PackageReadyParam): FeatureInstallResult {
        val type = "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout"
        val stack = XposedHelpers.findClassIfExists(type, lpparam.classLoader) ?: return FeatureInstallResult.FAILED_PERMANENT
        val controller = XposedHelpers.findClassIfExists(type + "Controller", lpparam.classLoader)
        return PreparedHookBatch().install(emptyShadeHooks(stack, controller))
    }

    internal fun emptyShadeHooks(stack: Class<*>, controller: Class<*>?): List<Pair<Method, MethodHook>> {
        val update = XposedHelpers.findMethodExactIfExists(stack, "updateEmptyShadeView",
            Integer.TYPE, Integer.TYPE, Integer.TYPE) ?: return emptyList()
        val empty = XposedHelpers.findFieldIfExists(stack, "mEmptyShadeView") ?: return emptyList()
        if (!View::class.java.isAssignableFrom(empty.type) || update.returnType != Void.TYPE ||
            Modifier.isStatic(update.modifiers) || Modifier.isStatic(empty.modifiers)) return emptyList()
        val visible = try {
            empty.type.getMethod("setVisible", java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
        } catch (_: NoSuchMethodException) {
            return emptyList()
        }
        if (visible.returnType != Void.TYPE || Modifier.isStatic(visible.modifiers)) return emptyList()

        // Inflation attaches a click listener before setting the text. No argument copy is
        // needed when the text update itself is suppressed.
        val hide = object : MethodHook() {
            override fun intercept(chain: XposedInterface.Chain): Any? {
                val hidden = ModuleHelper.guarded(false) {
                    val view = empty.get(chain.thisObject) as? View ?: return@guarded false
                    if (view.hasOnClickListeners()) view.setOnClickListener(null)
                    visible.invoke(view, false, false)
                    true
                }
                return if (hidden) null else chain.proceed()
            }
        }
        val entries = mutableListOf<Pair<Method, MethodHook>>(update to hide)
        // On A14 the controller only toggles this decoration and refreshes its labels.
        // Avoid starting a show animation just to hide it again in updateEmptyShadeView.
        if (controller != null) {
            val show = XposedHelpers.findMethodExactIfExists(controller, "updateShowEmptyShadeView")
            if (show != null && show.returnType == Void.TYPE && !Modifier.isStatic(show.modifiers)) {
                entries.add(show to HookerClassHelper.DO_NOTHING)
            }
        }
        return entries
    }

    @JvmStatic
    fun OpenNotifyInFloatingWindowHook(lpparam: PackageReadyParam) {
        installOpenInFwSnapshot()
        NotificationClickOptionsHook.install(lpparam.classLoader) { pkg ->
            val snapshot = floatingSnapshot
            snapshot.enabled && !(snapshot.whitelist xor (pkg in snapshot.apps))
        }
    }

    @JvmStatic
    fun NotificationImportanceHook(lpparam: PackageReadyParam) {
        val loader = lpparam.classLoader
        val controller = XposedHelpers.findClass("com.android.systemui.statusbar.phone.NotificationIconAreaController", loader)
        val effect = NotificationIconImportance(controller,
            XposedHelpers.findClass("com.android.systemui.statusbar.notification.collection.ListEntry", loader),
            XposedHelpers.findClass("com.android.systemui.statusbar.notification.collection.NotificationEntry", loader))
        ModuleHelper.findAndHookMethod(controller, "updateStatusBarIcons", object : MethodHook() {
            override fun intercept(chain: io.github.libxposed.api.XposedInterface.Chain): Any? = effect.intercept(chain)
        })
    }

    @JvmStatic
    fun RemovePackageNotificationsLimitHook(lpparam: PackageReadyParam) {
        val entry = XposedHelpers.findClass("com.android.systemui.statusbar.notification.collection.NotificationEntry", lpparam.classLoader)
        // attach still owns mPipeline and native BindEventManager registration.
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.notification.collection.coordinator.CountLimitCoordinator\$\$ExternalSyntheticLambda0", lpparam.classLoader, "onViewBound", entry, HookerClassHelper.DO_NOTHING)
    }

    @JvmStatic
    fun DisableFoldNotificationsHook(lpparam: PackageReadyParam) {
        val entry = XposedHelpers.findClass("com.android.systemui.statusbar.notification.collection.NotificationEntry", lpparam.classLoader)
        val util = XposedHelpers.findClass("com.android.systemui.statusbar.notification.NotificationUtil", lpparam.classLoader)
        val clearFold = XposedHelpers.findMethodExact(util, "setFold", entry, Boolean::class.javaPrimitiveType!!)
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.notification.collection.coordinator.FoldCoordinator\$collectionListener\$1", lpparam.classLoader,
            "onEntryAdded", entry, object : MethodHook() {
                override fun before(callback: BeforeHookCallback) {
                    // The suppressed/international branch omits this reset. Keep both native
                    // entry.isFold and the notification extra consistent, including on repost.
                    clearFold.invoke(null, callback.getArg(0), false)
                }
            })
        // Preserve collection removal, user/configuration callbacks and pipeline initialization.
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.notification.collection.coordinator.FoldCoordinator\$foldFilter\$1", lpparam.classLoader,
            "shouldFilterOut", entry, Long::class.javaPrimitiveType!!, HookerClassHelper.returnConstant(false))
        // onEntryUpdated schedules history folding even when shouldSuppressFold is true.
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.notification.collection.coordinator.FoldCoordinator", lpparam.classLoader,
            "scheduleHistoryNotification", entry, HookerClassHelper.DO_NOTHING)
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.notification.NotificationUtil", lpparam.classLoader, "shouldSuppressFold", HookerClassHelper.returnConstant(true))
    }

    @JvmStatic
    fun DisableHeadsUpWhenMuteHook(lpparam: PackageReadyParam) {
        val state = object {
            @Volatile var muted = false
            @Volatile var enabled = MainModule.mPrefs.getBoolean("system_betterpopups_disablewhenmute")
        }
        ModuleHelper.observePreferenceChange(object : ModuleHelper.PreferenceObserver {
            override fun onChange(key: String?) = ModuleHelper.guarded {
                if (key == null || key == "system_betterpopups_disablewhenmute") state.enabled = MainModule.mPrefs.getBoolean("system_betterpopups_disablewhenmute")
            }
        })
        val disableHeadsUpHook = object : MethodHook() {
            override fun before(callback: BeforeHookCallback) {
                if (state.enabled && state.muted) {
                    callback.returnAndSkip(false)
                }
            }
        }
        val entry = XposedHelpers.findClass("com.android.systemui.statusbar.notification.collection.NotificationEntry", lpparam.classLoader)
        // AwakeCommon is also used by bubble decisions. Only suppress heads-up presentation.
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderImpl", lpparam.classLoader,
            "canAlertHeadsUpCommon", entry, Boolean::class.javaPrimitiveType!!, disableHeadsUpHook)
        ModuleHelper.findAndHookMethod("com.android.systemui.statusbar.phone.MiuiPhoneStatusBarPolicy", lpparam.classLoader, "updateVolumeZen", object : MethodHook() {
            override fun after(callback: AfterHookCallback) {
                state.muted = XposedHelpers.getBooleanField(callback.getThisObject(), "mMuteVisible")
            }
        })
    }

}
