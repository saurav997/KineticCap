package com.kineticcap.mocap.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.domain.model.CaptureQuality
import com.kineticcap.mocap.domain.model.HardwareDelegate
import com.kineticcap.mocap.domain.model.PipelineSettings
import com.kineticcap.mocap.domain.model.PoseModelChoice
import com.kineticcap.mocap.ui.MocapUiState
import com.kineticcap.mocap.ui.theme.KineticPalette
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import java.util.Locale

@Composable
fun SettingsScreen(
    uiState: MocapUiState,
    onUpdateSettings: (PipelineSettings) -> Unit,
    onUpdateAnthropometrics: (heightCm: Float, massKg: Float) -> Unit,
    onPickOnnxModelFile: () -> Unit,
    onCreateAccount: (String, String) -> Unit = { _, _ -> },
    onSignIn: (String, String) -> Unit = { _, _ -> },
    onSignOut: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val s = uiState.settings
    val cal = uiState.calibration

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(KineticPalette.ObsidianSlate)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineSmall,
            color = KineticPalette.CalibrationChalk
        )
        Text(
            text = uiState.syncStatusLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = KineticPalette.CalibrationChalk
        )
        SettingsSectionCard(title = "Account") {
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Email") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onCreateAccount(email, password) }) { Text("Create account") }
                TextButton(onClick = { onSignIn(email, password) }) { Text("Sign in") }
                TextButton(onClick = onSignOut) { Text("Sign out") }
            }
        }

        // Subject Anthropometrics Quick Control (synced with CalibrationProfile)
        SettingsSectionCard(title = "Subject anthropometrics") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Subject standing height", style = MaterialTheme.typography.bodyMedium, color = KineticPalette.MutedSteel)
                Text(
                    String.format(Locale.US, "%.0f cm", cal.subjectHeightCm),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = KineticPalette.SagittalTeal)
                )
            }
            Slider(
                value = cal.subjectHeightCm,
                onValueChange = { onUpdateAnthropometrics(it, cal.subjectMassKg) },
                valueRange = 120f..215f,
                colors = SliderDefaults.colors(thumbColor = KineticPalette.SagittalTeal, activeTrackColor = KineticPalette.SagittalTeal)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Subject body mass", style = MaterialTheme.typography.bodyMedium, color = KineticPalette.MutedSteel)
                Text(
                    String.format(Locale.US, "%.0f kg", cal.subjectMassKg),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = KineticPalette.ContralateralAmber)
                )
            }
            Slider(
                value = cal.subjectMassKg,
                onValueChange = { onUpdateAnthropometrics(cal.subjectHeightCm, it) },
                valueRange = 35f..150f,
                colors = SliderDefaults.colors(thumbColor = KineticPalette.ContralateralAmber, activeTrackColor = KineticPalette.ContralateralAmber)
            )
        }

        // Pose Estimator Model Selection
        SettingsSectionCard(title = "On-device pose estimator") {
            PoseModelChoice.entries.forEach { choice ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdateSettings(s.copy(modelChoice = choice)) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = s.modelChoice == choice,
                        onClick = { onUpdateSettings(s.copy(modelChoice = choice)) },
                        colors = RadioButtonDefaults.colors(selectedColor = KineticPalette.SagittalTeal)
                    )
                    Column(modifier = Modifier.padding(start = 6.dp)) {
                        Text(
                            text = choice.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = KineticPalette.CalibrationChalk
                        )
                        Text(
                            text = choice.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = KineticPalette.MutedSteel
                        )
                    }
                }
            }

            Button(
                onClick = onPickOnnxModelFile,
                colors = ButtonDefaults.buttonColors(containerColor = KineticPalette.ElevatedInstrument),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, KineticPalette.SagittalTeal, RoundedCornerShape(20.dp))
            ) {
                Text(
                    text = "Import local .onnx or .task pose model",
                    color = KineticPalette.SagittalTeal
                )
            }
        }

        // Hardware Acceleration & Camera Stream
        SettingsSectionCard(title = "Hardware acceleration & camera") {
            Text(
                text = "Execution delegate",
                style = MaterialTheme.typography.labelMedium,
                color = KineticPalette.MutedSteel
            )
            HardwareDelegate.entries.forEach { del ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdateSettings(s.copy(delegate = del)) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = s.delegate == del,
                        onClick = { onUpdateSettings(s.copy(delegate = del)) },
                        colors = RadioButtonDefaults.colors(selectedColor = KineticPalette.SagittalTeal)
                    )
                    Text(
                        text = del.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = KineticPalette.CalibrationChalk
                    )
                }
            }

            Text(
                text = "Camera capture preset",
                style = MaterialTheme.typography.labelMedium,
                color = KineticPalette.MutedSteel,
                modifier = Modifier.padding(top = 6.dp)
            )
            CaptureQuality.entries.forEach { q ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdateSettings(s.copy(captureQuality = q)) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = s.captureQuality == q,
                        onClick = { onUpdateSettings(s.copy(captureQuality = q)) },
                        colors = RadioButtonDefaults.colors(selectedColor = KineticPalette.ContralateralAmber)
                    )
                    Text(
                        text = q.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = KineticPalette.CalibrationChalk
                    )
                }
            }
        }

        // Signal Filtering, 43-Marker Enhancer & Overlay Controls
        SettingsSectionCard(title = "Signal filtering & marker augmentation") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("1€ real-time min cutoff", style = MaterialTheme.typography.bodyMedium, color = KineticPalette.MutedSteel)
                Text(
                    String.format(Locale.US, "%.2f Hz", s.oneEuroMinCutoffHz),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = KineticPalette.SagittalTeal)
                )
            }
            Slider(
                value = s.oneEuroMinCutoffHz,
                onValueChange = { onUpdateSettings(s.copy(oneEuroMinCutoffHz = it)) },
                valueRange = 0.4f..4.0f,
                colors = SliderDefaults.colors(thumbColor = KineticPalette.SagittalTeal, activeTrackColor = KineticPalette.SagittalTeal)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Butterworth offline export cutoff", style = MaterialTheme.typography.bodyMedium, color = KineticPalette.MutedSteel)
                Text(
                    String.format(Locale.US, "%.1f Hz", s.butterworthExportCutoffHz),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = KineticPalette.ContralateralAmber)
                )
            }
            Slider(
                value = s.butterworthExportCutoffHz,
                onValueChange = { onUpdateSettings(s.copy(butterworthExportCutoffHz = it)) },
                valueRange = 2.0f..14.0f,
                colors = SliderDefaults.colors(thumbColor = KineticPalette.ContralateralAmber, activeTrackColor = KineticPalette.ContralateralAmber)
            )

            ToggleRow(
                label = "Synthesize 43 OpenCap anatomical markers",
                checked = s.enable43MarkerAugmenter,
                onCheckedChange = { onUpdateSettings(s.copy(enable43MarkerAugmenter = it)) }
            )
            ToggleRow(
                label = "Render joint goniometer sector arcs",
                checked = s.showGoniometerArcs,
                onCheckedChange = { onUpdateSettings(s.copy(showGoniometerArcs = it)) }
            )
            ToggleRow(
                label = "Overlay dense 43-marker cloud on viewport",
                checked = s.show43DenseMarkers,
                onCheckedChange = { onUpdateSettings(s.copy(show43DenseMarkers = it)) }
            )
            ToggleRow(
                label = "Automatic thermal throttling guard (>5 min sessions)",
                checked = s.enableThermalGuard,
                onCheckedChange = { onUpdateSettings(s.copy(enableThermalGuard = it)) }
            )
        }

        // Optional Offline FastAPI / Pose2Sim Server
        SettingsSectionCard(title = "Optional offline FastAPI / Pose2Sim server") {
            Text(
                text = "Used only when explicitly sending recorded sessions from the Sessions screen to your local desktop OpenSim/Pose2Sim service (use http://127.0.0.1:8000 with `adb reverse tcp:8000 tcp:8000` over USB, or your PC LAN IP). All default processing runs strictly on-device.",
                style = MaterialTheme.typography.bodySmall,
                color = KineticPalette.MutedSteel
            )
            OutlinedTextField(
                value = s.backendServerUrl,
                onValueChange = { onUpdateSettings(s.copy(backendServerUrl = it)) },
                label = { Text("Self-hosted FastAPI endpoint") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KineticPalette.GoniometerPanel, RoundedCornerShape(10.dp))
            .border(1.dp, KineticPalette.PanelHairline, RoundedCornerShape(10.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = KineticPalette.CalibrationChalk
        )
        content()
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = KineticPalette.CalibrationChalk,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = KineticPalette.ObsidianSlate,
                checkedTrackColor = KineticPalette.SagittalTeal
            )
        )
    }
}
