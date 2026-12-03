package com.kineticcap.mocap.capture

/**
 * One counter for a take. Record and the two-phone start both call [reset],
 * and the saved session asks [reasons] once.
 */
class TakeTally {
    var posed = 0
    var feet = 0
    var head = 0
    var shoulders = 0
    var knees = 0
    var far = 0
    var close = 0
    var blocked = 0
    var dark = 0
    var lux = 0
    var peakHeadroom = Float.NaN
    var severe = false
    var peakRoll = 0f
    var peakPitch = 0f
    var maxGapMs = 0L

    fun reset() {
        posed = 0
        feet = 0
        head = 0
        shoulders = 0
        knees = 0
        far = 0
        close = 0
        blocked = 0
        dark = 0
        lux = 0
        peakHeadroom = Float.NaN
        severe = false
        peakRoll = 0f
        peakPitch = 0f
        maxGapMs = 0L
    }

    fun notePose(feetOut: Boolean, headOut: Boolean, frame: BodyFrame) {
        posed += 1
        if (feetOut) feet += 1
        if (headOut) head += 1
        if (frame.shouldersOut) shoulders += 1
        if (frame.kneesOut) knees += 1
        if (frame.tooFar) far += 1
        if (frame.tooClose) close += 1
        if (frame.legBlocked) blocked += 1
    }

    fun noteLux(isDark: Boolean) {
        lux += 1
        if (isDark) dark += 1
    }

    fun noteHeadroom(headroom: Float) {
        if (!headroom.isFinite()) return
        peakHeadroom = if (peakHeadroom.isNaN()) headroom else maxOf(peakHeadroom, headroom)
    }

    fun noteTilt(rollDeg: Float, pitchDeg: Float) {
        peakRoll = maxOf(peakRoll, kotlin.math.abs(rollDeg))
        peakPitch = maxOf(peakPitch, kotlin.math.abs(pitchDeg))
    }

    fun noteGap(gapMs: Long) {
        if (gapMs > maxGapMs) maxGapMs = gapMs
    }

    fun reasons(stillReasons: List<String>, rawFps: Float, timeLimitHit: Boolean, neutralMissing: Boolean): List<String> {
        val extra = ArrayList<String>(12)
        if (feetWarnForSession(feet, posed)) extra += FEET_OUT_REASON
        if (feetWarnForSession(head, posed)) extra += HEAD_OUT_REASON
        if (deviceHotForSession(peakHeadroom, severe)) extra += DEVICE_HOT_REASON
        if (lowFrameRate(rawFps)) extra += LOW_FPS_REASON
        if (feetWarnForSession(dark, lux)) extra += TOO_DARK_REASON
        if (timeLimitHit) extra += TIME_LIMIT_REASON
        if (feetWarnForSession(shoulders, posed)) extra += SHOULDERS_OUT_REASON
        if (feetWarnForSession(knees, posed)) extra += KNEES_OUT_REASON
        if (feetWarnForSession(far, posed)) extra += TOO_FAR_REASON
        if (feetWarnForSession(close, posed)) extra += TOO_CLOSE_REASON
        if (feetWarnForSession(blocked, posed)) extra += LEG_BLOCKED_REASON
        if (phoneTilted(peakRoll)) extra += PHONE_TILTED_REASON
        if (cameraAimedAway(peakPitch)) extra += AIMED_AWAY_REASON
        if (frameGap(maxGapMs)) extra += FRAME_GAP_REASON
        if (neutralMissing) extra += NEUTRAL_REASON
        return stillReasons + extra
    }
}

const val NEUTRAL_REASON = "Neutral pose not calibrated"
