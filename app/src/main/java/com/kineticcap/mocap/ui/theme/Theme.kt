package com.kineticcap.mocap.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Optical biomechanics instrument token palette:
 * Grounded in motion-capture lab calibration plates, medical goniometers,
 * and colorblind-safe bilateral limb conventions (Sagittal Teal Right vs Contralateral Amber Left).
 */
object KineticPalette {
    val ObsidianSlate = Color(0xFF10161D)
    val GoniometerPanel = Color(0xFF18222D)
    val ElevatedInstrument = Color(0xFF1F2C3A)
    val PanelHairline = Color(0xFF28384A)

    val CalibrationChalk = Color(0xFFEDF2F7)
    val MutedSteel = Color(0xFF93A8BD)

    // Colorblind-safe bilateral pair: Clinical Cyan-Teal (Right) & Optical Amber (Left)
    val SagittalTeal = Color(0xFF19B3A6)
    val ContralateralAmber = Color(0xFFF08C3A)

    val TrackingLocked = Color(0xFF2CC97E)
    val RecordingSignal = Color(0xFFE55353)
    val CautionGold = Color(0xFFE6B84D)
}

private val InstrumentColorScheme = darkColorScheme(
    primary = KineticPalette.SagittalTeal,
    onPrimary = Color(0xFF062320),
    primaryContainer = Color(0xFF134E49),
    onPrimaryContainer = KineticPalette.CalibrationChalk,
    secondary = KineticPalette.ContralateralAmber,
    onSecondary = Color(0xFF2B1503),
    secondaryContainer = Color(0xFF4F2E12),
    onSecondaryContainer = KineticPalette.CalibrationChalk,
    background = KineticPalette.ObsidianSlate,
    onBackground = KineticPalette.CalibrationChalk,
    surface = KineticPalette.GoniometerPanel,
    onSurface = KineticPalette.CalibrationChalk,
    surfaceVariant = KineticPalette.ElevatedInstrument,
    onSurfaceVariant = KineticPalette.MutedSteel,
    outline = KineticPalette.PanelHairline,
    error = KineticPalette.RecordingSignal
)

val TabularTelemetryStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.SemiBold,
    color = KineticPalette.CalibrationChalk
)

private val InstrumentTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun KineticCapTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = InstrumentColorScheme,
        typography = InstrumentTypography,
        content = content
    )
}
