package com.kineticcap.mocap.export

import com.kineticcap.mocap.biomechanics.ButterworthFilter
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.CaptureSession
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt

data class ArmatureClip(
    val restOffsetM: Array<FloatArray>,
    val timesSec: FloatArray,
    val rootTranslationM: Array<FloatArray>,
    val localQuat: Array<FloatArray>
)

/**
 * Builds parent-local unit quaternions from 3D landmarks.
 * Positions are smoothed before the bases are built. The camera thread never calls this.
 */
object ArmaturePoseSolver {
    private enum class Axis { PX, PY, NX, NY, PZ }

    fun solve(session: CaptureSession, config: ArmatureExportConfig, rest: ArmatureRest): ArmatureClip {
        val frames = session.frames
        require(frames.isNotEmpty()) { "Cannot build an armature from an empty session." }
        val n = frames.size
        val fps = session.fps.coerceIn(1f, 240f)
        val restOffset = ArmatureHierarchy.restOffsetsMeters(config.subjectHeightCm, config.segmentOverridesCm)
        val rig = Array(n) { f ->
            Array(33) { i ->
                val lm = frames[f].landmarks.getOrNull(i)
                if (lm == null) floatArrayOf(0f, 0.9f, 0f) else floatArrayOf(-lm.worldZ, lm.worldY, lm.worldX)
            }
        }
        if (config.applyButterworthFilter && n >= 4) {
            val ids = intArrayOf(0, 7, 8, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32)
            for (id in ids) {
                for (axis in 0..2) {
                    val series = FloatArray(n) { f -> rig[f][id][axis] }
                    val smooth = ButterworthFilter.filtfilt1D(series, fps, config.butterworthCutoffHz)
                    for (f in 0 until n) rig[f][id][axis] = smooth[f]
                }
            }
        }
        val axes = if (rest == ArmatureRest.TPose) tPoseAxes else standingAxes
        val quats = Array(n) { FloatArray(ArmatureHierarchy.JOINT_COUNT * 4) }
        val root = Array(n) { FloatArray(3) }
        val prev = Array(ArmatureHierarchy.JOINT_COUNT) { floatArrayOf(0f, 0f, 0f, 1f) }
        for (f in 0 until n) {
            val world = Array(ArmatureHierarchy.JOINT_COUNT) { FloatArray(9) }
            for (j in 0 until ArmatureHierarchy.JOINT_COUNT) {
                val primary = livePrimary(j, rig[f])
                val hint = liveHint(j, rig[f])
                world[j] = basis(primary, hint, axes[j])
                val local = if (ArmatureHierarchy.PARENT[j] < 0) world[j] else mulAT(world[ArmatureHierarchy.PARENT[j]], world[j])
                var q = quat(local)
                if (f > 0 && dot4(prev[j], q) < 0f) q = floatArrayOf(-q[0], -q[1], -q[2], -q[3])
                prev[j] = q
                System.arraycopy(q, 0, quats[f], j * 4, 4)
            }
            val mid = mid(rig[f][BodyLandmarkIndex.LEFT_HIP.id], rig[f][BodyLandmarkIndex.RIGHT_HIP.id])
            root[f] = mid
        }
        return ArmatureClip(restOffset, FloatArray(n) { it / fps }, root, quats)
    }

    fun zxyDegrees(q: FloatArray): FloatArray {
        val x = q[0]; val y = q[1]; val z = q[2]; val w = q[3]
        val r00 = 1f - 2f * (y * y + z * z)
        val r01 = 2f * (x * y - w * z)
        val r10 = 2f * (x * y + w * z)
        val r11 = 1f - 2f * (x * x + z * z)
        val r20 = 2f * (x * z - w * y)
        val r21 = 2f * (y * z + w * x)
        val r22 = 1f - 2f * (x * x + y * y)
        val theta = asin(r21.coerceIn(-1f, 1f))
        val cosT = kotlin.math.cos(theta)
        val psi: Float
        val phi: Float
        if (abs(cosT) < 1e-4f) {
            psi = atan2(r10, r00)
            phi = 0f
        } else {
            psi = atan2(-r01, r11)
            phi = atan2(-r20, r22)
        }
        val deg = (180.0 / Math.PI).toFloat()
        return floatArrayOf(psi * deg, theta * deg, phi * deg)
    }

    private val tPoseAxes = arrayOf(
        Axis.PY, Axis.PY, Axis.PY, Axis.PY,
        Axis.PX, Axis.PX, Axis.PX, Axis.PX,
        Axis.NX, Axis.NX, Axis.NX, Axis.NX,
        Axis.NY, Axis.NY, Axis.PZ,
        Axis.NY, Axis.NY, Axis.PZ
    )
    private val standingAxes = arrayOf(
        Axis.PY, Axis.PY, Axis.PY, Axis.PY,
        Axis.PX, Axis.NY, Axis.NY, Axis.NY,
        Axis.NX, Axis.NY, Axis.NY, Axis.NY,
        Axis.NY, Axis.NY, Axis.PZ,
        Axis.NY, Axis.NY, Axis.PZ
    )

    private fun livePrimary(j: Int, p: Array<FloatArray>): FloatArray {
        val lHip = p[23]; val rHip = p[24]
        val lSh = p[11]; val rSh = p[12]
        val midHip = mid(lHip, rHip)
        val midSh = mid(lSh, rSh)
        val midEar = mid(p[7], p[8])
        return when (j) {
            0, 1 -> sub(midSh, midHip)
            2 -> sub(midEar, midSh)
            3 -> sub(p[0], midEar)
            4 -> sub(lSh, midSh)
            5 -> sub(p[13], lSh)
            6 -> sub(p[15], p[13])
            7 -> sub(mid(p[19], p[17]), p[15])
            8 -> sub(rSh, midSh)
            9 -> sub(p[14], rSh)
            10 -> sub(p[16], p[14])
            11 -> sub(mid(p[20], p[18]), p[16])
            12 -> sub(p[25], lHip)
            13 -> sub(p[27], p[25])
            14 -> sub(p[31], p[29])
            15 -> sub(p[26], rHip)
            16 -> sub(p[28], p[26])
            else -> sub(p[32], p[30])
        }
    }

    private fun liveHint(j: Int, p: Array<FloatArray>): FloatArray = when (j) {
        0, 1, 2 -> sub(p[11], p[12])
        3 -> floatArrayOf(0f, 1f, 0f)
        5, 6, 7 -> sub(p[15], p[13])
        9, 10, 11 -> sub(p[16], p[14])
        14 -> sub(p[27], p[29])
        17 -> sub(p[28], p[30])
        else -> sub(p[23], p[24])
    }

    private fun basis(primary: FloatArray, hint: FloatArray, axis: Axis): FloatArray {
        val a = normalize(primary) ?: restDir(axis)
        val h = normalize(hint) ?: floatArrayOf(1f, 0f, 0f)
        val along = if (axis == Axis.NX || axis == Axis.NY) neg(a) else a
        val d = dot(h, along)
        var ortho = floatArrayOf(h[0] - d * along[0], h[1] - d * along[1], h[2] - d * along[2])
        if (length(ortho) < 1e-4f) {
            val tmp = if (abs(along[1]) < 0.9f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
            val dd = dot(tmp, along)
            ortho = floatArrayOf(tmp[0] - dd * along[0], tmp[1] - dd * along[1], tmp[2] - dd * along[2])
        }
        ortho = normalize(ortho)!!
        val x: FloatArray
        val y: FloatArray
        val z: FloatArray
        when (axis) {
            Axis.PX, Axis.NX -> {
                x = along
                y = ortho
                z = cross(x, y)
            }
            Axis.PY, Axis.NY -> {
                y = along
                x = ortho
                z = cross(x, y)
            }
            Axis.PZ -> {
                z = along
                x = ortho
                y = cross(z, x)
            }
        }
        val zn = normalize(z) ?: floatArrayOf(0f, 0f, 1f)
        val yn = normalize(cross(zn, x)) ?: y
        val xn = cross(yn, zn)
        return floatArrayOf(xn[0], yn[0], zn[0], xn[1], yn[1], zn[1], xn[2], yn[2], zn[2])
    }

    private fun restDir(axis: Axis) = when (axis) {
        Axis.PX -> floatArrayOf(1f, 0f, 0f)
        Axis.PY -> floatArrayOf(0f, 1f, 0f)
        Axis.NX -> floatArrayOf(-1f, 0f, 0f)
        Axis.NY -> floatArrayOf(0f, -1f, 0f)
        Axis.PZ -> floatArrayOf(0f, 0f, 1f)
    }

    private fun quat(m: FloatArray): FloatArray {
        val r00 = m[0]; val r01 = m[1]; val r02 = m[2]
        val r10 = m[3]; val r11 = m[4]; val r12 = m[5]
        val r20 = m[6]; val r21 = m[7]; val r22 = m[8]
        val trace = r00 + r11 + r22
        val q = if (trace > 0f) {
            val s = sqrt(trace + 1f) * 2f
            floatArrayOf((r21 - r12) / s, (r02 - r20) / s, (r10 - r01) / s, 0.25f * s)
        } else if (r00 > r11 && r00 > r22) {
            val s = sqrt(1f + r00 - r11 - r22) * 2f
            floatArrayOf(0.25f * s, (r01 + r10) / s, (r02 + r20) / s, (r21 - r12) / s)
        } else if (r11 > r22) {
            val s = sqrt(1f + r11 - r00 - r22) * 2f
            floatArrayOf((r01 + r10) / s, 0.25f * s, (r12 + r21) / s, (r02 - r20) / s)
        } else {
            val s = sqrt(1f + r22 - r00 - r11) * 2f
            floatArrayOf((r02 + r20) / s, (r12 + r21) / s, 0.25f * s, (r10 - r01) / s)
        }
        val n = sqrt(dot4(q, q)).coerceAtLeast(1e-8f)
        return floatArrayOf(q[0] / n, q[1] / n, q[2] / n, q[3] / n)
    }

    private fun mulAT(a: FloatArray, b: FloatArray): FloatArray {
        val o = FloatArray(9)
        for (c in 0..2) {
            for (r in 0..2) {
                var s = 0f
                for (k in 0..2) s += a[k * 3 + r] * b[k * 3 + c]
                o[r * 3 + c] = s
            }
        }
        return o
    }

    private fun sub(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    private fun mid(a: FloatArray, b: FloatArray) = floatArrayOf((a[0] + b[0]) * 0.5f, (a[1] + b[1]) * 0.5f, (a[2] + b[2]) * 0.5f)
    private fun neg(a: FloatArray) = floatArrayOf(-a[0], -a[1], -a[2])
    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun dot4(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]
    private fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0]
    )
    private fun length(a: FloatArray) = sqrt(dot(a, a))
    private fun normalize(a: FloatArray): FloatArray? {
        val n = length(a)
        if (n < 1e-6f) return null
        return floatArrayOf(a[0] / n, a[1] / n, a[2] / n)
    }
}
