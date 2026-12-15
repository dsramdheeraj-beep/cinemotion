package com.cinemotion.tester

import java.util.Locale
import kotlin.math.roundToInt

class Metrics(val target: Int) {
    var count = 0
    var missing = 0
    var invalid = 0
    var first = 0L
    var last = 0L
    var longest = 0L
    fun add(us: Long) {
        if (count == 0) first = us
        else {
            val delta = us - last
            if (delta <= 0) invalid++
            longest = maxOf(longest, delta)
            missing += ((delta * target / 1e6).roundToInt() - 1).coerceAtLeast(0)
        }
        last = us
        count++
    }
    val seconds get() = (last - first) / 1e6
    val fps get() = if (seconds > 0) (count - 1) / seconds else 0.0
    fun stable(duration: Int) = seconds >= duration * .95 && fps in target*.97..target*1.03 &&
        invalid == 0 && missing <= count * .01 && longest <= 250000
    override fun toString() = String.format(Locale.US,
        "%.2f fps, %d frames, %.2f s, ~%d dropped, %d timestamp errors, max gap %.1f ms",
        fps, count, seconds, missing, invalid, longest/1000.0)
}
