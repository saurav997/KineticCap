package com.kineticcap.mocap.export

import com.kineticcap.mocap.biomechanics.ButterworthFilter
import com.kineticcap.mocap.domain.model.CaptureSession
import java.util.Locale

/**
 * Exports OpenSim Inverse Kinematics compatible `.mot` motion files (`LaiUhlrich2022` DOFs).
 * Rotational coordinates are in degrees; pelvis translations (`pelvis_tx/ty/tz`) are in meters.
 */
object MotExporter {

    val COORDINATE_COLUMNS: List<String> = listOf(
        "time",
        "pelvis_tilt",
        "pelvis_list",
        "pelvis_rotation",
        "pelvis_tx",
        "pelvis_ty",
        "pelvis_tz",
        "hip_flexion_r",
        "hip_adduction_r",
        "hip_rotation_r",
        "knee_angle_r",
        "ankle_angle_r",
        "hip_flexion_l",
        "hip_adduction_l",
        "hip_rotation_l",
        "knee_angle_l",
        "ankle_angle_l",
        "lumbar_extension",
        "lumbar_bending",
        "lumbar_rotation",
        "arm_flex_r",
        "arm_add_r",
        "elbow_flex_r",
        "arm_flex_l",
        "arm_add_l",
        "elbow_flex_l"
    )

    fun export(
        session: CaptureSession,
        applyButterworthFilter: Boolean = true,
        cutoffHz: Float = 6.0f
    ): String {
        val frames = session.frames
        require(frames.isNotEmpty()) { "Cannot export MOT from an empty session." }

        val nRows = frames.size
        val nCols = COORDINATE_COLUMNS.size
        val fps = session.fps.coerceIn(1f, 240f)
        val t0Ms = frames.first().timestampMs

        // Extract channel arrays (excluding time at index 0)
        val rawChannels = Array(nCols - 1) { FloatArray(nRows) }
        for (i in frames.indices) {
            val a = frames[i].jointAngles
            rawChannels[0][i] = a.pelvisTilt
            rawChannels[1][i] = a.pelvisList
            rawChannels[2][i] = a.pelvisRotation
            rawChannels[3][i] = a.pelvisTx
            rawChannels[4][i] = a.pelvisTy
            rawChannels[5][i] = a.pelvisTz
            rawChannels[6][i] = a.hipFlexionRight
            rawChannels[7][i] = a.hipAdductionRight
            rawChannels[8][i] = a.hipRotationRight
            rawChannels[9][i] = a.kneeFlexionRight
            rawChannels[10][i] = a.ankleDorsiflexionRight
            rawChannels[11][i] = a.hipFlexionLeft
            rawChannels[12][i] = a.hipAdductionLeft
            rawChannels[13][i] = a.hipRotationLeft
            rawChannels[14][i] = a.kneeFlexionLeft
            rawChannels[15][i] = a.ankleDorsiflexionLeft
            rawChannels[16][i] = a.trunkTiltSagittal
            rawChannels[17][i] = a.trunkLateralLean
            rawChannels[18][i] = a.trunkRotation
            rawChannels[19][i] = a.shoulderFlexionRight
            // OpenSim arm_add_r: negative = abduction away from torso
            rawChannels[20][i] = -a.shoulderAbductionRight
            rawChannels[21][i] = a.elbowFlexionRight
            rawChannels[22][i] = a.shoulderFlexionLeft
            rawChannels[23][i] = -a.shoulderAbductionLeft
            rawChannels[24][i] = a.elbowFlexionLeft
        }

        val channels = if (applyButterworthFilter && nRows >= 4) {
            Array(rawChannels.size) { ch ->
                ButterworthFilter.filtfilt1D(rawChannels[ch], sampleRateHz = fps, cutoffHz = cutoffHz)
            }
        } else {
            rawChannels
        }

        val sb = StringBuilder(nRows * nCols * 12 + 512)
        sb.append("Coordinates\n")
        sb.append("version=1\n")
        sb.append("nRows=").append(nRows).append('\n')
        sb.append("nColumns=").append(nCols).append('\n')
        sb.append("inDegrees=yes\n")
        sb.append("\n")
        sb.append("Units are S.I. units (second, meters, Newtons, ...)\n")
        sb.append("Angles are in degrees.\n")
        sb.append("\n")
        sb.append("endheader\n")
        sb.append(COORDINATE_COLUMNS.joinToString("\t")).append('\n')

        for (i in 0 until nRows) {
            val rawTimeSec = (frames[i].timestampMs - t0Ms) / 1000.0
            val timeSec = if (i > 0 && rawTimeSec <= 0.0) i / fps.toDouble() else rawTimeSec.coerceAtLeast(0.0)
            sb.append(String.format(Locale.US, "%.5f", timeSec))
            for (ch in channels.indices) {
                val v = channels[ch][i].let { if (it.isFinite()) it else 0f }
                sb.append('\t').append(String.format(Locale.US, "%.4f", v))
            }
            sb.append('\n')
        }

        return sb.toString()
    }
}
