package tv.withaibuild.customiuizer.mods.utils

import android.content.Intent
import android.os.BatteryManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceInfoChargeVisibilityTest {
    @Test
    fun onlyChargingStatusPassesTheChargingGate() {
        val battery = Intent(Intent.ACTION_BATTERY_CHANGED)
        assertFalse(charging(null))
        assertFalse(charging(battery))
        for (status in listOf(BatteryManager.BATTERY_STATUS_DISCHARGING, BatteryManager.BATTERY_STATUS_FULL,
            BatteryManager.BATTERY_STATUS_NOT_CHARGING)) {
            battery.putExtra(BatteryManager.EXTRA_STATUS, status)
            assertFalse(charging(battery))
        }
        battery.putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
        assertTrue(charging(battery))
    }
}
