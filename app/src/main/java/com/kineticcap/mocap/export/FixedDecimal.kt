package com.kineticcap.mocap.export

import java.util.Locale

private val POW10 = LongArray(10).also { p ->
    p[0] = 1L
    for (i in 1 until p.size) p[i] = p[i - 1] * 10L
}

/**
 * Appends [value] with exactly [decimals] digits after the point, like `"%.Nf"` with `Locale.US`,
 * without allocating a Formatter per number (exports write hundreds of thousands of numbers).
 * A non-finite value is written as `NaN`, which OpenSim reads as a missing sample.
 */
internal fun StringBuilder.appendFixed(value: Double, decimals: Int): StringBuilder {
    require(decimals in 0 until POW10.size)
    if (!value.isFinite()) return append("NaN")
    val magnitude = kotlin.math.abs(value)
    if (magnitude >= 1e12) return append(String.format(Locale.US, "%.${decimals}f", value))
    val scale = POW10[decimals]
    val scaled = Math.round(magnitude * scale)
    if (value < 0.0 && scaled != 0L) append('-')
    append(scaled / scale)
    if (decimals == 0) return this
    append('.')
    val fraction = (scaled % scale).toString()
    repeat(decimals - fraction.length) { append('0') }
    return append(fraction)
}

internal fun StringBuilder.appendFixed(value: Float, decimals: Int): StringBuilder =
    appendFixed(value.toDouble(), decimals)
