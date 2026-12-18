package tv.withaibuild.customiuizer.mods.utils

import java.io.FileInputStream
import java.io.RandomAccessFile
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.Properties

private fun newMonitorDecimalFormat(pattern: String) =
    DecimalFormat(pattern, DecimalFormatSymbols(Locale.ROOT)).apply {
        roundingMode = RoundingMode.HALF_UP
        isGroupingUsed = false
    }

private val monitorOneDecimalFormat = ThreadLocal.withInitial { newMonitorDecimalFormat("0.0") }
private val monitorTwoDecimalFormat = ThreadLocal.withInitial { newMonitorDecimalFormat("0.00") }

internal fun formatMonitorOneDecimal(value: Float): String = monitorOneDecimalFormat.get()!!.format(value)

internal fun formatMonitorTwoDecimals(value: Float): String = monitorTwoDecimalFormat.get()!!.format(value)

/**
 * Pure formatting helpers for battery / device-temperature status bar text.
 *
 * This is intentionally framework-free so it can be unit-tested on the JVM and so
 * [DeviceInfoMonitor] keeps the Android lifecycle in one place.
 */
object DeviceInfoFormatter {

    /**
     * Reads the whole battery uevent file. Returns `null` when the file is missing, empty or
     * cannot be parsed.
     */
    @JvmStatic
    internal fun readBatteryProps(): Properties? {
        return try {
            FileInputStream("/sys/class/power_supply/battery/uevent").use { fis ->
                Properties().apply { load(fis) }.takeUnless { it.isEmpty }
            }
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            null
        }
    }

    /**
     * Reads the CPU thermal zone temperature. Returns `null` when the zone is unknown or the file
     * cannot be read.
     */
    @JvmStatic
    internal fun readCpuTemp(thermalId: Int): String? {
        if (thermalId == -1) return null
        return try {
            RandomAccessFile("/sys/devices/virtual/thermal/thermal_zone$thermalId/temp", "r").use { it.readLine() }
        } catch (t: Throwable) {
            FatalErrors.unwrapAndRethrowIfFatal(t)
            null
        }
    }

    /**
     * Formats the battery temperature / current / power text for custom icon type 91.
     */
    @JvmStatic
    internal fun formatBatteryInfo(cfg: DeviceInfoConfig, props: Properties): String {
        val hideTemperature = cfg.batteryHideUnit == 1 || cfg.batteryHideUnit == 2
        val hideElectrical = cfg.batteryHideUnit == 1 || cfg.batteryHideUnit == 3
        val temperature = props.getProperty("POWER_SUPPLY_TEMP")?.trim()?.toIntOrNull()
        val current = props.getProperty("POWER_SUPPLY_CURRENT_NOW")?.trim()?.toIntOrNull()
            ?.let { -Math.round(it / if (cfg.batteryFixCurrentRatio) 1f else 1000f) }
        val voltage = props.getProperty("POWER_SUPPLY_VOLTAGE_NOW")?.trim()?.toIntOrNull()
            ?.takeIf { it > 0 }?.div(1_000_000f)

        fun temperatureText(): String? = temperature?.let {
            val number = if (cfg.batteryTempDecimal || it % 10 != 0) (it / 10f).toString() else (it / 10).toString()
            number + if (hideTemperature) "" else "\u2103"
        }
        fun currentText(): String? = current?.let {
            val value = if (cfg.batteryPositive) kotlin.math.abs(it) else it
            if (kotlin.math.abs(value.toLong()) >= 1000) {
                formatMonitorTwoDecimals(value / 1000f) + if (hideElectrical) "" else "A"
            } else value.toString() + if (hideElectrical) "" else "mA"
        }
        fun voltageText(): String? = voltage?.let { formatVoltage(cfg, it) }
        fun powerText(): String? = if (voltage != null && current != null) {
            formatMonitorTwoDecimals(kotlin.math.abs(voltage * current) / 1000) + if (hideElectrical) "" else "W"
        } else null

        val separator = if (cfg.batterySingleRow) " " else "\n"
        return when (cfg.batteryContentOpt) {
            1 -> joinReadings(temperatureText(), currentText(), cfg.batteryReverseOrder, separator)
            2 -> powerText().orEmpty()
            4 -> joinReadings(temperatureText(), powerText(), cfg.batteryReverseOrder, separator)
            5 -> joinReadings(currentText(), powerText(), cfg.batteryReverseOrder, separator)
            6 -> voltageText().orEmpty()
            7 -> joinReadings(currentText(), voltageText(), cfg.batteryReverseOrder, separator)
            else -> currentText().orEmpty()
        }
    }

    internal fun formatVoltage(cfg: DeviceInfoConfig, volts: Float) =
        formatMonitorTwoDecimals(volts) + if (cfg.batteryHideUnit == 1 || cfg.batteryHideUnit == 3) "" else "V"

    internal fun formatBatteryTemperature(cfg: DeviceInfoConfig, tenths: Int) =
        formatMonitorOneDecimal(tenths / 10f) + if (cfg.deviceTempHideUnit) "" else "\u2103"

    /**
     * Preference `system_statusbar_showdevicetemperature_content` / `onoff_val`:
     * 1 = both, 2 = battery temperature, 3 (and any other) = CPU temperature.
     */
    @JvmStatic
    internal fun needsBatteryTemperature(contentOpt: Int): Boolean = contentOpt == 1 || contentOpt == 2

    @JvmStatic
    internal fun needsCpuTemperature(contentOpt: Int): Boolean = contentOpt != 2

    /**
     * Formats the device temperature text for custom icon type 92.
     *
     * Missing sources are omitted rather than rendered as 0.0. "Both" degrades to whichever
     * sensor is available; an empty result means nothing to show this tick.
     */
    @JvmStatic
    internal fun formatDeviceInfo(cfg: DeviceInfoConfig, props: Properties?, cpuProps: String?): String {
        val tempUnit = if (cfg.deviceTempHideUnit) "" else "\u2103"
        val splitChar = if (cfg.deviceTempSingleRow) " " else "\n"
        val batteryPart = if (needsBatteryTemperature(cfg.deviceTempContentOpt)) props?.getProperty("POWER_SUPPLY_TEMP")?.trim()?.toIntOrNull()?.let {
            formatBatteryTemperature(cfg, it)
        } else null
        val cpuPart = if (needsCpuTemperature(cfg.deviceTempContentOpt)) cpuProps?.trim()?.toIntOrNull()?.let {
            formatMonitorOneDecimal(it / 1000f) + tempUnit
        } else null
        return when (cfg.deviceTempContentOpt) {
            2 -> batteryPart.orEmpty()
            1 -> joinReadings(batteryPart, cpuPart, cfg.deviceTempReverseOrder, splitChar)
            else -> cpuPart.orEmpty()
        }
    }

    private fun joinReadings(
        first: String?,
        second: String?,
        reverse: Boolean,
        splitChar: String
    ): String {
        if (first != null && second != null) {
            return if (reverse) second + splitChar + first else first + splitChar + second
        }
        return first ?: second.orEmpty()
    }
}

/**
 * Immutable snapshot of the user preferences the formatter needs.
 */
internal data class DeviceInfoConfig(
    val showBatteryDetail: Boolean,
    val showDeviceTemp: Boolean,
    val batteryInCharge: Boolean,
    val batteryTempDecimal: Boolean,
    val batteryFixCurrentRatio: Boolean,
    val batteryPositive: Boolean,
    val batterySingleRow: Boolean,
    val batteryReverseOrder: Boolean,
    val batteryHideUnit: Int,
    val deviceTempSingleRow: Boolean,
    val deviceTempReverseOrder: Boolean,
    val deviceTempHideUnit: Boolean,
    val batteryContentOpt: Int,
    val deviceTempContentOpt: Int
) {
    val hasDeviceInfoWork: Boolean get() = showBatteryDetail || showDeviceTemp
}
