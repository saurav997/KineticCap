package com.kineticcap.mocap.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.kineticcap.mocap.camera.ViewportCoordinateMapper
import com.kineticcap.mocap.domain.model.BodyLandmarkIndex
import com.kineticcap.mocap.domain.model.BodySide
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.domain.model.SkeletonTopology
import com.kineticcap.mocap.ui.theme.KineticPalette
import com.kineticcap.mocap.ui.theme.KineticTheme
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Signature visual component: Live Anatomical Goniometer Overlay.
 * Renders confidence-weighted bilateral skeletal segments (Teal Right, Amber Left, Chalk Axial),
 * axial lumbar-cervical spine & cranial reference, translucent joint-angle sector arcs with
 * direct degree callouts, and a Center-of-Mass plumb crosshair.
 */
/** What the overlay draws: one pose frame and the camera image it was measured on. */
data class PoseViewport(
    val frame: PoseFrame? = null,
    val frameWidth: Int = 480,
    val frameHeight: Int = 640,
    val mirrored: Boolean = false
)

/**
 * The skeleton overlay. [viewport] is read inside the draw phase, so a new camera frame redraws
 * only this canvas and recomposes nothing.
 */
@Composable
fun PoseGoniometerCanvas(
    viewport: () -> PoseViewport,
    showGoniometerArcs: Boolean,
    show43Markers: Boolean,
    showBackdropGrid: Boolean,
    modifier: Modifier = Modifier
) {
    val themeColors = KineticTheme.colors
    // Over live video we keep bright chalk axial bones for camera legibility; on clean studio wells we adapt to Light/Dark theme.
    val axialColor = if (showBackdropGrid) themeColors.inkPrimary else KineticPalette.CalibrationChalk
    val badgeBgColor = if (showBackdropGrid) themeColors.surfacePanel else KineticPalette.ObsidianSlate
    val gridLineColor = if (showBackdropGrid) themeColors.hairline.copy(alpha = 0.65f) else KineticPalette.PanelHairline.copy(alpha = 0.42f)

    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
    }

    val plumbDash = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f) }

    Canvas(modifier = modifier) {
        val cw = size.width
        val ch = size.height
        if (cw <= 2f || ch <= 2f) return@Canvas

        if (showBackdropGrid) {
            drawOpticalReferenceGrid(cw, ch, gridLineColor)
        }

        val current = viewport()
        val sourceWidth = current.frameWidth
        val sourceHeight = current.frameHeight
        val mirrorHorizontally = current.mirrored
        val frame = current.frame ?: return@Canvas
        val landmarks = frame.landmarks
        if (landmarks.size < 33) return@Canvas

        val mapped = Array(landmarks.size) { idx ->
            val lm = landmarks[idx]
            ViewportCoordinateMapper.mapNormalizedToCanvas(
                normX = lm.normX,
                normY = lm.normY,
                frameWidth = sourceWidth.coerceAtLeast(1),
                frameHeight = sourceHeight.coerceAtLeast(1),
                canvasWidth = cw,
                canvasHeight = ch,
                mirrorHorizontally = mirrorHorizontally
            )
        }

        // 1. Center-of-Mass vertical gravity plumb line & ground crosshair
        val lHipPx = mapped[BodyLandmarkIndex.LEFT_HIP.id]
        val rHipPx = mapped[BodyLandmarkIndex.RIGHT_HIP.id]
        val lShPx = mapped[BodyLandmarkIndex.LEFT_SHOULDER.id]
        val rShPx = mapped[BodyLandmarkIndex.RIGHT_SHOULDER.id]
        val lAnkPx = mapped[BodyLandmarkIndex.LEFT_ANKLE.id]
        val rAnkPx = mapped[BodyLandmarkIndex.RIGHT_ANKLE.id]
        val nosePx = mapped[BodyLandmarkIndex.NOSE.id]
        val lEarPx = mapped[BodyLandmarkIndex.LEFT_EAR.id]
        val rEarPx = mapped[BodyLandmarkIndex.RIGHT_EAR.id]

        val midHipX = (lHipPx.xPx + rHipPx.xPx) * 0.5f
        val midHipY = (lHipPx.yPx + rHipPx.yPx) * 0.5f
        val midShX = (lShPx.xPx + rShPx.xPx) * 0.5f
        val midShY = (lShPx.yPx + rShPx.yPx) * 0.5f
        val headCenterX = (lEarPx.xPx + rEarPx.xPx) * 0.5f
        val headCenterY = (lEarPx.yPx + rEarPx.yPx) * 0.5f
        val floorY = maxOf(lAnkPx.yPx, rAnkPx.yPx) + 12.dp.toPx()

        drawLine(
            color = axialColor.copy(alpha = 0.25f),
            start = Offset(midHipX, midHipY),
            end = Offset(midHipX, floorY.coerceAtMost(ch - 6f)),
            strokeWidth = 1.2.dp.toPx(),
            pathEffect = plumbDash
        )
        val crossR = 6.dp.toPx()
        val clampFloorY = floorY.coerceAtMost(ch - 8f)
        drawLine(
            color = themeColors.trackingLocked.copy(alpha = 0.80f),
            start = Offset(midHipX - crossR, clampFloorY),
            end = Offset(midHipX + crossR, clampFloorY),
            strokeWidth = 1.8.dp.toPx()
        )

        // 1b. Axial Spine & Cervical-Cranial Reference Axis (pelvis -> C7/mid-shoulder -> cranium -> nose)
        val torsoConf = min(
            landmarks[BodyLandmarkIndex.LEFT_SHOULDER.id].confidence,
            landmarks[BodyLandmarkIndex.LEFT_HIP.id].confidence
        )
        if (torsoConf >= 0.2f) {
            drawLine(
                color = axialColor.copy(alpha = 0.42f),
                start = Offset(midHipX, midHipY),
                end = Offset(midShX, midShY),
                strokeWidth = 2.0.dp.toPx(),
                cap = StrokeCap.Round
            )
            if (landmarks[BodyLandmarkIndex.NOSE.id].confidence >= 0.2f) {
                drawLine(
                    color = axialColor.copy(alpha = 0.55f),
                    start = Offset(midShX, midShY),
                    end = Offset(headCenterX, headCenterY),
                    strokeWidth = 2.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = axialColor.copy(alpha = 0.45f),
                    start = Offset(headCenterX, headCenterY),
                    end = Offset(nosePx.xPx, nosePx.yPx),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round
                )
                val craniumR = (kotlin.math.abs(midShY - headCenterY) * 0.42f)
                    .coerceIn(7.dp.toPx(), 20.dp.toPx())
                drawCircle(
                    color = axialColor.copy(alpha = 0.28f),
                    radius = craniumR,
                    center = Offset(headCenterX, headCenterY),
                    style = Stroke(width = 1.4.dp.toPx())
                )
            }
        }

        // 2. Translucent Joint Goniometer Sector Arcs (Knee, Hip, Elbow)
        if (showGoniometerArcs) {
            val arcRadius = (min(cw, ch) * 0.042f).coerceIn(14.dp.toPx(), 28.dp.toPx())
            // Right Knee, Hip, Elbow (Teal)
            drawJointSectorArc(
                vertex = mapped[BodyLandmarkIndex.RIGHT_KNEE.id],
                rayA = mapped[BodyLandmarkIndex.RIGHT_HIP.id],
                rayB = mapped[BodyLandmarkIndex.RIGHT_ANKLE.id],
                radius = arcRadius,
                color = KineticPalette.SagittalTeal
            )
            drawJointSectorArc(
                vertex = mapped[BodyLandmarkIndex.RIGHT_HIP.id],
                rayA = mapped[BodyLandmarkIndex.RIGHT_SHOULDER.id],
                rayB = mapped[BodyLandmarkIndex.RIGHT_KNEE.id],
                radius = arcRadius * 0.9f,
                color = KineticPalette.SagittalTeal
            )
            drawJointSectorArc(
                vertex = mapped[BodyLandmarkIndex.RIGHT_ELBOW.id],
                rayA = mapped[BodyLandmarkIndex.RIGHT_SHOULDER.id],
                rayB = mapped[BodyLandmarkIndex.RIGHT_WRIST.id],
                radius = arcRadius * 0.8f,
                color = KineticPalette.SagittalTeal
            )

            // Left Knee, Hip, Elbow (Amber)
            drawJointSectorArc(
                vertex = mapped[BodyLandmarkIndex.LEFT_KNEE.id],
                rayA = mapped[BodyLandmarkIndex.LEFT_HIP.id],
                rayB = mapped[BodyLandmarkIndex.LEFT_ANKLE.id],
                radius = arcRadius,
                color = KineticPalette.ContralateralAmber
            )
            drawJointSectorArc(
                vertex = mapped[BodyLandmarkIndex.LEFT_HIP.id],
                rayA = mapped[BodyLandmarkIndex.LEFT_SHOULDER.id],
                rayB = mapped[BodyLandmarkIndex.LEFT_KNEE.id],
                radius = arcRadius * 0.9f,
                color = KineticPalette.ContralateralAmber
            )
            drawJointSectorArc(
                vertex = mapped[BodyLandmarkIndex.LEFT_ELBOW.id],
                rayA = mapped[BodyLandmarkIndex.LEFT_SHOULDER.id],
                rayB = mapped[BodyLandmarkIndex.LEFT_WRIST.id],
                radius = arcRadius * 0.8f,
                color = KineticPalette.ContralateralAmber
            )
        }

        // 3. Anatomical Bone Connections
        val baseStroke = 3.2.dp.toPx()
        for (bone in SkeletonTopology.BONES) {
            val lmA = landmarks[bone.start.id]
            val lmB = landmarks[bone.end.id]
            val conf = min(lmA.confidence, lmB.confidence)
            if (conf < 0.15f) continue

            val pA = mapped[bone.start.id]
            val pB = mapped[bone.end.id]
            if (!pA.xPx.isFinite() || !pA.yPx.isFinite() || !pB.xPx.isFinite() || !pB.yPx.isFinite()) continue
            val color = when (bone.side) {
                BodySide.RIGHT -> themeColors.sagittalTeal
                BodySide.LEFT -> themeColors.contralateralAmber
                BodySide.AXIAL -> axialColor
            }.copy(alpha = (0.35f + 0.65f * conf).coerceIn(0.3f, 1.0f))

            drawLine(
                color = color,
                start = Offset(pA.xPx, pA.yPx),
                end = Offset(pB.xPx, pB.yPx),
                strokeWidth = baseStroke * (0.75f + 0.35f * conf),
                cap = StrokeCap.Round
            )
        }

        // 4. Primary Anatomical Joint Nodes
        val majorJointIds = intArrayOf(0, 11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32)
        val nodeOuterR = 4.6.dp.toPx()
        val nodeInnerR = 2.4.dp.toPx()
        for (id in majorJointIds) {
            val lm = landmarks[id]
            if (lm.confidence < 0.2f) continue
            val pt = mapped[id]
            if (!pt.xPx.isFinite() || !pt.yPx.isFinite()) continue
            val enumIdx = BodyLandmarkIndex.fromId(id)
            val ringColor = when (enumIdx.side) {
                BodySide.RIGHT -> themeColors.sagittalTeal
                BodySide.LEFT -> themeColors.contralateralAmber
                BodySide.AXIAL -> axialColor
            }
            drawCircle(
                color = badgeBgColor.copy(alpha = 0.85f),
                radius = nodeOuterR,
                center = Offset(pt.xPx, pt.yPx)
            )
            drawCircle(
                color = ringColor,
                radius = nodeOuterR,
                center = Offset(pt.xPx, pt.yPx),
                style = Stroke(width = 1.8.dp.toPx())
            )
            drawCircle(
                color = axialColor,
                radius = nodeInnerR,
                center = Offset(pt.xPx, pt.yPx)
            )
        }

        // 4b. Direct Goniometer Degree Callouts at Bilateral Knees
        if (showGoniometerArcs && min(cw, ch) >= 180.dp.toPx()) {
            labelPaint.textSize = 11.5.dp.toPx()
            val rKneePt = mapped[BodyLandmarkIndex.RIGHT_KNEE.id]
            val lKneePt = mapped[BodyLandmarkIndex.LEFT_KNEE.id]
            if (landmarks[BodyLandmarkIndex.RIGHT_KNEE.id].confidence >= 0.3f && rKneePt.xPx.isFinite()) {
                drawAngleCalloutTag(
                    text = String.format(Locale.US, "R %.0f°", frame.jointAngles.kneeFlexionRight),
                    anchorX = (rKneePt.xPx + 14.dp.toPx()).coerceIn(8f, cw - 52.dp.toPx()),
                    anchorY = rKneePt.yPx - 6.dp.toPx(),
                    accent = themeColors.sagittalTeal,
                    bgColor = badgeBgColor,
                    paint = labelPaint
                )
            }
            if (landmarks[BodyLandmarkIndex.LEFT_KNEE.id].confidence >= 0.3f && lKneePt.xPx.isFinite()) {
                drawAngleCalloutTag(
                    text = String.format(Locale.US, "L %.0f°", frame.jointAngles.kneeFlexionLeft),
                    anchorX = (lKneePt.xPx - 52.dp.toPx()).coerceIn(8f, cw - 52.dp.toPx()),
                    anchorY = lKneePt.yPx - 6.dp.toPx(),
                    accent = themeColors.contralateralAmber,
                    bgColor = badgeBgColor,
                    paint = labelPaint
                )
            }
        }

        // 5. Optional Dense 43-Marker Virtual Cloud Projection (for OpenCap marker inspection)
        if (show43Markers && frame.openCapMarkers43.isNotEmpty()) {
            val trunkWorldM = landmarks[BodyLandmarkIndex.LEFT_SHOULDER.id].worldVec()
                .distanceTo(landmarks[BodyLandmarkIndex.LEFT_HIP.id].worldVec())
                .coerceAtLeast(0.35f)
            val pxPerMeter = kotlin.math.abs(midHipY - midShY).coerceAtLeast(40f) / trunkWorldM
            val pelvisWorld = frame.landmarks[BodyLandmarkIndex.LEFT_HIP.id].worldVec()
                .lerp(frame.landmarks[BodyLandmarkIndex.RIGHT_HIP.id].worldVec(), 0.5f)

            val yaw = Math.toRadians(38.0)
            val cosY = cos(yaw).toFloat()
            val sinY = sin(yaw).toFloat()
            val mirrorSign = if (mirrorHorizontally) -1f else 1f

            for (m in frame.openCapMarkers43) {
                val dx = m.x - pelvisWorld.x
                val dy = m.y - pelvisWorld.y
                val dz = m.z - pelvisWorld.z
                val sx = midHipX + mirrorSign * (dz * cosY - dx * sinY) * pxPerMeter
                val sy = midHipY - dy * pxPerMeter
                if (sx in 0f..cw && sy in 0f..ch) {
                    drawCircle(
                        color = KineticPalette.TrackingLocked.copy(alpha = 0.80f),
                        radius = 2.2.dp.toPx(),
                        center = Offset(sx, sy)
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawAngleCalloutTag(
    text: String,
    anchorX: Float,
    anchorY: Float,
    accent: Color,
    bgColor: Color,
    paint: Paint
) {
    val padX = 5.dp.toPx()
    val padY = 3.dp.toPx()
    val textW = paint.measureText(text)
    val boxW = textW + padX * 2f
    val boxH = paint.textSize + padY * 2f
    val topY = anchorY - boxH * 0.5f

    drawRoundRect(
        color = bgColor.copy(alpha = 0.88f),
        topLeft = Offset(anchorX, topY),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
    )
    drawRoundRect(
        color = accent.copy(alpha = 0.65f),
        topLeft = Offset(anchorX, topY),
        size = Size(boxW, boxH),
        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
        style = Stroke(width = 1.dp.toPx())
    )
    paint.color = accent.toArgb()
    drawContext.canvas.nativeCanvas.drawText(
        text,
        anchorX + padX,
        topY + boxH - padY - 2.dp.toPx(),
        paint
    )
}

private fun DrawScope.drawJointSectorArc(
    vertex: ViewportCoordinateMapper.MappedPoint,
    rayA: ViewportCoordinateMapper.MappedPoint,
    rayB: ViewportCoordinateMapper.MappedPoint,
    radius: Float,
    color: Color
) {
    val angA = Math.toDegrees(atan2((rayA.yPx - vertex.yPx).toDouble(), (rayA.xPx - vertex.xPx).toDouble())).toFloat()
    val angB = Math.toDegrees(atan2((rayB.yPx - vertex.yPx).toDouble(), (rayB.xPx - vertex.xPx).toDouble())).toFloat()

    var sweep = angB - angA
    while (sweep <= -180f) sweep += 360f
    while (sweep > 180f) sweep -= 360f

    val topLeft = Offset(vertex.xPx - radius, vertex.yPx - radius)
    val arcSize = Size(radius * 2f, radius * 2f)

    drawArc(
        color = color.copy(alpha = 0.22f),
        startAngle = angA,
        sweepAngle = sweep,
        useCenter = true,
        topLeft = topLeft,
        size = arcSize
    )
    drawArc(
        color = color.copy(alpha = 0.80f),
        startAngle = angA,
        sweepAngle = sweep,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = Stroke(width = 1.5.dp.toPx())
    )
}

private fun DrawScope.drawOpticalReferenceGrid(w: Float, h: Float, gridColor: Color) {
    val step = 44.dp.toPx()
    var x = step
    while (x < w) {
        drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
        x += step
    }
    var y = step
    while (y < h) {
        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        y += step
    }
}
