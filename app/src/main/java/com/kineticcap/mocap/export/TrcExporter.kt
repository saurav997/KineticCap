package com.kineticcap.mocap.export

import com.kineticcap.mocap.biomechanics.ButterworthFilter
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.domain.model.AnatomicalMarker
import com.kineticcap.mocap.domain.model.CaptureSession
import java.util.Locale

/**
 * Exports 3D marker trajectories in standard OpenSim / Motion Analysis `.trc` v4 format.
 * Compatible with OpenCap's `LaiUhlrich2022` ScaleTool and InverseKinematicsTool.
 */
object TrcExporter {

    fun export(
        session: CaptureSession,
        fileName: String = "${session.id}.trc",
        use43AugmentedMarkers: Boolean = true,
        applyButterworthFilter: Boolean = true,
        cutoffHz: Float = 6.0f
    ): String {
        val frames = session.frames
        require(frames.isNotEmpty()) { "Cannot export TRC from an empty session." }

        val fps = session.fps.coerceIn(1f, 240f)
        val rawMarkerFrames: List<List<AnatomicalMarker>> = frames.map { frame ->
            if (use43AugmentedMarkers) {
                frame.openCapMarkers43.ifEmpty {
                    OpenCapMarkerAugmenter43.augment(frame.landmarks, session.calibration)
                }
            } else {
                frame.landmarks.map { lm ->
                    AnatomicalMarker(
                        name = lm.name.replace(" ", "_"),
                        x = lm.worldX,
                        y = lm.worldY,
                        z = lm.worldZ,
                        confidence = lm.confidence
                    )
                }
            }
        }

        val markerFrames = if (applyButterworthFilter && rawMarkerFrames.size >= 4) {
            ButterworthFilter.smoothMarkerTrajectories(rawMarkerFrames, sampleRateHz = fps, cutoffHz = cutoffHz)
        } else {
            rawMarkerFrames
        }

        val markerNames = markerFrames.first().map { it.name }
        val numMarkers = markerNames.size
        val numFrames = markerFrames.size
        val t0Ms = frames.first().timestampMs

        val sb = StringBuilder(numFrames * numMarkers * 28 + 1024)

        // Header Lines 1-5 per OpenSim TRC specification
        sb.append("PathFileType\t4\t(X/Y/Z)\t").append(fileName).append('\n')
        sb.append("DataRate\tCameraRate\tNumFrames\tNumMarkers\tUnits\tOrigDataRate\tOrigDataStartFrame\tOrigNumFrames\n")
        sb.append(
            String.format(
                Locale.US,
                "%.2f\t%.2f\t%d\t%d\tm\t%.2f\t1\t%d\n",
                fps, fps, numFrames, numMarkers, fps, numFrames
            )
        )

        // Row 4: Frame# \t Time \t Marker1 \t\t\t Marker2 \t\t\t ...
        sb.append("Frame#\tTime")
        for (name in markerNames) {
            sb.append('\t').append(name).append("\t\t")
        }
        sb.append('\n')

        // Row 5: \t\t X1 \t Y1 \t Z1 \t X2 \t Y2 \t Z2 ...
        sb.append("\t")
        for (i in 1..numMarkers) {
            sb.append('\t').append("X$i").append('\t').append("Y$i").append('\t').append("Z$i")
        }
        sb.append('\n')

        // Data Rows
        for (fIdx in markerFrames.indices) {
            val frameNumber = fIdx + 1
            val rawTimeSec = (frames[fIdx].timestampMs - t0Ms) / 1000.0
            val timeSec = if (fIdx > 0 && rawTimeSec <= 0.0) fIdx / fps.toDouble() else rawTimeSec.coerceAtLeast(0.0)

            sb.append(frameNumber).append('\t')
            sb.append(String.format(Locale.US, "%.5f", timeSec))

            val markers = markerFrames[fIdx]
            for (m in markers) {
                val sx = if (m.x.isFinite()) m.x else 0f
                val sy = if (m.y.isFinite()) m.y else 0f
                val sz = if (m.z.isFinite()) m.z else 0f
                sb.append('\t')
                    .append(String.format(Locale.US, "%.5f", sx))
                    .append('\t')
                    .append(String.format(Locale.US, "%.5f", sy))
                    .append('\t')
                    .append(String.format(Locale.US, "%.5f", sz))
            }
            sb.append('\n')
        }

        return sb.toString()
    }
}
