package com.kineticcap.mocap.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
import com.kineticcap.mocap.domain.model.ThemePreference
import com.kineticcap.mocap.multiview.CaptureRigMode
import com.kineticcap.mocap.multiview.TwoPhoneStage
import com.kineticcap.mocap.multiview.TwoPhoneUiState
import com.kineticcap.mocap.ui.LiveCaptureState
import com.kineticcap.mocap.ui.MocapUiState
import com.kineticcap.mocap.ui.components.PoseGoniometerCanvas
import com.kineticcap.mocap.ui.components.rememberMocapPreview
import com.kineticcap.mocap.ui.theme.AngleHeroStyle
import com.kineticcap.mocap.ui.theme.KineticPalette
import com.kineticcap.mocap.ui.theme.KineticTheme
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import java.util.Locale

private val STUDIO_QUICK_MODELS = listOf(
    PoseModelChoice.MEDIAPIPE_LITE,
    PoseModelChoice.MEDIAPIPE_FULL,
    PoseModelChoice.ONNX_RTMPOSE_M,
    PoseModelChoice.BIOMECH_SIMULATOR
)

@Composable
private fun CaptureNote(text: String, tag: String, warn: Boolean) {
    if (text.isEmpty()) return
    val c = KineticTheme.colors
    Text(
        text = text,
        modifier = Modifier
            .testTag(tag)
            .background(
                if (warn) c.contralateralAmber.copy(alpha = 0.94f) else c.surfacePanel.copy(alpha = 0.94f),
                RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        style = MaterialTheme.typography.labelMedium,
        color = if (warn) c.onAccent else c.sagittalTeal
    )
}

@Composable
fun CaptureStudioScreen(
    uiState: MocapUiState,
    live: () -> LiveCaptureState,
    onRequestCameraPermission: () -> Unit,
    onBindPreviewView: (LifecycleOwner, PreviewView) -> Unit,
    onStopCamera: (PreviewView) -> Unit,
    onSwitchCamera: () -> Unit,
    onSelectModelChoice: (PoseModelChoice) -> Unit,
    onToggleRecording: () -> Unit,
    onSelectPreset: (SimulatedMovementPreset) -> Unit,
    onLinearZoom: (Float) -> Unit,
    onPinchZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onSelectRigMode: (CaptureRigMode) -> Unit = {},
    onStartHub: () -> Unit = {},
    onStartGuestScan: () -> Unit = {},
    onSubmitGuestUuid: (String) -> Unit = {},
    onResetTwoPhone: () -> Unit = {},
    onCycleTheme: () -> Unit = {},
    onOpenTutorial: () -> Unit = {}
) {
    val c = KineticTheme.colors
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    // A five-minute take must not hit the screen timeout: that unbinds the camera mid-take.
    val view = LocalView.current
    DisposableEffect(view, uiState.isRecording) {
        view.keepScreenOn = uiState.isRecording
        onDispose { view.keepScreenOn = false }
    }

    if (isLandscape) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .background(c.canvasBg)
        ) {
            ViewportPanel(
                uiState = uiState,
                live = live,
                onRequestCameraPermission = onRequestCameraPermission,
                onBindPreviewView = onBindPreviewView,
                onStopCamera = onStopCamera,
                onSelectModelChoice = onSelectModelChoice,
                onPinchZoom = onPinchZoom,
                onStartHub = onStartHub,
                onStartGuestScan = onStartGuestScan,
                onSubmitGuestUuid = onSubmitGuestUuid,
                onResetTwoPhone = onResetTwoPhone,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            LandscapeInstrumentSidePanel(
                uiState = uiState,
                live = live,
                onSwitchCamera = onSwitchCamera,
                onSelectModelChoice = onSelectModelChoice,
                onToggleRecording = onToggleRecording,
                onSelectPreset = onSelectPreset,
                onLinearZoom = onLinearZoom,
                onSelectRigMode = onSelectRigMode,
                onCycleTheme = onCycleTheme,
                onOpenTutorial = onOpenTutorial,
                modifier = Modifier
                    .width(304.dp)
                    .fillMaxHeight()
            )
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(c.canvasBg)
        ) {
            TopTelemetryStrip(
                uiState = uiState,
                live = live,
                onSwitchCamera = onSwitchCamera,
                onSelectModelChoice = onSelectModelChoice,
                onSelectRigMode = onSelectRigMode,
                onCycleTheme = onCycleTheme,
                onOpenTutorial = onOpenTutorial
            )
            ViewportPanel(
                uiState = uiState,
                live = live,
                onRequestCameraPermission = onRequestCameraPermission,
                onBindPreviewView = onBindPreviewView,
                onStopCamera = onStopCamera,
                onSelectModelChoice = onSelectModelChoice,
                onPinchZoom = onPinchZoom,
                onStartHub = onStartHub,
                onStartGuestScan = onStartGuestScan,
                onSubmitGuestUuid = onSubmitGuestUuid,
                onResetTwoPhone = onResetTwoPhone,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
            PortraitCaptureControlDock(
                uiState = uiState,
                live = live,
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
    live: () -> LiveCaptureState,
    onSwitchCamera: () -> Unit,
    onSelectModelChoice: (PoseModelChoice) -> Unit,
    onSelectRigMode: (CaptureRigMode) -> Unit,
    onCycleTheme: () -> Unit,
    onOpenTutorial: () -> Unit
) {
    val c = KineticTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surfacePanel)
            .border(1.dp, c.hairline)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    color = c.inkPrimary
                )
                Text(
                    text = live().telemetry.activeDelegateName,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkSecondary
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TelemetryPill(
                    value = String.format(Locale.US, "%.0f fps", live().telemetry.currentFps),
                    accent = c.trackingLocked
                )
                IconButton(
                    onClick = onOpenTutorial,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("btn_open_tutorial")
                ) {
                    Icon(
                        imageVector = Icons.Default.School,
                        contentDescription = "Open setup tour",
                        tint = c.sagittalTeal
                    )
                }
                IconButton(
                    onClick = onCycleTheme,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("btn_cycle_theme")
                ) {
                    val icon = when (uiState.settings.themePreference) {
                        ThemePreference.DARK -> Icons.Default.DarkMode
                        ThemePreference.LIGHT -> Icons.Default.LightMode
                        ThemePreference.SYSTEM -> Icons.Default.BrightnessAuto
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = "Switch appearance theme",
                        tint = c.inkPrimary
                    )
                }
                IconButton(
                    onClick = onSwitchCamera,
                    enabled = !uiState.twoPhone.locksBackWidestZoom,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = "Switch front and rear camera",
                        tint = if (uiState.twoPhone.locksBackWidestZoom) c.inkSecondary.copy(alpha = 0.4f) else c.inkPrimary
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            RigModeSegmentedToggle(
                activeMode = uiState.twoPhone.rigMode,
                enabled = !uiState.isRecording,
                onSelectMode = onSelectRigMode
            )
            Spacer(Modifier.width(8.dp))
            QuickEngineSelectorRow(
                activeModel = uiState.settings.modelChoice,
                onSelectModelChoice = onSelectModelChoice,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun RigModeSegmentedToggle(
    activeMode: CaptureRigMode,
    enabled: Boolean,
    onSelectMode: (CaptureRigMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.elevatedSurface)
            .border(1.dp, c.hairline, RoundedCornerShape(8.dp))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        CaptureRigMode.entries.forEach { mode ->
            val selected = mode == activeMode
            Box(
                modifier = Modifier
                    .testTag("rig_mode_${mode.name}")
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) c.sagittalTeal else Color.Transparent)
                    .clickable(enabled = enabled) { onSelectMode(mode) }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            ) {
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) c.onAccent else c.inkSecondary
                )
            }
        }
    }
}

@Composable
private fun QuickEngineSelectorRow(
    activeModel: PoseModelChoice,
    onSelectModelChoice: (PoseModelChoice) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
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
                        if (selected) c.sagittalTeal.copy(alpha = 0.16f)
                        else c.elevatedSurface
                    )
                    .border(
                        width = 1.dp,
                        color = if (selected) c.sagittalTeal else c.hairline,
                        shape = RoundedCornerShape(6.dp)
                    )
                    .clickable { onSelectModelChoice(choice) }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            ) {
                Text(
                    text = if (choice == PoseModelChoice.MEDIAPIPE_FULL && activeModel == PoseModelChoice.MEDIAPIPE_HEAVY) {
                        activeModel.shortBadge
                    } else {
                        choice.shortBadge
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) c.inkPrimary else c.inkSecondary
                )
            }
        }
    }
}

@Composable
private fun TelemetryPill(value: String, accent: Color) {
    val c = KineticTheme.colors
    Box(
        modifier = Modifier
            .background(c.elevatedSurface, RoundedCornerShape(6.dp))
            .border(1.dp, accent.copy(alpha = 0.50f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            text = value,
            style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = c.inkPrimary)
        )
    }
}

@Composable
private fun ViewportPanel(
    uiState: MocapUiState,
    live: () -> LiveCaptureState,
    onRequestCameraPermission: () -> Unit,
    onBindPreviewView: (LifecycleOwner, PreviewView) -> Unit,
    onStopCamera: (PreviewView) -> Unit,
    onSelectModelChoice: (PoseModelChoice) -> Unit,
    onPinchZoom: (Float) -> Unit,
    onStartHub: () -> Unit,
    onStartGuestScan: () -> Unit,
    onSubmitGuestUuid: (String) -> Unit,
    onResetTwoPhone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val useCameraFeed = uiState.cameraPermissionGranted &&
        uiState.settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR

    Box(
        modifier = modifier
            .clipToBounds()
            .background(if (useCameraFeed) KineticPalette.ObsidianSlate else c.viewportWell)
    ) {
        if (useCameraFeed) {
            val previewView = rememberMocapPreview(context, onPinchZoom)
            LaunchedEffect(
                lifecycleOwner,
                previewView,
                uiState.settings.useFrontCamera,
                uiState.settings.captureQuality,
                uiState.twoPhone.locksBackWidestZoom
            ) {
                onBindPreviewView(lifecycleOwner, previewView)
            }
            DisposableEffect(previewView) {
                onDispose { onStopCamera(previewView) }
            }
            AndroidView(
                factory = { previewView },
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            )
        }

        PoseGoniometerCanvas(
            viewport = { live().viewport },
            showGoniometerArcs = uiState.settings.showGoniometerArcs,
            show43Markers = uiState.settings.show43DenseMarkers,
            showBackdropGrid = !useCameraFeed,
            modifier = Modifier.fillMaxSize()
        )

        // derivedStateOf: the hint recomposes only when tracking is gained or lost, not every frame.
        val hasTrackedPose by remember { derivedStateOf { (live().viewport.frame?.landmarks?.size ?: 0) >= 33 } }
        if (useCameraFeed && !hasTrackedPose && !uiState.twoPhone.isTwoPhoneActive) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp)
                    .background(c.surfacePanel.copy(alpha = 0.92f), RoundedCornerShape(12.dp))
                    .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Frame subject head-to-toe (2.5–3.5 m)",
                    style = MaterialTheme.typography.titleMedium,
                    color = c.inkPrimary,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "${uiState.settings.modelChoice.shortBadge} is active on live camera. Step into view or preview the kinematic reference twin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkSecondary,
                    textAlign = TextAlign.Center
                )
                OutlinedButton(
                    onClick = { onSelectModelChoice(PoseModelChoice.BIOMECH_SIMULATOR) },
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "Preview reference twin",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.sagittalTeal
                    )
                }
            }
        }

        // Two-phone pairing, QR display, QR scan, and sync overlay card
        if (uiState.twoPhone.isTwoPhoneActive && !uiState.isRecording) {
            TwoPhoneViewportOverlayCard(
                twoPhone = uiState.twoPhone,
                onStartHub = onStartHub,
                onStartGuestScan = onStartGuestScan,
                onSubmitGuestUuid = onSubmitGuestUuid,
                onResetTwoPhone = onResetTwoPhone,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 18.dp, vertical = 12.dp)
            )
        }

        // Top-left live recording indicator or camera permission prompt
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val still = uiState.cameraStillSentence
            val stillWarn = still.startsWith("Hold") || still.startsWith("Camera moved")
            Text(
                text = still,
                modifier = Modifier
                    .testTag("camera_still")
                    .background(
                        if (stillWarn) c.contralateralAmber.copy(alpha = 0.94f) else c.surfacePanel.copy(alpha = 0.94f),
                        RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium,
                color = if (stillWarn) c.onAccent else c.inkPrimary
            )
            CaptureNote(uiState.deviceHotSentence, "device_hot", warn = true)
            CaptureNote(uiState.readySentence, "capture_ready", warn = false)
            CaptureNote(uiState.moreSentence, "capture_more", warn = true)
            CaptureNote(uiState.darkSentence, "too_dark", warn = true)
            CaptureNote(uiState.lowFpsSentence, "low_fps", warn = true)
            CaptureNote(uiState.headSentence, "framing_head", warn = true)
            CaptureNote(uiState.framingSentence, "framing_feet", warn = true)
            if (uiState.isRecording) {
                Row(
                    modifier = Modifier
                        .background(c.recordingSignal.copy(alpha = 0.94f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(Color.White, CircleShape)
                    )
                    val sec = live().recordingElapsedMs / 1000.0
                    Text(
                        text = if (uiState.twoPhone.isTwoPhoneActive) {
                            String.format(Locale.US, "2-phone 3D %.1fs (%d frames) — raise arms once", sec, live().recordedFrameCount)
                        } else {
                            String.format(Locale.US, "Recording %.1fs (%d frames)", sec, live().recordedFrameCount)
                        },
                        style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = Color.White)
                    )
                }
            } else if (!uiState.cameraPermissionGranted && uiState.settings.modelChoice != PoseModelChoice.BIOMECH_SIMULATOR) {
                Row(
                    modifier = Modifier
                        .background(c.surfacePanel.copy(alpha = 0.94f), RoundedCornerShape(10.dp))
                        .border(1.dp, c.hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Camera access disabled (showing kinematic twin)",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkSecondary
                    )
                    Button(
                        onClick = onRequestCameraPermission,
                        colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal)
                    ) {
                        Text("Enable camera", color = c.onAccent)
                    }
                }
            } else if (uiState.settings.modelChoice == PoseModelChoice.BIOMECH_SIMULATOR) {
                Row(
                    modifier = Modifier
                        .background(c.surfacePanel.copy(alpha = 0.94f), RoundedCornerShape(10.dp))
                        .border(1.dp, c.hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Reference Twin active (camera paused)",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkSecondary
                    )
                    OutlinedButton(
                        onClick = { onSelectModelChoice(PoseModelChoice.MEDIAPIPE_LITE) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Use live camera",
                            style = MaterialTheme.typography.labelMedium,
                            color = c.sagittalTeal
                        )
                    }
                }
            }
        }

        // Right/Left bilateral limb legend badge at top-right of viewport
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .background(c.surfacePanel.copy(alpha = 0.90f), RoundedCornerShape(8.dp))
                .border(1.dp, c.hairline, RoundedCornerShape(8.dp))
                .padding(horizontal = 9.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Right",
                style = MaterialTheme.typography.labelMedium,
                color = c.sagittalTeal
            )
            Text(
                text = "Left",
                style = MaterialTheme.typography.labelMedium,
                color = c.contralateralAmber
            )
        }
    }
}

@Composable
private fun TwoPhoneViewportOverlayCard(
    twoPhone: TwoPhoneUiState,
    onStartHub: () -> Unit,
    onStartGuestScan: () -> Unit,
    onSubmitGuestUuid: (String) -> Unit,
    onResetTwoPhone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    val context = LocalContext.current
    var manualUuid by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .widthIn(max = 390.dp)
            .fillMaxWidth()
            .testTag("two_phone_card")
            .clip(RoundedCornerShape(16.dp))
            .background(c.surfacePanel.copy(alpha = 0.96f))
            .border(1.dp, c.sagittalTeal.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Two-phone 3D triangulation",
                style = MaterialTheme.typography.titleMedium,
                color = c.inkPrimary
            )
            if (twoPhone.stage != TwoPhoneStage.IDLE) {
                TextButton(
                    onClick = onResetTwoPhone,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("Reset", color = c.inkSecondary)
                }
            }
        }

        Text(
            text = twoPhone.statusText,
            style = MaterialTheme.typography.bodySmall,
            color = if (twoPhone.stage == TwoPhoneStage.ERROR) c.recordingSignal else c.inkSecondary,
            textAlign = TextAlign.Center
        )

        when (twoPhone.stage) {
            TwoPhoneStage.IDLE -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onStartHub,
                        colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("btn_start_hub")
                    ) {
                        Icon(Icons.Default.QrCode2, contentDescription = null, tint = c.onAccent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Start as hub", color = c.onAccent)
                    }
                    OutlinedButton(
                        onClick = onStartGuestScan,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("btn_scan_qr")
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = c.sagittalTeal, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Scan hub QR", color = c.inkPrimary)
                    }
                }
            }

            TwoPhoneStage.HUB_SHOWING_QR -> {
                twoPhone.qrBitmap?.let { bmp ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
                            .padding(8.dp)
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Trial pairing QR code",
                            modifier = Modifier.size(164.dp)
                        )
                    }
                }
                twoPhone.trialId?.let { fullId ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.elevatedSurface, RoundedCornerShape(8.dp))
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("KineticCap trialId", fullId))
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Trial ID: $fullId",
                            style = TabularTelemetryStyle.copy(fontSize = 11.sp, color = c.inkPrimary),
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy trial UUID",
                            tint = c.sagittalTeal,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            TwoPhoneStage.GUEST_SCANNING_QR -> {
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .border(2.dp, c.sagittalTeal, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Align QR inside frame",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = manualUuid,
                        onValueChange = { manualUuid = it },
                        label = { Text("Or paste trial UUID") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onSubmitGuestUuid(manualUuid) },
                        colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Join", color = c.onAccent)
                    }
                }
            }

            else -> {
                if (twoPhone.shortTrialId.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .background(c.elevatedSurface, RoundedCornerShape(8.dp))
                            .border(1.dp, c.hairline, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Trial ${twoPhone.shortTrialId}  (${twoPhone.role.name.lowercase(Locale.US)})",
                            style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = c.trackingLocked)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MovementPresetStrip(
    activePreset: SimulatedMovementPreset,
    onSelectPreset: (SimulatedMovementPreset) -> Unit
) {
    val c = KineticTheme.colors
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
                        if (selected) c.sagittalTeal.copy(alpha = 0.16f)
                        else c.elevatedSurface
                    )
                    .border(
                        width = 1.dp,
                        color = if (selected) c.sagittalTeal else c.hairline,
                        shape = RoundedCornerShape(6.dp)
                    )
                    .clickable { onSelectPreset(preset) }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = preset.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) c.inkPrimary else c.inkSecondary
                )
            }
        }
    }
}

@Composable
private fun PortraitCaptureControlDock(
    uiState: MocapUiState,
    live: () -> LiveCaptureState,
    onToggleRecording: () -> Unit,
    onSelectPreset: (SimulatedMovementPreset) -> Unit,
    onLinearZoom: (Float) -> Unit
) {
    val c = KineticTheme.colors
    val angles = live().viewport.frame?.jointAngles ?: JointAngles()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surfacePanel)
            .border(1.dp, c.hairline)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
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
            color = c.inkSecondary,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        MovementPresetStrip(
            activePreset = uiState.activePreset,
            onSelectPreset = onSelectPreset
        )

        ZoomRow(
            zoom = uiState.cameraZoom,
            lockedForTwoPhone = uiState.twoPhone.locksBackWidestZoom,
            onLinearZoom = onLinearZoom
        )

        RecordTriggerButton(
            isRecording = uiState.isRecording,
            isArmedWaitingPeer = uiState.twoPhone.stage == TwoPhoneStage.WAITING_PEER_START && uiState.twoPhone.localReadyToStart,
            onClick = onToggleRecording,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
    }
}

@Composable
private fun LandscapeInstrumentSidePanel(
    uiState: MocapUiState,
    live: () -> LiveCaptureState,
    onSwitchCamera: () -> Unit,
    onSelectModelChoice: (PoseModelChoice) -> Unit,
    onToggleRecording: () -> Unit,
    onSelectPreset: (SimulatedMovementPreset) -> Unit,
    onLinearZoom: (Float) -> Unit,
    onSelectRigMode: (CaptureRigMode) -> Unit,
    onCycleTheme: () -> Unit,
    onOpenTutorial: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    val angles = live().viewport.frame?.jointAngles ?: JointAngles()

    Column(
        modifier = modifier
            .background(c.surfacePanel)
            .border(1.dp, c.hairline)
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
                value = String.format(Locale.US, "%.0f fps", live().telemetry.currentFps),
                accent = c.trackingLocked
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = onOpenTutorial, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.School, contentDescription = "Open setup tour", tint = c.sagittalTeal)
                }
                IconButton(onClick = onCycleTheme, modifier = Modifier.size(32.dp)) {
                    val icon = when (uiState.settings.themePreference) {
                        ThemePreference.DARK -> Icons.Default.DarkMode
                        ThemePreference.LIGHT -> Icons.Default.LightMode
                        ThemePreference.SYSTEM -> Icons.Default.BrightnessAuto
                    }
                    Icon(icon, contentDescription = "Switch appearance theme", tint = c.inkPrimary)
                }
                IconButton(
                    onClick = onSwitchCamera,
                    enabled = !uiState.twoPhone.locksBackWidestZoom,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Cameraswitch,
                        contentDescription = "Switch front and rear camera",
                        tint = if (uiState.twoPhone.locksBackWidestZoom) c.inkSecondary.copy(alpha = 0.4f) else c.inkPrimary
                    )
                }
            }
        }

        RigModeSegmentedToggle(
            activeMode = uiState.twoPhone.rigMode,
            enabled = !uiState.isRecording,
            onSelectMode = onSelectRigMode,
            modifier = Modifier.fillMaxWidth()
        )

        QuickEngineSelectorRow(
            activeModel = uiState.settings.modelChoice,
            onSelectModelChoice = onSelectModelChoice,
            modifier = Modifier.fillMaxWidth()
        )

        MovementPresetStrip(
            activePreset = uiState.activePreset,
            onSelectPreset = onSelectPreset
        )

        ZoomRow(
            zoom = uiState.cameraZoom,
            lockedForTwoPhone = uiState.twoPhone.locksBackWidestZoom,
            onLinearZoom = onLinearZoom
        )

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
            RecordTriggerButton(
                isRecording = uiState.isRecording,
                isArmedWaitingPeer = uiState.twoPhone.stage == TwoPhoneStage.WAITING_PEER_START && uiState.twoPhone.localReadyToStart,
                onClick = onToggleRecording
            )
        }
    }
}

@Composable
private fun ZoomRow(
    zoom: CameraZoom,
    lockedForTwoPhone: Boolean,
    onLinearZoom: (Float) -> Unit
) {
    val c = KineticTheme.colors
    Column(modifier = Modifier.fillMaxWidth().testTag("camera_zoom")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Wide",
                style = MaterialTheme.typography.bodySmall,
                color = c.inkSecondary
            )
            Text(
                text = when {
                    lockedForTwoPhone -> "Widest view (locked for 3D)"
                    !zoom.canZoom -> "Fixed lens"
                    zoom.isWidest -> "Widest view"
                    else -> String.format(Locale.US, "%.1f×", zoom.ratio)
                },
                style = MaterialTheme.typography.bodySmall,
                color = c.inkPrimary
            )
        }
        Slider(
            value = if (lockedForTwoPhone) 0f else zoom.linear.coerceIn(0f, 1f),
            onValueChange = onLinearZoom,
            enabled = zoom.canZoom && !lockedForTwoPhone,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = c.sagittalTeal,
                activeTrackColor = c.sagittalTeal,
                inactiveTrackColor = c.elevatedSurface
            )
        )
    }
}

@Composable
private fun KneeHero(rightDeg: Float, leftDeg: Float) {
    val c = KineticTheme.colors
    val useRight = kotlin.math.abs(rightDeg) >= kotlin.math.abs(leftDeg)
    val shown = cleanZeroDeg(if (useRight) rightDeg else leftDeg)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (useRight) "Right knee" else "Left knee",
            style = MaterialTheme.typography.bodyMedium,
            color = c.inkSecondary
        )
        Text(
            text = "${shown.toInt()}°",
            style = AngleHeroStyle,
            color = if (useRight) c.sagittalTeal else c.contralateralAmber
        )
        Text(
            text = String.format(
                Locale.US,
                "Right %.0f°    Left %.0f°",
                cleanZeroDeg(rightDeg),
                cleanZeroDeg(leftDeg)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = c.inkSecondary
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
    val c = KineticTheme.colors
    Column(
        modifier = modifier
            .background(c.elevatedSurface, RoundedCornerShape(8.dp))
            .border(1.dp, c.hairline, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = c.inkSecondary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = String.format(Locale.US, "R %.0f°", cleanZeroDeg(rightDeg)),
                style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = c.sagittalTeal)
            )
            Text(
                text = String.format(Locale.US, "L %.0f°", cleanZeroDeg(leftDeg)),
                style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = c.contralateralAmber)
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
    modifier: Modifier = Modifier,
    unit: String = "°"
) {
    val c = KineticTheme.colors
    Column(
        modifier = modifier
            .background(c.elevatedSurface, RoundedCornerShape(8.dp))
            .border(1.dp, c.hairline, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = c.inkSecondary
        )
        Text(
            text = String.format(Locale.US, "%.0f%s", cleanZeroDeg(value), unit),
            style = TabularTelemetryStyle.copy(fontSize = 14.sp, color = c.inkPrimary)
        )
    }
}

@Composable
private fun RecordTriggerButton(
    isRecording: Boolean,
    isArmedWaitingPeer: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    val label = when {
        isRecording -> "Save"
        isArmedWaitingPeer -> "Armed"
        else -> "Record"
    }
    val containerColor = when {
        isRecording -> c.recordingSignal
        isArmedWaitingPeer -> c.cautionGold
        else -> c.inkPrimary
    }
    val iconTint = when {
        isRecording -> Color.White
        isArmedWaitingPeer -> Color(0xFF1E1403)
        else -> c.canvasBg
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(containerColor = containerColor),
            shape = CircleShape,
            modifier = Modifier
                .size(72.dp)
                .semantics { contentDescription = label },
            contentPadding = PaddingValues(0.dp)
        ) {
            Icon(
                imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = label,
            color = c.inkPrimary,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}
