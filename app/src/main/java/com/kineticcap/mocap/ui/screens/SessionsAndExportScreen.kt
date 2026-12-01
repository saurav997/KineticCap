package com.kineticcap.mocap.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.data.ExportFormat
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.ui.MocapUiState
import com.kineticcap.mocap.ui.components.KinematicsWaveformChart
import com.kineticcap.mocap.ui.components.PoseGoniometerCanvas
import com.kineticcap.mocap.ui.components.WaveformJointChannel
import com.kineticcap.mocap.ui.theme.KineticPalette
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import java.util.Locale

@Composable
fun SessionsAndExportScreen(
    uiState: MocapUiState,
    onSelectSession: (CaptureSession) -> Unit,
    onDeleteSession: (CaptureSession) -> Unit,
    onTogglePlayback: () -> Unit,
    onScrubFrame: (Int) -> Unit,
    onExportSession: (CaptureSession, ExportFormat) -> Unit,
    onProcessViaBackend: (CaptureSession) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedChannel by remember { mutableStateOf(WaveformJointChannel.KNEE_FLEXION) }
    val activeSession = uiState.selectedSession

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(KineticPalette.ObsidianSlate)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Session playback & OpenSim export",
            style = MaterialTheme.typography.headlineSmall,
            color = KineticPalette.CalibrationChalk
        )

        // Session Library Strip
        if (uiState.sessions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KineticPalette.GoniometerPanel, RoundedCornerShape(10.dp))
                    .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(10.dp))
                    .padding(20.dp)
            ) {
                Text(
                    text = "No recorded sessions yet. Open Capture and record a movement trial to inspect joint waveforms and export TRC, MOT, BVH, CSV, or JSON files.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = KineticPalette.MutedSteel
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                uiState.sessions.forEach { session ->
                    val isSelected = session.id == activeSession?.id
                    SessionCardChip(
                        session = session,
                        selected = isSelected,
                        onClick = { onSelectSession(session) },
                        onDelete = { onDeleteSession(session) }
                    )
                }
            }
        }

        if (activeSession != null && activeSession.frames.isNotEmpty()) {
            val safeIdx = uiState.playbackFrameIndex.coerceIn(0, activeSession.frames.size - 1)
            val currentFrame = activeSession.frames[safeIdx]
            val summary = activeSession.summaryMetrics

            // Skeleton Replay Viewport + Scrubber
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KineticPalette.GoniometerPanel, RoundedCornerShape(10.dp))
                    .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = activeSession.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = KineticPalette.CalibrationChalk
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "%d frames at %.1f fps   Symmetry %.0f%%   Reps %d",
                                activeSession.frameCount,
                                activeSession.fps,
                                summary.kneeRomSymmetryPct,
                                summary.detectedReps
                            ),
                            style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = KineticPalette.MutedSteel)
                        )
                    }

                    Button(
                        onClick = onTogglePlayback,
                        colors = ButtonDefaults.buttonColors(containerColor = KineticPalette.SagittalTeal)
                    ) {
                        Icon(
                            imageVector = if (uiState.isPlayingBack) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = KineticPalette.ObsidianSlate
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (uiState.isPlayingBack) "Pause" else "Replay",
                            color = KineticPalette.ObsidianSlate
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .background(KineticPalette.ObsidianSlate, RoundedCornerShape(8.dp))
                        .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(8.dp))
                ) {
                    PoseGoniometerCanvas(
                        poseFrame = currentFrame,
                        sourceWidth = activeSession.frameWidth.coerceAtLeast(1),
                        sourceHeight = activeSession.frameHeight.coerceAtLeast(1),
                        showGoniometerArcs = true,
                        show43Markers = uiState.settings.show43DenseMarkers,
                        showBackdropGrid = true,
                        modifier = Modifier.fillMaxSize()
                    )

                    Text(
                        text = String.format(
                            Locale.US,
                            "Frame %d / %d",
                            safeIdx + 1,
                            activeSession.frames.size
                        ),
                        style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = KineticPalette.MutedSteel),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                    )
                }

                if (activeSession.frames.size > 1) {
                    Slider(
                        value = safeIdx.toFloat(),
                        onValueChange = { onScrubFrame(it.toInt()) },
                        valueRange = 0f..(activeSession.frames.size - 1).toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = KineticPalette.SagittalTeal,
                            activeTrackColor = KineticPalette.SagittalTeal
                        )
                    )
                }

                // Peak ROM & Symmetry clinical summary row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = String.format(
                            Locale.US,
                            "Peak knee: R %.0f° / L %.0f°",
                            summary.peakKneeFlexionRight,
                            summary.peakKneeFlexionLeft
                        ),
                        style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = KineticPalette.SagittalTeal)
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Peak hip: R %.0f° / L %.0f°",
                            summary.peakHipFlexionRight,
                            summary.peakHipFlexionLeft
                        ),
                        style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = KineticPalette.ContralateralAmber)
                    )
                }
            }

            // Channel Selector + Waveform Plot
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WaveformJointChannel.entries.forEach { ch ->
                    val chosen = ch == selectedChannel
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (chosen) KineticPalette.SagittalTeal.copy(alpha = 0.22f)
                                else KineticPalette.GoniometerPanel
                            )
                            .border(
                                1.dp,
                                if (chosen) KineticPalette.SagittalTeal else KineticPalette.PanelHairline,
                                RoundedCornerShape(6.dp)
                            )
                            .clickable { selectedChannel = ch }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = ch.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (chosen) KineticPalette.CalibrationChalk else KineticPalette.MutedSteel
                        )
                    }
                }
            }

            KinematicsWaveformChart(
                frames = activeSession.frames,
                selectedChannel = selectedChannel,
                currentFrameIndex = safeIdx,
                onScrubFrame = onScrubFrame
            )

            // Export Studio (TRC, MOT, BVH, CSV, JSON + Optional Offline FastAPI Server)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(KineticPalette.GoniometerPanel, RoundedCornerShape(10.dp))
                    .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(10.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Export biomechanics files",
                    style = MaterialTheme.typography.titleMedium,
                    color = KineticPalette.CalibrationChalk
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "Trajectories are smoothed with a zero-lag 4th-order Butterworth filter (%.1f Hz cutoff) before export.",
                        uiState.settings.butterworthExportCutoffHz
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = KineticPalette.MutedSteel
                )

                ExportFormat.entries.forEach { format ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(KineticPalette.ElevatedInstrument, RoundedCornerShape(8.dp))
                            .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = format.label,
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                                color = KineticPalette.CalibrationChalk
                            )
                            Text(
                                text = format.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = KineticPalette.MutedSteel
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = { onExportSession(activeSession, format) },
                            colors = ButtonDefaults.buttonColors(containerColor = KineticPalette.SagittalTeal)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                tint = KineticPalette.ObsidianSlate
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Export .${format.extension}",
                                color = KineticPalette.ObsidianSlate
                            )
                        }
                    }
                }

                // Self-hosted FastAPI / Pose2Sim Server Refinement Action
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(KineticPalette.ElevatedInstrument, RoundedCornerShape(8.dp))
                        .border(1.dp, KineticPalette.ContralateralAmber.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Offline FastAPI / OpenSim server",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                            color = KineticPalette.CalibrationChalk
                        )
                        Text(
                            text = "Send trial to ${uiState.settings.backendServerUrl} for desktop Butterworth & IK refinement",
                            style = MaterialTheme.typography.bodySmall,
                            color = KineticPalette.MutedSteel
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = { onProcessViaBackend(activeSession) },
                        enabled = !uiState.isProcessingBackend,
                        colors = ButtonDefaults.buttonColors(containerColor = KineticPalette.ContralateralAmber)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudSync,
                            contentDescription = null,
                            tint = KineticPalette.ObsidianSlate
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (uiState.isProcessingBackend) "Sending..." else "Process on server",
                            color = KineticPalette.ObsidianSlate
                        )
                    }
                }

                // Inline File Integrity Preview
                if (uiState.lastExportPreviewSnippet != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(KineticPalette.ObsidianSlate, RoundedCornerShape(8.dp))
                            .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Generated file preview: ${uiState.lastExportPreviewTitle.orEmpty()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = KineticPalette.TrackingLocked
                        )
                        Text(
                            text = uiState.lastExportPreviewSnippet,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = KineticPalette.MutedSteel,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionCardChip(
    session: CaptureSession,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) KineticPalette.ElevatedInstrument else KineticPalette.GoniometerPanel)
            .border(
                width = 1.dp,
                color = if (selected) KineticPalette.SagittalTeal else KineticPalette.PanelHairline,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = session.title,
                style = MaterialTheme.typography.labelMedium,
                color = KineticPalette.CalibrationChalk
            )
            Text(
                text = String.format(Locale.US, "%.1fs   %d frames", session.durationMs / 1000f, session.frameCount),
                style = TabularTelemetryStyle.copy(fontSize = 11.sp, color = KineticPalette.MutedSteel)
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = "Delete session ${session.title}",
                tint = KineticPalette.MutedSteel
            )
        }
    }
}
