package com.kineticcap.mocap

import android.Manifest
import android.content.Context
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
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Speed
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kineticcap.mocap.domain.model.ThemePreference
import com.kineticcap.mocap.lab.LabCatalog
import com.kineticcap.mocap.multiview.CaptureRigMode
import com.kineticcap.mocap.ui.MocapViewModel
import com.kineticcap.mocap.ui.UiDestination
import com.kineticcap.mocap.ui.components.MocapTutorialOverlay
import com.kineticcap.mocap.ui.components.OpeningRing
import com.kineticcap.mocap.ui.components.TutorialModeContextBanner
import com.kineticcap.mocap.ui.guide.TutorialCatalog
import com.kineticcap.mocap.ui.screens.LabScreen
import com.kineticcap.mocap.ui.screens.CalibrationScreen
import com.kineticcap.mocap.ui.screens.CaptureStudioScreen
import com.kineticcap.mocap.ui.screens.SessionsAndExportScreen
import com.kineticcap.mocap.ui.screens.SettingsScreen
import com.kineticcap.mocap.ui.theme.KineticCapTheme
import com.kineticcap.mocap.ui.theme.KineticTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val DestinationIcons: Map<UiDestination, ImageVector> = mapOf(
    UiDestination.RECORD to Icons.Default.Videocam,
    UiDestination.SETUP to Icons.Default.Straighten,
    UiDestination.SESSIONS to Icons.Default.Analytics,
    UiDestination.LAB to Icons.Default.Speed,
    UiDestination.SETTINGS to Icons.Default.Tune
)

private const val UI_PREFS = "kineticcap_ui"
private const val PREF_TUTORIAL_SEEN = "tutorial_overlay_seen_v4"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF12151B.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF12151B.toInt())
        )
        super.onCreate(savedInstanceState)
        setContent {
            val vm: MocapViewModel = viewModel()
            // The root reads only the theme, so screen state changes never recompose it.
            val themeFlow = remember(vm) { vm.uiState.map { it.settings.themePreference }.distinctUntilChanged() }
            val themePreference by themeFlow.collectAsStateWithLifecycle(vm.uiState.value.settings.themePreference)
            val systemDark = isSystemInDarkTheme()
            val isDark = when (themePreference) {
                ThemePreference.DARK -> true
                ThemePreference.LIGHT -> false
                ThemePreference.SYSTEM -> systemDark
            }
            LaunchedEffect(isDark) {
                if (isDark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(0xFF12151B.toInt()),
                        navigationBarStyle = SystemBarStyle.dark(0xFF1A1E27.toInt())
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(0xFFF4F7FA.toInt(), 0xFF111822.toInt()),
                        navigationBarStyle = SystemBarStyle.light(0xFFFFFFFF.toInt(), 0xFF111822.toInt())
                    )
                }
            }
            KineticCapTheme(themePreference = themePreference) {
                KineticCapRootApp(viewModel = vm)
            }
        }
    }
}

@Composable
fun KineticCapRootApp(viewModel: MocapViewModel = viewModel()) {
    val c = KineticTheme.colors
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // Frame-rate state stays a State object; only the overlay and live readouts read it.
    val liveState = viewModel.liveState.collectAsStateWithLifecycle()
    val live = remember(liveState) { { liveState.value } }

    val tutorialSeenInitially = remember {
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .getBoolean(PREF_TUTORIAL_SEEN, false)
    }

    var showOpening by rememberSaveable { mutableStateOf(true) }
    var showTutorialOverlay by rememberSaveable { mutableStateOf(!tutorialSeenInitially) }
    var tutorialStepIndex by rememberSaveable { mutableIntStateOf(0) }
    var destination by rememberSaveable {
        mutableStateOf(
            if (!tutorialSeenInitially) TutorialCatalog.steps.first().opens else UiDestination.RECORD
        )
    }

    fun markTutorialCompleted() {
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(PREF_TUTORIAL_SEEN, true)
            .apply()
    }

    fun jumpToTutorialStep(nextIdx: Int) {
        val bounded = nextIdx.coerceIn(0, TutorialCatalog.steps.lastIndex)
        tutorialStepIndex = bounded
        val targetStep = TutorialCatalog.steps[bounded]
        destination = targetStep.opens
        if (targetStep.opens == UiDestination.RECORD) {
            viewModel.setRigMode(
                if (targetStep.prefersTwoPhoneMode) CaptureRigMode.TWO_PHONES else CaptureRigMode.SINGLE_PHONE
            )
        }
    }

    fun startInteractiveTour() {
        showTutorialOverlay = true
        jumpToTutorialStep(0)
    }

    fun closeInteractiveTour() {
        markTutorialCompleted()
        showTutorialOverlay = false
    }

    // Navigate automatically when Hub solves a Two-Phone DLT trial
    LaunchedEffect(uiState.navigateToDestinationSignal) {
        val target = uiState.navigateToDestinationSignal ?: return@LaunchedEffect
        destination = target
        viewModel.consumeNavigationSignal()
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
                .background(c.canvasBg)
                .windowInsetsPadding(WindowInsets.safeDrawing),
            containerColor = c.canvasBg,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!isLandscape) {
                    NavigationBar(
                        containerColor = c.surfacePanel,
                        tonalElevation = 0.dp,
                        modifier = Modifier.border(1.dp, c.hairline)
                    ) {
                        UiDestination.entries.forEach { dest ->
                            NavigationBarItem(
                                selected = destination == dest,
                                onClick = { destination = dest },
                                icon = { Icon(DestinationIcons.getValue(dest), contentDescription = dest.label) },
                                modifier = Modifier.testTag(dest.navTag),
                                label = { Text(dest.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = c.onAccent,
                                    selectedTextColor = c.inkPrimary,
                                    indicatorColor = c.sagittalTeal,
                                    unselectedIconColor = c.inkSecondary,
                                    unselectedTextColor = c.inkSecondary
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
                        containerColor = c.surfacePanel,
                        modifier = Modifier
                            .fillMaxHeight()
                            .border(1.dp, c.hairline)
                    ) {
                        UiDestination.entries.forEach { dest ->
                            NavigationRailItem(
                                selected = destination == dest,
                                onClick = { destination = dest },
                                icon = { Icon(DestinationIcons.getValue(dest), contentDescription = dest.label) },
                                modifier = Modifier.testTag(dest.navTag),
                                label = { Text(dest.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = c.onAccent,
                                    selectedTextColor = c.inkPrimary,
                                    indicatorColor = c.sagittalTeal,
                                    unselectedIconColor = c.inkSecondary,
                                    unselectedTextColor = c.inkSecondary
                                )
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (uiState.settings.tutorialModeEnabled && !showTutorialOverlay) {
                        TutorialModeContextBanner(
                            destination = destination,
                            isTwoPhoneMode = uiState.twoPhone.isTwoPhoneActive,
                            onLaunchFullTour = { startInteractiveTour() }
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (destination) {
                            UiDestination.RECORD -> {
                                ReportPoseScreenVisible(viewModel::setPoseScreenVisible)
                                CaptureStudioScreen(
                                uiState = uiState,
                                live = live,
                                onRequestCameraPermission = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
                                onBindPreviewView = { owner, pv -> viewModel.bindCameraPreview(owner, pv) },
                                onStopCamera = { viewModel.stopCameraPreview(it) },
                                onSwitchCamera = { viewModel.toggleCameraFacing() },
                                onSelectModelChoice = { viewModel.selectModelChoice(it) },
                                onToggleRecording = { viewModel.toggleRecording() },
                                onSelectPreset = { viewModel.selectMovementPreset(it) },
                                onLinearZoom = { viewModel.setCameraLinearZoom(it) },
                                onPinchZoom = { viewModel.pinchCameraZoom(it) },
                                onSelectRigMode = { viewModel.setRigMode(it) },
                                onStartHub = { viewModel.startTwoPhoneHub() },
                                onStartGuestScan = { viewModel.startTwoPhoneGuestScan() },
                                onSubmitGuestUuid = { viewModel.submitGuestPasteUuid(it) },
                                onResetTwoPhone = { viewModel.disconnectTwoPhoneRig() },
                                onCycleTheme = { viewModel.cycleThemePreference() },
                                onOpenTutorial = { startInteractiveTour() },
                                modifier = Modifier.testTag(UiDestination.RECORD.screenTag)
                            )
                            }

                            UiDestination.SETUP -> {
                                ReportPoseScreenVisible(viewModel::setPoseScreenVisible)
                                CalibrationScreen(
                                uiState = uiState,
                                live = live,
                                onRequestCameraPermission = { cameraPermLauncher.launch(Manifest.permission.CAMERA) },
                                onBindPreviewView = { owner, pv -> viewModel.bindCameraPreview(owner, pv) },
                                onStopCamera = { viewModel.stopCameraPreview(it) },
                                onUpdateAnthropometrics = { h, m -> viewModel.updateSubjectAnthropometrics(h, m) },
                                onRunNeutralCalibration = { viewModel.runGuidedNeutralCalibration() },
                                onPinchZoom = { viewModel.pinchCameraZoom(it) },
                                onOpenTutorial = { startInteractiveTour() },
                                modifier = Modifier.testTag(UiDestination.SETUP.screenTag)
                            )
                            }

                            UiDestination.SESSIONS -> SessionsAndExportScreen(
                                uiState = uiState,
                                playbackIndex = viewModel.playbackIndex.collectAsStateWithLifecycle().value,
                                onSelectSession = { viewModel.selectSession(it) },
                                onDeleteSession = { viewModel.deleteSession(it) },
                                onTogglePlayback = { viewModel.togglePlayback() },
                                onScrubFrame = { viewModel.scrubPlaybackFrame(it) },
                                onExportSession = { session, format, config ->
                                    viewModel.exportSession(session, format, config) { shareIntent ->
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
                                },
                                modifier = Modifier.testTag(UiDestination.SESSIONS.screenTag)
                            )

                            UiDestination.LAB -> {
                                val lab by viewModel.labState.collectAsStateWithLifecycle()
                                LabScreen(
                                projects = LabCatalog.builtIn,
                                selectedId = lab.projectId,
                                lines = lab.lines,
                                trace = lab.trace,
                                sampleX = lab.x,
                                sampleY = lab.y,
                                sampleZ = lab.z,
                                sampleW = lab.w,
                                missing = lab.missing,
                                onPlay = { viewModel.playLab(it) },
                                onStop = { viewModel.stopLab() },
                                modifier = Modifier.testTag(UiDestination.LAB.screenTag)
                                )
                            }

                            UiDestination.SETTINGS -> SettingsScreen(
                                uiState = uiState,
                                onUpdateSettings = { viewModel.updateSettings(it) },
                                onUpdateAnthropometrics = { h, m -> viewModel.updateSubjectAnthropometrics(h, m) },
                                onPickOnnxModelFile = { onnxPickerLauncher.launch(arrayOf("*/*")) },
                                onStartInteractiveTutorial = { startInteractiveTour() },
                                onCreateAccount = { email, password -> viewModel.createAccount(email, password) },
                                onSignIn = { email, password -> viewModel.signIn(email, password) },
                                onSignInWithGoogle = { viewModel.signInWithGoogle(context) },
                                onSignOut = { viewModel.signOut() },
                                modifier = Modifier.testTag(UiDestination.SETTINGS.screenTag)
                            )
                        }

                        // Interactive OpenCap tutorial coach overlay (sits inside content area so nav bar stays free)
                        if (showTutorialOverlay && !showOpening) {
                            MocapTutorialOverlay(
                                stepIndex = tutorialStepIndex,
                                onStepChange = { jumpToTutorialStep(it) },
                                onDismiss = { closeInteractiveTour() },
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )
                        }

                        // Dismissible status feedback banner
                        uiState.statusBannerMessage?.let { msg ->
                            Row(
                                modifier = Modifier
                                    .align(if (showTutorialOverlay) Alignment.TopCenter else Alignment.BottomCenter)
                                    .padding(14.dp)
                                    .fillMaxWidth()
                                    .background(c.surfacePanel, RoundedCornerShape(10.dp))
                                    .border(1.dp, c.sagittalTeal, RoundedCornerShape(10.dp))
                                    .clickable { viewModel.dismissBanner() }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = msg,
                                    color = c.inkPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "Dismiss",
                                    color = c.sagittalTeal,
                                    modifier = Modifier.padding(start = 12.dp)
                                )
                            }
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

/**
 * Tells the ViewModel while a pose screen (Record, Setup) is on screen and started, so sensors and the
 * reference twin run only then. Leaving the screen or backgrounding the app reports it gone.
 */
@Composable
private fun ReportPoseScreenVisible(onVisibleChange: (Boolean) -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        var visible = false
        fun report(now: Boolean) {
            if (now != visible) {
                visible = now
                onVisibleChange(now)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> report(true)
                Lifecycle.Event.ON_STOP -> report(false)
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            report(false)
        }
    }
}
