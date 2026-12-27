package tv.withaibuild.customiuizer.prefs

import java.math.BigDecimal
import java.math.RoundingMode

/** The existing slider lattice is multiples of step, before the display shift/divider. */
internal class SeekBarValues(min: Int, max: Int, val step: Int, val shift: Int, val divider: Int) {
    private val first = -Math.floorDiv(-min.toLong(), step.toLong()) * step
    private val last = Math.floorDiv(max, step) * step.toLong()
    val isValid = first <= last
    val minimum = first.coerceAtMost(max.toLong()).toInt()
    val maximum = last.coerceAtLeast(minimum.toLong()).toInt()
    val progressMax = ((maximum.toLong() - minimum) / step).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    fun storage(progress: Int): Int = (minimum + progress.coerceIn(0, progressMax).toLong() * step).toInt()
    fun progress(value: Int): Int =
        ((value.toLong().coerceIn(minimum.toLong(), maximum.toLong()) - minimum + step / 2) / step)
            .coerceAtMost(progressMax.toLong()).toInt()
    fun bounded(value: Int): Int = storage(progress(value))
    fun contains(value: Int): Boolean = isValid && value in minimum..maximum && (value.toLong() - minimum) % step == 0L

    fun number(value: Int): String = BigDecimal.valueOf(value.toLong() - shift)
        .divide(BigDecimal.valueOf(divider.toLong()), 12, RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString()

    fun stepNumber(): String = BigDecimal.valueOf(step.toLong())
        .divide(BigDecimal.valueOf(divider.toLong()), 12, RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString()

    fun parse(input: String): Int? {
        val text = input.trim().replace(',', '.').replace('\u066B', '.')
        // Bound work as well as values. Exponents, suffixes and nonfinite numbers are not input.
        if (text.length !in 1..MAX_INPUT_LENGTH || !DECIMAL.matches(text)) return null
        return try {
            val raw = BigDecimal(text).multiply(BigDecimal.valueOf(divider.toLong()))
                .add(BigDecimal.valueOf(shift.toLong())).intValueExact()
            raw.takeIf(::contains)
        } catch (_: NumberFormatException) {
            null
        } catch (_: ArithmeticException) {
            null
        }
    }

    companion object {
        const val MAX_INPUT_LENGTH = 64
        private val DECIMAL = Regex("[+-]?(?:\\p{Nd}+(?:\\.\\p{Nd}*)?|\\.\\p{Nd}+)")
    }
}
