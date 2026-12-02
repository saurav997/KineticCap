package com.kineticcap.mocap.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.domain.model.PoseFrame
import com.kineticcap.mocap.ui.theme.KineticTheme
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import java.util.Locale

enum class WaveformJointChannel(
    val label: String,
    val rightExtractor: (PoseFrame) -> Float,
    val leftExtractor: (PoseFrame) -> Float
) {
    KNEE_FLEXION(
        "Knee flexion",
        { it.jointAngles.kneeFlexionRight },
        { it.jointAngles.kneeFlexionLeft }
    ),
    HIP_FLEXION(
        "Hip flexion",
        { it.jointAngles.hipFlexionRight },
        { it.jointAngles.hipFlexionLeft }
    ),
    ANKLE_DORSI(
        "Ankle dorsiflexion",
        { it.jointAngles.ankleDorsiflexionRight },
        { it.jointAngles.ankleDorsiflexionLeft }
    ),
    KNEE_VALGUS(
        "Frontal knee valgus",
        { it.jointAngles.kneeValgusRight },
        { it.jointAngles.kneeValgusLeft }
    ),
    SHOULDER_FLEXION(
        "Shoulder flexion",
        { it.jointAngles.shoulderFlexionRight },
        { it.jointAngles.shoulderFlexionLeft }
    ),
    ELBOW_FLEXION(
        "Elbow flexion",
        { it.jointAngles.elbowFlexionRight },
        { it.jointAngles.elbowFlexionLeft }
    )
}

@Composable
fun KinematicsWaveformChart(
    frames: List<PoseFrame>,
    selectedChannel: WaveformJointChannel,
    currentFrameIndex: Int,
    onScrubFrame: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    val safeIndex = currentFrameIndex.coerceIn(0, (frames.size - 1).coerceAtLeast(0))
    val currentRight = if (frames.isNotEmpty()) selectedChannel.rightExtractor(frames[safeIndex]) else 0f
    val currentLeft = if (frames.isNotEmpty()) selectedChannel.leftExtractor(frames[safeIndex]) else 0f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(c.surfacePanel, RoundedCornerShape(12.dp))
            .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = selectedChannel.label,
                style = MaterialTheme.typography.titleMedium,
                color = c.inkPrimary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = String.format(Locale.US, "Right %.1f°", currentRight),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = c.sagittalTeal)
                )
                Text(
                    text = String.format(Locale.US, "Left %.1f°", currentLeft),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = c.contralateralAmber)
                )
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(126.dp)
                .pointerInput(frames.size) {
                    detectTapGestures { offset ->
                        if (frames.size > 1 && size.width > 0) {
                            val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            onScrubFrame((ratio * (frames.size - 1)).toInt())
                        }
                    }
                }
                .pointerInput(frames.size) {
                    detectHorizontalDragGestures { change, _ ->
                        if (frames.size > 1 && size.width > 0) {
                            change.consume()
                            val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            onScrubFrame((ratio * (frames.size - 1)).toInt())
                        }
                    }
                }
        ) {
            if (frames.size < 2) return@Canvas
            val w = size.width
            val h = size.height

            var minVal = -10f
            var maxVal = 120f
            for (f in frames) {
                val r = selectedChannel.rightExtractor(f).let { if (it.isFinite()) it else 0f }
                val l = selectedChannel.leftExtractor(f).let { if (it.isFinite()) it else 0f }
                if (r < minVal) minVal = r
                if (l < minVal) minVal = l
                if (r > maxVal) maxVal = r
                if (l > maxVal) maxVal = l
            }
            val pad = ((maxVal - minVal) * 0.12f).coerceAtLeast(5f)
            val yMin = minVal - pad
            val yMax = maxVal + pad
            val ySpan = (yMax - yMin).coerceAtLeast(1f)

            fun mapY(deg: Float): Float {
                val safe = if (deg.isFinite()) deg else 0f
                return h - ((safe - yMin) / ySpan) * h
            }

            if (0f in yMin..yMax) {
                val zeroY = mapY(0f)
                drawLine(
                    color = c.hairline,
                    start = Offset(0f, zeroY),
                    end = Offset(w, zeroY),
                    strokeWidth = 1.dp.toPx()
                )
            }

            val rightPath = Path()
            val leftPath = Path()
            val lastIdx = (frames.size - 1).toFloat()

            frames.forEachIndexed { idx, frame ->
                val x = (idx / lastIdx) * w
                val yr = mapY(selectedChannel.rightExtractor(frame))
                val yl = mapY(selectedChannel.leftExtractor(frame))
                if (idx == 0) {
                    rightPath.moveTo(x, yr)
                    leftPath.moveTo(x, yl)
                } else {
                    rightPath.lineTo(x, yr)
                    leftPath.lineTo(x, yl)
                }
            }

            drawPath(
                path = leftPath,
                color = c.contralateralAmber,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path = rightPath,
                color = c.sagittalTeal,
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
            )

            val cursorX = (safeIndex / lastIdx) * w
            drawLine(
                color = c.inkPrimary.copy(alpha = 0.85f),
                start = Offset(cursorX, 0f),
                end = Offset(cursorX, h),
                strokeWidth = 1.5.dp.toPx()
            )
        }
    }
}
