package com.kineticcap.mocap.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.ui.MocapUiState
import com.kineticcap.mocap.ui.components.PoseGoniometerCanvas
import com.kineticcap.mocap.ui.theme.KineticPalette
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import java.util.Locale
import kotlin.math.abs

@Composable
fun CalibrationScreen(
    uiState: MocapUiState,
    onUpdateAnthropometrics: (heightCm: Float, massKg: Float) -> Unit,
    onRunNeutralCalibration: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cal = uiState.calibration
    val isPhoneLevel = abs(cal.cameraPitchDeg) < 8f && abs(cal.cameraRollDeg) < 5f

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(KineticPalette.ObsidianSlate)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Subject & camera calibration",
            style = MaterialTheme.typography.headlineSmall,
            color = KineticPalette.CalibrationChalk
        )
        Text(
            text = "Aligns vertical gravity from phone sensors, reads camera focal length, and scales the 43-marker musculoskeletal model to the subject.",
            style = MaterialTheme.typography.bodyMedium,
            color = KineticPalette.MutedSteel
        )

        // Step 1: Subject Anthropometrics
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(KineticPalette.GoniometerPanel, RoundedCornerShape(10.dp))
                .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(10.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "1. Subject anthropometrics",
                style = MaterialTheme.typography.titleMedium,
                color = KineticPalette.CalibrationChalk
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Standing height", style = MaterialTheme.typography.bodyMedium, color = KineticPalette.MutedSteel)
                Text(
                    text = String.format(Locale.US, "%.0f cm (%.2f m)", cal.subjectHeightCm, cal.subjectHeightM),
                    style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = KineticPalette.SagittalTeal)
                )
            }
            Slider(
                value = cal.subjectHeightCm,
                onValueChange = { onUpdateAnthropometrics(it, cal.subjectMassKg) },
                valueRange = 120f..215f,
                colors = SliderDefaults.colors(
                    thumbColor = KineticPalette.SagittalTeal,
                    activeTrackColor = KineticPalette.SagittalTeal
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Body mass (used for joint breadth scaling)", style = MaterialTheme.typography.bodyMedium, color = KineticPalette.MutedSteel)
                Text(
                    text = String.format(Locale.US, "%.0f kg", cal.subjectMassKg),
                    style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = KineticPalette.ContralateralAmber)
                )
            }
            Slider(
                value = cal.subjectMassKg,
                onValueChange = { onUpdateAnthropometrics(cal.subjectHeightCm, it) },
                valueRange = 35f..150f,
                colors = SliderDefaults.colors(
                    thumbColor = KineticPalette.ContralateralAmber,
                    activeTrackColor = KineticPalette.ContralateralAmber
                )
            )
        }

        // Step 2: Camera Intrinsics & Gravity Leveling
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(KineticPalette.GoniometerPanel, RoundedCornerShape(10.dp))
                .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(10.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "2. Camera intrinsics and gravity alignment",
                style = MaterialTheme.typography.titleMedium,
                color = KineticPalette.CalibrationChalk
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = String.format(Locale.US, "Lens focal length: %.2f mm", cal.focalLengthMm),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = KineticPalette.MutedSteel)
                )
                Text(
                    text = String.format(Locale.US, "Sensor: %.1f × %.1f mm", cal.sensorWidthMm, cal.sensorHeightMm),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = KineticPalette.MutedSteel)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "Pitch %.1f°   Roll %.1f°",
                        cal.cameraPitchDeg,
                        cal.cameraRollDeg
                    ),
                    style = TabularTelemetryStyle.copy(fontSize = 14.sp)
                )
                Text(
                    text = if (isPhoneLevel) "Gravity aligned" else "Tilt compensated via IMU",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isPhoneLevel) KineticPalette.TrackingLocked else KineticPalette.CautionGold
                )
            }
        }

        // Step 3: Neutral Standing Pose Capture
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(KineticPalette.GoniometerPanel, RoundedCornerShape(10.dp))
                .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(10.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "3. Standing neutral pose capture",
                style = MaterialTheme.typography.titleMedium,
                color = KineticPalette.CalibrationChalk
            )
            Text(
                text = "Place the phone 2.5 to 3.5 meters away at waist height so head and feet remain inside the frame. Stand upright in a relaxed T-pose for 3 seconds.",
                style = MaterialTheme.typography.bodySmall,
                color = KineticPalette.MutedSteel
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .background(KineticPalette.ObsidianSlate, RoundedCornerShape(8.dp))
                    .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(8.dp))
            ) {
                PoseGoniometerCanvas(
                    poseFrame = uiState.liveFrame,
                    sourceWidth = uiState.liveFrameWidth,
                    sourceHeight = uiState.liveFrameHeight,
                    showGoniometerArcs = true,
                    show43Markers = true,
                    showBackdropGrid = true,
                    modifier = Modifier.fillMaxSize()
                )

                if (uiState.isCalibratingCountdown) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .background(KineticPalette.GoniometerPanel.copy(alpha = 0.92f), RoundedCornerShape(12.dp))
                            .border(1.dp, KineticPalette.SagittalTeal, RoundedCornerShape(12.dp))
                            .padding(horizontal = 24.dp, vertical = 14.dp)
                    ) {
                        Text(
                            text = "Hold neutral pose: ${uiState.calibrationCountdownSec}s",
                            style = TabularTelemetryStyle.copy(fontSize = 18.sp, color = KineticPalette.SagittalTeal)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (cal.isCalibrated) {
                            String.format(Locale.US, "Calibrated scale: %.2fx", cal.metricScaleFactor)
                        } else {
                            "Uncalibrated (1.00x default scale)"
                        },
                        style = TabularTelemetryStyle.copy(
                            fontSize = 13.sp,
                            color = if (cal.isCalibrated) KineticPalette.TrackingLocked else KineticPalette.MutedSteel
                        )
                    )
                    Text(
                        text = "43 OpenCap markers active",
                        style = MaterialTheme.typography.bodySmall,
                        color = KineticPalette.MutedSteel
                    )
                }

                Button(
                    onClick = onRunNeutralCalibration,
                    enabled = !uiState.isCalibratingCountdown,
                    colors = ButtonDefaults.buttonColors(containerColor = KineticPalette.SagittalTeal)
                ) {
                    Text(
                        text = if (uiState.isCalibratingCountdown) "Calibrating..." else "Capture neutral pose",
                        color = KineticPalette.ObsidianSlate
                    )
                }
            }
        }
    }
}
