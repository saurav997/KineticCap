package com.kineticcap.mocap.lab

/**
 * Pure models for the Lab figure, the value scale, and the time scale.
 * The screen draws these results. It does not invent a second scale.
 */
enum class LabTurn { Natural, Quarter, Half, ThreeQuarter }

data class ScreenVec(val right: Float, val up: Float)

data class LabAxisScale(
    val name: String,
    val unit: String,
    val ticks: List<Float>,
    val low: Float,
    val high: Float
)

data class LabTimeScale(
    val oldest: String,
    val newest: String,
    val spanSeconds: Float
)

/** Where one tick label sits on the plot. Lane 0 is nearest the trace. */
data class LabTickPlace(val top: Float, val lane: Int)

enum class LabFigureKind { Triad, Inclination, Attitude, Scalar }

data class LabFigure(
    val kind: LabFigureKind,
    val xAxis: ScreenVec,
    val yAxis: ScreenVec,
    val vectorRight: Float,
    val vectorUp: Float,
    val vectorOut: Float,
    val pitchDeg: Float,
    val rollDeg: Float,
    val yawDeg: Float,
    val quantityName: String,
    val unit: String
)

fun labTurn(surfaceRotation: Int): LabTurn = when (surfaceRotation) {
    1 -> LabTurn.Quarter
    2 -> LabTurn.Half
    3 -> LabTurn.ThreeQuarter
    else -> LabTurn.Natural
}

fun deviceAxisOnScreen(axis: Char, turn: LabTurn): ScreenVec {
    val (right, up) = when (axis) {
        'x' -> 1f to 0f
        'y' -> 0f to 1f
        else -> 0f to 0f
    }
    val turned = when (turn) {
        LabTurn.Natural -> right to up
        // Display.getRotation is counterclockwise from natural. ROTATION_90 puts +X up and +Y left.
        LabTurn.Quarter -> -up to right
        LabTurn.Half -> -right to -up
        LabTurn.ThreeQuarter -> up to -right
    }
    return ScreenVec(turned.first, turned.second)
}

fun labYAxis(projectId: String, samples: List<Float>): LabAxisScale {
    val (name, unit) = plottedQuantity(projectId)
    if (samples.isEmpty()) return LabAxisScale(name, unit, emptyList(), 0f, 1f)
    val lo = samples.min()
    val hi = samples.max()
    val current = samples.last()
    val pad = if (hi - lo < 1e-3f) 1f else (hi - lo) * 0.12f
    val ticks = listOf(lo, current, hi).distinct().sorted()
    return LabAxisScale(name, unit, ticks, lo - pad, hi + pad)
}

/** Compact tick text. Tight ranges keep a third decimal so 9.81 and 9.85 stay distinct. */
fun labTickLabel(tick: Float, span: Float): String {
    val digits = when {
        span >= 100f -> 1
        span >= 0.1f -> 2
        else -> 3
    }
    return "% .${digits}f".format(tick).trim().replace('-', '−')
}

/**
 * Top offsets for [ticks] on a plot of [height], highest value at the top.
 * [low] and [high] are the same ends the trace uses. Two ticks closer than
 * [labelHeight] move to the next lane instead of stacking.
 */
fun labTickPlaces(
    ticks: List<Float>,
    low: Float,
    high: Float,
    height: Float,
    labelHeight: Float
): List<LabTickPlace> {
    if (ticks.isEmpty() || height <= 0f) return emptyList()
    val label = labelHeight.coerceIn(1f, height)
    val maxTop = (height - label).coerceAtLeast(0f)
    val span = (high - low).takeIf { it >= 1e-4f } ?: 1f
    val desired = FloatArray(ticks.size) { index ->
        val centerFromTop = (1f - (ticks[index] - low) / span) * height
        (centerFromTop - label / 2f).coerceIn(0f, maxTop)
    }
    val lanes = IntArray(ticks.size)
    val laneBottoms = ArrayList<Float>(4)
    val order = desired.indices.sortedWith(compareBy({ desired[it] }, { it }))
    for (index in order) {
        var lane = laneBottoms.indexOfFirst { desired[index] + 0.5f >= it }
        if (lane < 0) {
            lane = laneBottoms.size
            laneBottoms.add(0f)
        }
        lanes[index] = lane
        laneBottoms[lane] = desired[index] + label
    }
    return List(ticks.size) { LabTickPlace(desired[it], lanes[it]) }
}

fun labTimeScale(sampleCount: Int, rateHz: Int): LabTimeScale {
    val rate = rateHz.coerceAtLeast(1)
    val span = if (sampleCount <= 1) 0f else (sampleCount - 1).toFloat() / rate
    return LabTimeScale(
        oldest = if (span <= 0f) "0" else "−${"%.2f".format(span)}s",
        newest = "0",
        spanSeconds = span
    )
}

fun labFigure(
    projectId: String,
    x: Float,
    y: Float,
    z: Float,
    w: Float,
    turn: LabTurn
): LabFigure {
    val xAxis = deviceAxisOnScreen('x', turn)
    val yAxis = deviceAxisOnScreen('y', turn)
    val (name, unit) = plottedQuantity(projectId)
    val kind = when (projectId) {
        "inclination" -> LabFigureKind.Inclination
        "attitude" -> LabFigureKind.Attitude
        "pressure", "light", "proximity" -> LabFigureKind.Scalar
        else -> LabFigureKind.Triad
    }
    val inclination = LabMath.inclinationDegrees(x, y, z)
    val attitude = LabMath.attitudeDegrees(x, y, z, w)
    val vectorRight = x * xAxis.right + y * yAxis.right
    val vectorUp = x * xAxis.up + y * yAxis.up
    return LabFigure(
        kind = kind,
        xAxis = xAxis,
        yAxis = yAxis,
        vectorRight = vectorRight,
        vectorUp = vectorUp,
        vectorOut = z,
        pitchDeg = if (kind == LabFigureKind.Attitude) attitude.second else inclination.first,
        rollDeg = if (kind == LabFigureKind.Attitude) attitude.third else inclination.second,
        yawDeg = attitude.first,
        quantityName = name,
        unit = unit
    )
}

private fun plottedQuantity(projectId: String): Pair<String, String> = when (projectId) {
    "acc_g", "acc_lin" -> "Absolute acceleration" to "m/s²"
    "gyro" -> "Absolute rotation" to "rad/s"
    "mag" -> "Absolute magnetic field" to "µT"
    "pressure" -> "Pressure" to "hPa"
    "light" -> "Illuminance" to "lx"
    "proximity" -> "Proximity" to "cm"
    "inclination" -> "Pitch" to "°"
    "attitude" -> "Yaw" to "°"
    else -> "Value" to ""
}
