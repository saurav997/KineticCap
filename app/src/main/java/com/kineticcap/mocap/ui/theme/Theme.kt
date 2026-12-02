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
 * Night-gym palette. The room stays quiet. Teal and amber appear only on the
 * right and left limbs, the way a coach marks two sides of a body.
 * The one loud object is the joint number, set in serif.
 */
object KineticPalette {
    val ObsidianSlate = Color(0xFF14161C)
    val GoniometerPanel = Color(0xFF1C1F27)
    val ElevatedInstrument = Color(0xFF262A33)
    val PanelHairline = Color(0xFF2C303A)

    val CalibrationChalk = Color(0xFFF3F1EC)
    val MutedSteel = Color(0xFFA7A39A)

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
    fontWeight = FontWeight.Medium,
    color = KineticPalette.CalibrationChalk
)

val AngleHeroStyle = TextStyle(
    fontFamily = FontFamily.Serif,
    fontWeight = FontWeight.Medium,
    fontSize = 64.sp,
    lineHeight = 68.sp,
    letterSpacing = (-1.4).sp,
    fontFeatureSettings = "tnum",
    color = KineticPalette.CalibrationChalk
)

val QuietTitleStyle = TextStyle(
    fontFamily = FontFamily.Serif,
    fontWeight = FontWeight.Medium,
    fontSize = 28.sp,
    lineHeight = 34.sp,
    letterSpacing = (-0.4).sp,
    color = KineticPalette.CalibrationChalk
)

private val InstrumentTypography = Typography(
    headlineSmall = QuietTitleStyle,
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
