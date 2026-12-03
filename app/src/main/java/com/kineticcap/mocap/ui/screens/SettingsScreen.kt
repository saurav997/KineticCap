package com.kineticcap.mocap.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kineticcap.mocap.domain.model.CaptureQuality
import com.kineticcap.mocap.domain.model.HardwareDelegate
import com.kineticcap.mocap.domain.model.PipelineSettings
import com.kineticcap.mocap.domain.model.PoseModelChoice
import com.kineticcap.mocap.domain.model.ThemePreference
import com.kineticcap.mocap.ui.MocapUiState
import com.kineticcap.mocap.ui.theme.KineticTheme
import com.kineticcap.mocap.ui.theme.TabularTelemetryStyle
import java.util.Locale

@Composable
fun SettingsScreen(
    uiState: MocapUiState,
    onUpdateSettings: (PipelineSettings) -> Unit,
    onUpdateAnthropometrics: (heightCm: Float, massKg: Float) -> Unit,
    onPickOnnxModelFile: () -> Unit,
    modifier: Modifier = Modifier,
    onStartInteractiveTutorial: () -> Unit = {},
    onCreateAccount: (String, String) -> Unit = { _, _ -> },
    onSignIn: (String, String) -> Unit = { _, _ -> },
    onSignInWithGoogle: () -> Unit = {},
    onSignOut: () -> Unit = {}
) {
    val c = KineticTheme.colors
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val s = uiState.settings
    val cal = uiState.calibration

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(c.canvasBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineSmall,
            color = c.inkPrimary
        )

        // 1. Appearance (Light / Dark / System) & Guided Tutorial Mode
        SettingsSectionCard(title = "Appearance & guided tutorial") {
            Text(
                text = "Studio appearance",
                style = MaterialTheme.typography.labelMedium,
                color = c.inkSecondary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.elevatedSurface)
                    .border(1.dp, c.hairline, RoundedCornerShape(10.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ThemePreference.entries.forEach { pref ->
                    val selected = s.themePreference == pref
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("theme_${pref.name}")
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (selected) c.sagittalTeal else Color.Transparent)
                            .clickable { onUpdateSettings(s.copy(themePreference = pref)) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = pref.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) c.onAccent else c.inkSecondary
                        )
                    }
                }
            }

            ToggleRow(
                label = "Keep OpenCap setup & sync tutorial checklists visible",
                checked = s.tutorialModeEnabled,
                onCheckedChange = { onUpdateSettings(s.copy(tutorialModeEnabled = it)) },
                tag = "switch_tutorial_mode"
            )

            OutlinedButton(
                onClick = onStartInteractiveTutorial,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("btn_launch_walkthrough")
            ) {
                Text(
                    text = "Launch step-by-step multidevice setup tour",
                    color = c.sagittalTeal
                )
            }
        }

        // 2. Cloud Account & Offline Outbox Sync
        SettingsSectionCard(title = "Account & cloud sync") {
            Text(
                text = uiState.syncStatusLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = c.sagittalTeal
            )
            Text(
                text = "Sessions and settings save to Room first and upload automatically when online. Pose frames remain private on the phone that recorded them.",
                style = MaterialTheme.typography.bodySmall,
                color = c.inkSecondary
            )
            if (!uiState.accountEmail.isNullOrBlank()) {
                Text(
                    text = "Signed in as ${uiState.accountEmail}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkPrimary
                )
            }
            Button(
                onClick = onSignInWithGoogle,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("btn_google_sign_in"),
                colors = ButtonDefaults.buttonColors(containerColor = c.sagittalTeal),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Sign in with Google", color = c.onAccent)
            }
            Text(
                text = "Or use email and a password.",
                style = MaterialTheme.typography.bodySmall,
                color = c.inkSecondary
            )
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
                TextButton(onClick = { onCreateAccount(email, password) }) {
                    Text("Create account", color = c.sagittalTeal)
                }
                TextButton(onClick = { onSignIn(email, password) }) {
                    Text("Sign in", color = c.inkPrimary)
                }
                TextButton(onClick = onSignOut) {
                    Text("Sign out", color = c.inkSecondary)
                }
            }
        }

        // 3. Subject Anthropometrics Quick Control
        SettingsSectionCard(title = "Subject anthropometrics") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Subject standing height", style = MaterialTheme.typography.bodyMedium, color = c.inkSecondary)
                Text(
                    String.format(Locale.US, "%.0f cm", cal.subjectHeightCm),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = c.sagittalTeal)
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
                Text("Subject body mass", style = MaterialTheme.typography.bodyMedium, color = c.inkSecondary)
                Text(
                    String.format(Locale.US, "%.0f kg", cal.subjectMassKg),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = c.contralateralAmber)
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

        // 4. Pose Estimator Model Selection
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
                        colors = RadioButtonDefaults.colors(selectedColor = c.sagittalTeal)
                    )
                    Column(modifier = Modifier.padding(start = 6.dp)) {
                        Text(
                            text = choice.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.inkPrimary
                        )
                        Text(
                            text = choice.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.inkSecondary
                        )
                    }
                }
            }

            Button(
                onClick = onPickOnnxModelFile,
                colors = ButtonDefaults.buttonColors(containerColor = c.elevatedSurface),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, c.sagittalTeal, RoundedCornerShape(10.dp))
            ) {
                Text(
                    text = "Import local .onnx or .task pose model",
                    color = c.sagittalTeal
                )
            }
        }

        // 5. Hardware Acceleration & Camera Stream
        SettingsSectionCard(title = "Hardware acceleration & camera") {
            Text(
                text = "Execution delegate",
                style = MaterialTheme.typography.labelMedium,
                color = c.inkSecondary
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
                        colors = RadioButtonDefaults.colors(selectedColor = c.sagittalTeal)
                    )
                    Text(
                        text = del.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.inkPrimary
                    )
                }
            }

            Text(
                text = "Camera capture preset",
                style = MaterialTheme.typography.labelMedium,
                color = c.inkSecondary,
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
                        colors = RadioButtonDefaults.colors(selectedColor = c.contralateralAmber)
                    )
                    Text(
                        text = q.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.inkPrimary
                    )
                }
            }
        }

        // 6. Signal Filtering & Overlay Controls
        SettingsSectionCard(title = "Signal filtering & marker augmentation") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("1€ real-time min cutoff", style = MaterialTheme.typography.bodyMedium, color = c.inkSecondary)
                Text(
                    String.format(Locale.US, "%.2f Hz", s.oneEuroMinCutoffHz),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = c.sagittalTeal)
                )
            }
            Slider(
                value = s.oneEuroMinCutoffHz,
                onValueChange = { onUpdateSettings(s.copy(oneEuroMinCutoffHz = it)) },
                valueRange = 0.4f..4.0f,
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
                Text("Butterworth offline export cutoff", style = MaterialTheme.typography.bodyMedium, color = c.inkSecondary)
                Text(
                    String.format(Locale.US, "%.1f Hz", s.butterworthExportCutoffHz),
                    style = TabularTelemetryStyle.copy(fontSize = 13.sp, color = c.contralateralAmber)
                )
            }
            Slider(
                value = s.butterworthExportCutoffHz,
                onValueChange = { onUpdateSettings(s.copy(butterworthExportCutoffHz = it)) },
                valueRange = 2.0f..14.0f,
                colors = SliderDefaults.colors(
                    thumbColor = c.contralateralAmber,
                    activeTrackColor = c.contralateralAmber,
                    inactiveTrackColor = c.elevatedSurface
                )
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

        // 7. Optional Offline FastAPI / Pose2Sim Server
        SettingsSectionCard(title = "Optional offline FastAPI / Pose2Sim server") {
            Text(
                text = "Used only when sending recorded sessions from Sessions to a desktop OpenSim service. Two-phone QR triangulation runs directly on the hub phone CPU.",
                style = MaterialTheme.typography.bodySmall,
                color = c.inkSecondary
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
    val c = KineticTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.surfacePanel, RoundedCornerShape(12.dp))
            .border(1.dp, c.hairline, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = c.inkPrimary
        )
        content()
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String? = null
) {
    val c = KineticTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = c.inkPrimary,
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.onAccent,
                checkedTrackColor = c.sagittalTeal
            )
        )
    }
}
