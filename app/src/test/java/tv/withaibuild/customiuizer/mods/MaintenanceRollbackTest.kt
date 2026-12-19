package tv.withaibuild.customiuizer.mods

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.UserHandle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [MaintenanceRollbackTest.ThrowAfterMutation::class])
class MaintenanceRollbackTest {
    @Test fun daemonRestartChecksTheProcessUserAndNeverFallsBackToTheOwner() {
        val context: Context = RuntimeEnvironment.getApplication()
        val pkg = "com.miui.daemon"
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = ApplicationInfo().apply { packageName = pkg }
        })
        val secondaryUid = 1_001_000
        val system = object : ContextWrapper(context) {
            var secondary: Context? = null
            @Suppress("unused")
            fun createContextAsUser(user: UserHandle, flags: Int): Context? {
                assertEquals(UserHandle.getUserHandleForUid(secondaryUid), user)
                assertEquals(0, flags)
                return secondary
            }
        }
        context.packageManager.setApplicationEnabledSetting(pkg, 3, 0)
        assertTrue(GlobalActionSystemServerHooks.daemonDisabledForUser(system, 1000))
        assertFalse(GlobalActionSystemServerHooks.daemonDisabledForUser(system, secondaryUid))
        system.secondary = context
        assertTrue(GlobalActionSystemServerHooks.daemonDisabledForUser(system, secondaryUid))
        context.packageManager.setApplicationEnabledSetting(pkg, 0, 0)
        assertFalse(GlobalActionSystemServerHooks.daemonDisabledForUser(system, secondaryUid))
    }

    @Test fun updaterRepairRejectsChangedOrUnknownTargetsAndRollsBackTheWholeBatch() {
        val context: Context = RuntimeEnvironment.getApplication()
        val pm = context.packageManager
        val pkg = "com.android.updater"
        val daily = ComponentName(pkg, "$pkg.DailyCheckJobService")
        val update = ComponentName(pkg, "$pkg.UpdateService")
        val unknown = ComponentName(pkg, "$pkg.NewService")
        val app = ApplicationInfo().apply {
            packageName = pkg
            flags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_INSTALLED
        }
        shadowOf(pm).installPackage(PackageInfo().apply {
            packageName = pkg
            applicationInfo = app
            services = listOf(daily, update, unknown).map { ServiceInfo().apply {
                packageName = pkg
                name = it.className
                applicationInfo = app
            } }.toTypedArray()
        })
        fun repair(vararg targets: ComponentName) = GlobalActionSystemServerHooks.repairUpdaterServices(context,
            Intent(GlobalActions.REPAIR_UPDATER_SERVICES_ACTION).putExtra(GlobalActions.EXTRA_UPDATER_SERVICE_NAMES,
                targets.map { it.className }.toTypedArray()))
        pm.setComponentEnabledSetting(unknown, 2, 0)
        assertFalse(repair(unknown))
        assertEquals(2, pm.getComponentEnabledSetting(unknown))
        pm.setComponentEnabledSetting(unknown, 0, 0)
        pm.setComponentEnabledSetting(daily, 2, 0)
        pm.setComponentEnabledSetting(update, 2, 0)
        assertFalse(repair(daily))
        assertEquals(2, pm.getComponentEnabledSetting(daily))
        val shadow = shadowOf(pm) as ThrowAfterMutation
        assertEquals(0, shadow.batches)
        assertFalse(repair(daily, update))
        assertEquals(1, shadow.batches)
        assertEquals(2, pm.getComponentEnabledSetting(daily))
        assertEquals(2, pm.getComponentEnabledSetting(update))
    }

    @Test fun partialComponentFailureRestoresEvenTheSetterThatChangedStateThenThrew() {
        val context: Context = RuntimeEnvironment.getApplication()
        val names = arrayOf("com.miui.daemon.performance.cloudcontrol.CloudControlSyncService",
            "com.miui.daemon.mqsas.jobs.EventUploadService")
        val packageId = "com.miui.daemon"
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = packageId
            applicationInfo = ApplicationInfo().apply {
                packageName = packageId
                flags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_INSTALLED
            }
            services = names.map { ServiceInfo().apply { packageName = packageId; name = it } }.toTypedArray()
        })
        context.packageManager.setComponentEnabledSetting(ComponentName(packageId, names[0]), 1, 0)
        assertFalse(GlobalActionSystemServerHooks.applyXiaomiComponentStates(
            context, arrayOf(packageId, packageId), names, intArrayOf(2, 2), null))
        assertEquals(1, (shadowOf(context.packageManager) as ThrowAfterMutation).batches)
        assertEquals(1, context.packageManager.getComponentEnabledSetting(ComponentName(packageId, names[0])))
        assertEquals(0, context.packageManager.getComponentEnabledSetting(ComponentName(packageId, names[1])))
    }

    @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
    class ThrowAfterMutation : ShadowApplicationPackageManager() {
        var batches = 0

        @Implementation
        override fun setComponentEnabledSettings(settings: List<PackageManager.ComponentEnabledSetting>) {
            batches++
            for (item in settings) setComponentEnabledSetting(requireNotNull(item.componentName), item.enabledState, item.enabledFlags)
        }

        @Implementation
        override fun setComponentEnabledSetting(componentName: ComponentName, newState: Int, flags: Int) {
            super.setComponentEnabledSetting(componentName, newState, flags)
            if (componentName.className.endsWith("EventUploadService") && newState == 2)
                throw IllegalStateException("Binder failed after mutation")
            if (componentName.className == "com.android.updater.UpdateService" && newState == 0)
                throw IllegalStateException("Binder failed after restoring Updater")
        }
    }
}
