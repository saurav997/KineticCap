package com.kineticcap.mocap.capture

const val SHOULDERS_OUT_REASON = "Shoulders out of view"
const val KNEES_OUT_REASON = "Knees out of view"
const val PHONE_TILTED_REASON = "Phone tilted"
const val AIMED_AWAY_REASON = "Camera aimed away"
const val FRAME_GAP_REASON = "Frame gap"
const val TOO_FAR_REASON = "Too far"
const val TOO_CLOSE_REASON = "Too close"
const val LEG_BLOCKED_REASON = "Leg blocked"
const val READY_REASON = "Ready"

private const val TILT_DEG = 20f
private const val AIM_DEG = 60f
private const val GAP_MS = 250L
private const val FAR_SPAN = 0.40f
private const val CLOSE_SPAN = 0.90f

data class BodyFrame(
    val shouldersOut: Boolean,
    val kneesOut: Boolean,
    val tooFar: Boolean,
    val tooClose: Boolean,
    val legBlocked: Boolean,
    val personSeen: Boolean = false
)

fun bodyFrame(
    x: FloatArray,
    y: FloatArray,
    confidence: FloatArray,
    margin: Float = FRAME_MARGIN,
    minConfidence: Float = FRAME_MIN_CONFIDENCE
): BodyFrame {
    if (x.size < 33 || y.size < 33 || confidence.size < 33) {
        return BodyFrame(false, false, false, false, false)
    }
    val hipsSeen = (23..24).any { confidence[it] >= minConfidence }
    if (!hipsSeen) return BodyFrame(false, false, false, false, false)
    fun inside(index: Int) = confidence[index] >= minConfidence &&
        x[index] in margin..(1f - margin) &&
        y[index] in margin..(1f - margin)
    val shouldersOut = (11..12).any { !inside(it) }
    val kneesOut = (25..26).any { !inside(it) }
    val noseIn = inside(0)
    val anklesIn = inside(27) && inside(28)
    val span = if (noseIn && anklesIn) y[27].coerceAtLeast(y[28]) - y[0] else 0f
    val tooFar = noseIn && anklesIn && span < FAR_SPAN
    val tooClose = noseIn && anklesIn && span > CLOSE_SPAN
    val legBlocked = (confidence[25] < 0.25f && confidence[26] >= minConfidence) ||
        (confidence[26] < 0.25f && confidence[25] >= minConfidence)
    return BodyFrame(shouldersOut, kneesOut, tooFar, tooClose, legBlocked, personSeen = true)
}

fun phoneTilted(rollDeg: Float): Boolean = rollDeg.isFinite() && kotlin.math.abs(rollDeg) > TILT_DEG

fun cameraAimedAway(pitchDeg: Float): Boolean = pitchDeg.isFinite() && kotlin.math.abs(pitchDeg) > AIM_DEG

fun maxFrameGapMs(timestampsMs: List<Long>): Long {
    var maxGap = 0L
    for (index in 1 until timestampsMs.size) {
        val gap = timestampsMs[index] - timestampsMs[index - 1]
        if (gap > maxGap) maxGap = gap
    }
    return maxGap
}

fun frameGap(maxGapMs: Long): Boolean = maxGapMs > GAP_MS

/** Indexes of samples inside the last [windowMs] before the newest timestamp. */
fun preRollIndexes(timestampsMs: List<Long>, windowMs: Long = 1_000L): List<Int> {
    if (timestampsMs.isEmpty()) return emptyList()
    val newest = timestampsMs.last()
    return timestampsMs.indices.filter { timestampsMs[it] >= newest - windowMs }
}

fun readySentence(clearForMs: Long): String = if (clearForMs >= 1_000L) "Ready." else ""

fun moreSentences(frame: BodyFrame, rollDeg: Float, pitchDeg: Float, gapMs: Long): String {
    val lines = ArrayList<String>(4)
    if (frame.shouldersOut) lines += "Shoulders out of view."
    if (frame.kneesOut) lines += "Knees out of view."
    if (frame.tooFar) lines += "Step closer."
    if (frame.tooClose) lines += "Step back."
    if (frame.legBlocked) lines += "Leg blocked."
    if (phoneTilted(rollDeg)) lines += "Level the phone."
    if (cameraAimedAway(pitchDeg)) lines += "Aim at the person."
    if (frameGap(gapMs)) lines += "Frame gap."
    return lines.take(2).joinToString(" ")
}
