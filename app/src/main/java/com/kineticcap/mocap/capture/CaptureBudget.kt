package com.kineticcap.mocap.capture

/** Below this, a take is too slow to trust. Zero means the counter has not started. */
const val LOW_FPS = 15f
const val LOW_FPS_REASON = "Low frame rate"

/** OpenCap rejects clips longer than five minutes. A forgotten take stops there. */
const val TIME_LIMIT_MS = 5L * 60L * 1000L
const val TIME_LIMIT_REASON = "Time limit reached"

/** A room this dim risks a blurry pose. The light sensor reports lux, not ISO. */
const val DARK_LUX = 20f
const val TOO_DARK_REASON = "Too dark"

fun lowFrameRate(fps: Float): Boolean = fps.isFinite() && fps >= 1f && fps < LOW_FPS

fun lowFrameRateSentence(fps: Float): String = if (lowFrameRate(fps)) "Low frame rate." else ""

fun timeLimitReached(elapsedMs: Long): Boolean = elapsedMs >= TIME_LIMIT_MS

fun tooDark(lux: Float): Boolean = lux.isFinite() && lux >= 0f && lux < DARK_LUX

fun tooDarkSentence(lux: Float): String = if (tooDark(lux)) "Too dark." else ""
