package com.kineticcap.mocap

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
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
import androidx.compose.material.icons.automirrored.filled.MenuBook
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kineticcap.mocap.ui.MocapViewModel
import com.kineticcap.mocap.ui.UiDestination
import com.kineticcap.mocap.ui.components.OpeningRing
import com.kineticcap.mocap.ui.screens.CalibrationScreen
import com.kineticcap.mocap.ui.screens.CaptureStudioScreen
import com.kineticcap.mocap.ui.screens.GuideScreen
import com.kineticcap.mocap.ui.screens.SessionsAndExportScreen
import com.kineticcap.mocap.ui.screens.SettingsScreen
import com.kineticcap.mocap.ui.theme.KineticCapTheme
import com.kineticcap.mocap.ui.theme.KineticPalette

private val DestinationIcons: Map<UiDestination, ImageVector> = mapOf(
    UiDestination.RECORD to Icons.Default.Videocam,
    UiDestination.SETUP to Icons.Default.Straighten,
    UiDestination.SESSIONS to Icons.Default.Analytics,
    UiDestination.GUIDE to Icons.AutoMirrored.Filled.MenuBook,
    UiDestination.SETTINGS to Icons.Default.Tune
)

private const val GUIDE_PREFS = "kineticcap_ui"
private const val GUIDE_SEEN = "guide_seen"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF14161C.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF14161C.toInt())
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
    val guideSeen = remember {
        context.getSharedPreferences(GUIDE_PREFS, Context.MODE_PRIVATE).getBoolean(GUIDE_SEEN, false)
    }
    var showOpening by rememberSaveable { mutableStateOf(true) }
    var destination by rememberSaveable {
        mutableStateOf(if (guideSeen) UiDestination.RECORD else UiDestination.GUIDE)
    }

    fun markGuideSeen() {
        context.getSharedPreferences(GUIDE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(GUIDE_SEEN, true)
            .apply()
    }

    fun openDestination(next: UiDestination) {
        if (next != UiDestination.GUIDE) markGuideSeen()
        destination = next
    }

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

    Box(Modifier.fillMaxSize()) {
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
                    UiDestination.entries.forEach { dest ->
                        NavigationBarItem(
                            selected = destination == dest,
                            onClick = { openDestination(dest) },
                            icon = { Icon(DestinationIcons.getValue(dest), contentDescription = dest.label) },
                            modifier = Modifier.testTag(dest.navTag),
                            label = { Text(dest.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = KineticPalette.ObsidianSlate,
                                selectedTextColor = KineticPalette.CalibrationChalk,
                                indicatorColor = KineticPalette.CalibrationChalk,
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
                    UiDestination.entries.forEach { dest ->
                        NavigationRailItem(
                            selected = destination == dest,
                            onClick = { openDestination(dest) },
                            icon = { Icon(DestinationIcons.getValue(dest), contentDescription = dest.label) },
                            modifier = Modifier.testTag(dest.navTag),
                            label = { Text(dest.label) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = KineticPalette.ObsidianSlate,
                                selectedTextColor = KineticPalette.CalibrationChalk,
                                indicatorColor = KineticPalette.CalibrationChalk,
                                unselectedIconColor = KineticPalette.MutedSteel,
                                unselectedTextColor = KineticPalette.MutedSteel
                            )
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                when (destination) {
                    UiDestination.RECORD -> CaptureStudioScreen(
                        modifier = Modifier.testTag(UiDestination.RECORD.screenTag),
                        uiState = uiState,
                        onRequestCameraPermission = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
                        onBindPreviewView = { owner, pv -> viewModel.bindCameraPreview(owner, pv) },
                        onStopCamera = { viewModel.stopCameraPreview(it) },
                        onSwitchCamera = { viewModel.toggleCameraFacing() },
                        onSelectModelChoice = { viewModel.selectModelChoice(it) },
                        onToggleRecording = { viewModel.toggleRecording() },
                        onSelectPreset = { viewModel.selectMovementPreset(it) },
                        onLinearZoom = { viewModel.setCameraLinearZoom(it) },
                        onPinchZoom = { viewModel.pinchCameraZoom(it) }
                    )

                    UiDestination.SETUP -> CalibrationScreen(
                        modifier = Modifier.testTag(UiDestination.SETUP.screenTag),
                        uiState = uiState,
                        onRequestCameraPermission = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
                        onBindPreviewView = { owner, pv -> viewModel.bindCameraPreview(owner, pv) },
                        onStopCamera = { viewModel.stopCameraPreview(it) },
                        onUpdateAnthropometrics = { h, m -> viewModel.updateSubjectAnthropometrics(h, m) },
                        onRunNeutralCalibration = { viewModel.runGuidedNeutralCalibration() },
                        onPinchZoom = { viewModel.pinchCameraZoom(it) }
                    )

                    UiDestination.SESSIONS -> SessionsAndExportScreen(
                        modifier = Modifier.testTag(UiDestination.SESSIONS.screenTag),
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

                    UiDestination.GUIDE -> GuideScreen(
                        onOpen = { openDestination(it) }
                    )

                    UiDestination.SETTINGS -> SettingsScreen(
                        modifier = Modifier.testTag(UiDestination.SETTINGS.screenTag),
                        uiState = uiState,
                        onUpdateSettings = { viewModel.updateSettings(it) },
                        onUpdateAnthropometrics = { h, m -> viewModel.updateSubjectAnthropometrics(h, m) },
                        onPickOnnxModelFile = { onnxPickerLauncher.launch(arrayOf("*/*")) },
                        onCreateAccount = { email, password -> viewModel.createAccount(email, password) },
                        onSignIn = { email, password -> viewModel.signIn(email, password) },
                        onSignOut = { viewModel.signOut() }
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
        if (showOpening) {
            OpeningRing(onFinished = { showOpening = false })
        }
    }
}
