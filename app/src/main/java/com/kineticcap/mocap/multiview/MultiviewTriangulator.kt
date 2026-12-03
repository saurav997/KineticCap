package com.kineticcap.mocap.multiview

import com.kineticcap.mocap.biomechanics.ButterworthFilter
import com.kineticcap.mocap.biomechanics.GravityAligner
import com.kineticcap.mocap.biomechanics.JointAngleCalculator
import com.kineticcap.mocap.biomechanics.OpenCapMarkerAugmenter43
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.CalibrationProfile
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.LandmarkPoint
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.Reconstruction
import com.kineticcap.mocap.domain.model.Vec3
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class PinholeIntrinsics(
    val fx: Double,
    val fy: Double,
    val cx: Double,
    val cy: Double,
    val intrinsicsApproximate: Boolean
) {
    fun toProjectionMatrix(r: DoubleArray, t: DoubleArray): DoubleArray {
        // P = K * [R | t] (3x4 row-major)
        val p = DoubleArray(12)
        for (col in 0 until 3) {
            val r0 = r[0 * 3 + col]
            val r1 = r[1 * 3 + col]
            val r2 = r[2 * 3 + col]
            p[0 * 4 + col] = fx * r0 + cx * r2
            p[1 * 4 + col] = fy * r1 + cy * r2
            p[2 * 4 + col] = r2
        }
        p[0 * 4 + 3] = fx * t[0] + cx * t[2]
        p[1 * 4 + 3] = fy * t[1] + cy * t[2]
        p[2 * 4 + 3] = t[2]
        return p
    }
}

data class SyncLockResult(
    val lagFrames: Float,
    val winningScore: Float,
    val locked: Boolean
)

sealed class MultiviewSolveOutcome {
    data class Success(
        val session: CaptureSession,
        val lagFrames: Float,
        val syncScore: Float,
        val intrinsicsApproximate: Boolean,
        val advisoryMessage: String? = null
    ) : MultiviewSolveOutcome()

    data class Failure(val message: String) : MultiviewSolveOutcome()
}

/**
 * On-device two-phone DLT triangulation, temporal velocity-correlation sync,
 * Essential-matrix relative pose recovery, and OpenSim metric axis alignment (`docs/triangulation_spec.md`).
 */
object MultiviewTriangulator {

    const val ERR_OTHER_PHONE_LEFT = "The other phone left the recording."
    const val ERR_MODEL_MISMATCH = "These phones are using different pose models."
    const val ERR_PERSON_NOT_SEEN = "The person was not seen by both cameras."
    const val ERR_SYNC_FAILED = "Sync did not lock. Raise both arms once and record again."
    const val ERR_CAMERAS_MOVED = "The cameras moved. Calibrate again."
    const val MSG_HUB_HEIGHT_USED = "Height came from the hub phone."

    private val SYNC_LANDMARKS = intArrayOf(11, 12, 15, 16, 27, 28)
    private val POSE_LANDMARKS = intArrayOf(11, 12, 23, 24, 27, 28)

    /**
     * Computes pinhole camera matrix `K` per `docs/triangulation_spec.md` §6.1.
     */
    fun computeCameraIntrinsics(
        focalLengthMm: Float,
        sensorWidthMm: Float,
        sensorHeightMm: Float,
        frameWidth: Int,
        frameHeight: Int,
        cropWidth: Float = Float.NaN,
        cropHeight: Float = Float.NaN
    ): PinholeIntrinsics {
        val safeW = frameWidth.coerceAtLeast(1).toDouble()
        val safeH = frameHeight.coerceAtLeast(1).toDouble()
        val safeSw = sensorWidthMm.coerceAtLeast(0.5f).toDouble()
        val safeSh = sensorHeightMm.coerceAtLeast(0.5f).toDouble()
        val fMm = focalLengthMm.coerceAtLeast(0.5f).toDouble()

        val cropKnown = cropWidth.isFinite() && cropHeight.isFinite() && cropWidth > 0f && cropHeight > 0f
        val fx = if (cropKnown) {
            val cw = cropWidth.toDouble()
            if (cw <= 1.0) {
                // Normalized sensor crop fraction in (0, 1]: physical crop width = sensorWidthMm * cw
                (fMm / (safeSw * cw)) * safeW
            } else {
                // Pixel crop width: (fMm / safeSw) * cw * (safeW / cw)
                (fMm / safeSw) * cw * (safeW / cw)
            }
        } else {
            (fMm / safeSw) * safeW
        }

        val fy = if (cropKnown) {
            val ch = cropHeight.toDouble()
            if (ch <= 1.0) {
                (fMm / (safeSh * ch)) * safeH
            } else {
                (fMm / safeSh) * ch * (safeH / ch)
            }
        } else {
            (fMm / safeSh) * safeH
        }

        return PinholeIntrinsics(
            fx = fx,
            fy = fy,
            cx = safeW * 0.5,
            cy = safeH * 0.5,
            intrinsicsApproximate = !cropKnown
        )
    }

    /**
     * Estimates sub-frame lag on a single vertical series pair (used by unit tests & Python parity check).
     */
    fun estimateSingleSeriesLag(
        refVertical: FloatArray,
        guestVertical: FloatArray,
        fps: Float = 30f,
        maxLagFrames: Int = (2f * fps).roundToInt().coerceAtLeast(4)
    ): SyncLockResult {
        val zRef = filteredDiffZScore(refVertical, fps) ?: return SyncLockResult(0f, 0f, false)
        val zGuest = filteredDiffZScore(guestVertical, fps) ?: return SyncLockResult(0f, 0f, false)
        return searchSubframeLag(listOf(zRef to zGuest), maxLagFrames)
    }

    /**
     * Multi-keypoint body velocity synchronization across shoulders, wrists, and ankles (`docs/triangulation_spec.md` §6.2).
     */
    fun synchronizeStreams(
        hub: PoseStreamSoA,
        guest: PoseStreamSoA,
        hubFps: Float
    ): SyncLockResult {
        if (hub.frameCount < 6 || guest.frameCount < 6) {
            return SyncLockResult(0f, 0f, false)
        }
        val pairs = ArrayList<Pair<FloatArray, FloatArray>>(SYNC_LANDMARKS.size)
        val hStride = hub.landmarkCount
        val gStride = guest.landmarkCount

        for (lmIdx in SYNC_LANDMARKS) {
            if (lmIdx >= hStride || lmIdx >= gStride) continue
            var hConfSum = 0.0
            var gConfSum = 0.0
            val hVert = FloatArray(hub.frameCount)
            val gVert = FloatArray(guest.frameCount)

            for (f in 0 until hub.frameCount) {
                val p = f * hStride + lmIdx
                hConfSum += hub.confidence[p]
                hVert[f] = if (hub.normY[p].isFinite()) hub.normY[p] * hub.frameHeight else 0f
            }
            for (f in 0 until guest.frameCount) {
                val p = f * gStride + lmIdx
                gConfSum += guest.confidence[p]
                gVert[f] = if (guest.normY[p].isFinite()) guest.normY[p] * guest.frameHeight else 0f
            }

            val hMeanConf = (hConfSum / hub.frameCount).toFloat()
            val gMeanConf = (gConfSum / guest.frameCount).toFloat()
            if (hMeanConf < 0.40f || gMeanConf < 0.40f) continue

            val zH = filteredDiffZScore(hVert, hubFps) ?: continue
            val zG = filteredDiffZScore(gVert, hubFps) ?: continue
            pairs += (zH to zG)
        }

        if (pairs.isEmpty()) return SyncLockResult(0f, 0f, false)
        val maxLag = (2f * hubFps).roundToInt().coerceAtLeast(4)
        return searchSubframeLag(pairs, maxLag)
    }

    private fun filteredDiffZScore(series: FloatArray, fps: Float): FloatArray? {
        if (series.size < 6) return null
        val lp = ButterworthFilter.filtfilt1D(series, sampleRateHz = fps, cutoffHz = 6.0f)
        val m = lp.size - 1
        val dv = FloatArray(m)
        var sum = 0.0
        for (i in 0 until m) {
            val d = lp[i + 1] - lp[i]
            dv[i] = d
            sum += d
        }
        val mean = sum / m
        var varSum = 0.0
        for (i in 0 until m) {
            val c = dv[i] - mean
            varSum += c * c
        }
        val std = sqrt(varSum / m)
        if (std < 1e-7) return null
        val invStd = (1.0 / (std + 1e-8)).toFloat()
        val meanF = mean.toFloat()
        for (i in 0 until m) {
            dv[i] = (dv[i] - meanF) * invStd
        }
        return dv
    }

    private fun searchSubframeLag(
        seriesPairs: List<Pair<FloatArray, FloatArray>>,
        maxLagFrames: Int
    ): SyncLockResult {
        val refLen = seriesPairs.first().first.size
        val tgtLen = seriesPairs.first().second.size
        val maxPos = minOf(maxLagFrames, tgtLen - 4)
        val maxNeg = minOf(maxLagFrames, refLen - 4)
        if (-maxNeg > maxPos) return SyncLockResult(0f, 0f, false)

        val span = maxPos + maxNeg + 1
        val scores = DoubleArray(span) { Double.NaN }
        var bestK = 0
        var bestScore = Double.NEGATIVE_INFINITY

        for (lag in -maxNeg..maxPos) {
            var sumCorr = 0.0
            var validSeries = 0
            for ((vRef, vTgt) in seriesPairs) {
                val overlap: Int
                val refStart: Int
                val tgtStart: Int
                if (lag >= 0) {
                    overlap = minOf(vRef.size, vTgt.size - lag)
                    refStart = 0
                    tgtStart = lag
                } else {
                    val k = -lag
                    overlap = minOf(vRef.size - k, vTgt.size)
                    refStart = k
                    tgtStart = 0
                }
                if (overlap < 4) continue
                var dot = 0.0
                for (i in 0 until overlap) {
                    dot += vRef[refStart + i].toDouble() * vTgt[tgtStart + i].toDouble()
                }
                sumCorr += dot / overlap
                validSeries++
            }
            if (validSeries > 0) {
                val meanCorr = sumCorr / validSeries
                scores[lag + maxNeg] = meanCorr
                if (meanCorr > bestScore) {
                    bestScore = meanCorr
                    bestK = lag
                }
            }
        }

        if (!bestScore.isFinite()) return SyncLockResult(0f, 0f, false)

        var refined = bestK.toDouble()
        val idx = bestK + maxNeg
        if (idx > 0 && idx < span - 1) {
            val sm1 = scores[idx - 1]
            val s0 = scores[idx]
            val sp1 = scores[idx + 1]
            if (sm1.isFinite() && s0.isFinite() && sp1.isFinite()) {
                val denom = sm1 - 2.0 * s0 + sp1
                if (denom < -1e-9) {
                    val delta = 0.5 * (sm1 - sp1) / denom
                    if (delta in -1.0..1.0) {
                        refined = bestK + delta
                    }
                }
            }
        }

        val scoreF = bestScore.toFloat()
        return SyncLockResult(
            lagFrames = refined.toFloat(),
            winningScore = scoreF,
            locked = scoreF >= 0.40f
        )
    }

    /**
     * Full end-to-end two-phone DLT session solver (`docs/triangulation_spec.md` §§6–7).
     */
    fun solveTwoPhoneTrial(
        trialId: String,
        title: String,
        activityTag: String,
        hub: PoseStreamSoA,
        guest: PoseStreamSoA,
        hubCalibration: CalibrationProfile,
        hubStopGravity: Vec3 = hub.gravityVec(),
        guestStopGravity: Vec3? = null,
        knownRelativePose: MultiviewLinearAlgebra.RelativeCameraPose? = null,
        knownLagFrames: Float? = null
    ): MultiviewSolveOutcome {
        // 1. Model parity guard (§5)
        if (!hub.modelName.equals(guest.modelName, ignoreCase = false)) {
            return MultiviewSolveOutcome.Failure(ERR_MODEL_MISMATCH)
        }
        if (hub.frameCount < 4 || guest.frameCount < 4) {
            return MultiviewSolveOutcome.Failure(ERR_PERSON_NOT_SEEN)
        }

        // 2. Rig 5-degree IMU movement guard (§6.3)
        val hubStartG = hub.gravityVec()
        val guestStartG = guest.gravityVec()
        if (!hubStartG.isFiniteVector() || !hubStopGravity.isFiniteVector() || !guestStartG.isFiniteVector()) {
            return MultiviewSolveOutcome.Failure(ERR_CAMERAS_MOVED)
        }
        if (Vec3.angleDegrees(hubStartG, hubStopGravity) > 5.0f) {
            return MultiviewSolveOutcome.Failure(ERR_CAMERAS_MOVED)
        }
        if (guestStopGravity != null) {
            if (!guestStopGravity.isFiniteVector() || Vec3.angleDegrees(guestStartG, guestStopGravity) > 5.0f) {
                return MultiviewSolveOutcome.Failure(ERR_CAMERAS_MOVED)
            }
        }

        // 3. Estimate FPS from hub timestamps
        val durationNs = (hub.timeNs.last() - hub.timeNs.first()).coerceAtLeast(1_000_000L)
        val hubFps = if (hub.frameCount > 1) {
            ((hub.frameCount - 1) * 1_000_000_000.0 / durationNs.toDouble()).toFloat().coerceIn(5f, 120f)
        } else 30f

        // 4. Temporal velocity sync & linear resampling onto hub timestamps (§6.2)
        val syncResult = if (knownLagFrames != null) {
            SyncLockResult(knownLagFrames, 1.0f, true)
        } else {
            synchronizeStreams(hub, guest, hubFps)
        }
        if (!syncResult.locked) {
            return MultiviewSolveOutcome.Failure(ERR_SYNC_FAILED)
        }

        val total = hub.frameCount * hub.landmarkCount
        val resampledGx = FloatArray(total)
        val resampledGy = FloatArray(total)
        val resampledGc = FloatArray(total)
        resampleGuestStream(guest, hub.frameCount, syncResult.lagFrames, resampledGx, resampledGy, resampledGc)

        // 5. Camera intrinsics K_hub, K_guest (§6.1)
        val kHub = computeCameraIntrinsics(
            hub.focalLengthMm, hub.sensorWidthMm, hub.sensorHeightMm,
            hub.frameWidth, hub.frameHeight, hub.cropWidth, hub.cropHeight
        )
        val kGuest = computeCameraIntrinsics(
            guest.focalLengthMm, guest.sensorWidthMm, guest.sensorHeightMm,
            guest.frameWidth, guest.frameHeight, guest.cropWidth, guest.cropHeight
        )

        // 6. Relative pose estimation via Essential Matrix (§6.3)
        val relPose = knownRelativePose ?: estimateCameraPlacement(
            hub = hub,
            guestWidth = guest.frameWidth,
            guestHeight = guest.frameHeight,
            resampledGx = resampledGx,
            resampledGy = resampledGy,
            resampledGc = resampledGc,
            kHub = kHub,
            kGuest = kGuest
        ) ?: return MultiviewSolveOutcome.Failure(ERR_PERSON_NOT_SEEN)

        if (relPose.inlierCount < 12) {
            return MultiviewSolveOutcome.Failure(ERR_PERSON_NOT_SEEN)
        }

        val rIdentity = doubleArrayOf(
            1.0, 0.0, 0.0,
            0.0, 1.0, 0.0,
            0.0, 0.0, 1.0
        )
        val tZero = doubleArrayOf(0.0, 0.0, 0.0)
        val pHub = kHub.toProjectionMatrix(rIdentity, tZero)
        val pGuest = kGuest.toProjectionMatrix(relPose.r, relPose.t)

        // 7. Per-frame, per-landmark zero-alloc DLT triangulation (§6.4)
        val rawX = FloatArray(total) { Float.NaN }
        val rawY = FloatArray(total) { Float.NaN }
        val rawZ = FloatArray(total) { Float.NaN }
        val outConf = FloatArray(total) { 0f }

        val prevX = FloatArray(hub.landmarkCount) { Float.NaN }
        val prevY = FloatArray(hub.landmarkCount) { Float.NaN }
        val prevZ = FloatArray(hub.landmarkCount) { Float.NaN }
        val prevConf = FloatArray(hub.landmarkCount) { 0f }
        val missStreak = IntArray(hub.landmarkCount) { 99 }

        val scratch = MultiviewLinearAlgebra.DltScratch()
        val hubW = hub.frameWidth.toDouble()
        val hubH = hub.frameHeight.toDouble()
        val guestW = guest.frameWidth.toDouble()
        val guestH = guest.frameHeight.toDouble()

        for (f in 0 until hub.frameCount) {
            val base = f * hub.landmarkCount
            for (i in 0 until hub.landmarkCount) {
                val p = base + i
                val ch = hub.confidence[p]
                val cg = resampledGc[p]
                val uh = hub.normX[p].toDouble() * hubW
                val vh = hub.normY[p].toDouble() * hubH
                val ug = resampledGx[p].toDouble() * guestW
                val vg = resampledGy[p].toDouble() * guestH

                val solvedConf = MultiviewLinearAlgebra.triangulateTwoViewsDlt(
                    pHub = pHub,
                    uHub = uh,
                    vHub = vh,
                    confHub = ch,
                    pGuest = pGuest,
                    uGuest = ug,
                    vGuest = vg,
                    confGuest = cg,
                    minConfidence = 0.20f,
                    maxReprojRmsePx = 12.0,
                    scratch = scratch
                )

                if (solvedConf > 0f) {
                    val x = scratch.outXyz[0].toFloat()
                    val y = scratch.outXyz[1].toFloat()
                    val z = scratch.outXyz[2].toFloat()
                    rawX[p] = x; rawY[p] = y; rawZ[p] = z
                    outConf[p] = solvedConf
                    prevX[i] = x; prevY[i] = y; prevZ[i] = z
                    prevConf[i] = solvedConf
                    missStreak[i] = 0
                } else {
                    val nextMiss = missStreak[i] + 1
                    missStreak[i] = nextMiss
                    if (nextMiss <= 2 && prevX[i].isFinite()) {
                        rawX[p] = prevX[i]
                        rawY[p] = prevY[i]
                        rawZ[p] = prevZ[i]
                        outConf[p] = prevConf[i] * 0.5f
                    } else {
                        // Spec §4 & Test 4: rejected point stays non-finite with confidence 0, NEVER (0,0,0)
                        rawX[p] = Float.NaN
                        rawY[p] = Float.NaN
                        rawZ[p] = Float.NaN
                        outConf[p] = 0f
                    }
                }
            }
        }

        // 8. Metric scale, gravity leveling, floor origin Y=0, and OpenSim yaw (§6.4)
        val refFrame = findScaleReferenceFrame(hub.frameCount, hub.landmarkCount, rawX, rawY, rawZ, outConf)
            ?: return MultiviewSolveOutcome.Failure(ERR_PERSON_NOT_SEEN)

        val upInHubCam = if (hubStartG.norm() > 0.5f) {
            Vec3(-hubStartG.x, -hubStartG.y, -hubStartG.z).normalized(Vec3.UP)
        } else {
            Vec3.UP
        }

        // Convert pinhole (+X right, +Y down, +Z forward) -> Hub OpenSim camera (+X toward hub, +Y up, +Z right)
        // then rotate by hub gravity so +Y is world vertical upward.
        fun toLeveledHubVec(px: Float, py: Float, pz: Float): Vec3 {
            val camVec = Vec3(-pz, -py, -px)
            return GravityAligner.rotateToGravityUp(camVec, upInHubCam)
        }

        val refBase = refFrame * hub.landmarkCount
        var minRefY = Float.POSITIVE_INFINITY
        var maxRefY = Float.NEGATIVE_INFINITY
        for (i in 0 until hub.landmarkCount) {
            val p = refBase + i
            if (outConf[p] >= 0.20f && rawX[p].isFinite()) {
                val lv = toLeveledHubVec(rawX[p], rawY[p], rawZ[p])
                if (lv.y < minRefY) minRefY = lv.y
                if (lv.y > maxRefY) maxRefY = lv.y
            }
        }
        val rawHeightSpan = maxRefY - minRefY
        if (!rawHeightSpan.isFinite() || rawHeightSpan < 1e-4f) {
            return MultiviewSolveOutcome.Failure(ERR_PERSON_NOT_SEEN)
        }

        val targetHeightM = hub.subjectHeightM.coerceIn(1.0f, 2.4f)
        val heightScale = targetHeightM / rawHeightSpan

        val lHipLv = toLeveledHubVec(rawX[refBase + 23], rawY[refBase + 23], rawZ[refBase + 23]) * heightScale
        val rHipLv = toLeveledHubVec(rawX[refBase + 24], rawY[refBase + 24], rawZ[refBase + 24]) * heightScale
        val lAnkLv = toLeveledHubVec(rawX[refBase + 27], rawY[refBase + 27], rawZ[refBase + 27]) * heightScale
        val rAnkLv = toLeveledHubVec(rawX[refBase + 28], rawY[refBase + 28], rawZ[refBase + 28]) * heightScale

        val lowerAnkleY = minOf(lAnkLv.y, rAnkLv.y)
        val personMidHip = Vec3.midpoint(lHipLv, rHipLv)
        // Hub camera sits at (0,0,0); horizontal vector from person toward hub is (-personMidHip.x, 0, -personMidHip.z)
        val xAxis = Vec3(-personMidHip.x, 0f, -personMidHip.z).normalized(Vec3.ANTERIOR)
        val yAxis = Vec3.UP
        val zAxis = xAxis.cross(yAxis).normalized(Vec3.RIGHT)

        val t0Ns = hub.timeNs.first()
        val solvedFrames = ArrayList<PoseFrame>(hub.frameCount)

        for (f in 0 until hub.frameCount) {
            val base = f * hub.landmarkCount
            var confSum = 0f
            var confCnt = 0

            val landmarks = BodyLandmarkIndex.ALL.map { idx ->
                val p = base + idx.id
                val c = outConf[p]
                if (c > 0f && rawX[p].isFinite() && rawY[p].isFinite() && rawZ[p].isFinite()) {
                    val lv = toLeveledHubVec(rawX[p], rawY[p], rawZ[p]) * heightScale
                    val dx = lv.x - personMidHip.x
                    val dz = lv.z - personMidHip.z
                    val wx = dx * xAxis.x + dz * xAxis.z
                    val wy = lv.y - lowerAnkleY
                    val wz = dx * zAxis.x + dz * zAxis.z
                    confSum += c
                    confCnt++
                    LandmarkPoint(
                        index = idx.id,
                        name = idx.label,
                        normX = hub.normX[p],
                        normY = hub.normY[p],
                        normZ = -wx,
                        worldX = wx,
                        worldY = wy,
                        worldZ = wz,
                        confidence = c
                    )
                } else {
                    LandmarkPoint(
                        index = idx.id,
                        name = idx.label,
                        normX = hub.normX[p],
                        normY = hub.normY[p],
                        normZ = Float.NaN,
                        worldX = Float.NaN,
                        worldY = Float.NaN,
                        worldZ = Float.NaN,
                        confidence = 0f
                    )
                }
            }

            val safeForKinematics = sanitizeNonFiniteForKinematics(landmarks)
            val angles = JointAngleCalculator.calculate(safeForKinematics, hubCalibration)
            val markers = OpenCapMarkerAugmenter43.augment(safeForKinematics, hubCalibration)
            val tsMs = ((hub.timeNs[f] - t0Ns) / 1_000_000L).coerceAtLeast(0L)

            solvedFrames += PoseFrame(
                frameIndex = f + 1,
                timestampMs = tsMs,
                landmarks = landmarks,
                openCapMarkers43 = markers,
                jointAngles = angles,
                meanConfidence = if (confCnt > 0) confSum / confCnt else 0f,
                inferenceLatencyMs = 0f
            )
        }

        val heightDisagreed = abs(hub.subjectHeightM - guest.subjectHeightM) > 0.02f
        val durationMs = ((hub.timeNs.last() - hub.timeNs.first()) / 1_000_000L).coerceAtLeast(100L)

        val session = CaptureSession(
            id = trialId,
            title = title,
            activityTag = activityTag,
            createdAtEpochMs = System.currentTimeMillis(),
            durationMs = durationMs,
            fps = hubFps,
            frameCount = solvedFrames.size,
            modelName = "Two-phone DLT",
            calibration = hubCalibration,
            summaryMetrics = JointAngleCalculator.summarizeSession(solvedFrames, hubFps),
            frames = solvedFrames,
            frameWidth = hub.frameWidth,
            frameHeight = hub.frameHeight,
            reconstruction = Reconstruction.TwoPhoneDlt,
            trialId = trialId
        )

        return MultiviewSolveOutcome.Success(
            session = session,
            lagFrames = syncResult.lagFrames,
            syncScore = syncResult.winningScore,
            intrinsicsApproximate = kHub.intrinsicsApproximate || kGuest.intrinsicsApproximate,
            advisoryMessage = if (heightDisagreed) MSG_HUB_HEIGHT_USED else null
        )
    }

    private fun resampleGuestStream(
        guest: PoseStreamSoA,
        hubFrames: Int,
        lagFrames: Float,
        outX: FloatArray,
        outY: FloatArray,
        outC: FloatArray
    ) {
        val gStride = guest.landmarkCount
        val gMax = guest.frameCount - 1
        for (f in 0 until hubFrames) {
            val gPos = f.toDouble() + lagFrames.toDouble()
            val base = f * gStride
            if (gPos < 0.0 || gPos > gMax.toDouble()) {
                for (i in 0 until gStride) {
                    outX[base + i] = Float.NaN
                    outY[base + i] = Float.NaN
                    outC[base + i] = 0f
                }
                continue
            }
            val i0 = floor(gPos).toInt().coerceIn(0, gMax)
            val i1 = (i0 + 1).coerceAtMost(gMax)
            val alpha = (gPos - i0).toFloat().coerceIn(0f, 1f)
            val invA = 1f - alpha
            val b0 = i0 * gStride
            val b1 = i1 * gStride
            for (i in 0 until gStride) {
                val c0 = guest.confidence[b0 + i]
                val c1 = guest.confidence[b1 + i]
                val x0 = guest.normX[b0 + i]
                val x1 = guest.normX[b1 + i]
                val y0 = guest.normY[b0 + i]
                val y1 = guest.normY[b1 + i]
                if (x0.isFinite() && x1.isFinite() && y0.isFinite() && y1.isFinite()) {
                    outX[base + i] = x0 * invA + x1 * alpha
                    outY[base + i] = y0 * invA + y1 * alpha
                    outC[base + i] = c0 * invA + c1 * alpha
                } else if (x0.isFinite() && y0.isFinite() && alpha < 0.5f) {
                    outX[base + i] = x0
                    outY[base + i] = y0
                    outC[base + i] = c0
                } else if (x1.isFinite() && y1.isFinite() && alpha >= 0.5f) {
                    outX[base + i] = x1
                    outY[base + i] = y1
                    outC[base + i] = c1
                } else {
                    outX[base + i] = Float.NaN
                    outY[base + i] = Float.NaN
                    outC[base + i] = 0f
                }
            }
        }
    }

    private fun estimateCameraPlacement(
        hub: PoseStreamSoA,
        guestWidth: Int,
        guestHeight: Int,
        resampledGx: FloatArray,
        resampledGy: FloatArray,
        resampledGc: FloatArray,
        kHub: PinholeIntrinsics,
        kGuest: PinholeIntrinsics
    ): MultiviewLinearAlgebra.RelativeCameraPose? {
        val xhList = ArrayList<Double>(hub.frameCount * 6)
        val yhList = ArrayList<Double>(hub.frameCount * 6)
        val xgList = ArrayList<Double>(hub.frameCount * 6)
        val ygList = ArrayList<Double>(hub.frameCount * 6)

        val stride = hub.landmarkCount
        for (f in 0 until hub.frameCount) {
            val base = f * stride
            var allSixVisible = true
            for (lmIdx in POSE_LANDMARKS) {
                val p = base + lmIdx
                if (hub.confidence[p] < 0.50f || resampledGc[p] < 0.50f ||
                    !hub.normX[p].isFinite() || !resampledGx[p].isFinite()
                ) {
                    allSixVisible = false
                    break
                }
            }
            if (!allSixVisible) continue

            // Include all confident body keypoints on qualifying frames for rich 3D depth diversity
            for (lmIdx in 0 until stride) {
                val p = base + lmIdx
                if (hub.confidence[p] >= 0.50f && resampledGc[p] >= 0.50f &&
                    hub.normX[p].isFinite() && resampledGx[p].isFinite()
                ) {
                    val uh = hub.normX[p].toDouble() * hub.frameWidth
                    val vh = hub.normY[p].toDouble() * hub.frameHeight
                    val ug = resampledGx[p].toDouble() * guestWidth
                    val vg = resampledGy[p].toDouble() * guestHeight
                    xhList += (uh - kHub.cx) / kHub.fx
                    yhList += (vh - kHub.cy) / kHub.fy
                    xgList += (ug - kGuest.cx) / kGuest.fx
                    ygList += (vg - kGuest.cy) / kGuest.fy
                }
            }
        }

        if (xhList.size < 12) return null
        return MultiviewLinearAlgebra.estimateRelativePoseEssential(
            xh = xhList.toDoubleArray(),
            yh = yhList.toDoubleArray(),
            xg = xgList.toDoubleArray(),
            yg = ygList.toDoubleArray()
        )
    }

    private fun findScaleReferenceFrame(
        frameCount: Int,
        stride: Int,
        rx: FloatArray,
        ry: FloatArray,
        rz: FloatArray,
        conf: FloatArray
    ): Int? {
        val req = intArrayOf(0, 23, 24, 27, 28) // nose, both hips, both ankles
        for (f in 0 until frameCount) {
            val base = f * stride
            val ok = req.all { idx ->
                val p = base + idx
                conf[p] >= 0.20f && rx[p].isFinite() && ry[p].isFinite() && rz[p].isFinite()
            }
            if (ok) return f
        }
        return null
    }

    private fun sanitizeNonFiniteForKinematics(landmarks: List<LandmarkPoint>): List<LandmarkPoint> {
        val finiteHips = landmarks.filter { (it.index == 23 || it.index == 24) && it.worldX.isFinite() }
        val fallback = if (finiteHips.isNotEmpty()) {
            Vec3(
                finiteHips.map { it.worldX }.average().toFloat(),
                finiteHips.map { it.worldY }.average().toFloat(),
                finiteHips.map { it.worldZ }.average().toFloat()
            )
        } else {
            Vec3(0f, 0.90f, 0f)
        }
        return landmarks.map { lm ->
            if (lm.worldX.isFinite() && lm.worldY.isFinite() && lm.worldZ.isFinite()) {
                lm
            } else {
                lm.copy(worldX = fallback.x, worldY = fallback.y, worldZ = fallback.z, normZ = -fallback.x)
            }
        }
    }
}
