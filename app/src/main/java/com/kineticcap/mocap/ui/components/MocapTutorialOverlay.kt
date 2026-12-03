package com.kineticcap.mocap.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.ui.UiDestination
import com.kineticcap.mocap.ui.guide.TutorialCatalog
import com.kineticcap.mocap.ui.guide.TutorialStep
import com.kineticcap.mocap.ui.theme.KineticTheme
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import kotlin.math.sin

/**
 * Interactive end-to-end OpenCap multi-device walkthrough overlay.
 * Appears automatically on first launch and whenever Tutorial mode or Replay tour is triggered,
 * driving the live underlying screens step by step instead of isolating help in a static tab.
 */
@Composable
fun MocapTutorialOverlay(
    stepIndex: Int,
    onStepChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    val steps = TutorialCatalog.steps
    val safeIndex = stepIndex.coerceIn(0, steps.lastIndex)
    val step = steps[safeIndex]
    val isLast = safeIndex == steps.lastIndex

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("tutorial_overlay"),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(c.surfacePanel)
                .border(1.5.dp, c.sagittalTeal.copy(alpha = 0.72f), RoundedCornerShape(16.dp))
                .padding(horizontal = 18.dp, vertical = 15.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            // Top step counter & Skip control
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Step ${safeIndex + 1} of ${steps.size}  (${step.opens.label})",
                    style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = c.sagittalTeal)
                )
                Text(
                    text = "Close tour",
                    style = MaterialTheme.typography.labelMedium,
                    color = c.inkSecondary,
                    modifier = Modifier
                        .testTag("tutorial_skip")
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // Segmented step progress bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                steps.indices.forEach { idx ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                when {
                                    idx < safeIndex -> c.sagittalTeal
                                    idx == safeIndex -> c.contralateralAmber
                                    else -> c.hairline
                                }
                            )
                    )
                }
            }

            // Serif step headline
            Text(
                text = step.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = FontFamily.Serif,
                    fontSize = 20.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = c.inkPrimary
            )

            // Schematic visual diagram grounded in biomechanics rig geometry
            TutorialStepSchematic(step = step)

            Text(
                text = step.body,
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkPrimary
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.elevatedSurface, RoundedCornerShape(10.dp))
                    .border(1.dp, c.hairline, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = step.actionHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkSecondary
                )
            }

            // Navigation row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (safeIndex > 0) {
                    OutlinedButton(
                        onClick = { onStepChange(safeIndex - 1) },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("tutorial_prev")
                    ) {
                        Text("Previous", color = c.inkPrimary)
                    }
                } else {
                    TextButton(
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Text("Skip for now", color = c.inkSecondary)
                    }
                }

                Button(
                    onClick = {
                        if (isLast) onDismiss() else onStepChange(safeIndex + 1)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 9.dp),
                    modifier = Modifier.testTag("tutorial_next")
                ) {
                    Text(
                        text = if (isLast) "Start capturing" else "Next step",
                        color = c.onAccent,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

/**
 * Compact contextual OpenCap checklist banner shown across screens when Tutorial mode is enabled in Settings.
 */
@Composable
fun TutorialModeContextBanner(
    destination: UiDestination,
    isTwoPhoneMode: Boolean,
    onLaunchFullTour: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    val summary = when (destination) {
        UiDestination.RECORD -> if (isTwoPhoneMode) {
            "Two-phone 3D checklist: 1. Same Wi-Fi + scan Hub QR   2. Tap Record on both   3. Face hub & raise both arms once"
        } else {
            "Single-phone checklist: Stand 2.5–3.5 m back so head and feet stay visible. The corner says when the phone is still."
        }
        UiDestination.SETUP -> "Calibration checklist: Enter height & mass, set phone upright on a steady tripod, and hold a 3s neutral stance."
        UiDestination.SESSIONS -> "Replay & export: Drag the waveform to inspect bilateral symmetry, then export TRC or MOT for OpenSim."
        UiDestination.LAB -> "Lab checklist: play Acceleration with g for m/s², or Attitude for yaw, pitch, and roll. Stop before Record."
        UiDestination.SETTINGS -> "Tutorial mode is active. Sign in with email or Google to keep sessions synced across devices even after offline capture."
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(c.elevatedSurface)
            .border(1.dp, c.hairline)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = summary,
            style = MaterialTheme.typography.bodySmall,
            color = c.inkPrimary,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = "Open tour",
            style = MaterialTheme.typography.labelMedium,
            color = c.sagittalTeal,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onLaunchFullTour)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun TutorialStepSchematic(step: TutorialStep) {
    val c = KineticTheme.colors
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(c.viewportWell)
            .border(1.dp, c.hairline, RoundedCornerShape(10.dp))
    ) {
        val w = size.width
        val h = size.height
        val cy = h * 0.5f

        when (step.id) {
            "setup_rig" -> {
                // Top-down two-camera 35-degree stereo triangle converging on subject
                val subj = Offset(w * 0.50f, h * 0.24f)
                val camHub = Offset(w * 0.30f, h * 0.80f)
                val camGuest = Offset(w * 0.70f, h * 0.80f)
                val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                drawLine(c.sagittalTeal, camHub, subj, strokeWidth = 2.dp.toPx(), pathEffect = dash)
                drawLine(c.contralateralAmber, camGuest, subj, strokeWidth = 2.dp.toPx(), pathEffect = dash)
                drawCircle(c.inkPrimary, radius = 7.dp.toPx(), center = subj)
                drawRoundRect(
                    color = c.sagittalTeal,
                    topLeft = Offset(camHub.x - 10.dp.toPx(), camHub.y - 6.dp.toPx()),
                    size = Size(20.dp.toPx(), 12.dp.toPx()),
                    cornerRadius = CornerRadius(3.dp.toPx())
                )
                drawRoundRect(
                    color = c.contralateralAmber,
                    topLeft = Offset(camGuest.x - 10.dp.toPx(), camGuest.y - 6.dp.toPx()),
                    size = Size(20.dp.toPx(), 12.dp.toPx()),
                    cornerRadius = CornerRadius(3.dp.toPx())
                )
            }

            "neutral_pose" -> {
                // Standing T-pose figure with vertical gravity plumb line
                val cx = w * 0.5f
                drawLine(
                    color = c.trackingLocked.copy(alpha = 0.55f),
                    start = Offset(cx, 6.dp.toPx()),
                    end = Offset(cx, h - 6.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f), 0f)
                )
                drawCircle(c.inkPrimary, radius = 5.dp.toPx(), center = Offset(cx, h * 0.22f))
                drawLine(c.inkPrimary, Offset(cx, h * 0.30f), Offset(cx, h * 0.62f), strokeWidth = 2.5.dp.toPx())
                drawLine(c.sagittalTeal, Offset(cx - 28.dp.toPx(), h * 0.36f), Offset(cx, h * 0.36f), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.contralateralAmber, Offset(cx, h * 0.36f), Offset(cx + 28.dp.toPx(), h * 0.36f), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.sagittalTeal, Offset(cx - 6.dp.toPx(), h * 0.62f), Offset(cx - 9.dp.toPx(), h * 0.88f), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.contralateralAmber, Offset(cx + 6.dp.toPx(), h * 0.62f), Offset(cx + 9.dp.toPx(), h * 0.88f), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
            }

            "export_armature" -> {
                val cx = w * 0.34f
                drawCircle(c.inkPrimary, radius = 4.dp.toPx(), center = Offset(cx, h * 0.22f))
                drawLine(c.inkPrimary, Offset(cx, h * 0.30f), Offset(cx, h * 0.62f), strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.sagittalTeal, Offset(cx, h * 0.38f), Offset(cx - 26.dp.toPx(), h * 0.56f), strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.contralateralAmber, Offset(cx, h * 0.38f), Offset(cx + 26.dp.toPx(), h * 0.56f), strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.sagittalTeal, Offset(cx - 5.dp.toPx(), h * 0.62f), Offset(cx - 10.dp.toPx(), h * 0.88f), strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
                drawLine(c.contralateralAmber, Offset(cx + 5.dp.toPx(), h * 0.62f), Offset(cx + 10.dp.toPx(), h * 0.88f), strokeWidth = 2.4.dp.toPx(), cap = StrokeCap.Round)
                val boxW = w * 0.16f
                val boxH = 16.dp.toPx()
                val boxY = cy - boxH / 2f
                listOf(c.sagittalTeal, c.contralateralAmber, c.inkSecondary).forEachIndexed { index, color ->
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(w * 0.62f, boxY + (index - 1) * (boxH + 6.dp.toPx())),
                        size = Size(boxW, boxH),
                        cornerRadius = CornerRadius(4.dp.toPx())
                    )
                }
            }

            "pair_qr" -> {
                // Hub QR finder square -> DNS-SD link -> Guest lens
                val qrLeft = w * 0.24f
                val qrSize = 36.dp.toPx()
                drawRoundRect(
                    color = c.inkPrimary,
                    topLeft = Offset(qrLeft - qrSize / 2f, cy - qrSize / 2f),
                    size = Size(qrSize, qrSize),
                    cornerRadius = CornerRadius(5.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx())
                )
                drawRect(c.sagittalTeal, Offset(qrLeft - qrSize * 0.28f, cy - qrSize * 0.28f), Size(qrSize * 0.22f, qrSize * 0.22f))
                drawRect(c.sagittalTeal, Offset(qrLeft + qrSize * 0.06f, cy - qrSize * 0.28f), Size(qrSize * 0.22f, qrSize * 0.22f))
                drawRect(c.contralateralAmber, Offset(qrLeft - qrSize * 0.28f, cy + qrSize * 0.06f), Size(qrSize * 0.22f, qrSize * 0.22f))

                drawLine(
                    color = c.sagittalTeal,
                    start = Offset(qrLeft + qrSize * 0.75f, cy),
                    end = Offset(w * 0.72f - qrSize * 0.75f, cy),
                    strokeWidth = 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                )
                drawCircle(
                    color = c.contralateralAmber,
                    radius = qrSize * 0.42f,
                    center = Offset(w * 0.74f, cy),
                    style = Stroke(width = 2.dp.toPx())
                )
                drawCircle(c.trackingLocked, radius = 4.dp.toPx(), center = Offset(w * 0.74f, cy))
            }

            else -> {
                // Synchronized dual velocity/kinematic traces (Teal Hub + Amber Guest locking in phase)
                val p1 = Path()
                val p2 = Path()
                val samples = 48
                for (i in 0..samples) {
                    val u = i / samples.toFloat()
                    val x = w * (0.08f + 0.84f * u)
                    val env = kotlin.math.exp((-18f * (u - 0.48f) * (u - 0.48f)).toDouble()).toFloat()
                    val y1 = cy - (env * h * 0.34f * sin(u * 14f))
                    val y2 = cy - (env * h * 0.30f * sin(u * 14f - 0.12f))
                    if (i == 0) {
                        p1.moveTo(x, y1)
                        p2.moveTo(x, y2)
                    } else {
                        p1.lineTo(x, y1)
                        p2.lineTo(x, y2)
                    }
                }
                drawPath(p2, c.contralateralAmber, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
                drawPath(p1, c.sagittalTeal, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}
