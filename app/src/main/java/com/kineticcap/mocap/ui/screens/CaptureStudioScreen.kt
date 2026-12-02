package com.kineticcap.mocap.ui.screens

import android.content.res.Configuration
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kineticcap.mocap.camera.CameraZoom
import com.kineticcap.mocap.domain.model.JointAngles
import com.kineticcap.mocap.domain.model.PoseModelChoice
import com.kineticcap.mocap.domain.model.SimulatedMovementPreset
import com.kineticcap.mocap.ui.MocapUiState
import com.kineticcap.mocap.ui.components.rememberMocapPreview
import com.kineticcap.mocap.ui.components.PoseGoniometerCanvas
import com.kineticcap.mocap.ui.theme.AngleHeroStyle
import com.kineticcap.mocap.ui.theme.KineticPalette
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import java.util.Locale

private val STUDIO_QUICK_MODELS = listOf(
    PoseModelChoice.MEDIAPIPE_LITE,
    PoseModelChoice.MEDIAPIPE_FULL,
    PoseModelChoice.ONNX_RTMPOSE_M,
    PoseModelChoice.BIOMECH_SIMULATOR
)

@Composable
fun CaptureStudioScreen(
    uiState: MocapUiState,
    onRequestCameraPermission: () -> Unit,
    onBindPreviewView: (LifecycleOwner, PreviewView) -> Unit,
    onStopCamera: (PreviewView) -> Unit,
    onSwitchCamera: () -> Unit,
    onSelectModelChoice: (PoseModelChoice) -> Unit,
    onToggleRecording: () -> Unit,
    onSelectPreset: (SimulatedMovementPreset) -> Unit,
    onLinearZoom: (Float) -> Unit,
    onPinchZoom: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    if (isLandscape) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .background(KineticPalette.ObsidianSlate)
        ) {
            ViewportPanel(
                uiState = uiState,
                onRequestCameraPermission = onRequestCameraPermission,
                onBindPreviewView = onBindPreviewView,
                onStopCamera = onStopCamera,
                onSelectModelChoice = onSelectModelChoice,
                onPinchZoom = onPinchZoom,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            LandscapeInstrumentSidePanel(
                uiState = uiState,
                onSwitchCamera = onSwitchCamera,
                onSelectModelChoice = onSelectModelChoice,
                onToggleRecording = onToggleRecording,
                onSelectPreset = onSelectPreset,
                onLinearZoom = onLinearZoom,
                modifier = Modifier
                    .width(292.dp)
                    .fillMaxHeight()
            )
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(KineticPalette.ObsidianSlate)
        ) {
            TopTelemetryStrip(
                uiState = uiState,
                onSwitchCamera = onSwitchCamera,
                onSelectModelChoice = onSelectModelChoice
            )
            ViewportPanel(
                uiState = uiState,
                onRequestCameraPermission = onRequestCameraPermission,
                onBindPreviewView = onBindPreviewView,
                onStopCamera = onStopCamera,
                onSelectModelChoice = onSelectModelChoice,
                onPinchZoom = onPinchZoom,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
            PortraitCaptureControlDock(
                uiState = uiState,
                onToggleRecording = onToggleRecording,
                onSelectPreset = onSelectPreset,
                onLinearZoom = onLinearZoom
            )
        }
    }
}

@Composable
private fun TopTelemetryStrip(
    uiState: MocapUiState,
    onSwitchCamera: () -> Unit,
    onSelectModelChoice: (PoseModelChoice) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KineticPalette.GoniometerPanel)
            .border(1.dp, KineticPalette.PanelHairline)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "KineticCap",
                    style = MaterialTheme.typography.titleMedium,
                    color = KineticPalette.CalibrationChalk
                )
                Text(
                    text = uiState.telemetry.activeDelegateName,
                    style = MaterialTheme.typography.bodySmall,
                    color = KineticPalette.MutedSteel
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TelemetryPill(
                    value = String.format(Locale.US, "%.1f fps", uiState.telemetry.currentFps),
                    accent = KineticPalette.TrackingLocked
                )
                TelemetryPill(
                    value = String.format(Locale.US, "%.1f ms", uiState.telemetry.totalPipelineMs),
                    accent = KineticPalette.SagittalTeal
                )
                IconButton(
                    onClick = onSwitchCamera,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = "Switch front and rear camera",
                        tint = KineticPalette.CalibrationChalk
                    )
                }
            }
        }

        QuickEngineSelectorRow(
            activeModel = uiState.settings.modelChoice,
            onSelectModelChoice = onSelectModelChoice
        )
    }
}

@Composable
private fun QuickEngineSelectorRow(
    activeModel: PoseModelChoice,
    onSelectModelChoice: (PoseModelChoice) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        STUDIO_QUICK_MODELS.forEach { choice ->
            val selected = activeModel == choice ||
                (choice == PoseModelChoice.MEDIAPIPE_FULL && activeModel == PoseModelChoice.MEDIAPIPE_HEAVY)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (selected) KineticPalette.SagittalTeal.copy(alpha = 0.22f)
                        else KineticPalette.ElevatedInstrument
                    )
                    .border(
                        width = 1.dp,
                        color = if (selected) KineticPalette.SagittalTeal else KineticPalette.PanelHairline,
                        shape = RoundedCornerShape(6.dp)
                    )
                    .clickable { onSelectModelChoice(choice) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = if (choice == PoseModelChoice.MEDIAPIPE_FULL && activeModel == PoseModelChoice.MEDIAPIPE_HEAVY) {
                        activeModel.shortBadge
                    } else {
                        choice.shortBadge
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) KineticPalette.CalibrationChalk else KineticPalette.MutedSteel
                )
            }
        }
    }
}

@Composable
private fun TelemetryPill(value: String, accent: androidx.compose.ui.graphics.Color) {
    Box(
        modifier = Modifier
            .background(KineticPalette.ElevatedInstrument, RoundedCornerShape(6.dp))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = value,
            style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = KineticPalette.CalibrationChalk)
        )
    }
}

@Composable
private fun ViewportPanel(
    uiState: MocapUiState,
    onRequestCameraPermission: () -> Unit,
    onBindPreviewView: (LifecycleOwner, PreviewView) -> Unit,
    onStopCamera: (PreviewView) -> Unit,
    onSelectModelChoice: (PoseModelChoice) -> Unit,
    onPinchZoom: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val useCameraFeed = uiState.cameraPermissionGranted &&
        uiState.settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR

    Box(
        modifier = modifier
            .clipToBounds()
            .background(KineticPalette.ObsidianSlate)
    ) {
        if (useCameraFeed) {
            key(uiState.settings.useFrontCamera, uiState.settings.captureQuality) {
                val previewView = rememberMocapPreview(context, onPinchZoom)
                DisposableEffect(lifecycleOwner, previewView) {
                    onBindPreviewView(lifecycleOwner, previewView)
                    onDispose { onStopCamera(previewView) }
                }
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                )
            }
        }

        PoseGoniometerCanvas(
            poseFrame = uiState.liveFrame,
            sourceWidth = uiState.liveFrameWidth,
            sourceHeight = uiState.liveFrameHeight,
            showGoniometerArcs = uiState.settings.showGoniometerArcs,
            show43Markers = uiState.settings.show43DenseMarkers,
            showBackdropGrid = !useCameraFeed,
            mirrorHorizontally = uiState.isLiveMirrored,
            modifier = Modifier.fillMaxSize()
        )

        // Quiet optical framing prompt when live neural camera sees no human subject yet
        val hasTrackedPose = (uiState.liveFrame?.landmarks?.size ?: 0) >= 33
        if (useCameraFeed && !hasTrackedPose) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp)
                    .background(KineticPalette.ObsidianSlate.copy(alpha = 0.84f), RoundedCornerShape(10.dp))
                    .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(10.dp))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Frame subject head-to-toe (2–3 m)",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                    color = KineticPalette.CalibrationChalk,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "${uiState.settings.modelChoice.shortBadge} is active on live camera. Step into view or preview the kinematic reference twin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = KineticPalette.MutedSteel,
                    textAlign = TextAlign.Center
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(KineticPalette.ElevatedInstrument)
                        .border(1.dp, KineticPalette.SagittalTeal, RoundedCornerShape(6.dp))
                        .clickable { onSelectModelChoice(PoseModelChoice.BIOMECH_SIMULATOR) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Preview Reference Twin",
                        style = MaterialTheme.typography.labelMedium,
                        color = KineticPalette.SagittalTeal
                    )
                }
            }
        }

        // Top-left live recording indicator or camera permission prompt
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (uiState.isRecording) {
                Row(
                    modifier = Modifier
                        .background(KineticPalette.RecordingSignal.copy(alpha = 0.92f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(KineticPalette.CalibrationChalk, CircleShape)
                    )
                    val sec = uiState.recordingElapsedMs / 1000.0
                    Text(
                        text = String.format(Locale.US, "Recording %.1fs (%d frames)", sec, uiState.recordedFrameCount),
                        style = TabularTelemetryStyle.copy(fontSize = 12.sp)
                    )
                }
            } else if (!uiState.cameraPermissionGranted && uiState.settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR) {
                Row(
                    modifier = Modifier
                        .background(KineticPalette.GoniometerPanel.copy(alpha = 0.94f), RoundedCornerShape(8.dp))
                        .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Camera access disabled (showing kinematic twin)",
                        style = MaterialTheme.typography.bodySmall,
                        color = KineticPalette.MutedSteel
                    )
                    Button(
                        onClick = onRequestCameraPermission,
                        colors = ButtonDefaults.buttonColors(containerColor = KineticPalette.SagittalTeal)
                    ) {
                        Text("Enable camera", color = KineticPalette.ObsidianSlate)
                    }
                }
            }
        }

        // Right/Left legend badge at top-right of viewport
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .background(KineticPalette.GoniometerPanel.copy(alpha = 0.86f), RoundedCornerShape(6.dp))
                .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Right",
                style = MaterialTheme.typography.labelMedium,
                color = KineticPalette.SagittalTeal
            )
            Text(
                text = "Left",
                style = MaterialTheme.typography.labelMedium,
                color = KineticPalette.ContralateralAmber
            )
        }
    }
}

@Composable
private fun MovementPresetStrip(
    activePreset: SimulatedMovementPreset,
    isTwinMode: Boolean,
    onSelectPreset: (SimulatedMovementPreset) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SimulatedMovementPreset.entries.forEach { preset ->
            val selected = activePreset == preset
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (selected) KineticPalette.SagittalTeal.copy(alpha = 0.22f)
                        else KineticPalette.ElevatedInstrument
                    )
                    .border(
                        width = 1.dp,
                        color = if (selected) KineticPalette.SagittalTeal else KineticPalette.PanelHairline,
                        shape = RoundedCornerShape(6.dp)
                    )
                    .clickable { onSelectPreset(preset) }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = preset.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) KineticPalette.CalibrationChalk else KineticPalette.MutedSteel
                )
            }
        }
    }
}

@Composable
private fun PortraitCaptureControlDock(
    uiState: MocapUiState,
    onToggleRecording: () -> Unit,
    onSelectPreset: (SimulatedMovementPreset) -> Unit,
    onLinearZoom: (Float) -> Unit
) {
    val angles = uiState.liveFrame?.jointAngles ?: JointAngles()
    val isTwin = uiState.settings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KineticPalette.GoniometerPanel)
            .border(1.dp, KineticPalette.PanelHairline)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        KneeHero(angles.kneeFlexionRight, angles.kneeFlexionLeft)
        Text(
            text = String.format(
                Locale.US,
                "Hip %.0f°    Ankle %.0f°    Trunk %.0f°",
                cleanZeroDeg(angles.hipFlexionRight),
                cleanZeroDeg(angles.ankleDorsiflexionRight),
                cleanZeroDeg(-angles.trunkTiltSagittal)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = KineticPalette.MutedSteel
        )

        MovementPresetStrip(
            activePreset = uiState.activePreset,
            isTwinMode = isTwin,
            onSelectPreset = onSelectPreset
        )

        ZoomRow(zoom = uiState.cameraZoom, onLinearZoom = onLinearZoom)

        RecordTriggerButton(
            isRecording = uiState.isRecording,
            onClick = onToggleRecording,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        Text(
            text = String.format(
                Locale.US,
                "%.0f fps, %s",
                uiState.telemetry.currentFps,
                uiState.telemetry.thermalStatusLabel.lowercase(Locale.US)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = KineticPalette.MutedSteel,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}

@Composable
private fun LandscapeInstrumentSidePanel(
    uiState: MocapUiState,
    onSwitchCamera: () -> Unit,
    onSelectModelChoice: (PoseModelChoice) -> Unit,
    onToggleRecording: () -> Unit,
    onSelectPreset: (SimulatedMovementPreset) -> Unit,
    onLinearZoom: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val angles = uiState.liveFrame?.jointAngles ?: JointAngles()
    val isTwin = uiState.settings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR

    Column(
        modifier = modifier
            .background(KineticPalette.GoniometerPanel)
            .border(1.dp, KineticPalette.PanelHairline)
            .padding(12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TelemetryPill(
                value = String.format(Locale.US, "%.1f fps", uiState.telemetry.currentFps),
                accent = KineticPalette.TrackingLocked
            )
            TelemetryPill(
                value = String.format(Locale.US, "%.1f ms", uiState.telemetry.totalPipelineMs),
                accent = KineticPalette.SagittalTeal
            )
            IconButton(
                onClick = onSwitchCamera,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Cameraswitch,
                    contentDescription = "Switch front and rear camera",
                    tint = KineticPalette.CalibrationChalk
                )
            }
        }

        QuickEngineSelectorRow(
            activeModel = uiState.settings.modelChoice,
            onSelectModelChoice = onSelectModelChoice
        )

        MovementPresetStrip(
            activePreset = uiState.activePreset,
            isTwinMode = isTwin,
            onSelectPreset = onSelectPreset
        )

        ZoomRow(zoom = uiState.cameraZoom, onLinearZoom = onLinearZoom)

        BilateralReadoutCell("Knee flexion", angles.kneeFlexionRight, angles.kneeFlexionLeft, Modifier.fillMaxWidth())
        BilateralReadoutCell("Hip flexion", angles.hipFlexionRight, angles.hipFlexionLeft, Modifier.fillMaxWidth())
        BilateralReadoutCell("Ankle dorsi", angles.ankleDorsiflexionRight, angles.ankleDorsiflexionLeft, Modifier.fillMaxWidth())
        BilateralReadoutCell("Elbow flexion", angles.elbowFlexionRight, angles.elbowFlexionLeft, Modifier.fillMaxWidth())

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SingleReadoutCell("Trunk lean", -angles.trunkTiltSagittal, modifier = Modifier.weight(1f))
            SingleReadoutCell("Symmetry", angles.kneeSymmetryIndex, unit = "%", modifier = Modifier.weight(1f))
        }

        Spacer(Modifier.height(2.dp))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            RecordTriggerButton(isRecording = uiState.isRecording, onClick = onToggleRecording)
        }
    }
}

@Composable
private fun ZoomRow(zoom: CameraZoom, onLinearZoom: (Float) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().testTag("camera_zoom")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Wide",
                style = MaterialTheme.typography.bodySmall,
                color = KineticPalette.MutedSteel
            )
            Text(
                text = if (!zoom.canZoom) {
                    "Fixed lens"
                } else if (zoom.isWidest) {
                    "Widest view"
                } else {
                    String.format(Locale.US, "%.1f×", zoom.ratio)
                },
                style = MaterialTheme.typography.bodySmall,
                color = KineticPalette.CalibrationChalk
            )
        }
        Slider(
            value = zoom.linear.coerceIn(0f, 1f),
            onValueChange = onLinearZoom,
            enabled = zoom.canZoom,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = KineticPalette.CalibrationChalk,
                activeTrackColor = KineticPalette.SagittalTeal,
                inactiveTrackColor = KineticPalette.ElevatedInstrument
            )
        )
    }
}

@Composable
private fun KneeHero(rightDeg: Float, leftDeg: Float) {
    val useRight = kotlin.math.abs(rightDeg) >= kotlin.math.abs(leftDeg)
    val shown = cleanZeroDeg(if (useRight) rightDeg else leftDeg)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (useRight) "Right knee" else "Left knee",
            style = MaterialTheme.typography.bodyMedium,
            color = KineticPalette.MutedSteel
        )
        Text(
            text = "${shown.toInt()}°",
            style = AngleHeroStyle,
            color = if (useRight) KineticPalette.SagittalTeal else KineticPalette.ContralateralAmber
        )
        Text(
            text = String.format(
                Locale.US,
                "Right %.0f°    Left %.0f°",
                cleanZeroDeg(rightDeg),
                cleanZeroDeg(leftDeg)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = KineticPalette.MutedSteel
        )
    }
}

@Composable
private fun BilateralReadoutCell(
    title: String,
    rightDeg: Float,
    leftDeg: Float,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(KineticPalette.ElevatedInstrument, RoundedCornerShape(8.dp))
            .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = KineticPalette.MutedSteel
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = String.format(Locale.US, "R %.0f°", cleanZeroDeg(rightDeg)),
                style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = KineticPalette.SagittalTeal)
            )
            Text(
                text = String.format(Locale.US, "L %.0f°", cleanZeroDeg(leftDeg)),
                style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = KineticPalette.ContralateralAmber)
            )
        }
    }
}

private fun cleanZeroDeg(v: Float): Float =
    if (!v.isFinite() || kotlin.math.abs(v) < 0.49f) 0f else v

@Composable
private fun SingleReadoutCell(
    title: String,
    value: Float,
    unit: String = "°",
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(KineticPalette.ElevatedInstrument, RoundedCornerShape(8.dp))
            .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = KineticPalette.MutedSteel
        )
        Text(
            text = String.format(Locale.US, "%.0f%s", cleanZeroDeg(value), unit),
            style = TabularTelemetryStyle.copy(fontSize = 14.sp)
        )
    }
}

@Composable
private fun RecordTriggerButton(
    isRecording: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val label = if (isRecording) "Save" else "Record"
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isRecording) KineticPalette.RecordingSignal else KineticPalette.CalibrationChalk
            ),
            shape = CircleShape,
            modifier = Modifier
                .size(76.dp)
                .semantics { contentDescription = label },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
        ) {
            Icon(
                imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                contentDescription = null,
                tint = if (isRecording) KineticPalette.CalibrationChalk else KineticPalette.ObsidianSlate,
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = label,
            color = KineticPalette.CalibrationChalk,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}
