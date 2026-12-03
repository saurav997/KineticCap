package com.kineticcap.mocap.multiview

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Pure Kotlin 64-bit (`Double`) small-matrix SVD, Jacobi symmetric eigensolver,
 * and Hartley-normalized 8-point Essential Matrix solver with zero per-point allocations.
 */
object MultiviewLinearAlgebra {

    /**
     * Reusable scratch workspace for the hot per-landmark 4x4 DLT solve so the inner
     * frame × landmark loop performs zero heap allocations (`docs/triangulation_spec.md` §4).
     */
    class DltScratch {
        val rows = DoubleArray(16)     // 4 x 4
        val ata = DoubleArray(16)      // symmetric 4 x 4
        val eigVecs = DoubleArray(16)  // 4 x 4 column-major eigenvectors
        val outXyz = DoubleArray(3)
    }

    /**
     * Cyclic Jacobi eigensolver on an `n × n` real symmetric matrix `a` (modified in-place;
     * diagonal holds eigenvalues after convergence, `v` holds column-major orthonormal eigenvectors).
     */
    fun jacobiSymmetric(a: DoubleArray, v: DoubleArray, n: Int, maxSweeps: Int = 28) {
        for (i in 0 until n * n) v[i] = 0.0
        for (i in 0 until n) v[i * n + i] = 1.0

        for (sweep in 0 until maxSweeps) {
            var offDiagNormSq = 0.0
            for (p in 0 until n - 1) {
                for (q in p + 1 until n) {
                    val apq = a[p * n + q]
                    offDiagNormSq += apq * apq
                }
            }
            if (offDiagNormSq < 1e-28) break

            for (p in 0 until n - 1) {
                for (q in p + 1 until n) {
                    val apq = a[p * n + q]
                    if (abs(apq) < 1e-15) continue

                    val app = a[p * n + p]
                    val aqq = a[q * n + q]
                    val tau = (aqq - app) / (2.0 * apq)
                    val t = if (tau >= 0.0) {
                        1.0 / (tau + hypot(1.0, tau))
                    } else {
                        -1.0 / (-tau + hypot(1.0, tau))
                    }
                    val c = 1.0 / hypot(1.0, t)
                    val s = t * c

                    a[p * n + p] = app - t * apq
                    a[q * n + q] = aqq + t * apq
                    a[p * n + q] = 0.0
                    a[q * n + p] = 0.0

                    for (r in 0 until n) {
                        if (r != p && r != q) {
                            val arp = a[r * n + p]
                            val arq = a[r * n + q]
                            val newRp = c * arp - s * arq
                            val newRq = s * arp + c * arq
                            a[r * n + p] = newRp
                            a[p * n + r] = newRp
                            a[r * n + q] = newRq
                            a[q * n + r] = newRq
                        }
                    }

                    for (r in 0 until n) {
                        val vrp = v[r * n + p]
                        val vrq = v[r * n + q]
                        v[r * n + p] = c * vrp - s * vrq
                        v[r * n + q] = s * vrp + c * vrq
                    }
                }
            }
        }
    }

    /**
     * Confidence-weighted two-view DLT triangulation (`A x = 0`) into [scratch.outXyz],
     * returning mean confidence on success or `0f` when cheirality (`depth > 0` in both views)
     * or reprojection RMSE (`<= maxReprojRmsePx`) fails.
     *
     * `pHub` and `pGuest` are row-major `3 × 4` projection matrices (`DoubleArray(12)`).
     */
    fun triangulateTwoViewsDlt(
        pHub: DoubleArray,
        uHub: Double,
        vHub: Double,
        confHub: Float,
        pGuest: DoubleArray,
        uGuest: Double,
        vGuest: Double,
        confGuest: Float,
        minConfidence: Float = 0.20f,
        maxReprojRmsePx: Double = 12.0,
        scratch: DltScratch
    ): Float {
        if (confHub < minConfidence || confGuest < minConfidence) return 0f
        if (!uHub.isFinite() || !vHub.isFinite() || !uGuest.isFinite() || !vGuest.isFinite()) return 0f

        val wH = sqrt(confHub.toDouble().coerceAtLeast(1e-4))
        val wG = sqrt(confGuest.toDouble().coerceAtLeast(1e-4))
        val r = scratch.rows

        // Row 0 & 1: Hub view (row-normalized to keep A^T A well-conditioned across pixel scales)
        writeNormalizedDltRow(r, 0, pHub, 0, uHub, wH)
        writeNormalizedDltRow(r, 4, pHub, 4, vHub, wH)
        // Row 2 & 3: Guest view
        writeNormalizedDltRow(r, 8, pGuest, 0, uGuest, wG)
        writeNormalizedDltRow(r, 12, pGuest, 4, vGuest, wG)

        val ata = scratch.ata
        for (i in 0 until 4) {
            for (j in i until 4) {
                var s = 0.0
                for (k in 0 until 4) {
                    s += r[k * 4 + i] * r[k * 4 + j]
                }
                ata[i * 4 + j] = s
                ata[j * 4 + i] = s
            }
        }

        val vecs = scratch.eigVecs
        jacobiSymmetric(ata, vecs, 4, maxSweeps = 20)

        var minCol = 0
        var minEig = ata[0]
        for (col in 1 until 4) {
            val d = ata[col * 4 + col]
            if (d < minEig) {
                minEig = d
                minCol = col
            }
        }

        val h3 = vecs[3 * 4 + minCol]
        if (abs(h3) < 1e-9) return 0f
        val invH3 = 1.0 / h3
        val x = vecs[0 * 4 + minCol] * invH3
        val y = vecs[1 * 4 + minCol] * invH3
        val z = vecs[2 * 4 + minCol] * invH3
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return 0f

        // Cheirality + reprojection check in both views
        val zh = pHub[8] * x + pHub[9] * y + pHub[10] * z + pHub[11]
        val zg = pGuest[8] * x + pGuest[9] * y + pGuest[10] * z + pGuest[11]
        if (zh <= 1e-4 || zg <= 1e-4) return 0f

        val uhProj = (pHub[0] * x + pHub[1] * y + pHub[2] * z + pHub[3]) / zh
        val vhProj = (pHub[4] * x + pHub[5] * y + pHub[6] * z + pHub[7]) / zh
        val ugProj = (pGuest[0] * x + pGuest[1] * y + pGuest[2] * z + pGuest[3]) / zg
        val vgProj = (pGuest[4] * x + pGuest[5] * y + pGuest[6] * z + pGuest[7]) / zg

        val duh = uhProj - uHub
        val dvh = vhProj - vHub
        val dug = ugProj - uGuest
        val dvg = vgProj - vGuest
        val rmse = sqrt((duh * duh + dvh * dvh + dug * dug + dvg * dvg) * 0.5)
        if (rmse > maxReprojRmsePx) return 0f

        scratch.outXyz[0] = x
        scratch.outXyz[1] = y
        scratch.outXyz[2] = z
        return (confHub + confGuest) * 0.5f
    }

    private fun writeNormalizedDltRow(
        dst: DoubleArray,
        dstOff: Int,
        p: DoubleArray,
        pAxisOff: Int,
        obsCoord: Double,
        weight: Double
    ) {
        val c0 = obsCoord * p[8] - p[pAxisOff]
        val c1 = obsCoord * p[9] - p[pAxisOff + 1]
        val c2 = obsCoord * p[10] - p[pAxisOff + 2]
        val c3 = obsCoord * p[11] - p[pAxisOff + 3]
        val norm = sqrt(c0 * c0 + c1 * c1 + c2 * c2 + c3 * c3).coerceAtLeast(1e-12)
        val scale = weight / norm
        dst[dstOff] = c0 * scale
        dst[dstOff + 1] = c1 * scale
        dst[dstOff + 2] = c2 * scale
        dst[dstOff + 3] = c3 * scale
    }

    data class RelativeCameraPose(
        val r: DoubleArray, // 3x3 row-major rotation (world/hub -> guest)
        val t: DoubleArray, // 3-vector unit translation (world/hub -> guest)
        val inlierCount: Int
    )

    /**
     * Hartley-normalized 8-point Essential Matrix estimation + 4-pose cheirality disambiguation
     * from calibrated camera ray correspondences `(xh, yh)` and `(xg, yg)` (`docs/triangulation_spec.md` §6.3).
     */
    fun estimateRelativePoseEssential(
        xh: DoubleArray,
        yh: DoubleArray,
        xg: DoubleArray,
        yg: DoubleArray
    ): RelativeCameraPose? {
        val n = xh.size
        if (n < 8 || yh.size != n || xg.size != n || yg.size != n) return null

        val (thScale, thCx, thCy) = isotropicTransform(xh, yh)
        val (tgScale, tgCx, tgCy) = isotropicTransform(xg, yg)
        if (thScale <= 0.0 || tgScale <= 0.0) return null

        // Accumulate 9x9 normal matrix W^T W for p_g^T E p_h = 0
        val wtw = DoubleArray(81)
        val row = DoubleArray(9)
        for (i in 0 until n) {
            val u1 = (xh[i] - thCx) * thScale
            val v1 = (yh[i] - thCy) * thScale
            val u2 = (xg[i] - tgCx) * tgScale
            val v2 = (yg[i] - tgCy) * tgScale

            row[0] = u2 * u1; row[1] = u2 * v1; row[2] = u2
            row[3] = v2 * u1; row[4] = v2 * v1; row[5] = v2
            row[6] = u1;      row[7] = v1;      row[8] = 1.0

            for (rIdx in 0 until 9) {
                val rv = row[rIdx]
                for (cIdx in rIdx until 9) {
                    wtw[rIdx * 9 + cIdx] += rv * row[cIdx]
                }
            }
        }
        for (rIdx in 0 until 9) {
            for (cIdx in 0 until rIdx) {
                wtw[rIdx * 9 + cIdx] = wtw[cIdx * 9 + rIdx]
            }
        }

        val vecs9 = DoubleArray(81)
        jacobiSymmetric(wtw, vecs9, 9, maxSweeps = 32)
        var minCol = 0
        var minEig = wtw[0]
        for (c in 1 until 9) {
            val d = wtw[c * 9 + c]
            if (d < minEig) {
                minEig = d
                minCol = c
            }
        }

        val eNorm = DoubleArray(9) { rIdx -> vecs9[rIdx * 9 + minCol] }
        // Un-normalize: E = T_g^T * E_norm * T_h
        val th = doubleArrayOf(
            thScale, 0.0, -thScale * thCx,
            0.0, thScale, -thScale * thCy,
            0.0, 0.0, 1.0
        )
        val tgT = doubleArrayOf(
            tgScale, 0.0, 0.0,
            0.0, tgScale, 0.0,
            -tgScale * tgCx, -tgScale * tgCy, 1.0
        )
        val eRaw = matMul3x3(tgT, matMul3x3(eNorm, th))

        // SVD of 3x3 E_raw = U * diag(s0, s1, s2) * V^T with det(U) = +1, det(V) = +1
        val (uMat, vMat) = svd3x3Proper(eRaw)

        val wRot = doubleArrayOf(
            0.0, -1.0, 0.0,
            1.0, 0.0, 0.0,
            0.0, 0.0, 1.0
        )
        val wRotT = doubleArrayOf(
            0.0, 1.0, 0.0,
            -1.0, 0.0, 0.0,
            0.0, 0.0, 1.0
        )
        val vT = transpose3x3(vMat)
        var r1 = matMul3x3(uMat, matMul3x3(wRot, vT))
        if (det3x3(r1) < 0.0) r1 = negate3x3(r1)
        var r2 = matMul3x3(uMat, matMul3x3(wRotT, vT))
        if (det3x3(r2) < 0.0) r2 = negate3x3(r2)

        val tPos = doubleArrayOf(uMat[2], uMat[5], uMat[8])
        val tLen = sqrt(tPos[0] * tPos[0] + tPos[1] * tPos[1] + tPos[2] * tPos[2]).coerceAtLeast(1e-12)
        tPos[0] /= tLen; tPos[1] /= tLen; tPos[2] /= tLen
        val tNeg = doubleArrayOf(-tPos[0], -tPos[1], -tPos[2])

        val candidates = listOf(
            r1 to tPos,
            r1 to tNeg,
            r2 to tPos,
            r2 to tNeg
        )

        val pHubNorm = doubleArrayOf(
            1.0, 0.0, 0.0, 0.0,
            0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0
        )
        val scratch = DltScratch()
        var bestPose: RelativeCameraPose? = null

        for ((rCand, tCand) in candidates) {
            val pGuestNorm = doubleArrayOf(
                rCand[0], rCand[1], rCand[2], tCand[0],
                rCand[3], rCand[4], rCand[5], tCand[1],
                rCand[6], rCand[7], rCand[8], tCand[2]
            )
            var frontCount = 0
            for (i in 0 until n) {
                val conf = triangulateTwoViewsDlt(
                    pHub = pHubNorm,
                    uHub = xh[i],
                    vHub = yh[i],
                    confHub = 1.0f,
                    pGuest = pGuestNorm,
                    uGuest = xg[i],
                    vGuest = yg[i],
                    confGuest = 1.0f,
                    minConfidence = 0.5f,
                    maxReprojRmsePx = 0.15, // normalized ray space (~120px / 800px)
                    scratch = scratch
                )
                if (conf > 0f) frontCount++
            }
            if (bestPose == null || frontCount > bestPose.inlierCount) {
                bestPose = RelativeCameraPose(rCand, tCand, frontCount)
            }
        }
        return bestPose
    }

    private fun isotropicTransform(xs: DoubleArray, ys: DoubleArray): Triple<Double, Double, Double> {
        val n = xs.size
        var cx = 0.0
        var cy = 0.0
        for (i in 0 until n) {
            cx += xs[i]
            cy += ys[i]
        }
        cx /= n
        cy /= n
        var meanDist = 0.0
        for (i in 0 until n) {
            meanDist += hypot(xs[i] - cx, ys[i] - cy)
        }
        meanDist /= n
        if (meanDist < 1e-9) return Triple(0.0, cx, cy)
        return Triple(sqrt(2.0) / meanDist, cx, cy)
    }

    internal fun svd3x3Proper(m: DoubleArray): Pair<DoubleArray, DoubleArray> {
        val mtm = DoubleArray(9)
        for (i in 0 until 3) {
            for (j in 0 until 3) {
                var s = 0.0
                for (k in 0 until 3) s += m[k * 3 + i] * m[k * 3 + j]
                mtm[i * 3 + j] = s
            }
        }
        val vRaw = DoubleArray(9)
        jacobiSymmetric(mtm, vRaw, 3, maxSweeps = 25)
        // Sort eigenvalues descending
        val order = intArrayOf(0, 1, 2).sortedByDescending { c -> mtm[c * 3 + c] }
        val v = DoubleArray(9)
        val sig = DoubleArray(3)
        for (newCol in 0 until 3) {
            val oldCol = order[newCol]
            sig[newCol] = sqrt(mtm[oldCol * 3 + oldCol].coerceAtLeast(0.0))
            for (r in 0 until 3) v[r * 3 + newCol] = vRaw[r * 3 + oldCol]
        }
        if (det3x3(v) < 0.0) {
            for (r in 0 until 3) v[r * 3 + 2] = -v[r * 3 + 2]
        }

        // Compute columns u0, u1 = (M * v_i) / sig_i, and u2 = u0 x u1 for guaranteed orthonormal det(U)=+1
        val u0 = mvCol(m, v, 0)
        normalize3(u0, doubleArrayOf(1.0, 0.0, 0.0))
        val u1 = mvCol(m, v, 1)
        // Gram-Schmidt orthogonalize u1 against u0
        val dot01 = u0[0] * u1[0] + u0[1] * u1[1] + u0[2] * u1[2]
        u1[0] -= dot01 * u0[0]; u1[1] -= dot01 * u0[1]; u1[2] -= dot01 * u0[2]
        val fallbackU1 = if (abs(u0[0]) < 0.8) {
            doubleArrayOf(1.0 - u0[0] * u0[0], -u0[0] * u0[1], -u0[0] * u0[2])
        } else {
            doubleArrayOf(-u0[1] * u0[0], 1.0 - u0[1] * u0[1], -u0[1] * u0[2])
        }
        normalize3(u1, fallbackU1)
        val u2 = doubleArrayOf(
            u0[1] * u1[2] - u0[2] * u1[1],
            u0[2] * u1[0] - u0[0] * u1[2],
            u0[0] * u1[1] - u0[1] * u1[0]
        )

        val u = doubleArrayOf(
            u0[0], u1[0], u2[0],
            u0[1], u1[1], u2[1],
            u0[2], u1[2], u2[2]
        )
        return u to v
    }

    private fun mvCol(m: DoubleArray, v: DoubleArray, col: Int): DoubleArray {
        val vx = v[0 * 3 + col]; val vy = v[1 * 3 + col]; val vz = v[2 * 3 + col]
        return doubleArrayOf(
            m[0] * vx + m[1] * vy + m[2] * vz,
            m[3] * vx + m[4] * vy + m[5] * vz,
            m[6] * vx + m[7] * vy + m[8] * vz
        )
    }

    private fun normalize3(vec: DoubleArray, fallback: DoubleArray) {
        val n = sqrt(vec[0] * vec[0] + vec[1] * vec[1] + vec[2] * vec[2])
        if (n > 1e-10) {
            vec[0] /= n; vec[1] /= n; vec[2] /= n
        } else {
            val fn = sqrt(fallback[0] * fallback[0] + fallback[1] * fallback[1] + fallback[2] * fallback[2]).coerceAtLeast(1e-12)
            vec[0] = fallback[0] / fn; vec[1] = fallback[1] / fn; vec[2] = fallback[2] / fn
        }
    }

    fun matMul3x3(a: DoubleArray, b: DoubleArray): DoubleArray {
        val out = DoubleArray(9)
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                out[r * 3 + c] = a[r * 3 + 0] * b[0 * 3 + c] +
                    a[r * 3 + 1] * b[1 * 3 + c] +
                    a[r * 3 + 2] * b[2 * 3 + c]
            }
        }
        return out
    }

    fun transpose3x3(m: DoubleArray): DoubleArray = doubleArrayOf(
        m[0], m[3], m[6],
        m[1], m[4], m[7],
        m[2], m[5], m[8]
    )

    private fun negate3x3(m: DoubleArray): DoubleArray = DoubleArray(9) { -m[it] }

    fun det3x3(m: DoubleArray): Double =
        m[0] * (m[4] * m[8] - m[5] * m[7]) -
            m[1] * (m[3] * m[8] - m[5] * m[6]) +
            m[2] * (m[3] * m[7] - m[4] * m[6])
}
