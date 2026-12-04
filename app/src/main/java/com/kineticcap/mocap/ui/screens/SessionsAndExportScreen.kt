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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.data.ExportFormat
import com.kineticcap.mocap.export.ArmatureExportConfig
import com.kineticcap.mocap.domain.model.CaptureSession
import com.kineticcap.mocap.domain.model.Reconstruction
import com.kineticcap.mocap.ui.MocapUiState
import com.kineticcap.mocap.ui.components.KinematicsWaveformChart
import com.kineticcap.mocap.ui.components.PoseGoniometerCanvas
import com.kineticcap.mocap.ui.components.PoseViewport
import com.kineticcap.mocap.ui.components.WaveformJointChannel
import com.kineticcap.mocap.ui.theme.KineticTheme
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import java.util.Locale

@Composable
fun SessionsAndExportScreen(
    uiState: MocapUiState,
    playbackIndex: Int,
    onSelectSession: (CaptureSession) -> Unit,
    onDeleteSession: (CaptureSession) -> Unit,
    onTogglePlayback: () -> Unit,
    onScrubFrame: (Int) -> Unit,
    onExportSession: (CaptureSession, ExportFormat, ArmatureExportConfig?) -> Unit,
    onProcessViaBackend: (CaptureSession) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = KineticTheme.colors
    var selectedChannel by remember { mutableStateOf(WaveformJointChannel.KNEE_FLEXION) }
    val activeSession = uiState.selectedSession

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(c.canvasBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Sessions",
            style = MaterialTheme.typography.headlineSmall,
            color = c.inkPrimary
        )

        if (uiState.sessions.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surfacePanel, RoundedCornerShape(12.dp))
                    .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
                    .padding(20.dp)
            ) {
                Text(
                    text = "Nothing saved yet. Record a movement and it will show up here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkSecondary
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

        if (activeSession != null && activeSession.frames.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surfacePanel, RoundedCornerShape(12.dp))
                    .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = activeSession.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.inkPrimary
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "Synced metadata from another device (%d frames at %.1f fps, peak knee R %.0f° / L %.0f°). Full pose frames stay on the device that recorded them.",
                        activeSession.frameCount,
                        activeSession.fps,
                        activeSession.summaryMetrics.peakKneeFlexionRight,
                        activeSession.summaryMetrics.peakKneeFlexionLeft
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkSecondary
                )
            }
        }

        if (activeSession != null && activeSession.frames.isNotEmpty()) {
            val safeIdx = playbackIndex.coerceIn(0, activeSession.frames.size - 1)
            val currentFrame = activeSession.frames[safeIdx]
            val summary = activeSession.summaryMetrics

            Column(
                modifier = Modifier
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeSession.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = c.inkPrimary
                        )
                        val modeLabel = if (activeSession.reconstruction == Reconstruction.TwoPhoneDlt) {
                            "Two-phone DLT 3D"
                        } else {
                            activeSession.modelName
                        }
                        Text(
                            text = String.format(
                                Locale.US,
                                "%s   %d frames at %.1f fps   Symmetry %.0f%%",
                                modeLabel,
                                activeSession.frameCount,
                                activeSession.fps,
                                summary.kneeRomSymmetryPct
                            ),
                            style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = c.inkSecondary)
                        )
                    }

                    Button(
                        onClick = onTogglePlayback,
                        colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = if (uiState.isPlayingBack) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = c.onAccent
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (uiState.isPlayingBack) "Pause" else "Replay",
                            color = c.onAccent
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clipToBounds()
                        .background(c.viewportWell, RoundedCornerShape(14.dp))
                        .border(1.dp, c.hairline, RoundedCornerShape(14.dp))
                ) {
                    PoseGoniometerCanvas(
                        viewport = {
                            PoseViewport(
                                frame = currentFrame,
                                frameWidth = activeSession.frameWidth.coerceAtLeast(1),
                                frameHeight = activeSession.frameHeight.coerceAtLeast(1)
                            )
                        },
                        showGoniometerArcs = true,
                        show43Markers = false,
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
                        style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = c.inkSecondary),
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
                            thumbColor = c.sagittalTeal,
                            activeTrackColor = c.sagittalTeal,
                            inactiveTrackColor = c.elevatedSurface
                        )
                    )
                }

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
                        style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = c.sagittalTeal)
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Peak hip: R %.0f° / L %.0f°",
                            summary.peakHipFlexionRight,
                            summary.peakHipFlexionLeft
                        ),
                        style = TabularTelemetryStyle.copy(fontSize = 12.sp, color = c.contralateralAmber)
                    )
                }
            }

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
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (chosen) c.sagittalTeal.copy(alpha = 0.16f)
                                else c.surfacePanel
                            )
                            .border(
                                1.dp,
                                if (chosen) c.sagittalTeal else c.hairline,
                                RoundedCornerShape(8.dp)
                            )
                            .clickable { selectedChannel = ch }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = ch.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (chosen) c.inkPrimary else c.inkSecondary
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

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surfacePanel, RoundedCornerShape(12.dp))
                    .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ArmatureExportCard(
                    session = activeSession,
                    onExport = { format, config -> onExportSession(activeSession, format, config) }
                )
                if (uiState.statusBannerMessage != null) {
                    Text(
                        text = uiState.statusBannerMessage,
                        modifier = Modifier.testTag("export_status_banner"),
                        style = MaterialTheme.typography.bodySmall,
                        color = c.inkPrimary
                    )
                }
                Text(
                    text = "Export biomechanics files",
                    style = MaterialTheme.typography.titleMedium,
                    color = c.inkPrimary
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "Trajectories are smoothed with a zero-lag 4th-order Butterworth filter (%.1f Hz cutoff) before export.",
                        uiState.settings.butterworthExportCutoffHz
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.inkSecondary
                )

                ExportFormat.entries.filter { !it.isBinary && it != ExportFormat.BVH && it != ExportFormat.RIG_JSON }.forEach { format ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.elevatedSurface, RoundedCornerShape(10.dp))
                            .border(1.dp, c.hairline, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = format.label,
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                                color = c.inkPrimary
                            )
                            Text(
                                text = format.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = c.inkSecondary
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = { onExportSession(activeSession, format, null) },
                            colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                tint = c.onAccent
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Export .${format.extension}",
                                color = c.onAccent
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.elevatedSurface, RoundedCornerShape(10.dp))
                        .border(1.dp, c.contralateralAmber.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Offline FastAPI / OpenSim server",
                            style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                            color = c.inkPrimary
                        )
                        Text(
                            text = "Send trial to ${uiState.settings.backendServerUrl} for desktop Butterworth & IK refinement",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.inkSecondary
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = { onProcessViaBackend(activeSession) },
                        enabled = !uiState.isProcessingBackend,
                        colors = ButtonDefaults.buttonColors(containerColor = c.contralateralAmber),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudSync,
                            contentDescription = null,
                            tint = c.onAccent
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (uiState.isProcessingBackend) "Sending..." else "Process on server",
                            color = c.onAccent
                        )
                    }
                }

                if (uiState.lastExportPreviewSnippet != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.viewportWell, RoundedCornerShape(8.dp))
                            .border(1.dp, c.hairline, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Generated file preview: ${uiState.lastExportPreviewTitle.orEmpty()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = c.trackingLocked
                        )
                        Text(
                            text = uiState.lastExportPreviewSnippet,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = c.inkSecondary,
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
    val c = KineticTheme.colors
    val is3d = session.reconstruction == Reconstruction.TwoPhoneDlt
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) c.elevatedSurface else c.surfacePanel)
            .border(
                width = 1.dp,
                color = if (selected) c.sagittalTeal else c.hairline,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(
                text = session.title,
                style = MaterialTheme.typography.labelMedium,
                color = c.inkPrimary
            )
            val suffix = if (is3d) "  3D DLT" else ""
            val qc = if (session.qcReasons.isEmpty()) "" else "   ${session.qcReasons.joinToString(", ")}"
            Text(
                text = String.format(Locale.US, "%.1fs   %d frames%s%s", session.durationMs / 1000f, session.frameCount, suffix, qc),
                style = TabularTelemetryStyle.copy(
                    fontSize = 11.sp,
                    color = if (is3d) c.sagittalTeal else c.inkSecondary
                )
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = "Delete session ${session.title}",
                tint = c.inkSecondary
            )
        }
    }
}

@Composable
private fun ArmatureExportCard(
    session: CaptureSession,
    onExport: (ExportFormat, ArmatureExportConfig) -> Unit
) {
    val c = KineticTheme.colors
    var height by remember { mutableStateOf(session.calibration.subjectHeightCm.coerceIn(110f, 230f)) }
    var format by remember { mutableStateOf(ExportFormat.GLB) }
    val choices = listOf(ExportFormat.GLB, ExportFormat.BVH, ExportFormat.RIG_JSON)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surfacePanel, RoundedCornerShape(12.dp))
            .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("3D armature and Blender export", style = MaterialTheme.typography.titleMedium, color = c.inkPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { choice ->
                val chosen = choice == format
                Text(
                    text = when (choice) {
                        ExportFormat.GLB -> "glTF/GLB (Recommended)"
                        ExportFormat.BVH -> "BVH"
                        else -> "Rig JSON"
                    },
                    modifier = Modifier
                        .testTag("armature_format_${choice.name}")
                        .clickable { format = choice }
                        .background(if (chosen) c.sagittalTeal else c.elevatedSurface, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    color = if (chosen) c.onAccent else c.inkSecondary,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
        Text(
            text = "Subject height %.0f cm".format(height),
            modifier = Modifier.testTag("export_height_cm_input"),
            color = c.inkPrimary,
            style = MaterialTheme.typography.bodyMedium
        )
        Slider(
            value = height,
            onValueChange = { height = it },
            valueRange = 110f..230f,
            colors = SliderDefaults.colors(thumbColor = c.sagittalTeal, activeTrackColor = c.sagittalTeal)
        )
        Button(
            onClick = {
                onExport(format, ArmatureExportConfig(subjectHeightCm = height))
            },
            modifier = Modifier.testTag("btn_export_armature"),
            colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal),
            shape = RoundedCornerShape(10.dp)
        ) {
            Text("Export and share .${format.extension}", color = c.onAccent)
        }
    }
}
