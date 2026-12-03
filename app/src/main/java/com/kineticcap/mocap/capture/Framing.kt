package com.kineticcap.mocap.capture

/**
 * Whether the feet have left the picture, using landmarks the pose engine already produced.
 * No extra model and no extra sensor. A torso must be visible first, so an empty preview stays quiet.
 */
const val FRAME_MARGIN = 0.03f
const val FRAME_MIN_CONFIDENCE = 0.45f
const val FEET_OUT_REASON = "Feet out of view"
const val HEAD_OUT_REASON = "Head out of view"

private val TORSO = intArrayOf(11, 12, 23, 24)
private val FEET = intArrayOf(27, 28, 29, 30)

fun feetOutOfView(
    x: FloatArray,
    y: FloatArray,
    confidence: FloatArray,
    margin: Float = FRAME_MARGIN,
    minConfidence: Float = FRAME_MIN_CONFIDENCE
): Boolean {
    if (x.size < 33 || y.size < 33 || confidence.size < 33) return false
    val torsoSeen = TORSO.any { confidence[it] >= minConfidence }
    if (!torsoSeen) return false
    val low = margin
    val high = 1f - margin
    val anyFootOutside = FEET.any { index ->
        val sure = confidence[index] >= minConfidence
        sure && (x[index] < low || x[index] > high || y[index] < low || y[index] > high)
    }
    val bothAnklesInside = (27..28).all { index ->
        confidence[index] >= minConfidence && x[index] in low..high && y[index] in low..high
    }
    val toeOutside = (31..32).any { index ->
        confidence[index] >= minConfidence &&
            (x[index] < low || x[index] > high || y[index] < low || y[index] > high)
    }
    return anyFootOutside || toeOutside || !bothAnklesInside
}

/**
 * The nose has left the picture, or it is not confident while the torso is visible.
 * Uses the same landmarks as the feet check.
 */
fun headOutOfView(
    x: FloatArray,
    y: FloatArray,
    confidence: FloatArray,
    margin: Float = FRAME_MARGIN,
    minConfidence: Float = FRAME_MIN_CONFIDENCE
): Boolean {
    if (x.size < 33 || y.size < 33 || confidence.size < 33) return false
    if (TORSO.none { confidence[it] >= minConfidence }) return false
    val nose = 0
    val inside = confidence[nose] >= minConfidence &&
        x[nose] in margin..(1f - margin) &&
        y[nose] in margin..(1f - margin)
    return !inside
}

fun framingSentence(feetOut: Boolean): String = if (feetOut) "Feet out of view." else ""

fun headSentence(headOut: Boolean): String = if (headOut) "Head out of view." else ""

/** A take is warned when at least a tenth of its posed frames lost the feet. One stray frame stays quiet. */
fun feetWarnForSession(feetOutFrames: Int, posedFrames: Int): Boolean =
    posedFrames > 0 && feetOutFrames * 10 >= posedFrames
