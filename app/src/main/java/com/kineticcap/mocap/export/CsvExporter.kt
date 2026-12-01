package com.kineticcap.mocap.export

import com.kineticcap.mocap.biomechanics.ButterworthFilter
import com.kineticcap.mocap.domain.model.CaptureSession
import java.util.Locale

/**
 * Exports clinical tabular `.csv` kinematics time-series (ISB joint angles, dynamic valgus,
 * whole-body Center of Mass, Limb Symmetry Index, and tracking confidence) for Excel, MATLAB, Python, and R.
 */
object CsvExporter {

    val HEADER_COLUMNS: List<String> = listOf(
        "frame",
        "time_s",
        "knee_flexion_r_deg",
        "knee_flexion_l_deg",
        "knee_valgus_r_deg",
        "knee_valgus_l_deg",
        "hip_flexion_r_deg",
        "hip_flexion_l_deg",
        "hip_adduction_r_deg",
        "hip_adduction_l_deg",
        "ankle_dorsiflexion_r_deg",
        "ankle_dorsiflexion_l_deg",
        "shoulder_flexion_r_deg",
        "shoulder_flexion_l_deg",
        "shoulder_abduction_r_deg",
        "shoulder_abduction_l_deg",
        "elbow_flexion_r_deg",
        "elbow_flexion_l_deg",
        "pelvis_tilt_deg",
        "pelvis_list_deg",
        "trunk_sagittal_lean_deg",
        "com_x_m",
        "com_y_m",
        "com_z_m",
        "knee_symmetry_pct",
        "mean_confidence"
    )

    fun export(
        session: CaptureSession,
        applyButterworthFilter: Boolean = true,
        cutoffHz: Float = 6.0f
    ): String {
        val frames = session.frames
        require(frames.isNotEmpty()) { "Cannot export CSV from an empty session." }

        val nRows = frames.size
        val fps = session.fps.coerceIn(1f, 240f)
        val t0Ms = frames.first().timestampMs
        val dataColCount = HEADER_COLUMNS.size - 2 // exclude frame & time_s

        val rawCols = Array(dataColCount) { FloatArray(nRows) }
        for (i in frames.indices) {
            val f = frames[i]
            val a = f.jointAngles
            rawCols[0][i] = a.kneeFlexionRight
            rawCols[1][i] = a.kneeFlexionLeft
            rawCols[2][i] = a.kneeValgusRight
            rawCols[3][i] = a.kneeValgusLeft
            rawCols[4][i] = a.hipFlexionRight
            rawCols[5][i] = a.hipFlexionLeft
            rawCols[6][i] = a.hipAdductionRight
            rawCols[7][i] = a.hipAdductionLeft
            rawCols[8][i] = a.ankleDorsiflexionRight
            rawCols[9][i] = a.ankleDorsiflexionLeft
            rawCols[10][i] = a.shoulderFlexionRight
            rawCols[11][i] = a.shoulderFlexionLeft
            rawCols[12][i] = a.shoulderAbductionRight
            rawCols[13][i] = a.shoulderAbductionLeft
            rawCols[14][i] = a.elbowFlexionRight
            rawCols[15][i] = a.elbowFlexionLeft
            rawCols[16][i] = a.pelvisTilt
            rawCols[17][i] = a.pelvisList
            rawCols[18][i] = -a.trunkTiltSagittal
            rawCols[19][i] = a.centerOfMass.x
            rawCols[20][i] = a.centerOfMass.y
            rawCols[21][i] = a.centerOfMass.z
            rawCols[22][i] = a.kneeSymmetryIndex
            rawCols[23][i] = f.meanConfidence
        }

        val cols = if (applyButterworthFilter && nRows >= 4) {
            Array(dataColCount) { ch ->
                // Do not filter confidence (index 23) or symmetry index (index 22)
                if (ch >= 22) rawCols[ch] else ButterworthFilter.filtfilt1D(rawCols[ch], fps, cutoffHz)
            }
        } else {
            rawCols
        }

        val sb = StringBuilder(nRows * 180 + 256)
        sb.append(HEADER_COLUMNS.joinToString(",")).append('\n')
        for (i in 0 until nRows) {
            val rawTimeSec = (frames[i].timestampMs - t0Ms) / 1000.0
            val timeSec = if (i > 0 && rawTimeSec <= 0.0) i / fps.toDouble() else rawTimeSec.coerceAtLeast(0.0)
            sb.append(i + 1).append(',').append(String.format(Locale.US, "%.5f", timeSec))
            for (ch in 0 until dataColCount) {
                val v = cols[ch][i].let { if (it.isFinite()) it else 0f }
                sb.append(',').append(String.format(Locale.US, "%.4f", v))
            }
            sb.append('\n')
        }
        return sb.toString()
    }
}
