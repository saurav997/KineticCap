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
        cutoffHz: Float = 6.0f,
        config: ArmatureExportConfig? = null
    ): String {
        val frames = session.frames
        require(frames.isNotEmpty()) { "Cannot export BVH from an empty session." }

        val hCm = (config?.subjectHeightCm ?: session.calibration.subjectHeightCm).coerceIn(110f, 230f)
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

        val clip = ArmaturePoseSolver.solve(
            session,
            (config ?: ArmatureExportConfig(subjectHeightCm = hCm, butterworthCutoffHz = cutoffHz))
                .copy(subjectHeightCm = hCm, applyButterworthFilter = false),
            ArmatureRest.Standing
        )
        val rawChannels = Array(EXPECTED_CHANNEL_COUNT) { FloatArray(nRows) }
        for (i in frames.indices) {
            rawChannels[0][i] = clip.rootTranslationM[i][0] * 100f
            rawChannels[1][i] = clip.rootTranslationM[i][1] * 100f
            rawChannels[2][i] = clip.rootTranslationM[i][2] * 100f
            var channel = 3
            for (joint in 0 until ArmatureHierarchy.JOINT_COUNT) {
                val q = clip.localQuat[i].copyOfRange(joint * 4, joint * 4 + 4)
                val euler = ArmaturePoseSolver.zxyDegrees(q)
                for (axis in 0..2) rawChannels[channel++][i] = euler[axis]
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
