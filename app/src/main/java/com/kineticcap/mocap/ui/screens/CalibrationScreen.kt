package com.kineticcap.mocap.ui.screens

import androidx.camera.view.PreviewView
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kineticcap.mocap.domain.model.PoseModelChoice
import com.kineticcap.mocap.ui.MocapUiState
import com.kineticcap.mocap.ui.components.PoseGoniometerCanvas
import com.kineticcap.mocap.ui.components.rememberMocapPreview
import com.kineticcap.mocap.ui.theme.KineticPalette
import com.kineticcap.mocap.ui.theme.KineticTheme
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import java.util.Locale
import kotlin.math.abs

@Composable
fun CalibrationScreen(
    uiState: MocapUiState,
    onRequestCameraPermission: () -> Unit,
    onBindPreviewView: (LifecycleOwner, PreviewView) -> Unit,
    onStopCamera: (PreviewView) -> Unit,
    onUpdateAnthropometrics: (heightCm: Float, massKg: Float) -> Unit,
    onRunNeutralCalibration: () -> Unit,
    onPinchZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onOpenTutorial: () -> Unit = {}
) {
    val c = KineticTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cal = uiState.calibration
    val isPhoneLevel = abs(cal.cameraPitchDeg) < 8f && abs(cal.cameraRollDeg) < 5f
    val useCameraFeed = uiState.cameraPermissionGranted &&
        uiState.settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(c.canvasBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Set up",
                    style = MaterialTheme.typography.headlineSmall,
                    color = c.inkPrimary
                )
                Text(
                    text = "Height, a steady tripod, then one motionless neutral stance.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary
                )
            }
            OutlinedButton(
                onClick = onOpenTutorial,
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Setup tour", color = c.sagittalTeal)
            }
        }

        // Step 1: Subject Anthropometrics
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.surfacePanel, RoundedCornerShape(12.dp))
                .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "1. Subject anthropometrics",
                style = MaterialTheme.typography.titleMedium,
                color = c.inkPrimary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Standing height", style = MaterialTheme.typography.bodyMedium, color = c.inkSecondary)
                Text(
                    text = String.format(Locale.US, "%.0f cm (%.2f m)", cal.subjectHeightCm, cal.subjectHeightM),
                    style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = c.sagittalTeal)
                )
            }
            Slider(
                value = cal.subjectHeightCm,
                onValueChange = { onUpdateAnthropometrics(it, cal.subjectMassKg) },
                valueRange = 120f..215f,
                colors = SliderDefaults.colors(
                    thumbColor = c.sagittalTeal,
                    activeTrackColor = c.sagittalTeal,
                    inactiveTrackColor = c.elevatedSurface
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Body mass (joint breadth scaling)", style = MaterialTheme.typography.bodyMedium, color = c.inkSecondary)
                Text(
                    text = String.format(Locale.US, "%.0f kg", cal.subjectMassKg),
                    style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = c.contralateralAmber)
                )
            }
            Slider(
                value = cal.subjectMassKg,
                onValueChange = { onUpdateAnthropometrics(cal.subjectHeightCm, it) },
                valueRange = 35f..150f,
                colors = SliderDefaults.colors(
                    thumbColor = c.contralateralAmber,
                    activeTrackColor = c.contralateralAmber,
                    inactiveTrackColor = c.elevatedSurface
                )
            )
        }

        // Step 2: Camera Intrinsics & Gravity Leveling
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.surfacePanel, RoundedCornerShape(12.dp))
                .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "2. Lens intrinsics and tripod stability",
                style = MaterialTheme.typography.titleMedium,
                color = c.inkPrimary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = String.format(Locale.US, "Focal length: %.2f mm", cal.focalLengthMm),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = c.inkSecondary)
                )
                Text(
                    text = String.format(Locale.US, "Sensor: %.1f × %.1f mm", cal.sensorWidthMm, cal.sensorHeightMm),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = c.inkSecondary)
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
                    style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = c.inkPrimary)
                )
                Text(
                    text = if (isPhoneLevel) "Gravity aligned (<5° guard ready)" else "Tilt compensated via IMU",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isPhoneLevel) c.trackingLocked else c.cautionGold
                )
            }
        }

        // Step 3: Neutral Standing Pose Capture
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.surfacePanel, RoundedCornerShape(12.dp))
                .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "3. Motionless neutral pose capture",
                style = MaterialTheme.typography.titleMedium,
                color = c.inkPrimary
            )
            Text(
                text = "Place the phone 2.5 to 3.5 m away at waist height so head and feet stay inside the frame. Hold a relaxed standing T-pose for 3 seconds.",
                style = MaterialTheme.typography.bodySmall,
                color = c.inkSecondary
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(228.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clipToBounds()
                    .background(if (useCameraFeed) KineticPalette.ObsidianSlate else c.viewportWell)
                    .border(1.dp, c.hairline, RoundedCornerShape(10.dp))
            ) {
                if (useCameraFeed) {
                    key(uiState.settings.useFrontCamera, uiState.settings.captureQuality, uiState.twoPhone.locksBackWidestZoom) {
                        val previewView = rememberMocapPreview(context, onPinchZoom)
                        DisposableEffect(lifecycleOwner, previewView) {
                            onBindPreviewView(lifecycleOwner, previewView)
                            onDispose { onStopCamera(previewView) }
                        }
                        AndroidView(
                            factory = { previewView },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                PoseGoniometerCanvas(
                    poseFrame = uiState.liveFrame,
                    sourceWidth = uiState.liveFrameWidth,
                    sourceHeight = uiState.liveFrameHeight,
                    showGoniometerArcs = true,
                    show43Markers = true,
                    showBackdropGrid = !useCameraFeed,
                    mirrorHorizontally = uiState.isLiveMirrored,
                    modifier = Modifier.fillMaxSize()
                )

                if (!uiState.cameraPermissionGranted && uiState.settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR) {
                    Button(
                        onClick = onRequestCameraPermission,
                        colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    ) {
                        Text("Enable camera for live calibration", color = c.onAccent)
                    }
                }

                if (uiState.isCalibratingCountdown) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .background(c.surfacePanel.copy(alpha = 0.94f), RoundedCornerShape(12.dp))
                            .border(1.dp, c.sagittalTeal, RoundedCornerShape(12.dp))
                            .padding(horizontal = 24.dp, vertical = 14.dp)
                    ) {
                        Text(
                            text = "Hold neutral pose: ${uiState.calibrationCountdownSec}s",
                            style = TabularTelemetryStyle.copy(fontSize = 18.sp, color = c.sagittalTeal)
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
                            color = if (cal.isCalibrated) c.trackingLocked else c.inkSecondary
                        )
                    )
                    Text(
                        text = "43 OpenCap markers active",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkSecondary
                    )
                }

                Button(
                    onClick = onRunNeutralCalibration,
                    enabled = !uiState.isCalibratingCountdown,
                    colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = if (uiState.isCalibratingCountdown) "Calibrating..." else "Capture neutral pose",
                        color = c.onAccent
                    )
                }
            }
        }
    }
}
