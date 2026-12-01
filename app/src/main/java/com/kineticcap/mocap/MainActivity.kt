package com.kineticcap.mocap

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kineticcap.mocap.ui.MocapViewModel
import com.kineticcap.mocap.ui.screens.CalibrationScreen
import com.kineticcap.mocap.ui.screens.CaptureStudioScreen
import com.kineticcap.mocap.ui.screens.SessionsAndExportScreen
import com.kineticcap.mocap.ui.screens.SettingsScreen
import com.kineticcap.mocap.ui.theme.KineticCapTheme
import com.kineticcap.mocap.ui.theme.KineticPalette

private enum class AppDestination(val label: String, val icon: ImageVector) {
    CAPTURE("Capture", Icons.Default.Videocam),
    CALIBRATE("Calibrate", Icons.Default.Straighten),
    SESSIONS("Sessions", Icons.Default.Analytics),
    SETTINGS("Settings", Icons.Default.Tune)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF10161D.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF18222D.toInt())
        )
        super.onCreate(savedInstanceState)
        setContent {
            KineticCapTheme {
                KineticCapRootApp()
            }
        }
    }
}

@Composable
fun KineticCapRootApp(viewModel: MocapViewModel = viewModel()) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var destination by rememberSaveable { mutableStateOf(AppDestination.CAPTURE) }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onCameraPermissionResult(granted)
    }

    val onnxPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importOnnxModelUri(uri)
        }
    }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.onCameraPermissionResult(granted)
        if (!granted) {
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(KineticPalette.ObsidianSlate)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        containerColor = KineticPalette.ObsidianSlate,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (!isLandscape) {
                NavigationBar(
                    containerColor = KineticPalette.GoniometerPanel,
                    tonalElevation = 0.dp
                ) {
                    AppDestination.entries.forEach { dest ->
                        NavigationBarItem(
                            selected = destination == dest,
                            onClick = { destination = dest },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = KineticPalette.ObsidianSlate,
                                selectedTextColor = KineticPalette.CalibrationChalk,
                                indicatorColor = KineticPalette.SagittalTeal,
                                unselectedIconColor = KineticPalette.MutedSteel,
                                unselectedTextColor = KineticPalette.MutedSteel
                            )
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isLandscape) {
                NavigationRail(
                    containerColor = KineticPalette.GoniometerPanel,
                    modifier = Modifier.fillMaxHeight()
                ) {
                    AppDestination.entries.forEach { dest ->
                        NavigationRailItem(
                            selected = destination == dest,
                            onClick = { destination = dest },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = KineticPalette.ObsidianSlate,
                                selectedTextColor = KineticPalette.CalibrationChalk,
                                indicatorColor = KineticPalette.SagittalTeal,
                                unselectedIconColor = KineticPalette.MutedSteel,
                                unselectedTextColor = KineticPalette.MutedSteel
                            )
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                when (destination) {
                    AppDestination.CAPTURE -> CaptureStudioScreen(
                        uiState = uiState,
                        onRequestCameraPermission = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
                        onBindPreviewView = { owner, pv -> viewModel.bindCameraPreview(owner, pv) },
                        onStopCamera = { viewModel.stopCameraPreview(it) },
                        onSwitchCamera = { viewModel.toggleCameraFacing() },
                        onSelectModelChoice = { viewModel.selectModelChoice(it) },
                        onToggleRecording = { viewModel.toggleRecording() },
                        onSelectPreset = { viewModel.selectMovementPreset(it) }
                    )

                    AppDestination.CALIBRATE -> CalibrationScreen(
                        uiState = uiState,
                        onRequestCameraPermission = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
                        onBindPreviewView = { owner, pv -> viewModel.bindCameraPreview(owner, pv) },
                        onStopCamera = { viewModel.stopCameraPreview(it) },
                        onUpdateAnthropometrics = { h, m -> viewModel.updateSubjectAnthropometrics(h, m) },
                        onRunNeutralCalibration = { viewModel.runGuidedNeutralCalibration() }
                    )

                    AppDestination.SESSIONS -> SessionsAndExportScreen(
                        uiState = uiState,
                        onSelectSession = { viewModel.selectSession(it) },
                        onDeleteSession = { viewModel.deleteSession(it) },
                        onTogglePlayback = { viewModel.togglePlayback() },
                        onScrubFrame = { viewModel.scrubPlaybackFrame(it) },
                        onExportSession = { session, format ->
                            viewModel.exportSession(session, format) { shareIntent ->
                                runCatching {
                                    context.startActivity(Intent.createChooser(shareIntent, "Share ${format.label}"))
                                }
                            }
                        },
                        onProcessViaBackend = { session ->
                            viewModel.processSessionOnBackend(session) { shareIntent ->
                                runCatching {
                                    context.startActivity(Intent.createChooser(shareIntent, "Share server TRC"))
                                }
                            }
                        }
                    )

                    AppDestination.SETTINGS -> SettingsScreen(
                        uiState = uiState,
                        onUpdateSettings = { viewModel.updateSettings(it) },
                        onUpdateAnthropometrics = { h, m -> viewModel.updateSubjectAnthropometrics(h, m) },
                        onPickOnnxModelFile = { onnxPickerLauncher.launch(arrayOf("*/*")) }
                    )
                }

                // Dismissible status feedback banner
                uiState.statusBannerMessage?.let { msg ->
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(14.dp)
                            .fillMaxWidth()
                            .background(KineticPalette.ElevatedInstrument, RoundedCornerShape(8.dp))
                            .border(1.dp, KineticPalette.SagittalTeal, RoundedCornerShape(8.dp))
                            .clickable { viewModel.dismissBanner() }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = msg,
                            color = KineticPalette.CalibrationChalk,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Dismiss",
                            color = KineticPalette.SagittalTeal,
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }
                }
            }
        }
    }
}
