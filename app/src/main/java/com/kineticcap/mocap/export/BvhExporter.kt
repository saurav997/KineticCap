package com.kineticcap.mocap.export

import com.kineticcap.mocap.biomechanics.ButterworthFilter
import com.kineticcap.mocap.domain.model.CaptureSession
import java.util.Locale

/**
 * Exports standard Biovision Hierarchy (`.bvh`) skeletal animation files
 * for Blender, Unity, Unreal Engine, and MotionBuilder.
 *
 * Hierarchy: 18 animated joints (1 root * 6 channels + 17 child joints * 3 ZXY Euler channels = 57 channels).
 */
object BvhExporter {

    const val EXPECTED_CHANNEL_COUNT: Int = 57

    fun export(
        session: CaptureSession,
        applyButterworthFilter: Boolean = true,
        cutoffHz: Float = 6.0f
    ): String {
        val frames = session.frames
        require(frames.isNotEmpty()) { "Cannot export BVH from an empty session." }

        val hCm = session.calibration.subjectHeightCm.coerceIn(110f, 230f)
        val scale = hCm / 175f
        val fps = session.fps.coerceIn(1f, 240f)
        val frameTime = 1.0 / fps.toDouble()
        val nRows = frames.size

        val hipHalfW = fmt(9.5f * scale)
        val spineLen = fmt(26.0f * scale)
        val neckLen = fmt(21.0f * scale)
        val headLen = fmt(10.0f * scale)
        val headTip = fmt(12.0f * scale)
        val collarW = fmt(5.0f * scale)
        val shoulderW = fmt(13.5f * scale)
        val upperArm = fmt(28.5f * scale)
        val foreArm = fmt(25.5f * scale)
        val handTip = fmt(9.0f * scale)
        val thighLen = fmt(42.0f * scale)
        val shankLen = fmt(41.0f * scale)
        val footFwd = fmt(14.5f * scale)

        // Assemble raw 57-channel motion matrix [channel][frame]
        val rawChannels = Array(EXPECTED_CHANNEL_COUNT) { FloatArray(nRows) }
        for (i in frames.indices) {
            val a = frames[i].jointAngles
            // Map OpenSim meters (+X anterior, +Y up, +Z right) -> BVH centimeters (+X left, +Y up, +Z anterior)
            val row = floatArrayOf(
                // 1. Hips (6): Xpos, Ypos, Zpos, Zrot(list), Xrot(tilt), Yrot(rot)
                -a.pelvisTz * 100f, a.pelvisTy * 100f, a.pelvisTx * 100f,
                a.pelvisList, -a.pelvisTilt, a.pelvisRotation,
                // 2. Chest (3): lateral, sagittal, axial
                a.trunkLateralLean, -a.trunkTiltSagittal, a.trunkRotation,
                // 3. Neck (3)
                0f, a.trunkTiltSagittal * 0.25f, 0f,
                // 4. Head (3)
                0f, 0f, 0f,
                // 5. LeftCollar (3)
                0f, 0f, 0f,
                // 6. LeftUpArm (3): abduction(+Z), flexion(-X), rotation(Y)
                a.shoulderAbductionLeft, -a.shoulderFlexionLeft, 0f,
                // 7. LeftLowArm (3): elbow flexion
                0f, -a.elbowFlexionLeft, 0f,
                // 8. LeftHand (3)
                0f, 0f, 0f,
                // 9. RightCollar (3)
                0f, 0f, 0f,
                // 10. RightUpArm (3): abduction(-Z), flexion(-X), rotation(Y)
                -a.shoulderAbductionRight, -a.shoulderFlexionRight, 0f,
                // 11. RightLowArm (3)
                0f, -a.elbowFlexionRight, 0f,
                // 12. RightHand (3)
                0f, 0f, 0f,
                // 13. LeftUpLeg (3): adduction(-Z), flexion(-X), rotation(Y)
                -a.hipAdductionLeft, -a.hipFlexionLeft, a.hipRotationLeft,
                // 14. LeftLowLeg (3): knee flexion (+X)
                0f, a.kneeFlexionLeft, 0f,
                // 15. LeftFoot (3): ankle dorsiflexion (-X)
                0f, -a.ankleDorsiflexionLeft, 0f,
                // 16. RightUpLeg (3): adduction(+Z), flexion(-X), rotation(Y)
                a.hipAdductionRight, -a.hipFlexionRight, -a.hipRotationRight,
                // 17. RightLowLeg (3): knee flexion (+X)
                0f, a.kneeFlexionRight, 0f,
                // 18. RightFoot (3): ankle dorsiflexion (-X)
                0f, -a.ankleDorsiflexionRight, 0f
            )
            for (ch in 0 until EXPECTED_CHANNEL_COUNT) {
                rawChannels[ch][i] = row[ch]
            }
        }

        val smoothedChannels = if (applyButterworthFilter && nRows >= 4) {
            Array(EXPECTED_CHANNEL_COUNT) { ch ->
                ButterworthFilter.filtfilt1D(rawChannels[ch], sampleRateHz = fps, cutoffHz = cutoffHz)
            }
        } else {
            rawChannels
        }

        val sb = StringBuilder(nRows * 380 + 2048)
        sb.append(
            """
            HIERARCHY
            ROOT Hips
            {
              OFFSET 0.00 0.00 0.00
              CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
              JOINT Chest
              {
                OFFSET 0.00 $spineLen 0.00
                CHANNELS 3 Zrotation Xrotation Yrotation
                JOINT Neck
                {
                  OFFSET 0.00 $neckLen 0.00
                  CHANNELS 3 Zrotation Xrotation Yrotation
                  JOINT Head
                  {
                    OFFSET 0.00 $headLen 0.00
                    CHANNELS 3 Zrotation Xrotation Yrotation
                    End Site
                    {
                      OFFSET 0.00 $headTip 0.00
                    }
                  }
                }
                JOINT LeftCollar
                {
                  OFFSET $collarW ${fmt(16.0f * scale)} 0.00
                  CHANNELS 3 Zrotation Xrotation Yrotation
                  JOINT LeftUpArm
                  {
                    OFFSET $shoulderW 0.00 0.00
                    CHANNELS 3 Zrotation Xrotation Yrotation
                    JOINT LeftLowArm
                    {
                      OFFSET 0.00 -$upperArm 0.00
                      CHANNELS 3 Zrotation Xrotation Yrotation
                      JOINT LeftHand
                      {
                        OFFSET 0.00 -$foreArm 0.00
                        CHANNELS 3 Zrotation Xrotation Yrotation
                        End Site
                        {
                          OFFSET 0.00 -$handTip 0.00
                        }
                      }
                    }
                  }
                }
                JOINT RightCollar
                {
                  OFFSET -$collarW ${fmt(16.0f * scale)} 0.00
                  CHANNELS 3 Zrotation Xrotation Yrotation
                  JOINT RightUpArm
                  {
                    OFFSET -$shoulderW 0.00 0.00
                    CHANNELS 3 Zrotation Xrotation Yrotation
                    JOINT RightLowArm
                    {
                      OFFSET 0.00 -$upperArm 0.00
                      CHANNELS 3 Zrotation Xrotation Yrotation
                      JOINT RightHand
                      {
                        OFFSET 0.00 -$foreArm 0.00
                        CHANNELS 3 Zrotation Xrotation Yrotation
                        End Site
                        {
                          OFFSET 0.00 -$handTip 0.00
                        }
                      }
                    }
                  }
                }
              }
              JOINT LeftUpLeg
              {
                OFFSET $hipHalfW 0.00 0.00
                CHANNELS 3 Zrotation Xrotation Yrotation
                JOINT LeftLowLeg
                {
                  OFFSET 0.00 -$thighLen 0.00
                  CHANNELS 3 Zrotation Xrotation Yrotation
                  JOINT LeftFoot
                  {
                    OFFSET 0.00 -$shankLen 0.00
                    CHANNELS 3 Zrotation Xrotation Yrotation
                    End Site
                    {
                      OFFSET 0.00 -4.00 $footFwd
                    }
                  }
                }
              }
              JOINT RightUpLeg
              {
                OFFSET -$hipHalfW 0.00 0.00
                CHANNELS 3 Zrotation Xrotation Yrotation
                JOINT RightLowLeg
                {
                  OFFSET 0.00 -$thighLen 0.00
                  CHANNELS 3 Zrotation Xrotation Yrotation
                  JOINT RightFoot
                  {
                    OFFSET 0.00 -$shankLen 0.00
                    CHANNELS 3 Zrotation Xrotation Yrotation
                    End Site
                    {
                      OFFSET 0.00 -4.00 $footFwd
                    }
                  }
                }
              }
            }
            """.trimIndent()
        ).append('\n')

        sb.append("MOTION\n")
        sb.append("Frames: ").append(nRows).append('\n')
        sb.append(String.format(Locale.US, "Frame Time: %.6f\n", frameTime))

        for (i in 0 until nRows) {
            for (ch in 0 until EXPECTED_CHANNEL_COUNT) {
                if (ch > 0) sb.append(' ')
                val v = smoothedChannels[ch][i].let { if (it.isFinite()) it else 0f }
                sb.append(String.format(Locale.US, "%.3f", v))
            }
            sb.append('\n')
        }

        return sb.toString()
    }

    private fun fmt(v: Float): String = String.format(Locale.US, "%.2f", v)
}
