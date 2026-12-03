package com.kineticcap.mocap.capture

/**
 * Thermal headroom from [android.os.PowerManager.getThermalHeadroom].
 * 0 is cool. 1 means severe throttling is expected. NaN means the device did not answer.
 * The system call itself stays outside this function so tests do not need a phone.
 */
const val HOT_HEADROOM = 0.85f
const val DEVICE_HOT_REASON = "Device hot"

fun deviceHot(headroom: Float, throttleLevel: Int): Boolean =
    throttleLevel >= 2 || (headroom.isFinite() && headroom >= HOT_HEADROOM)

fun deviceHotSentence(headroom: Float, throttleLevel: Int): String =
    if (deviceHot(headroom, throttleLevel)) "Device hot. Expect a lower frame rate." else ""

/** A take is marked when it was already hot or the forecast crossed the line. */
fun deviceHotForSession(peakHeadroom: Float, severeDuringTake: Boolean): Boolean =
    severeDuringTake || (peakHeadroom.isFinite() && peakHeadroom >= HOT_HEADROOM)
